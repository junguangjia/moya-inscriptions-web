import {
  API_PATHS,
  CatalogActiveFilters,
  CatalogDetail,
  CatalogFilterOptions,
  CatalogKind,
  CatalogPageResult,
  CatalogSearchResult,
  DecodeResult,
  DiscoverInterestOption,
  DiscoverItem,
  DiscoverQueueRequest,
  DiscoverQueueResponse,
  DiscoverScopedResponse,
  DiscoverTargetType,
  SessionCredential,
  decodeCatalogDetail,
  decodeCatalogListResponse,
  decodeCatalogSearchResponse,
  decodeContentCard,
  decodeDiscoverInterestOptions,
  decodeDiscoverQueueResponse,
  decodeDiscoverScopedResponse,
  decodeFilterOptions,
  parseApiErrorEnvelope,
  resolveBackendMediaUrl,
  validateCatalogSearchQuery
} from '@artvenn/core-model';
import { NetworkConfig } from '../config/RuntimeConfig';
import {
  HttpCancellationToken,
  HttpRequestSpec,
  HttpResponseData,
  HttpTransport
} from '../transport/HttpTransport';

export interface ApiCallResult<T> {
  readonly ok: boolean;
  readonly statusCode: number;
  readonly data: T | undefined;
  readonly errorCode: string | undefined;
  readonly errorMessage: string | undefined;
  readonly isNetworkError: boolean;
  readonly cancelled: boolean;
}

export interface DiscoverScopedQuery {
  readonly kind?: 'all' | 'inscription' | 'calligraphy';
  readonly pageSize?: number;
  readonly search?: string;
  readonly sequence?: string;
  readonly after?: number;
  readonly filters?: CatalogActiveFilters;
}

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

function buildQuery(pairs: string[][]): string {
  const encoded: string[] = [];
  for (let i = 0; i < pairs.length; i++) {
    encoded.push(`${encodeURIComponent(pairs[i][0])}=${encodeURIComponent(pairs[i][1])}`);
  }
  return encoded.length > 0 ? `?${encoded.join('&')}` : '';
}

function serializeFiltersParam(
  filters: CatalogActiveFilters,
  kind: 'all' | 'inscription' | 'calligraphy' | undefined
): string | undefined {
  // OpenAPI InscriptionFilters: empty filters for `all`; only `inscription` accepts nonempty `originalRegion`;
  // all five dimension arrays are required when the `filters` object is supplied.
  if (kind === 'all' || kind === undefined) {
    return undefined;
  }
  const region = kind === 'inscription' ? filters.originalRegion : [];
  const total =
    filters.dynasty.length +
    filters.textAuthor.length +
    filters.calligrapher.length +
    region.length +
    filters.script.length;
  if (total === 0) {
    return undefined;
  }
  const payload: Record<string, ReadonlyArray<string>> = {
    'dynasty': filters.dynasty.slice(0, 25),
    'textAuthor': filters.textAuthor.slice(0, 25),
    'calligrapher': filters.calligrapher.slice(0, 25),
    'originalRegion': region.slice(0, 25),
    'script': filters.script.slice(0, 25)
  };
  return JSON.stringify(payload);
}

export type SessionProvider = () => SessionCredential | undefined;

export class PublicApiClient {
  private readonly config: NetworkConfig;
  private readonly transport: HttpTransport;
  private sessionProvider: SessionProvider | undefined = undefined;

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

  getConfig(): NetworkConfig {
    return this.config;
  }

  private buildHeaders(includeJsonBody: boolean = false): Record<string, string> {
    const headers: Record<string, string> = { 'Accept': 'application/json' };
    if (includeJsonBody) {
      headers['Content-Type'] = 'application/json';
    }
    const session = this.sessionProvider !== undefined ? this.sessionProvider() : undefined;
    if (session !== undefined) {
      headers['Authorization'] = session.authorizationHeaderValue();
    }
    return headers;
  }

  /** HD6 (D25) single point for resolving any backend-returned media URL. */
  resolveMediaUrl(rawSrc: string): string | null {
    return resolveBackendMediaUrl(
      rawSrc,
      this.config.backendOrigin,
      this.config.allowLoopbackHttp
    );
  }

