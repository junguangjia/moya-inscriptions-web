import {
  AuthCapabilities,
  AuthChannel,
  AuthSessionPayload,
  ChallengePurpose,
  PasswordIdentifierChannel,
  ProductAccessState,
  generateRequestUuid,
  validatePassword,
  validateStudioNamePair
} from '@artvenn/core-model';
import { CommunityAuthProfileClient } from '@artvenn/core-network';
import { MultiAccountSessionStore } from '@artvenn/core-storage';

export type AuthStepMode =
  | 'choose_method'
  | 'password_login'
  | 'challenge_input'
  | 'verify_code'
  | 'register'
  | 'reset_password';

/**
 * Restrained single-question-per-page authentication store (HD2 & HM07):
 * - Fetches product access (`closed_beta` / `public`) and auth capabilities.
 * - Handles challenge send/resend, 5 verify outcomes, password sign-in,
 *   explicit registration (displayName + studio pair + agreement), and
 *   password reset while enforcing the 3-account device limit.
 */
@ObservedV2
export class AuthFlowStore {
  @Trace step: AuthStepMode = 'choose_method';
  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace infoMessage: string = '';

  @Trace productAccess: ProductAccessState | undefined = undefined;
  @Trace capabilities: AuthCapabilities | undefined = undefined;

  // Input state
  @Trace selectedChannel: AuthChannel = 'email';
  @Trace passwordChannel: PasswordIdentifierChannel = 'email';
  @Trace challengePurpose: ChallengePurpose = 'sign_in';
  @Trace identifierInput: string = '';
  @Trace invitationCodeInput: string = '';
  @Trace passwordInput: string = '';
  @Trace verifyCodeInput: string = '';

  // Active challenge & handoff state (kept in-memory only)
  @Trace activeChallengeId: string = '';
  @Trace maskedTarget: string = '';
  @Trace resendAvailableAt: string = '';
  private continuationSecret: string = '';
  private handoffSecret: string = '';

  // Registration step fields
  @Trace displayNameInput: string = '';
  @Trace studioBaseInput: string = '';
  @Trace studioSuffixInput: string = '';
  @Trace registerPasswordInput: string = '';
  @Trace agreementAccepted: boolean = false;

  private readonly client: CommunityAuthProfileClient;
  private readonly sessionStore: MultiAccountSessionStore;
  private readonly onSignedIn: (payload: AuthSessionPayload) => Promise<void> | void;

  constructor(
    client: CommunityAuthProfileClient,
    sessionStore: MultiAccountSessionStore,
    onSignedIn: (payload: AuthSessionPayload) => Promise<void> | void = () => {}
  ) {
    this.client = client;
    this.sessionStore = sessionStore;
    this.onSignedIn = onSignedIn;
  }

  resetFlow(initialStep: AuthStepMode = 'choose_method'): void {
    this.step = initialStep;
    this.loading = false;
    this.errorMessage = '';
    this.infoMessage = '';
    this.verifyCodeInput = '';
    this.passwordInput = '';
    this.activeChallengeId = '';
    this.maskedTarget = '';
    this.resendAvailableAt = '';
    this.continuationSecret = '';
    this.handoffSecret = '';
  }

  async loadAccessAndCapabilities(): Promise<void> {
    this.loading = true;
    this.errorMessage = '';
    const accessRes = await this.client.getProductAccess();
    if (accessRes.ok && accessRes.data !== undefined) {
      this.productAccess = accessRes.data;
    }
    const capRes = await this.client.getAuthCapabilities();
    this.loading = false;
    if (capRes.ok && capRes.data !== undefined) {
      this.capabilities = capRes.data;
      if (!capRes.data.email.available && capRes.data.phone.available) {
        this.selectedChannel = 'phone';
      } else {
        this.selectedChannel = 'email';
      }
      if (capRes.data.profile === 'password-only') {
        this.step = 'password_login';
      }
    } else if (capRes.errorMessage !== undefined) {
      this.errorMessage = capRes.errorMessage;
    }
  }

  private async commitSession(payload: AuthSessionPayload): Promise<boolean> {
    const outcome = this.sessionStore.upsertSignedInSession(payload);
    if (!outcome.ok) {
      this.errorMessage = outcome.message;
      return false;
    }
    await this.onSignedIn(payload);
    this.resetFlow('choose_method');
    return true;
  }

