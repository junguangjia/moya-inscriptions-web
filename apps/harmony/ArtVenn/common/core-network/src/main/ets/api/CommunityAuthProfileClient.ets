import {
  API_PATHS,
  AuthAccountSecurity,
  AuthCapabilities,
  AuthFactorMutationResponse,
  AuthSessionPayload,
  AuthorContentPage,
  AuthorPrivacySettings,
  AuthorProfile,
  AuthorRelationshipPage,
  AuthorWorksPage,
  ChallengeCreateRequest,
  ChallengeCreateResponse,
  ChallengeVerifyResult,
  CompleteAuthFactorRequest,
  ContentSocialState,
  ContentTargetRef,
  CurrentUserProfile,
  DecodeResult,
  DiscoverTargetType,
  PasswordResetRequest,
  PasswordSignInRequest,
  ProductAccessState,
  PublishedWorkItem,
  RegisterAccountRequest,
  SessionCredential,
  UnlinkAuthFactorRequest,
  UpdateOwnProfileRequest,
  UploadedOwnedMedia,
  X_AUTHOR_ACCOUNT_HEADER,
  decodeAuthAccountSecurity,
  decodeAuthCapabilities,
  decodeAuthFactorMutationResponse,
  decodeAuthSessionEnvelope,
  decodeAuthorContentPage,
  decodeAuthorProfile,
  decodeAuthorRelationshipPage,
  decodeAuthorWorksPage,
  decodeAvatarChangeResponse,
  decodeChallengeCreateResponse,
  decodeChallengeVerifyResult,
  decodeContentSocialState,
  decodeCurrentUser,
  decodeMergeFavoritesResponse,
  decodePasswordResetResponse,
  decodeProductAccess,
  decodePublishedWork,
  decodeSavedResponse,
  decodeUploadedOwnedMedia,
  parseApiErrorEnvelope,
  resolveBackendMediaUrl
} from '@artvenn/core-model';
import { NetworkConfig } from '../config/RuntimeConfig';
import {
  HttpCancellationToken,
  HttpRequestSpec,
  HttpResponseData,
  HttpTransport
} from '../transport/HttpTransport';
import { ApiCallResult, SessionProvider } from './PublicApiClient';

export interface AuthorListQuery {
  readonly page?: number;
  readonly pageSize?: number;
  readonly search?: string;
  readonly kind?: string;
}

interface HeaderBuildOptions {
  readonly jsonBody?: boolean;
  readonly attachSession?: boolean;
  readonly requireAuthorAccount?: boolean;
  readonly explicitSession?: SessionCredential;
  readonly contentType?: string;
  readonly extraHeaders?: Record<string, string>;
}

function buildQuery(pairs: string[][]): string {
  const encoded: string[] = [];
  for (let i = 0; i < pairs.length; i++) {
    encoded.push(`${encodeURIComponent(pairs[i][0])}=${encodeURIComponent(pairs[i][1])}`);
  }
  return encoded.length > 0 ? `?${encoded.join('&')}` : '';
}

function okResult<T>(statusCode: number, data: T): ApiCallResult<T> {
  return {
    ok: true,
    statusCode,
    data,
    errorCode: undefined,
    errorMessage: undefined,
    isNetworkError: false,
    cancelled: false
  };
}

function failResult<T>(
  statusCode: number,
  errorCode: string,
  errorMessage: string,
  isNetworkError: boolean = false,
  cancelled: boolean = false
): ApiCallResult<T> {
  return {
    ok: false,
    statusCode,
    data: undefined,
    errorCode,
    errorMessage,
    isNetworkError,
    cancelled
  };
}

/**
 * Complete H2 Community Auth, Multi-Account Session, Author Profile,
 * Published Work Reading, Social State, and Owned Media Upload client.
 * Implements all 32 H2 OpenAPI operations with strict `Authorization: Bearer`
 * and `x-author-account` isolation headers.
 */
export class CommunityAuthProfileClient {
  private readonly config: NetworkConfig;
  private readonly transport: HttpTransport;
  private sessionProvider: SessionProvider | undefined;

  constructor(
    config: NetworkConfig,
    transport: HttpTransport,
    sessionProvider?: SessionProvider
  ) {
    this.config = config;
    this.transport = transport;
    this.sessionProvider = sessionProvider;
  }

  attachSessionProvider(provider: SessionProvider | undefined): void {
    this.sessionProvider = provider;
  }

  private apiUrl(path: string, queryPairs: string[][] = []): string {
    const origin = this.config.backendOrigin.endsWith('/')
      ? this.config.backendOrigin.slice(0, this.config.backendOrigin.length - 1)
      : this.config.backendOrigin;
    return `${origin}${path}${buildQuery(queryPairs)}`;
  }