  /** HD12 policy & rule external browser URL on the configured Web origin. */
  buildPolicyUrl(relativePath: string): string {
    const cleanOrigin = this.config.webOrigin.endsWith('/')
      ? this.config.webOrigin.slice(0, this.config.webOrigin.length - 1)
      : this.config.webOrigin;
    const cleanPath = relativePath.startsWith('/') ? relativePath : `/${relativePath}`;
    return `${cleanOrigin}${cleanPath}`;
  }

  private apiUrl(path: string, queryPairs: string[][] = []): string {
    const origin = this.config.backendOrigin.endsWith('/')
      ? this.config.backendOrigin.slice(0, this.config.backendOrigin.length - 1)
      : this.config.backendOrigin;
    return `${origin}${path}${buildQuery(queryPairs)}`;
  }

  private async executeAndDecode<T>(
    spec: HttpRequestSpec,
    decoder: (bodyText: string) => DecodeResult<T>,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<T>> {
    const response: HttpResponseData = await this.transport.send(spec, cancelToken);
    if (response.cancelled) {
      return failCall<T>(0, 'CANCELLED', '请求已取消', false, true);
    }
    if (response.isNetworkError) {
      return failCall<T>(0, response.errorCategory ?? 'NETWORK_FAILURE', '网络连接不可用，请检查网络后重试。', true, false);
    }
    if (response.statusCode < 200 || response.statusCode >= 300) {
      const envelope = parseApiErrorEnvelope(response.bodyText);
      const code = envelope.ok && envelope.value !== undefined ? envelope.value.code : `HTTP_${response.statusCode}`;
      const message = response.statusCode === 404
        ? '未找到对应内容。'
        : response.statusCode === 409
          ? '列表状态已更新，正在刷新。'
          : '内容暂时无法加载，请稍后重试。';
      return failCall<T>(response.statusCode, code, message, false, false);
    }
    const decoded = decoder(response.bodyText);
    if (!decoded.ok || decoded.value === undefined) {
      return failCall<T>(
        response.statusCode,
        decoded.failureCategory ?? 'DECODE_ERROR',
        '返回数据格式异常，请稍后重试。',
        false,
        false
      );
    }
    return okCall<T>(response.statusCode, decoded.value);
  }

  async listCatalog(
    kind?: CatalogKind,
    page: number = 1,
    pageSize: number = 24,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<CatalogPageResult>> {
    const params: string[][] = [
      ['page', `${Math.max(1, Math.floor(page))}`],
      ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
    ];
    if (kind === 'inscription' || kind === 'calligraphy') {
      params.push(['kind', kind]);
    }
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl(API_PATHS.catalogList, params),
      headers: { 'Accept': 'application/json' },
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<CatalogPageResult>(spec, decodeCatalogListResponse, cancelToken);
  }

  async getCatalogById(
    catalogId: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<CatalogDetail>> {
    const encodedId = encodeURIComponent(catalogId.trim());
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl(`${API_PATHS.catalogList}/${encodedId}`),
      headers: { 'Accept': 'application/json' },
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<CatalogDetail>(spec, decodeCatalogDetail, cancelToken);
  }

  async searchCatalog(
    query: string,
    kind?: CatalogKind,
    page: number = 1,
    pageSize: number = 20,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<CatalogSearchResult>> {
    const check = validateCatalogSearchQuery(query);
    if (!check.valid) {
      return failCall<CatalogSearchResult>(
        0,
        check.reason ?? 'SEARCH_QUERY_INVALID',
        '请输入 1–200 字的检索词。',
        false,
        false
      );
    }
    const params: string[][] = [
      ['q', check.normalized],
      ['page', `${Math.max(1, Math.floor(page))}`],
      ['pageSize', `${Math.max(1, Math.min(50, Math.floor(pageSize)))}`]
    ];
    if (kind === 'inscription' || kind === 'calligraphy') {
      params.push(['kind', kind]);
    }
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl(API_PATHS.catalogSearch, params),
      headers: { 'Accept': 'application/json' },
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<CatalogSearchResult>(spec, decodeCatalogSearchResponse, cancelToken);
  }

  /**
   * POST /v1/community/discover/queue (d1 ranked queue).
   * - `token` is placed strictly inside the JSON body — never in URL or logs.
   * - Enforces backend schema invariant: when creating a new queue (`queue` absent),
   *   `after` MUST be 0, `passed` MUST be empty, and `token` MUST be omitted to avoid 422.
   */
  async serveDiscoverQueue(
    request: DiscoverQueueRequest,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscoverQueueResponse>> {
    const hasQueue = request.queue !== undefined && request.queue.length > 0;
    const payload: Record<string, Object> = {
      'after': hasQueue ? Math.max(0, Math.floor(request.after)) : 0,
      'pageSize': Math.max(1, Math.min(24, Math.floor(request.pageSize))),
      'passed': hasQueue ? request.passed.slice(0, 200) : []
    };
    if (hasQueue && request.queue !== undefined) {
      payload['queue'] = request.queue;
      if (request.token !== undefined && request.token.length > 0) {
        payload['token'] = request.token;
      }
    }
    if (request.personalizationOff) {
      payload['personalization'] = 'off';
    } else if (request.interests !== undefined) {
      const interestsObj: Record<string, ReadonlyArray<string>> = {};
      if (request.interests.category.length > 0) {
        interestsObj['category'] = request.interests.category.slice(0, 12);
      }
      if (request.interests.era.length > 0) {
        interestsObj['era'] = request.interests.era.slice(0, 12);
      }
      if (request.interests.script.length > 0) {
        interestsObj['script'] = request.interests.script.slice(0, 12);
      }
      if (Object.keys(interestsObj).length > 0) {
        payload['interests'] = interestsObj;
      }
    }

    const spec: HttpRequestSpec = {
      method: 'POST',
      url: this.apiUrl(API_PATHS.discoverQueue),
      headers: this.buildHeaders(true),
      body: JSON.stringify(payload),
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<DiscoverQueueResponse>(spec, decodeDiscoverQueueResponse, cancelToken);
  }

  async getDiscoverInterestOptions(
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscoverInterestOption[]>> {
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl(API_PATHS.discoverInterests),
      headers: { 'Accept': 'application/json' },
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<DiscoverInterestOption[]>(spec, decodeDiscoverInterestOptions, cancelToken);
  }

  async discoverContent(
    query: DiscoverScopedQuery,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscoverScopedResponse>> {
    const params: string[][] = [];
    if (query.kind !== undefined) {
      params.push(['kind', query.kind]);
    }
    if (query.pageSize !== undefined) {
      params.push(['pageSize', `${Math.max(1, Math.min(50, Math.floor(query.pageSize)))}`]);
    }
    if (query.search !== undefined && query.search.trim().length > 0) {
      params.push(['search', query.search.trim()]);
    }
    if (query.sequence !== undefined && query.sequence.length > 0) {
      params.push(['sequence', query.sequence]);
    }
    if (query.after !== undefined && query.after > 0) {
      params.push(['after', `${Math.floor(query.after)}`]);
    }
    if (query.filters !== undefined) {
      const serialized = serializeFiltersParam(query.filters, query.kind);
      if (serialized !== undefined) {
        params.push(['filters', serialized]);
      }
    }
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl('/v1/community/discover', params),
      headers: this.buildHeaders(false),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<DiscoverScopedResponse>(spec, decodeDiscoverScopedResponse, cancelToken);
  }

  async readContentCard(
    type: DiscoverTargetType,
    id: string,
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<DiscoverItem>> {
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl(`/v1/community/content/${type}/${encodeURIComponent(id)}/card`),
      headers: this.buildHeaders(false),
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<DiscoverItem>(spec, decodeContentCard, cancelToken);
  }

  async readFilterOptions(
    kind: 'inscription' | 'calligraphy' = 'inscription',
    cancelToken?: HttpCancellationToken
  ): Promise<ApiCallResult<CatalogFilterOptions>> {
    const spec: HttpRequestSpec = {
      method: 'GET',
      url: this.apiUrl('/v1/community/filter-options', [['kind', kind]]),
      headers: { 'Accept': 'application/json' },
      body: undefined,
      timeoutMs: this.config.timeoutMs
    };
    return this.executeAndDecode<CatalogFilterOptions>(spec, decodeFilterOptions, cancelToken);
  }

  close(): void {
    this.transport.close();
  }
}
