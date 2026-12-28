import {
  ArticleCollectionDetail,
  ArticleCollectionPage,
  ArticleDetail,
  ArticlePage,
  ArticlePresentation,
  AuthorWorksPage,
  CatalogZoomBlocks,
  ContentTimelineEntryPayload,
  DecodeResult,
  DiscoverTargetType,
  TimelineManifest,
  TimelinePartPayload,
  TimelinePayload,
  TimelinePostCounts,
  decodeArticleCollectionDetail,
  decodeArticleCollectionPage,
  decodeArticleDetail,
  decodeArticlePage,
  decodeAuthorWorksPage,
  decodeCatalogZoomBlocks,
  decodeContentTimelineEntry,
  decodeTimeline,
  decodeTimelineManifest,
  decodeTimelinePart,
  decodeTimelinePostCounts,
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

export interface ConditionalReadResult<T> {
  readonly notModified: boolean;
  readonly etag: string | undefined;
  readonly payload: T | undefined;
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
 * H5 API client covering all 11 Timeline (#537 fast-load + posts),
 * Published Editorial Articles & Collections, and Catalog 1024 px Deep-Zoom operations.
 */
export class TimelineEditorialClient {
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

  getConfig(): NetworkConfig {
    return this.config;
  }

  private buildHeaders(includeSession: boolean, ifNoneMatch?: string): Record<string, string> {
    const headers: Record<string, string> = {
      'Accept': 'application/json'
    };
    if (includeSession) {
      const session = this.sessionProvider();
      if (session !== undefined) {
        headers['Authorization'] = session.authorizationHeaderValue();
      }
    }
    if (ifNoneMatch !== undefined && ifNoneMatch.length > 0) {
      headers['If-None-Match'] = ifNoneMatch;
    }
    return headers;
  }

  private apiUrl(pathWithQuery: string): string {
    const base = this.config.backendOrigin.endsWith('/')
      ? this.config.backendOrigin.slice(0, -1)
      : this.config.backendOrigin;
    return `${base}${pathWithQuery}`;
  }

  private async getJson<T>(
    pathWithQuery: string,
    includeSession: boolean,
    decoder: (raw: string) => DecodeResult<T>,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<T>> {
    const req: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl(pathWithQuery),
      headers: this.buildHeaders(includeSession),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    const res: HttpResponseData = await this.transport.send(req, cancelToken);
    if (res.cancelled) {
      return failResult(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (res.isNetworkError) {
      return failResult(0, res.errorCategory ?? 'NETWORK_FAILURE', '网络连接异常，请稍后重试。', true, false);
    }
    if (res.statusCode < 200 || res.statusCode >= 300) {
      const env = parseApiErrorEnvelope(res.bodyText);
      return failResult(
        res.statusCode,
        env.value?.code ?? `HTTP_${res.statusCode}`,
        env.value?.message ?? '服务暂时不可用，请稍后重试。'
      );
    }
    const decoded = decoder(res.bodyText);
    if (!decoded.ok || decoded.value === undefined) {
      return failResult(res.statusCode, decoded.failureCategory ?? 'DECODE_ERROR', '数据格式异常。');
    }
    return okResult(res.statusCode, decoded.value);
  }

  private async getConditionalJson<T>(
    path: string,
    ifNoneMatch: string | undefined,
    decoder: (raw: string) => DecodeResult<T>,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ConditionalReadResult<T>>> {
    const req: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl(path),
      headers: this.buildHeaders(true, ifNoneMatch),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    const res: HttpResponseData = await this.transport.send(req, cancelToken);
    if (res.cancelled) {
      return failResult(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (res.isNetworkError) {
      return failResult(0, res.errorCategory ?? 'NETWORK_FAILURE', '网络连接异常，请稍后重试。', true, false);
    }
    if (res.statusCode === 304) {
      const notMod: ConditionalReadResult<T> = {
        notModified: true,
        etag: res.etag ?? ifNoneMatch,
        payload: undefined
      };
      return okResult(304, notMod);
    }
    if (res.statusCode < 200 || res.statusCode >= 300) {
      const env = parseApiErrorEnvelope(res.bodyText);
      return failResult(
        res.statusCode,
        env.value?.code ?? `HTTP_${res.statusCode}`,
        env.value?.message ?? '时间轴暂时无法载入。'
      );
    }
    const decoded = decoder(res.bodyText);
    if (!decoded.ok || decoded.value === undefined) {
      return failResult(res.statusCode, decoded.failureCategory ?? 'DECODE_ERROR', '时间轴数据格式异常。');
    }
    const fresh: ConditionalReadResult<T> = {
      notModified: false,
      etag: res.etag,
      payload: decoded.value
    };
    return okResult(res.statusCode, fresh);
  }

  // 1. GET /v1/community/timeline
  readTimeline(
    ifNoneMatch?: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ConditionalReadResult<TimelinePayload>>> {
    return this.getConditionalJson('/v1/community/timeline', ifNoneMatch, decodeTimeline, cancelToken);
  }

  // 2. GET /v1/community/timeline/manifest
  readTimelineManifest(
    ifNoneMatch?: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ConditionalReadResult<TimelineManifest>>> {
    return this.getConditionalJson('/v1/community/timeline/manifest', ifNoneMatch, decodeTimelineManifest, cancelToken);
  }

  // 3. GET /v1/community/timeline/parts/{partId}
  readTimelinePart(
    partId: string,
    ifNoneMatch?: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ConditionalReadResult<TimelinePartPayload>>> {
    return this.getConditionalJson(
      `/v1/community/timeline/parts/${encodeURIComponent(partId)}`,
      ifNoneMatch,
      decodeTimelinePart,
      cancelToken
    );
  }

  // 4. GET /v1/community/timeline/post-counts
  readTimelinePostCounts(cancelToken?: HttpCancellationToken): Promise<ApiCallResult<TimelinePostCounts>> {
    return this.getJson('/v1/community/timeline/post-counts', true, decodeTimelinePostCounts, cancelToken);
  }

  // 5. GET /v1/community/timeline/{entryId}/posts
  readTimelineEntryPosts(
    entryId: string,
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<AuthorWorksPage>> {
    const safePage = Math.max(1, Math.floor(page));
    const safeSize = Math.max(1, Math.min(50, Math.floor(pageSize)));
    return this.getJson(
      `/v1/community/timeline/${encodeURIComponent(entryId)}/posts?page=${safePage}&pageSize=${safeSize}`,
      true,
      decodeAuthorWorksPage,
      cancelToken
    );
  }

  // 6. GET /v1/community/content/{type}/{id}/timeline-entry
  readContentTimelineEntry(
    type: DiscoverTargetType,
    id: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ContentTimelineEntryPayload>> {
    return this.getJson(
      `/v1/community/content/${encodeURIComponent(type)}/${encodeURIComponent(id)}/timeline-entry`,
      true,
      decodeContentTimelineEntry,
      cancelToken
    );
  }

  // 7. GET /v1/community/editorial/articles
  listPublishedArticles(
    page: number = 1,
    pageSize: number = 12,
    presentation?: ArticlePresentation,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticlePage>> {
    const safePage = Math.max(1, Math.floor(page));
    const safeSize = Math.max(1, Math.min(50, Math.floor(pageSize)));
    let query = `page=${safePage}&pageSize=${safeSize}`;
    if (presentation !== undefined) {
      query += `&presentation=${encodeURIComponent(presentation)}`;
    }
    return this.getJson(`/v1/community/editorial/articles?${query}`, true, decodeArticlePage, cancelToken);
  }

  // 8. GET /v1/community/editorial/articles/{articleId}
  readPublishedArticle(
    articleId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleDetail>> {
    return this.getJson(
      `/v1/community/editorial/articles/${encodeURIComponent(articleId)}`,
      true,
      decodeArticleDetail,
      cancelToken
    );
  }

  // 9. GET /v1/community/editorial/collections
  listPublishedArticleCollections(
    page: number = 1,
    pageSize: number = 12,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleCollectionPage>> {
    const safePage = Math.max(1, Math.floor(page));
    const safeSize = Math.max(1, Math.min(50, Math.floor(pageSize)));
    return this.getJson(
      `/v1/community/editorial/collections?page=${safePage}&pageSize=${safeSize}`,
      true,
      decodeArticleCollectionPage,
      cancelToken
    );
  }

  // 10. GET /v1/community/editorial/collections/{collectionId}
  readPublishedArticleCollection(
    collectionId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<ArticleCollectionDetail>> {
    return this.getJson(
      `/v1/community/editorial/collections/${encodeURIComponent(collectionId)}`,
      true,
      decodeArticleCollectionDetail,
      cancelToken
    );
  }

  // 11. GET /v1/catalog/{catalogId}/media/{mediaId}/zoom-blocks
  getCatalogMediaZoomBlocks(
    catalogId: string,
    mediaId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<CatalogZoomBlocks>> {
    return this.getJson(
      `/v1/catalog/${encodeURIComponent(catalogId)}/media/${encodeURIComponent(mediaId)}/zoom-blocks`,
      true,
      decodeCatalogZoomBlocks,
      cancelToken
    );
  }
}
