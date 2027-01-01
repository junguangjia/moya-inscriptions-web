import { HttpMethod } from '@artvenn/core-model';

export interface HttpRequestSpec {
  readonly method: HttpMethod;
  readonly url: string;
  readonly headers: Record<string, string>;
  readonly body: string | undefined;
  readonly bodyBytes?: Uint8Array;
  readonly timeoutMs: number;
}

export interface HttpResponseData {
  readonly statusCode: number;
  readonly bodyText: string;
  readonly isNetworkError: boolean;
  readonly cancelled: boolean;
  readonly errorCategory: string | undefined;
  readonly etag?: string;
}

export class HttpCancellationToken {
  private cancelledFlag: boolean = false;
  private listeners: Array<() => void> = [];

  isCancelled(): boolean {
    return this.cancelledFlag;
  }

  onCancel(listener: () => void): () => void {
    if (this.cancelledFlag) {
      listener();
      return () => {};
    }
    this.listeners.push(listener);
    return () => {
      const idx = this.listeners.indexOf(listener);
      if (idx >= 0) {
        this.listeners.splice(idx, 1);
      }
    };
  }

  cancel(): void {
    if (this.cancelledFlag) {
      return;
    }
    this.cancelledFlag = true;
    const copy = this.listeners.slice();
    this.listeners = [];
    for (let i = 0; i < copy.length; i++) {
      copy[i]();
    }
  }
}

export interface HttpTransport {
  send(request: HttpRequestSpec, cancelToken?: HttpCancellationToken): Promise<HttpResponseData>;
  openEventStream?(
    request: HttpRequestSpec,
    onChunk: (chunkText: string) => void,
    cancelToken?: HttpCancellationToken
  ): Promise<HttpResponseData>;
  close(): void;
}

export interface MockTransportRoute {
  readonly method: HttpMethod;
  readonly urlPrefix: string;
  readonly statusCode: number;
  readonly bodyText: string;
  readonly isNetworkError?: boolean;
  readonly once?: boolean;
  readonly etag?: string;
}

/** Deterministic in-memory transport for Hypium unit tests (zero sockets). */
export class InMemoryMockTransport implements HttpTransport {
  readonly recordedRequests: HttpRequestSpec[] = [];
  readonly recordedCancelTokens: Array<HttpCancellationToken | undefined> = [];
  private readonly routes: MockTransportRoute[] = [];

  registerRoute(route: MockTransportRoute): void {
    this.routes.push(route);
  }

  clearRoutes(): void {
    this.routes.length = 0;
  }

  async send(
    request: HttpRequestSpec,
    cancelToken?: HttpCancellationToken
  ): Promise<HttpResponseData> {
    if (cancelToken !== undefined && cancelToken.isCancelled()) {
      return {
        statusCode: 0,
        bodyText: '',
        isNetworkError: false,
        cancelled: true,
        errorCategory: 'CANCELLED'
      };
    }
    this.recordedRequests.push(request);
    this.recordedCancelTokens.push(cancelToken);
    for (let i = 0; i < this.routes.length; i++) {
      const route = this.routes[i];
      if (route.method === request.method && request.url.startsWith(route.urlPrefix)) {
        if (route.once === true) {
          this.routes.splice(i, 1);
        }
        return {
          statusCode: route.statusCode,
          bodyText: route.bodyText,
          isNetworkError: route.isNetworkError === true,
          cancelled: false,
          errorCategory: route.isNetworkError === true ? 'NETWORK_UNAVAILABLE' : undefined,
          etag: route.etag
        };
      }
    }
    return {
      statusCode: 404,
      bodyText: '{"error":{"code":"NOT_FOUND","message":"unmatched mock route"}}',
      isNetworkError: false,
      cancelled: false,
      errorCategory: 'NOT_FOUND'
    };
  }

  async openEventStream(
    request: HttpRequestSpec,
    onChunk: (chunkText: string) => void,
    cancelToken?: HttpCancellationToken
  ): Promise<HttpResponseData> {
    const res = await this.send(request, cancelToken);
    if (!res.cancelled && !res.isNetworkError && res.statusCode >= 200 && res.statusCode < 300 && res.bodyText.length > 0) {
      onChunk(res.bodyText);
    }
    return res;
  }

  close(): void {
    // Nothing to release in mock transport.
  }
}
