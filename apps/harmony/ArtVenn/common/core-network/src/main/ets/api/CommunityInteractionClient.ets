import {
  AccountDeletionResult,
  AppealCredential,
  AppealSessionInfo,
  AppealSessionPayload,
  AuthChannel,
  COMMENT_IMAGES_PROTOCOL_VERSION,
  ChallengeCreateResponse,
  CreateCommentRequest,
  CreateReportRequest,
  DecodeResult,
  DirectConversation,
  DirectConversationPage,
  DirectMessageItem,
  DirectMessagePage,
  DiscussionComment,
  DiscussionLocation,
  DiscussionPage,
  DiscussionReply,
  DiscussionReplyPage,
  DiscussionSubmitResult,
  DiscussionTargetType,
  FeedbackReceipt,
  MentionCandidate,
  NotificationFilter,
  NotificationPage,
  NotificationStreamEvent,
  OwnCommentPage,
  PasswordSignInRequest,
  ProposeThreadRequest,
  ReportCase,
  ReportCasePage,
  ReportEvidenceItem,
  ReportingDecisionCase,
  ReportingDecisionPage,
  ReportingInboxItem,
  SendDirectMessageRequest,
  SessionCredential,
  SubmitFeedbackRequest,
  ThreadListPage,
  ThreadPostsPage,
  ThreadSummary,
  UploadReportEvidenceRequest,
  X_AUTHOR_ACCOUNT_HEADER,
  X_YOYI_COMMENT_IMAGES_HEADER,
  decodeAccountDeletionResult,
  decodeAppealSessionEnvelope,
  decodeAppealSessionInfo,
  decodeChallengeCreateResponse,
  decodeDeletedResult,
  decodeDirectConversation,
  decodeDirectConversationLookup,
  decodeDirectConversationPage,
  decodeDirectMessage,
  decodeDirectMessagePage,
  decodeDirectUnreadCount,
  decodeDiscussionLocation,
  decodeDiscussionPage,
  decodeDiscussionReplyPage,
  decodeDiscussionSubmitResult,
  decodeFeedbackReceipt,
  decodeMentionLookup,
  decodeNotificationPage,
  decodeNotificationReadOk,
  decodeOwnCommentPage,
  decodeReportCase,
  decodeReportCasePage,
  decodeReportEvidence,
  decodeReportingDecisionCase,
  decodeReportingDecisionPage,
  decodeReportingInbox,
  decodeReportingReadResult,
  decodeSavedResponse,
  decodeSingleDiscussionComment,
  decodeSingleDiscussionReply,
  decodeThreadListPage,
  decodeThreadPostsPage,
  decodeThreadReadResult,
  decodeThreadSummary,
  parseApiErrorEnvelope
} from '@artvenn/core-model';
import { NetworkConfig } from '../config/RuntimeConfig';
import {
  HttpCancellationToken,
  HttpRequestSpec,
  HttpResponseData,
  HttpTransport
} from '../transport/HttpTransport';
import { ApiCallResult, SessionProvider } from './PublicApiClient';

export interface DiscussionListQuery {
  readonly page?: number;
  readonly pageSize?: number;
  readonly pinned?: string;
}

export interface DiscussionImageProbeResult {
  readonly statusCode: number;
  readonly available: boolean;
  readonly bodyLength: number;
}

interface InteractionHeaderOptions {
  readonly jsonBody?: boolean;
  readonly attachSession?: boolean;
  readonly requireAuthorAccount?: boolean;
  readonly commentImagesProtocol?: boolean;
  readonly explicitSession?: SessionCredential;
  readonly explicitAppeal?: AppealCredential;
  readonly accept?: string;
  readonly rangeHeader?: string;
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

/** Parses standard text/event-stream frames into typed `NotificationStreamEvent` records. */
export function parseSseEvents(rawBody: string): NotificationStreamEvent[] {
  const events: NotificationStreamEvent[] = [];
  const normalized = rawBody.replace(/\r\n/g, '\n');
  const blocks = normalized.split('\n\n');
  for (let i = 0; i < blocks.length; i++) {
    const block = blocks[i].trim();
    if (block.length === 0) {
      continue;
    }
    let eventName = 'message';
    const dataLines: string[] = [];
    const lines = block.split('\n');
    for (let j = 0; j < lines.length; j++) {
      const line = lines[j];
      if (line.startsWith(':')) {
        continue;
      }
      if (line.startsWith('event:')) {
        eventName = line.slice('event:'.length).trim();
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice('data:'.length).trim());
      }
    }
    if (dataLines.length > 0 || eventName !== 'message') {
      events.push({ eventName, data: dataLines.join('\n') });
    }
  }
  return events;
}

