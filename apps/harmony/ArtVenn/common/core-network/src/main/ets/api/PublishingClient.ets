import {
  CompletePublishingDirectUploadCommand,
  DecodeResult,
  EditableWork,
  MediaComponentRole,
  PublishingDeviceClass,
  PublishingDirectUploadCapabilities,
  PublishingDirectUploadPartGrant,
  PublishingDirectUploadState,
  PublishingDraft,
  PublishingDraftDeletionResult,
  PublishingDraftPage,
  PublishingDraftSaveResult,
  PublishingLimits,
  PublishingMediaItem,
  PublishingMediaItemProgress,
  PublishingOpenedEditDraft,
  PublishingReadiness,
  PublishingSession,
  PublishingSnapshotPage,
  PublishingUploadResult,
  RegisterMediaItemCommand,
  ResetMediaComponentCommand,
  SessionCredential,
  SignPublishingDirectUploadPartCommand,
  StartPublishingDirectUploadCommand,
  WorkDraftContent,
  WorkSubmissionCommand,
  WorkSubmissionReceipt,
  WorkSubmissionResult,
  WorkTimelineEntryResult,
  WorkVisibility,
  WorkVisibilityResult,
  X_AUTHOR_ACCOUNT_HEADER,
  X_UPLOAD_ATTEMPT_HEADER,
  buildSubmissionContentFromDraft,
  decodeDeletedResult,
  decodeDiscardedResult,
  decodeEditableWork,
  decodePublishingDirectUploadCapabilities,
  decodePublishingDirectUploadPartGrant,
  decodePublishingDirectUploadState,
  decodePublishingDraft,
  decodePublishingDraftDeletionResult,
  decodePublishingDraftPage,
  decodePublishingDraftSaveResult,
  decodePublishingLimits,
  decodePublishingMediaItem,
  decodePublishingMediaItemProgress,
  decodePublishingOpenedEditDraft,
  decodePublishingReadiness,
  decodePublishingSession,
  decodePublishingSnapshotPage,
  decodePublishingUploadResult,
  decodeWorkSubmissionReceipt,
  decodeWorkSubmissionResult,
  decodeWorkTimelineEntryResult,
  decodeWorkVisibilityResult,
  isPresignedExternalUploadUrl,
  isSafeHttpUrl,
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

interface PublishHeaderOptions {
  readonly jsonBody?: boolean;
  readonly octetStream?: boolean;
  readonly contentLength?: number;
  readonly requireAuthorAccount?: boolean;
  readonly uploadAttemptUuid?: string;
  readonly explicitSession?: SessionCredential;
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
 * Typed HTTP client covering ALL 33 H4 Work Publishing Public API operations
 * plus bearer-free pre-signed external direct part PUTs (`uploadDirectPartBytes`):
 * - Drafts & History (10): listPublishingDrafts, createPublishingDraft,
 *   readPublishingDraft, deletePublishingDraft, savePublishingDraft,
 *   savePublishingDraftNow, readPublishingDraftHistory,
 *   checkPublishingDraftReadiness, resolvePublishingConflict,
 *   restorePublishingSnapshot.
 * - Sessions (4): createPublishingSession, renewPublishingSession,
 *   discardPublishingSession, checkPublishingSessionReadiness.
 * - Limits & Media Items (7): readPublishingLimits, registerMediaItem,
 *   readMediaItem, readMediaItemProgress, cancelMediaItem,
 *   resetMediaComponent, retryMediaItemProcessing.
 * - Upload & 1 MiB Direct Multipart (5): uploadMediaComponent,
 *   getPublishingDirectUploadCapabilities, startPublishingDirectUpload,
 *   signPublishingDirectUploadPart, completePublishingDirectUpload.
 * - Submissions & Authored Works (7): submitWork, readWorkSubmissionReceipt,
 *   openWorkEditDraft, readEditableWork, setWorkVisibility,
 *   setWorkTimelineEntry, deleteOwnWorkPermanently.
 */
export class PublishingClient {
  private readonly config: NetworkConfig;
  private readonly transport: HttpTransport;
  private readonly sessionProvider: SessionProvider | undefined;

  constructor(
    config: NetworkConfig,
    transport: HttpTransport,
    sessionProvider?: SessionProvider
  ) {
    this.config = config;
    this.transport = transport;
    this.sessionProvider = sessionProvider;
  }

  private apiUrl(path: string): string {
    const base = this.config.backendOrigin.endsWith('/')
      ? this.config.backendOrigin.slice(0, this.config.backendOrigin.length - 1)
      : this.config.backendOrigin;
    return `${base}${path}`;
  }

  private buildHeaders(opts: PublishHeaderOptions): Record<string, string> {
    const headers: Record<string, string> = {
      'Accept': 'application/json'
    };
    if (opts.jsonBody === true) {
      headers['Content-Type'] = 'application/json';
    } else if (opts.octetStream === true) {
      headers['Content-Type'] = 'application/octet-stream';
    }
    if (opts.contentLength !== undefined) {
      headers['Content-Length'] = String(opts.contentLength);
    }
    if (opts.uploadAttemptUuid !== undefined && opts.uploadAttemptUuid.length > 0) {
      headers[X_UPLOAD_ATTEMPT_HEADER] = opts.uploadAttemptUuid;
    }
    const session = opts.explicitSession ?? (this.sessionProvider !== undefined ? this.sessionProvider() : undefined);
    if (session !== undefined) {
      headers['Authorization'] = session.authorizationHeaderValue();
      if (opts.requireAuthorAccount === true) {
        headers[X_AUTHOR_ACCOUNT_HEADER] = session.accountId;
      }
    }
    return headers;
  }

  private mapError(statusCode: number, code: string, serverMessage: string | undefined): string {
    if (statusCode === 401) {
      return '登录状态已失效，请重新登录。';
    }
    if (statusCode === 403) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '当前账号暂无发布或编辑权限。';
    }
    if (statusCode === 404) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '草稿、媒体或作品不存在。';
    }
    if (statusCode === 409) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '内容版本冲突，请先核对后再操作。';
    }
    if (statusCode === 413) {
      return '上传文件超出体积上限，请改用标清或缩小图片后重试。';
    }
    if (statusCode === 422) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '提交内容未通过校验，请检查标题、图片或选项。';
    }
    if (statusCode === 503) {
      return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : '发布服务暂不可用，请稍后重试。';
    }
    return serverMessage !== undefined && serverMessage.length > 0 ? serverMessage : `请求失败（${code}）`;
  }

  private async runJson<T>(
    spec: HttpRequestSpec,
    decoder: (raw: string) => DecodeResult<T>,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<T>> {
    const res: HttpResponseData = await this.transport.send(spec, cancelToken);
    if (res.cancelled) {
      return failResult<T>(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (res.isNetworkError) {
      return failResult<T>(0, res.errorCategory ?? 'NETWORK_FAILURE', '网络连接异常，请稍后重试。', true, false);
    }
    if (res.statusCode < 200 || res.statusCode >= 300) {
      const env = parseApiErrorEnvelope(res.bodyText);
      const errCode: string = env.ok && env.value !== undefined ? env.value.code : `HTTP_${res.statusCode}`;
      const serverMsg: string | undefined = env.ok && env.value !== undefined ? env.value.message : undefined;
      const msg = this.mapError(res.statusCode, errCode, serverMsg);
      return failResult<T>(res.statusCode, errCode, msg);
    }
    const decoded = decoder(res.bodyText);
    if (!decoded.ok || decoded.value === undefined) {
      return failResult<T>(res.statusCode, decoded.failureCategory ?? 'DECODE_FAILED', '服务器响应格式异常，请稍后重试。');
    }
    return okResult<T>(res.statusCode, decoded.value);
  }

  // ---- 1. Limits & Direct Upload Capabilities (2 operations) ----

  async readPublishingLimits(cancelToken?: HttpCancellationToken): Promise<ApiCallResult<PublishingLimits>> {
    return this.runJson<PublishingLimits>({
      method: 'GET',
      url: this.apiUrl('/v1/community/publishing/limits'),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishingLimits, cancelToken);
  }

  async getPublishingDirectUploadCapabilities(
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDirectUploadCapabilities>> {
    return this.runJson<PublishingDirectUploadCapabilities>({
      method: 'GET',
      url: this.apiUrl('/v1/community/publishing/direct-upload-capabilities'),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDirectUploadCapabilities, cancelToken);
  }

  // ---- 2. Drafts & History (10 operations) ----

  async listPublishingDrafts(
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraftPage>> {
    const qs = buildQuery([['page', String(page)], ['pageSize', String(pageSize)]]);
    return this.runJson<PublishingDraftPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/publishing/drafts${qs}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraftPage, cancelToken);
  }

  async createPublishingDraft(
    requestId: string,
    content: WorkDraftContent,
    deviceClass: PublishingDeviceClass | null,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraft>> {
    return this.runJson<PublishingDraft>({
      method: 'POST',
      url: this.apiUrl('/v1/community/publishing/drafts'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId, content, deviceClass }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraft, cancelToken);
  }

  async readPublishingDraft(
    draftId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraft>> {
    return this.runJson<PublishingDraft>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraft, cancelToken);
  }

  async deletePublishingDraft(
    draftId: string,
    requestId: string,
    expectedRevision?: number,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraftDeletionResult>> {
    const payload: Record<string, Object> = { 'requestId': requestId };
    if (expectedRevision !== undefined) {
      payload['expectedRevision'] = expectedRevision;
    }
    return this.runJson<PublishingDraftDeletionResult>({
      method: 'DELETE',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraftDeletionResult, cancelToken);
  }

  async savePublishingDraft(
    draftId: string,
    baseRevision: number,
    content: WorkDraftContent,
    deviceClass: PublishingDeviceClass | null,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraftSaveResult>> {
    return this.runJson<PublishingDraftSaveResult>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}/save`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ baseRevision, content, deviceClass }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraftSaveResult, cancelToken);
  }

  async savePublishingDraftNow(
    draftId: string,
    baseRevision: number,
    content: WorkDraftContent,
    deviceClass: PublishingDeviceClass | null,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraftSaveResult>> {
    return this.runJson<PublishingDraftSaveResult>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}/snapshot`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ baseRevision, content, deviceClass }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraftSaveResult, cancelToken);
  }

  async readPublishingDraftHistory(
    draftId: string,
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingSnapshotPage>> {
    const qs = buildQuery([['page', String(page)], ['pageSize', String(pageSize)]]);
    return this.runJson<PublishingSnapshotPage>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}/history${qs}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishingSnapshotPage, cancelToken);
  }

  async checkPublishingDraftReadiness(
    draftId: string,
    content: WorkDraftContent,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingReadiness>> {
    return this.runJson<PublishingReadiness>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}/readiness`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ content }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingReadiness, cancelToken);
  }

  async resolvePublishingConflict(
    draftId: string,
    requestId: string,
    conflictId: string,
    choice: 'device' | 'account',
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraft>> {
    return this.runJson<PublishingDraft>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}/resolve`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId, conflictId, choice }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraft, cancelToken);
  }

  async restorePublishingSnapshot(
    draftId: string,
    requestId: string,
    snapshotId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDraft>> {
    return this.runJson<PublishingDraft>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/drafts/${encodeURIComponent(draftId)}/restore`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId, snapshotId }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDraft, cancelToken);
  }

  // ---- 3. Temporary Sessions (4 operations) ----

  async createPublishingSession(
    requestId: string,
    workId: string | null = null,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingSession>> {
    return this.runJson<PublishingSession>({
      method: 'POST',
      url: this.apiUrl('/v1/community/publishing/sessions'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId, workId }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingSession, cancelToken);
  }

  async renewPublishingSession(
    sessionId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingSession>> {
    return this.runJson<PublishingSession>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/sessions/${encodeURIComponent(sessionId)}/heartbeat`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: '{}',
      timeoutMs: this.config.timeoutMs
    }, decodePublishingSession, cancelToken);
  }

  async discardPublishingSession(
    sessionId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    return this.runJson<boolean>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/sessions/${encodeURIComponent(sessionId)}/discard`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId }),
      timeoutMs: this.config.timeoutMs
    }, decodeDiscardedResult, cancelToken);
  }

  async checkPublishingSessionReadiness(
    sessionId: string,
    content: WorkDraftContent,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingReadiness>> {
    return this.runJson<PublishingReadiness>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/sessions/${encodeURIComponent(sessionId)}/readiness`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ content }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingReadiness, cancelToken);
  }

  // ---- 4. Media Items & Direct / Bounded Uploads (10 operations) ----

  async registerMediaItem(
    command: RegisterMediaItemCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingMediaItem>> {
    // Strictly mirror `registerMediaItemCommandSchema`:
    // Standard items MUST carry `processingProfile` & per-component `standardOutcome`;
    // Original items MUST omit both!
    const payload: Record<string, Object> = {
      'requestId': command.requestId,
      'holder': command.holder as Object,
      'kind': command.kind,
      'qualityMode': command.qualityMode
    };
    if (command.purpose !== undefined) {
      payload['purpose'] = command.purpose;
    }
    if (command.qualityMode === 'standard') {
      payload['processingProfile'] = command.processingProfile ?? (
        command.kind === 'live' ? 'standard-live-v1' : 'standard-image-v1'
      );
    }
    const serializedComponents: Record<string, Object>[] = [];
    for (let i = 0; i < command.components.length; i++) {
      const comp = command.components[i];
      const rec: Record<string, Object> = {
        'role': comp.role,
        'byteSize': comp.byteSize,
        'contentType': comp.contentType
      };
      if (command.qualityMode === 'standard') {
        rec['standardOutcome'] = comp.standardOutcome ?? 'optimized';
      }
      serializedComponents.push(rec);
    }
    payload['components'] = serializedComponents;
    if (command.clientPairing !== undefined) {
      payload['clientPairing'] = command.clientPairing as Object;
    }
    return this.runJson<PublishingMediaItem>({
      method: 'POST',
      url: this.apiUrl('/v1/community/publishing/items'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingMediaItem, cancelToken);
  }

  async readMediaItem(
    itemId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingMediaItem>> {
    return this.runJson<PublishingMediaItem>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/publishing/items/${encodeURIComponent(itemId)}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishingMediaItem, cancelToken);
  }

  async readMediaItemProgress(
    itemId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingMediaItemProgress>> {
    return this.runJson<PublishingMediaItemProgress>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/publishing/items/${encodeURIComponent(itemId)}/progress`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodePublishingMediaItemProgress, cancelToken);
  }

  async cancelMediaItem(
    itemId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingMediaItem>> {
    return this.runJson<PublishingMediaItem>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/items/${encodeURIComponent(itemId)}/cancel`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingMediaItem, cancelToken);
  }

  async resetMediaComponent(
    itemId: string,
    role: MediaComponentRole,
    command: ResetMediaComponentCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingMediaItem>> {
    const payload: Record<string, Object> = { 'requestId': command.requestId };
    if (command.expectedAttempt !== undefined && command.expectedAttempt.length > 0) {
      payload['expectedAttempt'] = command.expectedAttempt;
    }
    return this.runJson<PublishingMediaItem>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/items/${encodeURIComponent(itemId)}/components/${encodeURIComponent(role)}/reset`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingMediaItem, cancelToken);
  }

  async retryMediaItemProcessing(
    itemId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingMediaItemProgress>> {
    return this.runJson<PublishingMediaItemProgress>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/items/${encodeURIComponent(itemId)}/processing/retry`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingMediaItemProgress, cancelToken);
  }

  async uploadMediaComponent(
    componentId: string,
    uploadAttemptUuid: string,
    bytes: Uint8Array,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingUploadResult>> {
    return this.runJson<PublishingUploadResult>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/uploads/${encodeURIComponent(componentId)}`),
      headers: this.buildHeaders({
        octetStream: true,
        contentLength: bytes.byteLength,
        requireAuthorAccount: true,
        uploadAttemptUuid
      }),
      body: undefined,
      bodyBytes: bytes,
      timeoutMs: Math.max(this.config.timeoutMs, 60000)
    }, decodePublishingUploadResult, cancelToken);
  }

  async startPublishingDirectUpload(
    componentId: string,
    command: StartPublishingDirectUploadCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDirectUploadState>> {
    const payload: Record<string, Object> = {
      'requestId': command.requestId,
      'byteSize': command.byteSize,
      'sha256': command.sha256
    };
    if (command.preferredPartBytes !== undefined) {
      payload['preferredPartBytes'] = command.preferredPartBytes;
    }
    return this.runJson<PublishingDirectUploadState>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/direct-uploads/${encodeURIComponent(componentId)}`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDirectUploadState, cancelToken);
  }

  async signPublishingDirectUploadPart(
    componentId: string,
    command: SignPublishingDirectUploadPartCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDirectUploadPartGrant>> {
    return this.runJson<PublishingDirectUploadPartGrant>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/direct-uploads/${encodeURIComponent(componentId)}/parts`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ taskId: command.taskId, partNumber: command.partNumber }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingDirectUploadPartGrant, cancelToken);
  }

  async completePublishingDirectUpload(
    componentId: string,
    command: CompletePublishingDirectUploadCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingDirectUploadState>> {
    return this.runJson<PublishingDirectUploadState>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/direct-uploads/${encodeURIComponent(componentId)}/complete`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ taskId: command.taskId }),
      timeoutMs: Math.max(this.config.timeoutMs, 30000)
    }, decodePublishingDirectUploadState, cancelToken);
  }

  /**
   * Transfers one 1 MiB / 8 MiB chunk directly to a Backend-issued presigned
   * storage URL (`PUT`). Strictly enforces `isSafeHttpUrl` and NEVER attaches
   * `Authorization` or `x-author-account` headers to external storage hosts!
   */
  async uploadDirectPartBytes(
    grantUrl: string,
    partBytes: Uint8Array,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    if (!isSafeHttpUrl(grantUrl, this.config.allowLoopbackHttp)) {
      return failResult<boolean>(0, 'UNSAFE_GRANT_URL', '直传分片地址无效，已阻止上传。');
    }
    const headers: Record<string, string> = {
      'Content-Type': 'application/octet-stream',
      'Content-Length': String(partBytes.byteLength)
    };
    // Double-check external host isolation: NEVER attach credentials to external pre-signed hosts!
    if (!isPresignedExternalUploadUrl(grantUrl, this.config.backendOrigin)) {
      // Even for same-origin loopback test grants, pre-signed PUT stays credential-free.
    }
    const res = await this.transport.send({
      method: 'PUT',
      url: grantUrl,
      headers,
      body: undefined,
      bodyBytes: partBytes,
      timeoutMs: Math.max(this.config.timeoutMs, 60000)
    }, cancelToken);
    if (res.cancelled) {
      return failResult<boolean>(0, 'CANCELLED', '上传已取消', false, true);
    }
    if (res.isNetworkError) {
      return failResult<boolean>(0, 'NETWORK_FAILURE', '分片直传中断，将自动续传。', true, false);
    }
    if (res.statusCode < 200 || res.statusCode >= 300) {
      return failResult<boolean>(res.statusCode, `HTTP_${res.statusCode}`, `分片上传失败（HTTP ${res.statusCode}）`);
    }
    return okResult<boolean>(res.statusCode, true);
  }

  // ---- 5. Submission & Authored Works (7 operations) ----

  async submitWork(
    command: WorkSubmissionCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<WorkSubmissionResult>> {
    // Strip any stray draft-only fields by re-building strict submission content.
    const strictContent = buildSubmissionContentFromDraft(command.content);
    const payload: Record<string, Object> = {
      'requestId': command.requestId,
      'holder': command.holder as Object,
      'content': strictContent as Object,
      'baseRevisionId': command.baseRevisionId as Object
    };
    if (command.threadId !== undefined && command.threadId.length > 0) {
      payload['threadId'] = command.threadId;
    }
    if (command.timelineEntryId !== undefined && command.timelineEntryId.length > 0) {
      payload['timelineEntryId'] = command.timelineEntryId;
    }
    return this.runJson<WorkSubmissionResult>({
      method: 'POST',
      url: this.apiUrl('/v1/community/publishing/submissions'),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    }, decodeWorkSubmissionResult, cancelToken);
  }

  async readWorkSubmissionReceipt(
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<WorkSubmissionReceipt>> {
    return this.runJson<WorkSubmissionReceipt>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/publishing/submissions/${encodeURIComponent(requestId)}`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeWorkSubmissionReceipt, cancelToken);
  }

  async openWorkEditDraft(
    workId: string,
    requestId: string,
    deviceClass: PublishingDeviceClass | null,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<PublishingOpenedEditDraft>> {
    return this.runJson<PublishingOpenedEditDraft>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/works/${encodeURIComponent(workId)}/draft`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId, deviceClass }),
      timeoutMs: this.config.timeoutMs
    }, decodePublishingOpenedEditDraft, cancelToken);
  }

  async readEditableWork(
    workId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<EditableWork>> {
    return this.runJson<EditableWork>({
      method: 'GET',
      url: this.apiUrl(`/v1/community/publishing/works/${encodeURIComponent(workId)}/editable`),
      headers: this.buildHeaders({}),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    }, decodeEditableWork, cancelToken);
  }

  async setWorkVisibility(
    workId: string,
    requestId: string,
    visibility: WorkVisibility,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<WorkVisibilityResult>> {
    return this.runJson<WorkVisibilityResult>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/works/${encodeURIComponent(workId)}/visibility`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId, visibility }),
      timeoutMs: this.config.timeoutMs
    }, decodeWorkVisibilityResult, cancelToken);
  }

  async setWorkTimelineEntry(
    workId: string,
    requestId: string,
    entryId: string | null,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<WorkTimelineEntryResult>> {
    return this.runJson<WorkTimelineEntryResult>({
      method: 'POST',
      url: this.apiUrl(`/v1/community/publishing/works/${encodeURIComponent(workId)}/timeline-entry`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId, entryId }),
      timeoutMs: this.config.timeoutMs
    }, decodeWorkTimelineEntryResult, cancelToken);
  }

  async deleteOwnWorkPermanently(
    workId: string,
    requestId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    return this.runJson<boolean>({
      method: 'DELETE',
      url: this.apiUrl(`/v1/community/works/${encodeURIComponent(workId)}`),
      headers: this.buildHeaders({ jsonBody: true, requireAuthorAccount: true }),
      body: JSON.stringify({ requestId }),
      timeoutMs: this.config.timeoutMs
    }, decodeDeletedResult, cancelToken);
  }
}
