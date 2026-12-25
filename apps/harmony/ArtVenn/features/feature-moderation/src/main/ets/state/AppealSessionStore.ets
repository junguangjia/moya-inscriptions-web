import {
  APPEAL_SESSION_TTL_MS,
  AppealCredential,
  AppealSessionPayload,
  AuthChannel,
  AuthSessionProfile,
  PasswordIdentifierChannel,
  generateRequestUuid
} from '@artvenn/core-model';
import { CommunityInteractionClient } from '@artvenn/core-network';

/**
 * Restricted-account 30-minute Appeal Session store (HD4 / H3 `behavior-appeals`):
 * - Strictly isolates `AppealCredential` in memory ONLY.
 * - NEVER writes to `MultiAccountSessionStore` or hardware account switcher slots.
 * - Automatically invalidates after `APPEAL_SESSION_TTL_MS` (30 min) or `expiresAt`.
 */
@ObservedV2
export class AppealSessionStore {
  @Trace channel: AuthChannel = 'email';
  @Trace passwordChannel: PasswordIdentifierChannel = 'email';
  @Trace identifierInput: string = '';
  @Trace passwordInput: string = '';
  @Trace verifyCodeInput: string = '';
  @Trace challengeId: string = '';
  @Trace maskedTarget: string = '';

  @Trace activeProfile: AuthSessionProfile | undefined = undefined;
  @Trace expiresAt: string = '';
  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  private continuationSecret: string = '';
  private credential: AppealCredential | undefined = undefined;
  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  getActiveAppealCredential(nowMs: number = Date.now()): AppealCredential | undefined {
    if (this.credential === undefined) {
      return undefined;
    }
    if (this.credential.isExpired(nowMs)) {
      this.clearLocalAppealSession();
      return undefined;
    }
    return this.credential;
  }

  isSignedInForAppeal(nowMs: number = Date.now()): boolean {
    return this.getActiveAppealCredential(nowMs) !== undefined;
  }

  private commitAppealSession(payload: AppealSessionPayload): void {
    const parsedExp = Date.parse(payload.expiresAt);
    const hardCap = Date.now() + APPEAL_SESSION_TTL_MS;
    const effectiveExp = Number.isFinite(parsedExp) ? Math.min(parsedExp, hardCap) : hardCap;
    this.credential = new AppealCredential(payload.profile.id, payload.credentialValue, effectiveExp);
    this.activeProfile = payload.profile;
    this.expiresAt = payload.expiresAt;
    this.passwordInput = '';
    this.verifyCodeInput = '';
    this.challengeId = '';
    this.continuationSecret = '';
    this.statusMessage = `已进入申诉专用会话（${payload.profile.displayName}，限时 30 分钟）。`;
  }

  private clearLocalAppealSession(): void {
    this.credential = undefined;
    this.activeProfile = undefined;
    this.expiresAt = '';
  }

  async sendChallenge(): Promise<boolean> {
    if (this.identifierInput.trim().length === 0) {
      this.errorMessage = '请输入受限账号的邮箱或手机号。';
      return false;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.createAppealSignInChallenge(this.channel, this.identifierInput.trim(), generateRequestUuid());
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '发送申诉验证码失败。';
      return false;
    }
    this.challengeId = res.data.challengeId;
    this.maskedTarget = res.data.maskedTarget;
    if (res.data.continuationCredential !== undefined && res.data.continuationCredential.length > 0) {
      this.continuationSecret = res.data.continuationCredential;
    }
    this.statusMessage = `申诉验证码已发送至 ${res.data.maskedTarget}`;
    return true;
  }

  async verifyChallenge(): Promise<boolean> {
    if (this.verifyCodeInput.trim().length === 0) {
      this.errorMessage = '请输入申诉验证码。';
      return false;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.verifyAppealSignInChallenge(
      this.challengeId,
      this.verifyCodeInput.trim(),
      this.continuationSecret,
      generateRequestUuid()
    );
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '申诉验证码校验失败。';
      return false;
    }
    this.commitAppealSession(res.data);
    return true;
  }

  async signInWithPassword(): Promise<boolean> {
    if (this.identifierInput.trim().length === 0 || this.passwordInput.length === 0) {
      this.errorMessage = '请输入受限账号与密码。';
      return false;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.signInForAppeal({
      channel: this.passwordChannel,
      identifier: this.identifierInput.trim(),
      password: this.passwordInput,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '申诉登录失败，请检查凭证。';
      return false;
    }
    this.commitAppealSession(res.data);
    return true;
  }

  async refreshAppealSession(): Promise<boolean> {
    const cred = this.getActiveAppealCredential();
    if (cred === undefined) {
      return false;
    }
    const res = await this.client.readOwnAppealSession(cred);
    if (!res.ok || res.data === undefined) {
      if (res.statusCode === 401) {
        this.clearLocalAppealSession();
      }
      return false;
    }
    this.activeProfile = res.data.profile;
    this.expiresAt = res.data.expiresAt;
    return true;
  }

  async signOut(): Promise<void> {
    const cred = this.credential;
    if (cred !== undefined) {
      await this.client.signOutAppealSession(cred);
    }
    this.clearLocalAppealSession();
    this.statusMessage = '已退出申诉专用会话。';
  }
}