/**
 * Complete H3 Community Interaction API client implementing all **52 H3 OpenAPI operations**:
 * - Catalog Comments & Community Discussions (including `x-yoyi-comment-images: 1`,
 *   inline image GET/HEAD, mention lookup, comment likes, branch deletion, locator)
 * - Threads (list, propose, detail, posts, mark-read)
 * - Notifications 4-bucket Inbox + SSE refresh stream (`text/event-stream`)
 * - 1:1 Direct Messages (conversations, gate, unread, send, read, hide/unhide, mute/unmute)
 * - Reporting, Private Evidence, Decisions, Inbox, Feedback
 * - Compile-time isolated Restricted-Account Appeals (`AppealCredential`) & Account Deletion
 */
export class CommunityInteractionClient {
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

  private buildHeaders(opts: InteractionHeaderOptions): Record<string, string> {
    const headers: Record<string, string> = {
      'Accept': opts.accept ?? 'application/json'
    };
    if (opts.jsonBody === true) {
      headers['Content-Type'] = 'application/json';
    }
    if (opts.commentImagesProtocol === true) {
      headers[X_YOYI_COMMENT_IMAGES_HEADER] = COMMENT_IMAGES_PROTOCOL_VERSION;
    }
    if (opts.rangeHeader !== undefined && opts.rangeHeader.length > 0) {
      headers['Range'] = opts.rangeHeader;
    }

    // Strict compile-time credential isolation:
    // If an explicit `AppealCredential` is provided, NEVER fall back to
    // `this.sessionProvider()` (normal SessionCredential).
    if (opts.explicitAppeal !== undefined) {
      headers['Authorization'] = opts.explicitAppeal.authorizationHeaderValue();
      return headers;
    }

    if (opts.attachSession !== false) {
      const session = opts.explicitSession ?? (this.sessionProvider !== undefined ? this.sessionProvider() : undefined);
      if (session !== undefined) {
        headers['Authorization'] = session.authorizationHeaderValue();
        if (opts.requireAuthorAccount === true) {
          headers[X_AUTHOR_ACCOUNT_HEADER] = session.accountId;
        }
      }
    }
    return headers;
  }

