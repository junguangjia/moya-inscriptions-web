import { AuthChannel, generateRequestUuid } from '@artvenn/core-model';
import { CommunityAuthProfileClient, CommunityInteractionClient } from '@artvenn/core-network';
import { MultiAccountSessionStore } from '@artvenn/core-storage';

export type AccountDeletionStep = 1 | 2 | 3 | 4 | 5 | 6;

/**
 * 6-Step Self-Service Account Deletion flow (H3 `behavior-delete-account`,
 * `behavior-discover-account-queue-erasure`):
 * - Step 1: Irreversible deletion notice (published works, profile, bound Discover queue).
 * - Step 2: Explicit confirmation that other held accounts on device & guest data stay intact.
 * - Step 3: Select re-authentication channel & send challenge (`purpose: 'reauthenticate'`).
 * - Step 4: Verify code to obtain fresh `reauthToken`.
 * - Step 5: Final irreversible confirmation checkbox + explicit trigger.
 * - Step 6: Execute `POST /v1/community/auth/account/deletion` with stable `idempotencyKey`
 *   and `x-author-account`, then erase ONLY the deleted account's session & bound Discover queue.
 */
@ObservedV2
export class AccountDeletionStore {
  @Trace step: AccountDeletionStep = 1;
  @Trace selectedChannel: AuthChannel = 'email';
  @Trace emailUsable: boolean = true;
  @Trace phoneUsable: boolean = true;
  @Trace factorsChecked: boolean = false;
  @Trace challengeId: string = '';
  @Trace maskedTarget: string = '';
  @Trace verifyCodeInput: string = '';
  @Trace finalConfirmed: boolean = false;

  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace deletedAt: string = '';
  @Trace otherAccountsPreservedCount: number = 0;

  private continuationSecret: string = '';
  private reauthSecret: string = '';
  private deletionIdempotencyKey: string = '';
  private inflightFactorsPromise: Promise<boolean> | undefined = undefined;
  private resetGeneration: number = 0;

  private readonly authClient: CommunityAuthProfileClient;
  private readonly interactionClient: CommunityInteractionClient;
  private readonly sessionStore: MultiAccountSessionStore;
  private readonly onAccountDeleted: (deletedAccountId: string) => void;

  constructor(
    authClient: CommunityAuthProfileClient,
    interactionClient: CommunityInteractionClient,
    sessionStore: MultiAccountSessionStore,
    onAccountDeleted: (deletedAccountId: string) => void = () => {}
  ) {
    this.authClient = authClient;
    this.interactionClient = interactionClient;
    this.sessionStore = sessionStore;
    this.onAccountDeleted = onAccountDeleted;
  }

  reset(): void {
    this.step = 1;
    this.emailUsable = true;
    this.phoneUsable = true;
    this.factorsChecked = false;
    this.challengeId = '';
    this.maskedTarget = '';
    this.verifyCodeInput = '';
    this.finalConfirmed = false;
    this.loading = false;
    this.errorMessage = '';
    this.deletedAt = '';
    this.continuationSecret = '';
    this.reauthSecret = '';
    this.deletionIdempotencyKey = '';
    this.inflightFactorsPromise = undefined;
    this.resetGeneration += 1;
    const activeId = this.sessionStore.activeAccountId();
    this.otherAccountsPreservedCount = this.sessionStore.listAccounts().filter(s => s.accountId !== activeId).length;
  }

  goBackToChannelSelection(): void {
    if (this.loading) {
      return;
    }
    this.challengeId = '';
    this.maskedTarget = '';
    this.verifyCodeInput = '';
    this.continuationSecret = '';
    this.errorMessage = '';
    this.step = 3;
  }

  async loadUsableFactors(): Promise<boolean> {
    if (this.inflightFactorsPromise !== undefined) {
      return this.inflightFactorsPromise;
    }
    if (this.loading) {
      return false;
    }
    const gen = this.resetGeneration;
    this.loading = true;
    this.errorMessage = '';
    const run = async (): Promise<boolean> => {
      try {
        const res = await this.authClient.getAuthAccountSecurity();
        if (gen !== this.resetGeneration) {
          return false;
        }
        if (!res.ok || res.data === undefined) {
          this.factorsChecked = false;
          this.errorMessage = res.errorMessage ?? '无法读取当前账号的可用安全验证方式，请重试。';
          return false;
        }
        this.emailUsable = res.data.email.usable;
        this.phoneUsable = res.data.phone.usable;
        this.factorsChecked = true;
        return true;
      } finally {
        if (gen === this.resetGeneration) {
          this.loading = false;
          this.inflightFactorsPromise = undefined;
        }
      }
    };
    this.inflightFactorsPromise = run();
    return this.inflightFactorsPromise;
  }

