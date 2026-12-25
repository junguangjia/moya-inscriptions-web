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
  @Trace pendingSignOutCount: number = 0;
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
  private readonly onAccountsRemoved: (removedAccountIds: ReadonlyArray<string>) => void;

  constructor(
    client: CommunityAuthProfileClient,
    sessionStore: MultiAccountSessionStore,
    onAccountTopologyChanged: (reason: 'switch' | 'sign_out' | 'reauth') => void = () => {},
    onAccountsRemoved: (removedAccountIds: ReadonlyArray<string>) => void = () => {}
  ) {
    this.client = client;
    this.sessionStore = sessionStore;
    this.onAccountTopologyChanged = onAccountTopologyChanged;
    this.onAccountsRemoved = onAccountsRemoved;
    this.syncFromVault();
  }

  syncFromVault(): void {
    this.accounts = this.sessionStore.listAccounts();
    this.activeAccountId = this.sessionStore.activeAccountId() ?? '';
    this.pendingSignOutCount = this.sessionStore.listPendingSignOutAccountIds().length;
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

  /**
   * Signs out ONLY the currently active account and returns to signed-out/guest
   * state (`activeAccountId = ''`) while keeping all other held accounts listed
   * (never auto-switches into another account). Unconfirmed remote revocations
   * are retained in the `PENDING_SIGN_OUT` retry queue (HD4 / HM14).
   */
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
    const wasActive = this.sessionStore.activeAccountId() === accountId;
    const cred = this.sessionStore.readSessionCredential(accountId);
    let remoteOk = true;
    if (cred !== undefined) {
      const res = await this.client.signOutPublicSession(cred);
      remoteOk = res.ok || res.statusCode === 401;
    }
    if (remoteOk) {
      this.sessionStore.removeAccount(accountId);
    } else {
      // HD4 / HM14: keep vaulted secret in PENDING_SIGN_OUT until server confirms revocation.
      this.sessionStore.markPendingSignOut(accountId);
    }
    this.syncFromVault();
    if (wasActive) {
      this.security = undefined;
    }
    this.loading = false;
    this.statusMessage = remoteOk
      ? '已退出并移除该账户。'
      : '已从本机停用该账户，待网络恢复后自动重发远端撤销。';
    // Always wipe account-scoped local encrypted drafts / recovery checkpoints for the signed-out account, even if non-active.
    this.onAccountsRemoved([accountId]);
    if (wasActive) {
      this.onAccountTopologyChanged('sign_out');
    }
    return remoteOk;
  }

  async signOutAllAccounts(): Promise<SignOutAllSummary> {
    const snapshot = this.sessionStore.listAccounts();
    const removedIds: string[] = [];
    for (let i = 0; i < snapshot.length; i++) {
      removedIds.push(snapshot[i].accountId);
    }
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

    this.sessionStore.clearAllAccounts(failed);
    this.syncFromVault();
    this.security = undefined;
    this.loading = false;
    if (failed.length === 0) {
      this.statusMessage = '已退出此设备上的全部账户。';
    } else {
      this.errorMessage = `已停用本机全部账户，其中 ${failed.length} 个账户已保留待重试远端撤销。`;
    }
    if (removedIds.length > 0) {
      this.onAccountsRemoved(removedIds);
    }
    this.onAccountTopologyChanged('sign_out');
    return {
      totalAttempted: snapshot.length,
      remoteRevoked: revoked,
      failedAccountIds: failed
    };
  }

  /** Replays all `PENDING_SIGN_OUT` sessions and erases vaulted secrets once server confirms `204`/`401`. */
  async retryPendingSignOuts(): Promise<number> {
    const pendingIds = this.sessionStore.listPendingSignOutAccountIds();
    let confirmed = 0;
    for (let i = 0; i < pendingIds.length; i++) {
      const acctId = pendingIds[i];
      const cred = this.sessionStore.readSessionCredential(acctId);
      if (cred === undefined) {
        this.sessionStore.confirmPendingSignOut(acctId);
        confirmed += 1;
        continue;
      }
      const res = await this.client.signOutPublicSession(cred);
      if (res.ok || res.statusCode === 401) {
        this.sessionStore.confirmPendingSignOut(acctId);
        confirmed += 1;
      }
    }
    this.syncFromVault();
    if (confirmed > 0 && this.pendingSignOutCount === 0) {
      this.statusMessage = '待确认的远端退出已全部完成。';
      this.errorMessage = '';
    }
    return confirmed;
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
    if (res.data.continuationCredential !== undefined && res.data.continuationCredential.length > 0) {
      this.reauthContinuation = res.data.continuationCredential;
    }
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
    if (res.data.continuationCredential !== undefined && res.data.continuationCredential.length > 0) {
      this.factorContinuation = res.data.continuationCredential;
    }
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