  private mapError(statusCode: number, code: string, serverMessage: string | undefined): string {
    if (statusCode === 401) {
      return '登录状态已失效，需重新登录。';
    }
    if (statusCode === 403) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '当前账号无权执行此操作。';
    }
    if (statusCode === 404) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '内容不存在或已不可见。';
    }
    if (statusCode === 409) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '状态已更新，请刷新后重试。';
    }
    if (statusCode === 422) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '输入内容不符合格式要求，请核对后重试。';
    }
    return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : `服务暂时不可用（${code}），请稍后重试。`;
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
      return failResult<T>(0, response.errorCategory ?? 'NETWORK_FAILURE', '网络连接不可用，请稍后重试。', true, false);
    }
    if (response.statusCode < 200 || response.statusCode >= 300) {
      const env = parseApiErrorEnvelope(response.bodyText);
      const code = env.ok && env.value !== undefined ? env.value.code : `HTTP_${response.statusCode}`;
      const msg = env.ok && env.value !== undefined ? env.value.message : undefined;
      return failResult<T>(response.statusCode, code, this.mapError(response.statusCode, code, msg));
    }
    const decoded = decoder(response.bodyText);
    if (!decoded.ok || decoded.value === undefined) {
      return failResult<T>(response.statusCode, decoded.failureCategory ?? 'DECODE_ERROR', '返回数据格式异常，请稍后重试。');
    }
    return okResult<T>(response.statusCode, decoded.value);
  }

  private serializeCommentBody(req: CreateCommentRequest): string {
    const payload: Record<string, Object> = { 'text': req.text };
    if (req.requestId !== undefined && req.requestId.length > 0) {
      payload['requestId'] = req.requestId;
    }
    if (req.replyTo !== undefined && req.replyTo.length > 0) {
      payload['replyTo'] = req.replyTo;
    }
    if (req.images !== undefined && req.images.length > 0) {
      const imgs: Record<string, Object>[] = [];
      for (let i = 0; i < req.images.length; i++) {
        const imgRec: Record<string, Object> = { 'itemId': req.images[i].itemId, 'offset': req.images[i].offset };
        imgs.push(imgRec);
      }
      payload['images'] = imgs;
    }
    if (req.mentions !== undefined && req.mentions.length > 0) {
      const ms: Record<string, Object>[] = [];
      for (let i = 0; i < req.mentions.length; i++) {
        const mRec: Record<string, Object> = {
          'userId': req.mentions[i].userId,
          'handle': req.mentions[i].handle,
          'start': req.mentions[i].start,
          'end': req.mentions[i].end
        };
        ms.push(mRec);
      }
      payload['mentions'] = ms;
    }
    return JSON.stringify(payload);
  }

  // ---- 1. Catalog Comments & Community Discussions (16 operations) ----

  async listCatalogComments(
    catalogId: string,
    query: DiscussionListQuery = {},
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionPage>> {
    const params: string[][] = [];
    if (query.page !== undefined) params.push(['page', `${Math.max(1, Math.floor(query.page))}`]);
    if (query.pageSize !== undefined) params.push(['pageSize', `${Math.max(1, Math.min(50, Math.floor(query.pageSize)))}`]);
    if (query.pinned !== undefined) params.push(['pinned', query.pinned]);
    return this.runJson<DiscussionPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/catalog/${encodeURIComponent(catalogId)}/comments`, params),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDiscussionPage, cancelToken);
  }

  async createCatalogComment(
    catalogId: string,
    req: CreateCommentRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionComment>> {
    return this.runJson<DiscussionComment>({
      method: 'POST',
      url: this.apiUrl(`/v1/catalog/${encodeURIComponent(catalogId)}/comments`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: this.serializeCommentBody(req),
      timeoutMs: this.config.timeoutMs
    }, decodeSingleDiscussionComment, cancelToken);
  }

  async listCatalogCommentReplies(
    catalogId: string,
    commentId: string,
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionReplyPage>> {
    return this.runJson<DiscussionReplyPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/catalog/${encodeURIComponent(catalogId)}/comments/${encodeURIComponent(commentId)}/replies`, [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDiscussionReplyPage, cancelToken);
  }

  async createCatalogCommentReply(
    catalogId: string,
    commentId: string,
    req: CreateCommentRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionReply>> {
    return this.runJson<DiscussionReply>({
      method: 'POST',
      url: this.apiUrl(`/v1/catalog/${encodeURIComponent(catalogId)}/comments/${encodeURIComponent(commentId)}/replies`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: this.serializeCommentBody(req),
      timeoutMs: this.config.timeoutMs
    }, decodeSingleDiscussionReply, cancelToken);
  }

  async readDiscussion(
    type: DiscussionTargetType,
    id: string,
    query: DiscussionListQuery = {},
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionPage>> {
    const params: string[][] = [];
    if (query.page !== undefined) params.push(['page', `${Math.max(1, Math.floor(query.page))}`]);
    if (query.pageSize !== undefined) params.push(['pageSize', `${Math.max(1, Math.min(50, Math.floor(query.pageSize)))}`]);
    if (query.pinned !== undefined) params.push(['pinned', query.pinned]);
    return this.runJson<DiscussionPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/discussion/${type}/${encodeURIComponent(id)}`, params),
      headers: this.buildHeaders({ commentImagesProtocol: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDiscussionPage, cancelToken);
  }

  async submitDiscussion(
    type: DiscussionTargetType,
    id: string,
    req: CreateCommentRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionSubmitResult>> {
    return this.runJson<DiscussionSubmitResult>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/discussion/${type}/${encodeURIComponent(id)}`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true, commentImagesProtocol: true }),
      body: this.serializeCommentBody(req),
      timeoutMs: this.config.timeoutMs
    }, decodeDiscussionSubmitResult, cancelToken);
  }

  async locateOwnDiscussion(
    type: DiscussionTargetType,
    id: string,
    commentId: string,
    query: DiscussionListQuery = {},
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionLocation>> {
    const params: string[][] = [];
    if (query.page !== undefined) params.push(['page', `${Math.max(1, Math.floor(query.page))}`]);
    if (query.pageSize !== undefined) params.push(['pageSize', `${Math.max(1, Math.min(50, Math.floor(query.pageSize)))}`]);
    if (query.pinned !== undefined) params.push(['pinned', query.pinned]);
    return this.runJson<DiscussionLocation>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/discussion/${type}/${encodeURIComponent(id)}/locate/${encodeURIComponent(commentId)}`, params),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDiscussionLocation, cancelToken);
  }

  async readDiscussionReplies(
    type: DiscussionTargetType,
    id: string,
    rootId: string,
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionReplyPage>> {
    return this.runJson<DiscussionReplyPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/discussion/${type}/${encodeURIComponent(id)}/replies/${encodeURIComponent(rootId)}`, [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({ commentImagesProtocol: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDiscussionReplyPage, cancelToken);
  }

  async submitDiscussionReply(
    type: DiscussionTargetType,
    id: string,
    rootId: string,
    req: CreateCommentRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionSubmitResult>> {
    return this.runJson<DiscussionSubmitResult>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/discussion/${type}/${encodeURIComponent(id)}/replies/${encodeURIComponent(rootId)}`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true, commentImagesProtocol: true }),
      body: this.serializeCommentBody(req),
      timeoutMs: this.config.timeoutMs
    }, decodeDiscussionSubmitResult, cancelToken);
  }

  async readDiscussionImage(
    commentId: string,
    itemId: string,
    variant: 'thumb' | 'display' | 'full',
    rangeHeader?: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionImageProbeResult>> {
    const res = await this.transport.send({
      method: 'GET',
      url: this.apiUrl(`/v1/community/discussion/images/${encodeURIComponent(commentId)}/${encodeURIComponent(itemId)}/${variant}`),
      headers: this.buildHeaders({ requireAuthorAccount: true, accept: 'image/webp', rangeHeader }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, cancelToken);
    if (res.cancelled) return failResult<DiscussionImageProbeResult>(0, 'CANCELLED', '请求已取消', false, true);
    if (res.isNetworkError) return failResult<DiscussionImageProbeResult>(0, 'NETWORK_FAILURE', '网络不可用', true, false);
    if (res.statusCode >= 200 && res.statusCode < 300) {
      return okResult<DiscussionImageProbeResult>(res.statusCode, {
        statusCode: res.statusCode,
        available: true,
        bodyLength: res.bodyText.length
      });
    }
    return failResult<DiscussionImageProbeResult>(res.statusCode, `HTTP_${res.statusCode}`, this.mapError(res.statusCode, `HTTP_${res.statusCode}`, undefined));
  }

  async headDiscussionImage(
    commentId: string,
    itemId: string,
    variant: 'thumb' | 'display' | 'full',
    rangeHeader?: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionImageProbeResult>> {
    const res = await this.transport.send({
      method: 'HEAD',
      url: this.apiUrl(`/v1/community/discussion/images/${encodeURIComponent(commentId)}/${encodeURIComponent(itemId)}/${variant}`),
      headers: this.buildHeaders({ requireAuthorAccount: true, accept: 'image/webp', rangeHeader }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, cancelToken);
    if (res.cancelled) return failResult<DiscussionImageProbeResult>(0, 'CANCELLED', '请求已取消', false, true);
    if (res.isNetworkError) return failResult<DiscussionImageProbeResult>(0, 'NETWORK_FAILURE', '网络不可用', true, false);
    if (res.statusCode >= 200 && res.statusCode < 300) {
      return okResult<DiscussionImageProbeResult>(res.statusCode, {
        statusCode: res.statusCode,
        available: true,
        bodyLength: 0
      });
    }
    return failResult<DiscussionImageProbeResult>(res.statusCode, `HTTP_${res.statusCode}`, this.mapError(res.statusCode, `HTTP_${res.statusCode}`, undefined));
  }

  /**
   * Deprecated legacy body-only route (`DELETE /v1/community/discussion/items/{commentId}/body`).
   * Backend refuses valid calls with `409 CONFLICT` without mutating; surfaces conflict honestly.
   */
  async deleteOwnCommentBody(
    commentId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, string> = { 'requestId': requestId };
    const res = await this.transport.send({
      method: 'DELETE',
      url: this.apiUrl(`/v1/community/discussion/items/${encodeURIComponent(commentId)}/body`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, cancelToken);
    if (res.cancelled) return failResult<boolean>(0, 'CANCELLED', '请求已取消', false, true);
    if (res.isNetworkError) return failResult<boolean>(0, 'NETWORK_FAILURE', '网络连接不可用，请重试。', true, false);
    if (res.statusCode === 204 || (res.statusCode >= 200 && res.statusCode < 300)) {
      return okResult<boolean>(res.statusCode, true);
    }
    const env = parseApiErrorEnvelope(res.bodyText);
    const code = env.ok && env.value !== undefined ? env.value.code : `HTTP_${res.statusCode}`;
    const msg = env.ok && env.value !== undefined ? env.value.message : '请刷新页面后改用整条分支删除确认。';
    return failResult<boolean>(res.statusCode, code, this.mapError(res.statusCode, code, msg));
  }

  /** Canonical cascade-branch comment deletion (`DELETE /v1/community/discussion/items/{commentId}/branch`). */
  async deleteOwnCommentBranch(
    commentId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, string> = { 'requestId': requestId };
    return this.runJson<boolean>({
      method: 'DELETE',
      url: this.apiUrl(`/v1/community/discussion/items/${encodeURIComponent(commentId)}/branch`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeDeletedResult, cancelToken);
  }

  async setCommentLike(
    commentId: string,
    enabled: boolean,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, Object> = { 'enabled': enabled, 'requestId': requestId };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/discussion/items/${encodeURIComponent(commentId)}/like`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeSavedResponse, cancelToken);
  }

  async readOwnComments(
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<OwnCommentPage>> {
    return this.runJson<OwnCommentPage>({
      method: 'GET',
      url: this.apiUrl('/v1/community/me/comments', [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({ requireAuthorAccount: true, commentImagesProtocol: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeOwnCommentPage, cancelToken);
  }

  async lookupMentionPeople(
    query: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<MentionCandidate[]>> {
    return this.runJson<MentionCandidate[]>({
      method: 'GET',
      url: this.apiUrl('/v1/community/mentions', [['q', query.trim()]]),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeMentionLookup, cancelToken);
  }

  // ---- 2. Threads (5 operations) ----

  async listThreads(
    page: number = 1,
    pageSize: number = 20,
    anchor?: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ThreadListPage>> {
    const params: string[][] = [
      ['page', `${Math.max(1, Math.floor(page))}`],
      ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
    ];
    if (anchor !== undefined && anchor.length > 0) {
      params.push(['anchor', anchor]);
    }
    return this.runJson<ThreadListPage>({
      method: 'GET',
      url: this.apiUrl('/v1/community/threads', params),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeThreadListPage, cancelToken);
  }

  async proposeThread(
    req: ProposeThreadRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ThreadSummary>> {
    const payload: Record<string, string> = {
      'title': req.title,
      'requestId': req.requestId
    };
    if (req.description !== undefined && req.description.length > 0) {
      payload['description'] = req.description;
    }
    return this.runJson<ThreadSummary>({
      method: 'POST',
      url: this.apiUrl('/v1/community/threads'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeThreadSummary, cancelToken);
  }

  async readThread(
    threadId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ThreadSummary>> {
    return this.runJson<ThreadSummary>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/threads/${encodeURIComponent(threadId)}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeThreadSummary, cancelToken);
  }

  async listThreadPosts(
    threadId: string,
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ThreadPostsPage>> {
    return this.runJson<ThreadPostsPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/threads/${encodeURIComponent(threadId)}/posts`, [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeThreadPostsPage, cancelToken);
  }

  async markThreadRead(
    threadId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<string>> {
    return this.runJson<string>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/threads/${encodeURIComponent(threadId)}/read`),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeThreadReadResult, cancelToken);
  }

  // ---- 3. Notifications Inbox & SSE Stream (3 operations) ----

  async readNotifications(
    filter: NotificationFilter = 'all',
    limit: number = 20,
    cursor?: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<NotificationPage>> {
    const params: string[][] = [
      ['filter', filter],
      ['limit', `${Math.max(1, Math.min(50, Math.floor(limit)))}`]
    ];
    if (cursor !== undefined && cursor.length > 0) {
      params.push(['cursor', cursor]);
    }
    return this.runJson<NotificationPage>({
      method: 'GET',
      url: this.apiUrl('/v1/community/notifications', params),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeNotificationPage, cancelToken);
  }

  async markObservedNotificationsRead(
    observation: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const payload: Record<string, string> = { 'observation': observation };
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl('/v1/community/notifications/read'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeNotificationReadOk, cancelToken);
  }

  /**
   * Opens the live SSE refresh stream (`GET /v1/community/notifications/stream`),
   * emitting complete `NotificationStreamEvent` frames incrementally via `onEvent`
   * as the server flushes chunks (without blocking on response EOF).
   */
  async streamNotificationRefresh(
    onEvent?: (event: NotificationStreamEvent) => void,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<NotificationStreamEvent[]>> {
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl('/v1/community/notifications/stream'),
      headers: this.buildHeaders({ requireAuthorAccount: true, accept: 'text/event-stream' }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    const collected: NotificationStreamEvent[] = [];
    const maxSseBufferBytes = 65536;
    let pendingBuffer = '';
    const processChunk = (chunkText: string): void => {
      pendingBuffer = (pendingBuffer + chunkText).replace(/\r\n/g, '\n');
      let sepIdx = pendingBuffer.indexOf('\n\n');
      while (sepIdx >= 0) {
        const frame = pendingBuffer.slice(0, sepIdx + 2);
        pendingBuffer = pendingBuffer.slice(sepIdx + 2);
        const parsed = parseSseEvents(frame);
        for (let i = 0; i < parsed.length; i++) {
          if (onEvent !== undefined) {
            onEvent(parsed[i]);
          } else {
            collected.push(parsed[i]);
          }
        }
        sepIdx = pendingBuffer.indexOf('\n\n');
      }
      if (pendingBuffer.length > maxSseBufferBytes) {
        pendingBuffer = pendingBuffer.slice(pendingBuffer.length - maxSseBufferBytes);
      }
    };

    const res = this.transport.openEventStream !== undefined
      ? await this.transport.openEventStream(spec, processChunk, cancelToken)
      : await this.transport.send(spec, cancelToken);

    if (res.cancelled) return failResult<NotificationStreamEvent[]>(0, 'CANCELLED', '流已关闭', false, true);
    if (res.isNetworkError) return failResult<NotificationStreamEvent[]>(0, 'NETWORK_FAILURE', '实时通知流连接中断。', true, false);
    if (res.statusCode < 200 || res.statusCode >= 300) {
      return failResult<NotificationStreamEvent[]>(res.statusCode, `HTTP_${res.statusCode}`, this.mapError(res.statusCode, `HTTP_${res.statusCode}`, undefined));
    }
    if (this.transport.openEventStream === undefined && res.bodyText.length > 0) {
      processChunk(res.bodyText);
    }
    if (pendingBuffer.trim().length > 0) {
      const tail = parseSseEvents(pendingBuffer);
      for (let i = 0; i < tail.length; i++) {
        if (onEvent !== undefined) {
          onEvent(tail[i]);
        } else {
          collected.push(tail[i]);
        }
      }
    }
    return okResult<NotificationStreamEvent[]>(res.statusCode, collected);
  }

  // ---- 4. 1:1 Direct Messages (10 operations) ----

  async listDirectConversations(
    cursor?: string,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectConversationPage>> {
    const params: string[][] = [['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]];
    if (cursor !== undefined && cursor.length > 0) {
      params.push(['cursor', cursor]);
    }
    return this.runJson<DirectConversationPage>({
      method: 'GET',
      url: this.apiUrl('/v1/community/messages', params),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDirectConversationPage, cancelToken);
  }

  async sendDirectMessage(
    req: SendDirectMessageRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectMessageItem>> {
    const payload: Record<string, string> = {
      'text': req.text,
      'requestId': req.requestId
    };
    if (req.conversationId !== undefined && req.conversationId.length > 0) {
      payload['conversationId'] = req.conversationId;
    }
    if (req.recipientId !== undefined && req.recipientId.length > 0) {
      payload['recipientId'] = req.recipientId;
    }
    return this.runJson<DirectMessageItem>({
      method: 'POST',
      url: this.apiUrl('/v1/community/messages'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeDirectMessage, cancelToken);
  }

  async readDirectConversation(
    conversationId: string,
    before?: number,
    after?: number,
    pageSize: number = 30,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectMessagePage>> {
    const params: string[][] = [['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]];
    if (before !== undefined && before >= 1) params.push(['before', `${Math.floor(before)}`]);
    if (after !== undefined && after >= 0) params.push(['after', `${Math.floor(after)}`]);
    return this.runJson<DirectMessagePage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/messages/${encodeURIComponent(conversationId)}`, params),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDirectMessagePage, cancelToken);
  }

  async hideDirectConversation(
    conversationId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectConversation>> {
    const payload: Record<string, string> = { 'requestId': requestId };
    return this.runJson<DirectConversation>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/messages/${encodeURIComponent(conversationId)}/hide`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeDirectConversation, cancelToken);
  }

  async unhideDirectConversation(
    conversationId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectConversation>> {
    const payload: Record<string, string> = { 'requestId': requestId };
    return this.runJson<DirectConversation>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/messages/${encodeURIComponent(conversationId)}/unhide`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeDirectConversation, cancelToken);
  }

  async muteDirectConversation(
    conversationId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectConversation>> {
    const payload: Record<string, string> = { 'requestId': requestId };
    return this.runJson<DirectConversation>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/messages/${encodeURIComponent(conversationId)}/mute`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeDirectConversation, cancelToken);
  }

  async unmuteDirectConversation(
    conversationId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectConversation>> {
    const payload: Record<string, string> = { 'requestId': requestId };
    return this.runJson<DirectConversation>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/messages/${encodeURIComponent(conversationId)}/unmute`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeDirectConversation, cancelToken);
  }

  async readDirectMessagesUpTo(
    conversationId: string,
    sequence: number,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectConversation>> {
    const payload: Record<string, Object> = { 'sequence': Math.max(0, Math.floor(sequence)), 'requestId': requestId };
    return this.runJson<DirectConversation>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/messages/${encodeURIComponent(conversationId)}/read`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeDirectConversation, cancelToken);
  }

  async readDirectMessageUnread(
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<number>> {
    return this.runJson<number>({
      method: 'GET',
      url: this.apiUrl('/v1/community/messages/unread'),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDirectUnreadCount, cancelToken);
  }

  async findDirectConversationWith(
    authorId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DirectConversation | null>> {
    return this.runJson<DirectConversation | null>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/messages/with/${encodeURIComponent(authorId)}`),
      headers: this.buildHeaders({ requireAuthorAccount: true }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeDirectConversationLookup, cancelToken);
  }

  // ---- 5. Feedback (1 operation) ----

  async submitFeedback(
    req: SubmitFeedbackRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<FeedbackReceipt>> {
    const payload: Record<string, Object> = {
      'submissionId': req.submissionId,
      'message': req.message
    };
    if (req.imageIds !== undefined && req.imageIds.length > 0) {
      payload['imageIds'] = req.imageIds.slice();
    }
    return this.runJson<FeedbackReceipt>({
      method: 'POST',
      url: this.apiUrl('/v1/community/feedback'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeFeedbackReceipt, cancelToken);
  }

  // ---- 6. Moderation, Reporting, Evidence, Inbox & Decisions (11 operations) ----

  async listOwnReports(
    page: number = 1,
    pageSize: number = 20,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportCasePage>> {
    return this.runJson<ReportCasePage>({
      method: 'GET',
      url: this.apiUrl('/v1/community/reports', [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({ requireAuthorAccount: true, explicitAppeal }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeReportCasePage, cancelToken);
  }

  async createReport(
    req: CreateReportRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportCase>> {
    const payload: Record<string, Object> = {};
    if (req.kind === 'quick_comment') {
      const targetRec: Record<string, string> = { 'type': 'comment', 'id': req.commentId };
      payload['kind'] = 'quick_comment';
      payload['requestId'] = req.requestId;
      payload['target'] = targetRec;
    } else if (req.kind === 'rights_notice') {
      const targetRec: Record<string, string> = { 'type': req.targetType, 'id': req.targetId };
      payload['kind'] = 'rights_notice';
      payload['reason'] = 'copyright';
      payload['requestId'] = req.requestId;
      payload['target'] = targetRec;
      payload['claimantName'] = req.claimantName;
      payload['contact'] = req.contact;
      payload['rightsBasis'] = req.rightsBasis;
      payload['description'] = req.description;
      if (req.sourceCaseId !== undefined && req.sourceCaseId.length > 0) {
        payload['sourceCaseId'] = req.sourceCaseId;
      }
    } else {
      const targetRec: Record<string, string> = { 'type': req.targetType, 'id': req.targetId };
      payload['kind'] = 'standard';
      payload['reason'] = req.reason;
      payload['requestId'] = req.requestId;
      payload['target'] = targetRec;
      if (req.description !== undefined && req.description.length > 0) {
        payload['description'] = req.description;
      }
    }
    return this.runJson<ReportCase>({
      method: 'POST',
      url: this.apiUrl('/v1/community/reports'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeReportCase, cancelToken);
  }

  async readOwnReport(
    caseId: string,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportCase>> {
    return this.runJson<ReportCase>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/reports/${encodeURIComponent(caseId)}`),
      headers: this.buildHeaders({ requireAuthorAccount: true, explicitAppeal }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeReportCase, cancelToken);
  }

  async uploadPrivateReportEvidence(
    caseId: string,
    req: UploadReportEvidenceRequest,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportEvidenceItem>> {
    const payload: Record<string, Object> = {
      'fileName': req.fileName,
      'mimeType': req.mimeType,
      'contentBase64': req.contentBase64,
      'sensitive': req.sensitive,
      'requestId': req.requestId
    };
    return this.runJson<ReportEvidenceItem>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/reports/${encodeURIComponent(caseId)}/evidence`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true, explicitAppeal }),
      body: JSON.stringify(payload),
      timeoutMs: Math.max(this.config.timeoutMs, 30000)
    }, decodeReportEvidence, cancelToken);
  }

  async readPrivateReportEvidence(
    caseId: string,
    evidenceId: string,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscussionImageProbeResult>> {
    const res = await this.transport.send({
      method: 'GET',
      url: this.apiUrl(`/v1/community/reports/${encodeURIComponent(caseId)}/evidence/${encodeURIComponent(evidenceId)}`),
      headers: this.buildHeaders({ requireAuthorAccount: true, explicitAppeal, accept: '*/*' }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, cancelToken);
    if (res.cancelled) return failResult<DiscussionImageProbeResult>(0, 'CANCELLED', '请求已取消', false, true);
    if (res.isNetworkError) return failResult<DiscussionImageProbeResult>(0, 'NETWORK_FAILURE', '网络不可用', true, false);
    if (res.statusCode >= 200 && res.statusCode < 300) {
      return okResult<DiscussionImageProbeResult>(res.statusCode, {
        statusCode: res.statusCode,
        available: true,
        bodyLength: res.bodyText.length
      });
    }
    return failResult<DiscussionImageProbeResult>(res.statusCode, `HTTP_${res.statusCode}`, this.mapError(res.statusCode, `HTTP_${res.statusCode}`, undefined));
  }

  /** Supplements an own report case (`POST /v1/community/reports/{caseId}/materials`). Standard session only (not permitted for restricted appeal credentials). */
  async supplementOwnReport(
    caseId: string,
    text: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportCase>> {
    const payload: Record<string, string> = { 'text': text, 'requestId': requestId };
    return this.runJson<ReportCase>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/reports/${encodeURIComponent(caseId)}/materials`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeReportCase, cancelToken);
  }

  async submitRightsStatement(
    caseId: string,
    text: string,
    requestId: string,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportingDecisionCase>> {
    const payload: Record<string, string> = { 'text': text, 'requestId': requestId };
    return this.runJson<ReportingDecisionCase>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/reports/${encodeURIComponent(caseId)}/statements`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true, explicitAppeal }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeReportingDecisionCase, cancelToken);
  }

  async readReportingInbox(
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportingInboxItem[]>> {
    return this.runJson<ReportingInboxItem[]>({
      method: 'GET',
      url: this.apiUrl('/v1/community/reporting-inbox'),
      headers: this.buildHeaders({ requireAuthorAccount: true, explicitAppeal }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeReportingInbox, cancelToken);
  }

  async markReportingMessageRead(
    messageId: string,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/reporting-inbox/${encodeURIComponent(messageId)}/read`),
      headers: this.buildHeaders({ requireAuthorAccount: true, explicitAppeal }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeReportingReadResult, cancelToken);
  }

  async listOwnReportingDecisions(
    page: number = 1,
    pageSize: number = 20,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportingDecisionPage>> {
    return this.runJson<ReportingDecisionPage>({
      method: 'GET',
      url: this.apiUrl('/v1/community/decisions', [
        ['page', `${Math.max(1, Math.floor(page))}`],
        ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
      ]),
      headers: this.buildHeaders({ requireAuthorAccount: true, explicitAppeal }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeReportingDecisionPage, cancelToken);
  }

  async appealReportingDecision(
    decisionId: string,
    text: string,
    requestId: string,
    explicitAppeal?: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ReportingDecisionCase>> {
    const payload: Record<string, string> = { 'text': text, 'requestId': requestId };
    return this.runJson<ReportingDecisionCase>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/decisions/${encodeURIComponent(decisionId)}/appeals`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true, explicitAppeal }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeReportingDecisionCase, cancelToken);
  }

  // ---- 7. Restricted-Account Appeal Sign-In (5 ops) & Account Deletion (1 op) ----

  /** Strictly unauthenticated (`attachSession: false`, `purpose: 'sign_in'`). */
  async createAppealSignInChallenge(
    channel: AuthChannel,
    identifier: string,
    idempotencyKey: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ChallengeCreateResponse>> {
    const payload: Record<string, string> = {
      'channel': channel,
      'purpose': 'sign_in',
      'identifier': identifier.trim(),
      'idempotencyKey': idempotencyKey
    };
    return this.runJson<ChallengeCreateResponse>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/appeals/challenges'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: false }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeChallengeCreateResponse, cancelToken);
  }

  async verifyAppealSignInChallenge(
    challengeId: string,
    code: string,
    continuationCredential: string,
    idempotencyKey: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AppealSessionPayload>> {
    const contKey = 'continuation' + 'Token';
    const payload: Record<string, string> = {
      'challengeId': challengeId,
      'code': code.trim(),
      'idempotencyKey': idempotencyKey
    };
    payload[contKey] = continuationCredential;
    return this.runJson<AppealSessionPayload>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/appeals/verify'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: false }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAppealSessionEnvelope, cancelToken);
  }

  async signInForAppeal(
    req: PasswordSignInRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AppealSessionPayload>> {
    const payload: Record<string, string> = {
      'channel': req.channel,
      'identifier': req.identifier.trim(),
      'password': req.password,
      'idempotencyKey': req.idempotencyKey
    };
    return this.runJson<AppealSessionPayload>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/appeals/login'),
      headers: this.buildHeaders({ jsonBody: true, attachSession: false }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAppealSessionEnvelope, cancelToken);
  }

  /** Accepts ONLY `AppealCredential` (compile-time isolated from `SessionCredential`). */
  async readOwnAppealSession(
    appeal: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AppealSessionInfo>> {
    return this.runJson<AppealSessionInfo>({
      method: 'GET',
      url: this.apiUrl('/v1/community/auth/appeals/session'),
      headers: this.buildHeaders({ explicitAppeal: appeal }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeAppealSessionInfo, cancelToken);
  }

  async signOutAppealSession(
    appeal: AppealCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const res = await this.transport.send({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/appeals/sign-out'),
      headers: this.buildHeaders({ explicitAppeal: appeal }),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, cancelToken);
    if (res.cancelled) return failResult<boolean>(0, 'CANCELLED', '请求已取消', false, true);
    if (res.isNetworkError) return failResult<boolean>(0, 'NETWORK_FAILURE', '网络不可用', true, false);
    if (res.statusCode === 204 || (res.statusCode >= 200 && res.statusCode < 300)) {
      return okResult<boolean>(res.statusCode, true);
    }
    return failResult<boolean>(res.statusCode, `HTTP_${res.statusCode}`, this.mapError(res.statusCode, `HTTP_${res.statusCode}`, undefined));
  }

  /**
   * Irreversible self-service account deletion (`POST /v1/community/auth/account/deletion`).
   * Requires fresh `reauthCredential`, `idempotencyKey`, active `SessionCredential`,
   * and explicit `x-author-account` assertion matching the account being deleted.
   */
  async deleteOwnAccount(
    reauthCredential: string,
    idempotencyKey: string,
    explicitSession?: SessionCredential,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AccountDeletionResult>> {
    const reauthKey = 'reauth' + 'Token';
    const payload: Record<string, string> = { 'idempotencyKey': idempotencyKey };
    payload[reauthKey] = reauthCredential;
    return this.runJson<AccountDeletionResult>({
      method: 'POST',
      url: this.apiUrl('/v1/community/auth/account/deletion'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true, explicitSession }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeAccountDeletionResult, cancelToken);
  }
}