  advanceFromNotice(): void {
    if (this.step === 1) {
      this.step = 2;
    } else if (this.step === 2) {
      this.step = 3;
      this.loadUsableFactors();
    }
  }

  async sendReauthChallenge(channel: AuthChannel): Promise<boolean> {
    if (this.loading) {
      return false;
    }
    const gen = this.resetGeneration;
    this.selectedChannel = channel;
    this.loading = true;
    this.errorMessage = '';
    try {
      const res = await this.authClient.createSignInChallenge({
        channel,
        purpose: 'reauthenticate',
        idempotencyKey: generateRequestUuid()
      });
      if (gen !== this.resetGeneration) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '发送注销安全验证码失败。';
        return false;
      }
      this.challengeId = res.data.challengeId;
      this.maskedTarget = res.data.maskedTarget;
      if (res.data.continuationCredential !== undefined && res.data.continuationCredential.length > 0) {
        this.continuationSecret = res.data.continuationCredential;
      }
      this.step = 4;
      return true;
    } finally {
      if (gen === this.resetGeneration) {
        this.loading = false;
      }
    }
  }

  async verifyReauthCode(): Promise<boolean> {
    if (this.loading) {
      return false;
    }
    if (this.challengeId.length === 0) {
      this.errorMessage = '请先获取注销安全验证码。';
      return false;
    }
    if (this.verifyCodeInput.trim().length === 0) {
      this.errorMessage = '请输入收到的安全验证码。';
      return false;
    }
    const gen = this.resetGeneration;
    this.loading = true;
    this.errorMessage = '';
    try {
      const res = await this.authClient.verifySignInChallenge(
        this.challengeId,
        this.verifyCodeInput.trim(),
        this.continuationSecret,
        generateRequestUuid()
      );
      if (gen !== this.resetGeneration) {
        return false;
      }
      if (!res.ok || res.data === undefined || res.data.outcome !== 'reauthenticated' || res.data.reauthCredential === undefined) {
        this.errorMessage = res.errorMessage ?? '安全验证未通过，请重试。';
        return false;
      }
      this.reauthSecret = res.data.reauthCredential;
      this.deletionIdempotencyKey = generateRequestUuid();
      this.step = 5;
      return true;
    } finally {
      if (gen === this.resetGeneration) {
        this.loading = false;
      }
    }
  }

  async executeAccountDeletion(): Promise<boolean> {
    if (this.loading) {
      return false;
    }
    if (!this.finalConfirmed) {
      this.errorMessage = '请勾选最终确认，明确知晓注销不可撤销。';
      return false;
    }
    const targetSession = this.sessionStore.activeSessionCredential();
    if (targetSession === undefined || this.reauthSecret.length === 0) {
      this.errorMessage = '缺少有效会话或再验证凭证，请重新进入注销流程。';
      return false;
    }
    if (this.deletionIdempotencyKey.length === 0) {
      this.deletionIdempotencyKey = generateRequestUuid();
    }

    const gen = this.resetGeneration;
    this.loading = true;
    this.errorMessage = '';
    try {
      const res = await this.interactionClient.deleteOwnAccount(
        this.reauthSecret,
        this.deletionIdempotencyKey,
        targetSession
      );
      if (gen !== this.resetGeneration) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '注销账号未能完成，请稍后重试。';
        return false;
      }

      const deletedId = targetSession.accountId;
      this.deletedAt = res.data.deletedAt;
      // Remove ONLY the deleted account from the local device vault; preserve all other held accounts!
      this.sessionStore.removeAccount(deletedId);
      this.otherAccountsPreservedCount = this.sessionStore.listAccounts().length;
      // Scrub all transient secrets immediately while keeping Step 6 receipt (`step`, `deletedAt`, `otherAccountsPreservedCount`).
      this.reauthSecret = '';
      this.continuationSecret = '';
      this.challengeId = '';
      this.verifyCodeInput = '';
      this.deletionIdempotencyKey = '';
      this.step = 6;
      this.onAccountDeleted(deletedId);
      return true;
    } finally {
      if (gen === this.resetGeneration) {
        this.loading = false;
      }
    }
  }
}
