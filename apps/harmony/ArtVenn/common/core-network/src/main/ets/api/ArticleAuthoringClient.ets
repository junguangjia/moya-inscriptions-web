import {
  ArticleApprovalCandidate,
  ArticleApprovalResult,
  ArticleApprovalReview,
  ArticleAuthoringConnections,
  ArticleBlockEditsCommand,
  ArticleCandidateApprovalSubmission,
  ArticleCandidateCommand,
  ArticleConsentDecision,
  ArticleConsentReview,
  ArticleDraft,
  ArticleDraftDeletionResult,
  ArticleDraftPage,
  ArticleOwnMediaPage,
  ArticlePreview,
  ArticlePublishResult,
  ArticleValidationResult,
  CreateArticleAuthoringGrantCommand,
  CreateArticleDraftCommand,
  DecodeResult,
  DeleteArticleDraftCommand,
  HttpMethod,
  RevokeArticleAuthoringGrantCommand,
  UpdateArticleDraftCommand,
  X_AUTHOR_ACCOUNT_HEADER,
  decodeArticleApprovalResult,
  decodeArticleApprovalReview,
  decodeArticleAuthoringConnections,
  decodeArticleConsentDecision,
  decodeArticleConsentReview,
  decodeArticleDraft,
  decodeArticleDraftDeletionResult,
  decodeArticleDraftPage,
  decodeArticleOwnMediaPage,
  decodeArticlePreview,
  decodeArticlePublishResult,
  decodeArticleValidationResult,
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

function okCall<T>(statusCode: number, data: T): ApiCallResult<T> {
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

function failCall<T>(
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
 * H6 Article Authoring & Agent OAuth client implementing all 18 Public APIs
 * under `/v1/community/article-authoring/**`.
 * Every operation fails closed without a signed-in `SessionCredential` and
 * attaches both `Authorization: Bearer` and `x-author-account` headers.
 */
export class ArticleAuthoringClient {
  private readonly config: NetworkConfig;
  private readonly transport: HttpTransport;
  private readonly sessionProvider: SessionProvider;

  constructor(
    config: NetworkConfig,
    transport: HttpTransport,
    sessionProvider: SessionProvider = () => undefined
  ) {
    this.config = config;
    this.transport = transport;
    this.sessionProvider = sessionProvider;
  }

  private buildAuthorizedHeaders(hasJsonBody: boolean): Record<string, string> | undefined {
    const session = this.sessionProvider();
    if (session === undefined) {
      return undefined;
    }
    const headers: Record<string, string> = {
      'Accept': 'application/json',
      'Authorization': session.authorizationHeaderValue()
    };
    headers[X_AUTHOR_ACCOUNT_HEADER] = session.accountId;
    if (hasJsonBody) {
      headers['Content-Type'] = 'application/json';
    }
    return headers;
  }

  private apiUrl(pathWithQuery: string): string {
    const base = this.config.backendOrigin.endsWith('/')
      ? this.config.backendOrigin.slice(0, -1)
      : this.config.backendOrigin;
    return `${base}${pathWithQuery}`;
  }

  private async requestJson<T>(
    method: HttpMethod,
    pathWithQuery: string,
    bodyJson: string | undefined,
    decoder: (raw: string) => DecodeResult<T>,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<T>> {
    const headers = this.buildAuthorizedHeaders(bodyJson !== undefined);
    if (headers === undefined) {
      return failCall(401, 'UNAUTHENTICATED', '请先登录后再进行专题写作或授权操作。');
    }
    const req: HttpRequestSpec = {
      method,
      url: this.apiUrl(pathWithQuery),
      headers,
      body: bodyJson,
      timeoutMs: this.config.timeoutMs
    };
    const res: HttpResponseData = await this.transport.send(req, cancelToken);
    if (res.cancelled) {
      return failCall(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (res.isNetworkError) {
      return failCall(0, res.errorCategory ?? 'NETWORK_FAILURE', '网络连接异常，请稍后重试。', true, false);
    }
    if (res.statusCode < 200 || res.statusCode >= 300) {
      const env = parseApiErrorEnvelope(res.bodyText);
      return failCall(
        res.statusCode,
        env.value?.code ?? `HTTP_${res.statusCode}`,
        env.value?.message ?? '操作暂时失败，请稍后重试。'
      );
    }
    const decoded = decoder(res.bodyText);
    if (!decoded.ok || decoded.value === undefined) {
      return failCall(res.statusCode, decoded.failureCategory ?? 'DECODE_ERROR', '响应数据格式异常。');
    }
    return okCall(res.statusCode, decoded.value);
  }

  private async requestNoContent(
    method: HttpMethod,
    pathWithQuery: string,
    bodyJson: string | undefined,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    const headers = this.buildAuthorizedHeaders(bodyJson !== undefined);
    if (headers === undefined) {
      return failCall(401, 'UNAUTHENTICATED', '请先登录后再操作。');
    }
    const req: HttpRequestSpec = {
      method,
      url: this.apiUrl(pathWithQuery),
      headers,
      body: bodyJson,
      timeoutMs: this.config.timeoutMs
    };
    const res: HttpResponseData = await this.transport.send(req, cancelToken);
    if (res.cancelled) {
      return failCall(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (res.isNetworkError) {
      return failCall(0, res.errorCategory ?? 'NETWORK_FAILURE', '网络连接异常，请稍后重试。', true, false);
    }
    if (res.statusCode < 200 || res.statusCode >= 300) {
      const env = parseApiErrorEnvelope(res.bodyText);
      return failCall(
        res.statusCode,
        env.value?.code ?? `HTTP_${res.statusCode}`,
        env.value?.message ?? '撤销操作失败，请稍后重试。'
      );
    }
    return okCall(res.statusCode, true);
  }

  // 1. GET /v1/community/article-authoring
  listOwnedArticleDrafts(
    cursor?: string,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDraftPage>> {
    const safeSize = Math.max(1, Math.min(50, Math.floor(pageSize)));
    let query = `pageSize=${safeSize}`;
    if (cursor !== undefined && cursor.length > 0) {
      query += `&cursor=${encodeURIComponent(cursor)}`;
    }
    return this.requestJson('GET', `/v1/community/article-authoring?${query}`, undefined, decodeArticleDraftPage, cancelToken);
  }

  // 2. POST /v1/community/article-authoring
  createOwnedArticleDraft(
    command: CreateArticleDraftCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDraft>> {
    return this.requestJson('POST', '/v1/community/article-authoring', JSON.stringify(command), decodeArticleDraft, cancelToken);
  }

  // 3. GET /v1/community/article-authoring/{articleId}
  readOwnedArticleDraft(
    articleId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDraft>> {
    return this.requestJson(
      'GET',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}`,
      undefined,
      decodeArticleDraft,
      cancelToken
    );
  }

  // 4. PUT /v1/community/article-authoring/{articleId}
  saveOwnedArticleDraft(
    articleId: string,
    command: UpdateArticleDraftCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDraft>> {
    return this.requestJson(
      'PUT',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}`,
      JSON.stringify(command),
      decodeArticleDraft,
      cancelToken
    );
  }

  // 5. DELETE /v1/community/article-authoring/{articleId}
  deleteOwnedArticleDraft(
    articleId: string,
    command: DeleteArticleDraftCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDraftDeletionResult>> {
    return this.requestJson(
      'DELETE',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}`,
      JSON.stringify(command),
      decodeArticleDraftDeletionResult,
      cancelToken
    );
  }

  // 6. POST /v1/community/article-authoring/{articleId}/blocks
  editOwnedArticleBlocks(
    articleId: string,
    command: ArticleBlockEditsCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDraft>> {
    return this.requestJson(
      'POST',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}/blocks`,
      JSON.stringify(command),
      decodeArticleDraft,
      cancelToken
    );
  }

  // 7. POST /v1/community/article-authoring/{articleId}/validate
  validateOwnedArticleCandidate(
    articleId: string,
    command: ArticleCandidateCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleValidationResult>> {
    return this.requestJson(
      'POST',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}/validate`,
      JSON.stringify(command),
      decodeArticleValidationResult,
      cancelToken
    );
  }

  // 8. POST /v1/community/article-authoring/{articleId}/preview
  previewOwnedArticleCandidate(
    articleId: string,
    command: ArticleCandidateCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticlePreview>> {
    return this.requestJson(
      'POST',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}/preview`,
      JSON.stringify(command),
      decodeArticlePreview,
      cancelToken
    );
  }

  // 9. POST /v1/community/article-authoring/{articleId}/publish
  publishOwnedArticleCandidate(
    articleId: string,
    command: ArticleCandidateCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticlePublishResult>> {
    return this.requestJson(
      'POST',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}/publish`,
      JSON.stringify(command),
      decodeArticlePublishResult,
      cancelToken
    );
  }

  // 10. POST /v1/community/article-authoring/{articleId}/withdraw
  withdrawOwnedArticle(
    articleId: string,
    command: ArticleCandidateCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDraft>> {
    return this.requestJson(
      'POST',
      `/v1/community/article-authoring/${encodeURIComponent(articleId)}/withdraw`,
      JSON.stringify(command),
      decodeArticleDraft,
      cancelToken
    );
  }

  // 11. GET /v1/community/article-authoring/media
  listOwnReadyArticleMedia(
    cursor?: string,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleOwnMediaPage>> {
    const safeSize = Math.max(1, Math.min(50, Math.floor(pageSize)));
    let query = `pageSize=${safeSize}`;
    if (cursor !== undefined && cursor.length > 0) {
      query += `&cursor=${encodeURIComponent(cursor)}`;
    }
    return this.requestJson('GET', `/v1/community/article-authoring/media?${query}`, undefined, decodeArticleOwnMediaPage, cancelToken);
  }

  // 12. GET /v1/community/article-authoring/connections
  listOwnArticleAgentConnections(
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleAuthoringConnections>> {
    return this.requestJson(
      'GET',
      '/v1/community/article-authoring/connections',
      undefined,
      decodeArticleAuthoringConnections,
      cancelToken
    );
  }

  // 13. POST /v1/community/article-authoring/connections/{connectionId}/revoke
  revokeOwnArticleAgentConnection(
    connectionId: string,
    command: RevokeArticleAuthoringGrantCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<boolean>> {
    return this.requestNoContent(
      'POST',
      `/v1/community/article-authoring/connections/${encodeURIComponent(connectionId)}/revoke`,
      JSON.stringify(command),
      cancelToken
    );
  }

  // 14. GET /v1/community/article-authoring/consents/{uid}
  reviewOwnArticleAgentConsent(
    uid: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleConsentReview>> {
    return this.requestJson(
      'GET',
      `/v1/community/article-authoring/consents/${encodeURIComponent(uid)}`,
      undefined,
      decodeArticleConsentReview,
      cancelToken
    );
  }

  // 15. POST /v1/community/article-authoring/consents/{uid}/approve
  approveOwnArticleAgentConsent(
    uid: string,
    command: CreateArticleAuthoringGrantCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleConsentDecision>> {
    return this.requestJson(
      'POST',
      `/v1/community/article-authoring/consents/${encodeURIComponent(uid)}/approve`,
      JSON.stringify(command),
      decodeArticleConsentDecision,
      cancelToken
    );
  }

  // 16. POST /v1/community/article-authoring/consents/{uid}/deny
  denyOwnArticleAgentConsent(
    uid: string,
    command: CreateArticleAuthoringGrantCommand,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleConsentDecision>> {
    return this.requestJson(
      'POST',
      `/v1/community/article-authoring/consents/${encodeURIComponent(uid)}/deny`,
      JSON.stringify(command),
      decodeArticleConsentDecision,
      cancelToken
    );
  }

  // 17. POST /v1/community/article-authoring/approvals/review
  reviewOwnArticleAgentCandidate(
    candidate: ArticleApprovalCandidate,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleApprovalReview>> {
    return this.requestJson(
      'POST',
      '/v1/community/article-authoring/approvals/review',
      JSON.stringify(candidate),
      decodeArticleApprovalReview,
      cancelToken
    );
  }

  // 18. POST /v1/community/article-authoring/approvals
  approveOwnArticleAgentCandidate(
    submission: ArticleCandidateApprovalSubmission,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleApprovalResult>> {
    return this.requestJson(
      'POST',
      '/v1/community/article-authoring/approvals',
      JSON.stringify(submission),
      decodeArticleApprovalResult,
      cancelToken
    );
  }
}
