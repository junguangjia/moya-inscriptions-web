import {
  AccountSessionSlot,
  AuthAccountSecurity,
  AuthChannel,
  generateRequestUuid
} from '@artvenn/core-model';
import { CommunityAuthProfileClient } from '@artvenn/core-network';
import { MultiAccountSessionStore } from '@artvenn/core-storage';

export interface SignOutAllSummary {
  readonly totalAttempted: number;
  readonly remoteRevoked: number;
  readonly failedAccountIds: ReadonlyArray<string>;
}

/**
 * Multi-account vault & security factor controller (HM07):
 * - Manages up to 3 simultaneous accounts, switching, `需重新登录` recovery,
 *   single-account sign-out, remove-account, and sign-out-all with honest
 *   per-session revocation reporting.
 * - Manages email/phone security factor display, reauthentication, link/replace,
 *   and eligible unlink with optimistic `expectedVersion`.
 */
@ObservedV2
export class AccountSecurityStore {
  @Trace accounts: AccountSessionSlot[] = [];
  @Trace activeAccountId: string = '';
  @Trace security: AuthAccountSecurity | undefined = undefined;
  @Trace loading: boolean = false;
  @Trace statusMessage: string = '';
  @Trace errorMessage: string = '';

  // Factor reauth + link/replace flow state
  @Trace activeReauthChallengeId: string = '';
  @Trace factorChallengeId: string = '';
  @Trace factorTargetChannel: AuthChannel = 'email';
  @Trace factorAction: 'link' | 'replace' = 'link';
  @Trace factorIdentifierInput: string = '';
  @Trace factorCodeInput: string = '';
  @Trace reauthCodeInput: string = '';
  @Trace hasReauth: boolean = false;

  private reauthContinuation: string = '';
  private reauthSecret: string = '';
  private factorContinuation: string = '';

  private readonly client: CommunityAuthProfileClient;
  private readonly sessionStore: MultiAccountSessionStore;
  private readonly onAccountTopologyChanged: (reason: 'switch' | 'sign_out' | 'reauth') => void;

  constructor(
    client: CommunityAuthProfileClient,
    sessionStore: MultiAccountSessionStore,
    onAccountTopologyChanged: (reason: 'switch' | 'sign_out' | 'reauth') => void = () => {}
  ) {
    this.client = client;
    this.sessionStore = sessionStore;
    this.onAccountTopologyChanged = onAccountTopologyChanged;
    this.syncFromVault();
  }

  syncFromVault(): void {
    this.accounts = this.sessionStore.listAccounts();
    this.activeAccountId = this.sessionStore.activeAccountId() ?? '';
  }

  async loadSecurityFactors(): Promise<void> {
    this.syncFromVault();
    if (this.activeAccountId.length === 0) {
      this.security = undefined;
      return;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.getAuthAccountSecurity();
    this.loading = false;
    if (res.statusCode === 401) {
      this.sessionStore.markReauthRequired(this.activeAccountId);
      this.syncFromVault();
      this.onAccountTopologyChanged('reauth');
      this.errorMessage = '当前账户会话已失效，需重新登录。';
      return;
    }
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法读取账号安全信息。';
      return;
    }
    this.security = res.data;
  }

  switchAccount(accountId: string): boolean {
    if (this.sessionStore.switchAccount(accountId)) {
      this.syncFromVault();
      this.security = undefined;
      this.hasReauth = false;
      this.reauthSecret = '';
      this.statusMessage = '已切换账户。';
      this.errorMessage = '';
      this.onAccountTopologyChanged('switch');
      return true;
    }
    return false;
  }

  async signOutCurrentAccount(): Promise<boolean> {
    const active = this.sessionStore.activeAccountSlot();
    if (active === undefined) {
      return false;
    }
    return this.removeHeldAccount(active.accountId);
  }

  async removeHeldAccount(accountId: string): Promise<boolean> {
    this.loading = true;
    this.errorMessage = '';
    const cred = this.sessionStore.readSessionCredential(accountId);
    let remoteOk = true;
    if (cred !== undefined) {
      const res = await this.client.signOutPublicSession(cred);
      remoteOk = res.ok || res.statusCode === 401;
    }
    this.sessionStore.removeAccount(accountId);
    this.syncFromVault();
    this.security = undefined;
    this.loading = false;
    this.statusMessage = remoteOk
      ? '已退出并移除该账户。'
      : '已从本机移除该账户，但远端撤销未获确认（网络异常）。';
    this.onAccountTopologyChanged('sign_out');
    return remoteOk;
  }