  private activeSession(explicit?: SessionCredential): SessionCredential | undefined {
    if (explicit !== undefined) {
      return explicit;
    }
    return this.sessionProvider !== undefined ? this.sessionProvider() : undefined;
  }

  private buildHeaders(options: HeaderBuildOptions): Record<string, string> {
    const headers: Record<string, string> = { 'Accept': 'application/json' };
    if (options.contentType !== undefined) {
      headers['Content-Type'] = options.contentType;
    } else if (options.jsonBody === true) {
      headers['Content-Type'] = 'application/json';
    }
    const shouldAttachSession = options.attachSession !== false;
    const session = shouldAttachSession ? this.activeSession(options.explicitSession) : undefined;
    if (session !== undefined) {
      headers['Authorization'] = session.authorizationHeaderValue();
      if (options.requireAuthorAccount === true) {
        headers[X_AUTHOR_ACCOUNT_HEADER] = session.accountId;
      }
    }
    if (options.extraHeaders !== undefined) {
      const keys = Object.keys(options.extraHeaders);
      for (let i = 0; i < keys.length; i++) {
        headers[keys[i]] = options.extraHeaders[keys[i]];
      }
    }
    return headers;
  }

  private mapErrorMessage(statusCode: number, code: string, serverMessage: string | undefined): string {
    if (statusCode === 401) {
      return '登录状态已失效，需重新登录。';
    }
    if (statusCode === 403) {
      return '当前账号无权执行此操作。';
    }
    if (statusCode === 404) {
      return '未找到对应记录或内容已不可见。';
    }
    if (statusCode === 409) {
      return serverMessage !== undefined && serverMessage.length > 0
        ? serverMessage
        : '状态已更新，请刷新后重试。';
    }
    if (statusCode === 422) {
      return serverMessage !== undefined && serverMessage.length > 0
        ? serverMessage
        : '输入格式不符合要求，请核对后重试。';
    }
    return serverMessage !== undefined && serverMessage.length > 0
      ? serverMessage
      : `服务暂时不可用（${code}），请稍后重试。`;
  }