  async submitPasswordSignIn(): Promise<boolean> {
    if (this.identifierInput.trim().length === 0) {
      this.errorMessage = '请输入登录账号。';
      return false;
    }
    // authPasswordLoginRequestSchema accepts any 1..80 char password so login never leaks composition rules.
    if (this.passwordInput.length === 0 || this.passwordInput.length > 80) {
      this.errorMessage = '请输入密码。';
      return false;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.passwordSignIn({
      channel: this.passwordChannel,
      identifier: this.identifierInput.trim(),
      password: this.passwordInput,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '账号或密码不正确，请重试。';
      return false;
    }
    return this.commitSession(res.data);
  }

  async sendChallenge(purpose: ChallengePurpose): Promise<boolean> {
    this.challengePurpose = purpose;
    if (this.identifierInput.trim().length === 0) {
      this.errorMessage = this.selectedChannel === 'phone' ? '请输入手机号。' : '请输入邮箱地址。';
      return false;
    }
    if (
      purpose === 'register' &&
      this.capabilities?.registration?.invitationRequired === true &&
      this.invitationCodeInput.trim().length === 0
    ) {
      this.errorMessage = '当前内测注册需要填写邀请码。';
      return false;
    }

    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.createSignInChallenge({
      channel: this.selectedChannel,
      purpose,
      identifier: this.identifierInput.trim(),
      invitationCode: this.invitationCodeInput.trim().length > 0 ? this.invitationCodeInput.trim() : undefined,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '验证码发送失败，请稍后重试。';
      return false;
    }
    this.activeChallengeId = res.data.challengeId;
    this.maskedTarget = res.data.maskedTarget;
    this.resendAvailableAt = res.data.resendAvailableAt;
    if (res.data.continuationCredential !== undefined && res.data.continuationCredential.length > 0) {
      this.continuationSecret = res.data.continuationCredential;
    }
    this.verifyCodeInput = '';
    this.step = 'verify_code';
    this.infoMessage = `验证码已发送至 ${res.data.maskedTarget}`;
    return true;
  }

  async submitVerifyCode(): Promise<boolean> {
    if (this.verifyCodeInput.trim().length === 0) {
      this.errorMessage = '请输入收到的验证码。';
      return false;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.verifySignInChallenge(
      this.activeChallengeId,
      this.verifyCodeInput.trim(),
      this.continuationSecret,
      generateRequestUuid()
    );
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '验证码校验失败，请检查后重试。';
      return false;
    }

    const result = res.data;
    if (result.outcome === 'signed_in' && result.session !== undefined) {
      return this.commitSession(result.session);
    }
    if (result.outcome === 'registration_required' && result.handoffCredential !== undefined) {
      this.handoffSecret = result.handoffCredential;
      this.maskedTarget = result.maskedTarget ?? this.maskedTarget;
      this.step = 'register';
      this.infoMessage = '验证已通过，请完善名号以完成注册。';
      return true;
    }
    if (result.outcome === 'password_reset_required' && result.handoffCredential !== undefined) {
      this.handoffSecret = result.handoffCredential;
      this.passwordInput = '';
      this.step = 'reset_password';
      this.infoMessage = '验证已通过，请设置新密码。';
      return true;
    }
    if (result.outcome === 'already_registered') {
      this.step = 'challenge_input';
      this.challengePurpose = 'sign_in';
      this.errorMessage = '该账号已注册，请直接登录。';
      return false;
    }
    this.errorMessage = '验证状态异常，请重新获取验证码。';
    return false;
  }

  async submitRegistration(): Promise<boolean> {
    if (this.displayNameInput.trim().length === 0) {
      this.errorMessage = '请输入昵称。';
      return false;
    }
    if (!this.agreementAccepted) {
      this.errorMessage = '请先阅读并同意《服务条款》与《隐私政策》。';
      return false;
    }
    const trimmedBase = this.studioBaseInput.trim();
    const trimmedSuffix = this.studioSuffixInput.trim();
    let combinedStudio: string | undefined = undefined;
    let finalSuffix: string | undefined = undefined;
    if (trimmedBase.length > 0 || trimmedSuffix.length > 0) {
      const studioVal = `${trimmedBase}${trimmedSuffix}`;
      const pairCheck = validateStudioNamePair(studioVal, trimmedSuffix);
      if (!pairCheck.valid) {
        this.errorMessage = '斋号主体 1–5 字、后缀 1–2 字，合计数不超过 7 字。';
        return false;
      }
      combinedStudio = studioVal;
      finalSuffix = trimmedSuffix;
    }
    if (this.registerPasswordInput.length > 0) {
      const pwdCheck = validatePassword(this.registerPasswordInput);
      if (!pwdCheck.valid) {
        this.errorMessage = '密码需至少 6 位并包含字母与数字。';
        return false;
      }
    }

    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.registerPublicAccount({
      handoffCredential: this.handoffSecret,
      displayName: this.displayNameInput.trim(),
      agreement: true,
      agreementVersion: this.capabilities?.registration?.agreementVersion,
      password: this.registerPasswordInput.length > 0 ? this.registerPasswordInput : undefined,
      studioName: combinedStudio,
      studioNameSuffix: finalSuffix,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '注册未能完成，请稍后重试。';
      return false;
    }
    return this.commitSession(res.data);
  }

  async submitPasswordReset(): Promise<boolean> {
    const pwdCheck = validatePassword(this.passwordInput);
    if (!pwdCheck.valid) {
      this.errorMessage = '新密码需至少 6 位并包含字母与数字。';
      return false;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.resetPublicAccountPassword({
      handoffCredential: this.handoffSecret,
      password: this.passwordInput,
      idempotencyKey: generateRequestUuid()
    });
    this.loading = false;
    if (!res.ok || res.data !== true) {
      this.errorMessage = res.errorMessage ?? '密码重置失败，请重试。';
      return false;
    }
    this.infoMessage = '密码已重置，请使用新密码登录。';
    this.passwordInput = '';
    this.step = 'password_login';
    return true;
  }
}