  async signOutAllAccounts(): Promise<SignOutAllSummary> {
    const snapshot = this.sessionStore.listAccounts();
    this.loading = true;
    this.errorMessage = '';
    let revoked = 0;
    const failed: string[] = [];

    for (let i = 0; i < snapshot.length; i++) {
      const slot = snapshot[i];
      const cred = this.sessionStore.readSessionCredential(slot.accountId);
      if (cred === undefined) {
        revoked += 1;
        continue;
      }
      const res = await this.client.signOutPublicSession(cred);
      if (res.ok || res.statusCode === 401) {
        revoked += 1;
      } else {
        failed.push(slot.accountId);
      }
    }

    this.sessionStore.clearAllAccounts();
    this.syncFromVault();
    this.security = undefined;
    this.loading = false;
    if (failed.length === 0) {
      this.statusMessage = '已退出此设备上的全部账户。';
    } else {
      this.errorMessage = `已清理本机全部账户，其中 ${failed.length} 个账户远端撤销未确认。`;
    }
    this.onAccountTopologyChanged('sign_out');
    return {
      totalAttempted: snapshot.length,
      remoteRevoked: revoked,
      failedAccountIds: failed
    };
  }

  async startReauthentication(channel: AuthChannel): Promise<boolean> {
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.createSignInChallenge({
      channel,
      purpose: 'reauthenticate',
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法发送安全验证。';
      return false;
    }
    this.activeReauthChallengeId = res.data.challengeId;
    this.reauthContinuation = res.data.continuationCredential ?? '';
    this.statusMessage = `安全验证码已发送至 ${res.data.maskedTarget}`;
    return true;
  }

  async verifyReauthentication(): Promise<boolean> {
    if (this.reauthCodeInput.trim().length === 0) {
      this.errorMessage = '请输入安全验证码。';
      return false;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.verifySignInChallenge(
      this.activeReauthChallengeId,
      this.reauthCodeInput.trim(),
      this.reauthContinuation,
      generateRequestUuid()
    );
    this.loading = false;
    if (!res.ok || res.data === undefined || res.data.outcome !== 'reauthenticated' || res.data.reauthCredential === undefined) {
      this.errorMessage = res.errorMessage ?? '安全验证未通过，请重试。';
      return false;
    }
    this.reauthSecret = res.data.reauthCredential;
    this.hasReauth = true;
    this.statusMessage = '身份已确认，可继续修改安全方式。';
    return true;
  }

  async startFactorChange(channel: AuthChannel, action: 'link' | 'replace'): Promise<boolean> {
    if (!this.hasReauth || this.reauthSecret.length === 0) {
      this.errorMessage = '请先完成身份再验证。';
      return false;
    }
    if (this.factorIdentifierInput.trim().length === 0) {
      this.errorMessage = channel === 'phone' ? '请输入新手机号。' : '请输入新邮箱地址。';
      return false;
    }
    this.factorTargetChannel = channel;
    this.factorAction = action;
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.createSignInChallenge({
      channel,
      purpose: action,
      identifier: this.factorIdentifierInput.trim(),
      reauthCredential: this.reauthSecret,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '新方式验证码发送失败。';
      return false;
    }
    this.factorChallengeId = res.data.challengeId;
    this.factorContinuation = res.data.continuationCredential ?? '';
    this.statusMessage = `验证码已发送至 ${res.data.maskedTarget}`;
    return true;
  }

  async completeFactorChange(): Promise<boolean> {
    if (this.security === undefined) {
      return false;
    }
    const expectedVersion = this.factorTargetChannel === 'email'
      ? this.security.email.version
      : this.security.phone.version;

    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.completeAuthFactor({
      challengeId: this.factorChallengeId,
      code: this.factorCodeInput.trim(),
      continuationCredential: this.factorContinuation,
      expectedVersion,
      reauthCredential: this.reauthSecret,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '更新安全方式失败，请重试。';
      return false;
    }
    this.security = res.data.account;
    this.sessionStore.upsertSignedInSession(res.data.session);
    this.syncFromVault();
    this.factorCodeInput = '';
    this.factorChallengeId = '';
    this.statusMessage = '安全方式已更新，会话已安全续签。';
    return true;
  }

  async unlinkFactor(channel: AuthChannel): Promise<boolean> {
    if (this.security === undefined || !this.hasReauth || this.reauthSecret.length === 0) {
      this.errorMessage = '解绑前请先完成身份再验证。';
      return false;
    }
    const expectedVersion = channel === 'email' ? this.security.email.version : this.security.phone.version;
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.unlinkAuthFactor({
      channel,
      expectedVersion,
      reauthCredential: this.reauthSecret,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '当前无法解绑此安全方式。';
      return false;
    }
    this.security = res.data.account;
    this.sessionStore.upsertSignedInSession(res.data.session);
    this.syncFromVault();
    this.statusMessage = channel === 'email' ? '已解绑邮箱。' : '已解绑手机号。';
    return true;
  }
}