  private async runJson<T>(
    spec: HttpRequestSpec,
    decoder: (bodyText: string) => DecodeResult<T>,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<T>> {
    const response: HttpResponseData = await this.transport.send(spec, cancelToken);
    if (response.cancelled) {
      return failResult<T>(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (response.isNetworkError) {
      return failResult<T>(0, response.errorCategory ?? 'NETWORK_FAILURE', '网络连接不可用，请检查网络后重试。', true, false);
    }
    if (response.statusCode < 200 || response.statusCode >= 300) {
      const env = parseApiErrorEnvelope(response.bodyText);
      const code = env.ok && env.value !== undefined ? env.value.code : `HTTP_${response.statusCode}`;
      const serverMsg = env.ok && env.value !== undefined ? env.value.message : undefined;
      return failResult<T>(response.statusCode, code, this.mapErrorMessage(response.statusCode, code, serverMsg));
    }
    const decoded = decoder(response.bodyText);
    if (!decoded.ok || decoded.value === undefined) {
      return failResult<T>(response.statusCode, decoded.failureCategory ?? 'DECODE_ERROR', '返回数据格式异常，请稍后重试。');
    }
    return okResult<T>(response.statusCode, decoded.value);
  }

  // ---- 1. Access & Auth Capabilities ----

  async getProductAccess(cancelToken?: HttpCancellationToken): Promise<ApiCallResult<ProductAccessState>> {
    return this.runJson<ProductAccessState>({
      method: 'GET',
      url: this.apiUrl(API_PATHS.productAccess),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeProductAccess, cancelToken);
  }

  async getAuthCapabilities(cancelToken?: HttpCancellationToken): Promise<ApiCallResult<AuthCapabilities>> {
    return this.runJson<AuthCapabilities>({
      method: 'GET',
      url: this.apiUrl(API_PATHS.authCapabilities),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthCapabilities, cancelToken);
  }

  async getAuthAccountSecurity(
    explicitSession?: SessionCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthAccountSecurity>> {
    return this.runJson<AuthAccountSecurity>({
      method: 'GET',
      url: this.apiUrl('/v1/community/auth/account'),
      headers: this.buildHeaders({ explicitSession }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthAccountSecurity, cancelToken);
  }

  async getCurrentUser(
    explicitSession?: SessionCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<CurrentUserProfile>> {
    return this.runJson<CurrentUserProfile>({
      method: 'GET',
      url: this.apiUrl(API_PATHS.currentUser),
      headers: this.buildHeaders({ explicitSession }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeCurrentUser, cancelToken);
  }

  // ---- 2. Challenges, Password Login, Registration, Factors, Sign-out ----

  async createSignInChallenge(
    req: ChallengeCreateRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ChallengeCreateResponse>> {
    const payload: Record<string, Object> = {
      'channel': req.channel,
      'purpose': req.purpose,
      'idempotencyKey': req.idempotencyKey
    };
    if (req.identifier !== undefined && req.identifier.trim().length > 0) {
      payload['identifier'] = req.identifier.trim();
    }
    if (req.invitationCode !== undefined && req.invitationCode.trim().length > 0) {
      payload['invitationCode'] = req.invitationCode.trim();
    }
    if (req.reauthCredential !== undefined && req.reauthCredential.length > 0) {
      payload['reauthToken'] = req.reauthCredential;
    }
    // Only account-security challenge purposes (`reauthenticate`, `link`, `replace`)
    // bind to the active account's Bearer session; `sign_in`, `register`, and
    // `password_reset` MUST run unauthenticated to preserve multi-account isolation.
    const needsActiveSession =
      req.purpose === 'reauthenticate' || req.purpose === 'link' || req.purpose === 'replace';
    return this.runJson<ChallengeCreateResponse>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/challenges'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: needsActiveSession }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeChallengeCreateResponse, cancelToken);
  }

  async verifySignInChallenge(
    challengeId: string,
    code: string,
    continuationCredential: string,
    idempotencyKey: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ChallengeVerifyResult>> {
    const payload: Record<string, string> = {
      'challengeId': challengeId,
      'code': code.trim(),
      'continuationToken': continuationCredential,
      'idempotencyKey': idempotencyKey
    };
    return this.runJson<ChallengeVerifyResult>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/challenges/verify'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: false }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeChallengeVerifyResult, cancelToken);
  }

  async passwordSignIn(
    req: PasswordSignInRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthSessionPayload>> {
    const payload: Record<string, string> = {
      'channel': req.channel,
      'identifier': req.identifier.trim(),
      'password': req.password,
      'idempotencyKey': req.idempotencyKey
    };
    return this.runJson<AuthSessionPayload>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/passwords/login'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: false }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAuthSessionEnvelope, cancelToken);
  }

  async resetPublicAccountPassword(
    req: PasswordResetRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, string> = {
      'handoffToken': req.handoffCredential,
      'password': req.password,
      'idempotencyKey': req.idempotencyKey
    };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/passwords/reset'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: false }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodePasswordResetResponse, cancelToken);
  }

  async registerPublicAccount(
    req: RegisterAccountRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthSessionPayload>> {
    const payload: Record<string, Object> = {
      'agreement': req.agreement,
      'displayName': req.displayName.trim(),
      'handoffToken': req.handoffCredential,
      'idempotencyKey': req.idempotencyKey
    };
    if (req.agreementVersion !== undefined && req.agreementVersion.length > 0) {
      payload['agreementVersion'] = req.agreementVersion;
    }
    if (req.password !== undefined && req.password.length > 0) {
      payload['password'] = req.password;
    }
    if (req.studioName !== undefined && req.studioName.trim().length > 0) {
      payload['studioName'] = req.studioName.trim();
    }
    if (req.studioNameSuffix !== undefined && req.studioNameSuffix.trim().length > 0) {
      payload['studioNameSuffix'] = req.studioNameSuffix.trim();
    }
    return this.runJson<AuthSessionPayload>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/registrations'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: false }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAuthSessionEnvelope, cancelToken);
  }

  async completeAuthFactor(
    req: CompleteAuthFactorRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthFactorMutationResponse>> {
    const payload: Record<string, Object> = {
      'challengeId': req.challengeId,
      'code': req.code.trim(),
      'continuationToken': req.continuationCredential,
      'expectedVersion': req.expectedVersion,
      'idempotencyKey': req.idempotencyKey,
      'reauthToken': req.reauthCredential
    };
    return this.runJson<AuthFactorMutationResponse>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/factors/complete'),
      headers: this.buildHeaders({ jsonBody: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAuthFactorMutationResponse, cancelToken);
  }

  async unlinkAuthFactor(
    req: UnlinkAuthFactorRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthFactorMutationResponse>> {
    const payload: Record<string, Object> = {
      'channel': req.channel,
      'expectedVersion': req.expectedVersion,
      'idempotencyKey': req.idempotencyKey,
      'reauthToken': req.reauthCredential
    };
    return this.runJson<AuthFactorMutationResponse>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/factors/unlink'),
      headers: this.buildHeaders({ jsonBody: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAuthFactorMutationResponse, cancelToken);
  }

  /**
   * POST /v1/community/auth/sign-out (204 No Content).
   * Accepts an explicit `SessionCredential` so removing/signing-out any held
   * account revokes that specific session with its matching `x-author-account`.
   */
  async signOutPublicSession(
    explicitSession?: SessionCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const response = await this.transport.send({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/sign-out'),
      headers: this.buildHeaders({ requireAuthorAccount: true, explicitSession }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, cancelToken);
    if (response.cancelled) {
      return failResult<boolean>(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (response.isNetworkError) {
      return failResult<boolean>(0, response.errorCategory ?? 'NETWORK_FAILURE', '网络连接不可用，无法远端撤销会话。', true, false);
    }
    if (response.statusCode === 204 || (response.statusCode >= 200 && response.statusCode < 300)) {
      return okResult<boolean>(response.statusCode, true);
    }
    const env = parseApiErrorEnvelope(response.bodyText);
    const code = env.ok && env.value !== undefined ? env.value.code : `HTTP_${response.statusCode}`;
    const msg = env.ok && env.value !== undefined ? env.value.message : undefined;
    return failResult<boolean>(response.statusCode, code, this.mapErrorMessage(response.statusCode, code, msg));
  }

  // ---- 3. Author Profile, Shelves, Works, and Relationships ----

  async readAuthor(
    authorId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorProfile>> {
    return this.runJson<AuthorProfile>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/authors/${encodeURIComponent(authorId)}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthorProfile, cancelToken);
  }

  private authorListParams(query: AuthorListQuery): string[][] {
    const params: string[][] = [];
    if (query.page !== undefined) {
      params.push(['page', `${Math.max(1, Math.floor(query.page))}`]);
    }
    if (query.pageSize !== undefined) {
      params.push(['pageSize', `${Math.max(1, Math.min(50, Math.floor(query.pageSize)))}`]);
    }
    if (query.search !== undefined && query.search.trim().length > 0) {
      params.push(['search', query.search.trim()]);
    }
    if (query.kind !== undefined && query.kind.length > 0) {
      params.push(['kind', query.kind]);
    }
    return params;
  }

  async readAuthorWorks(
    authorId: string,
    query: AuthorListQuery = {},
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorWorksPage>> {
    // OpenAPI `readAuthorWorks` accepts strictly `page` and `pageSize` (rejects `search`/`kind`).
    const params: string[][] = [];
    if (query.page !== undefined) {
      params.push(['page', `${Math.max(1, Math.floor(query.page))}`]);
    }
    if (query.pageSize !== undefined) {
      params.push(['pageSize', `${Math.max(1, Math.min(50, Math.floor(query.pageSize)))}`]);
    }
    return this.runJson<AuthorWorksPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/authors/${encodeURIComponent(authorId)}/works`, params),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthorWorksPage, cancelToken);
  }

  async readAuthorFavorites(
    authorId: string,
    query: AuthorListQuery = {},
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorContentPage>> {
    return this.runJson<AuthorContentPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/authors/${encodeURIComponent(authorId)}/favorites`, this.authorListParams(query)),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthorContentPage, cancelToken);
  }

  async readAuthorLikes(
    authorId: string,
    query: AuthorListQuery = {},
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorContentPage>> {
    return this.runJson<AuthorContentPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/authors/${encodeURIComponent(authorId)}/likes`, this.authorListParams(query)),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthorContentPage, cancelToken);
  }

  async readFollowers(
    authorId: string,
    page: number = 1,
    pageSize: number = 24,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorRelationshipPage>> {
    return this.runJson<AuthorRelationshipPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/authors/${encodeURIComponent(authorId)}/followers`, [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthorRelationshipPage, cancelToken);
  }

  async readFollowing(
    authorId: string,
    page: number = 1,
    pageSize: number = 24,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorRelationshipPage>> {
    return this.runJson<AuthorRelationshipPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/authors/${encodeURIComponent(authorId)}/following`, [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthorRelationshipPage, cancelToken);
  }

  async readOwnBlocks(
    page: number = 1,
    pageSize: number = 24,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorRelationshipPage>> {
    return this.runJson<AuthorRelationshipPage>({
      method: 'GET',
      url: this.apiUrl('/v1/community/me/blocks', [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAuthorRelationshipPage, cancelToken);
  }

  async readExistingWork(
    workId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishedWorkItem>> {
    return this.runJson<PublishedWorkItem>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/works/${encodeURIComponent(workId)}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishedWork, cancelToken);
  }

  // ---- 4. Social State, Likes, Favorites, Merge, Follow, Block ----

  async readOwnContentState(
    type: DiscoverTargetType,
    id: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ContentSocialState>> {
    return this.runJson<ContentSocialState>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/content/${type}/${encodeURIComponent(id)}/state`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeContentSocialState, cancelToken);
  }

  async setContentLike(
    target: ContentTargetRef,
    enabled: boolean,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const targetRec: Record<string, string> = { 'type': target.type, 'id': target.id };
    const payload: Record<string, Object> = {
      'enabled': enabled,
      'requestId': requestId,
      'target': targetRec
    };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/content/like'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  async setContentFavorite(
    target: ContentTargetRef,
    enabled: boolean,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const targetRec: Record<string, string> = { 'type': target.type, 'id': target.id };
    const payload: Record<string, Object> = {
      'enabled': enabled,
      'requestId': requestId,
      'target': targetRec
    };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/content/favorite'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  async mergeGuestFavorites(
    expectedAccountId: string,
    items: ReadonlyArray<ContentTargetRef>,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ContentTargetRef[]>> {
    const serializedItems: Record<string, string>[] = [];
    for (let i = 0; i < items.length; i++) {
      serializedItems.push({ 'type': items[i].type, 'id': items[i].id });
    }
    const payload: Record<string, Object> = {
      'expectedAccountId': expectedAccountId,
      'items': serializedItems,
      'requestId': requestId
    };
    return this.runJson<ContentTargetRef[]>({
      method: 'POST',
      url: this.apiUrl('/v1/community/favorites/merge'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeMergeFavoritesResponse, cancelToken);
  }

  async setFollowing(
    targetId: string,
    enabled: boolean,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, Object> = {
      'targetId': targetId,
      'enabled': enabled,
      'requestId': requestId
    };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/relationships/follow'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  async setBlocking(
    targetId: string,
    enabled: boolean,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, Object> = {
      'targetId': targetId,
      'enabled': enabled,
      'requestId': requestId
    };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/relationships/block'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  // ---- 5. Own Profile, Privacy, Avatar, Background & Binary PNG Media Upload ----

  async updateOwnProfile(
    req: UpdateOwnProfileRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, Object> = {
      'displayName': req.displayName.trim(),
      'bio': req.bio,
      'requestId': req.requestId
    };
    if (req.studioName !== undefined) {
      payload['studioName'] = req.studioName.trim();
    }
    if (req.studioNameSuffix !== undefined) {
      payload['studioNameSuffix'] = req.studioNameSuffix.trim();
    }
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/me/profile'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  async updateOwnPrivacy(
    privacy: AuthorPrivacySettings,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const privacyRec: Record<string, string> = {
      'favorites': privacy.favorites,
      'likes': privacy.likes,
      'followers': privacy.followers,
      'following': privacy.following
    };
    const payload: Record<string, Object> = {
      'privacy': privacyRec,
      'requestId': requestId
    };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/me/privacy'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  async changeOwnAvatar(
    mediaId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<string>> {
    const payload: Record<string, string> = {
      'mediaId': mediaId,
      'requestId': requestId
    };
    return this.runJson<string>({
      method: 'POST',
      url: this.apiUrl('/v1/community/me/avatar'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAvatarChangeResponse, cancelToken);
  }

  async changeOwnBackground(
    mediaId: string | null,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, Object | null> = {
      'mediaId': mediaId,
      'requestId': requestId
    };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/me/background'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  /**
   * POST /v1/community/media (binary `image/png` with stable `x-request-id` UUID
   * and `x-author-account` isolation header; returns 201 UploadedOwnedMedia).
   */
  async uploadOwnedMedia(
    sanitizedPngBytes: Uint8Array,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<UploadedOwnedMedia>> {
    return this.runJson<UploadedOwnedMedia>({
      method: 'POST',
      url: this.apiUrl('/v1/community/media'),
      headers: this.buildHeaders({
        contentType: 'image/png',
        requireAuthorAccount: true,
        extraHeaders: { 'x-request-id': requestId }
      }),
      body: undefined,
      bodyBytes: sanitizedPngBytes,
      timeoutMs: Math.max(this.config.timeoutMs, 30000)
    }, decodeUploadedOwnedMedia, cancelToken);
  }

  /** Resolves `GET /v1/community/media/{mediaId}/{rendition}` strictly under HD6. */
  resolveProfileMediaRenditionUrl(mediaId: string, rendition: string): string | null {
    return resolveBackendMediaUrl(
      `/api/community/media/${encodeURIComponent(mediaId)}/${encodeURIComponent(rendition)}`,
      this.config.backendOrigin,
      this.config.allowLoopbackHttp
    );
  }
}
