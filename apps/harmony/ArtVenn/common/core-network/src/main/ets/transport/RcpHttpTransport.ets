import { rcp } from '@kit.RemoteCommunicationKit';
import { util } from '@kit.ArkTS';
import { HttpCancellationToken, HttpRequestSpec, HttpResponseData, HttpTransport } from './HttpTransport';

/**
 * Single shared `@kit.RemoteCommunicationKit` (`rcp.Session`) connection pool.
 * Lazily created on first request so HP5 startup isolation runs zero network
 * initialization before the first cached frame paints.
 */
export class RcpHttpTransport implements HttpTransport {
  private session: rcp.Session | undefined = undefined;
  private closed: boolean = false;

  private ensureSession(timeoutMs: number): rcp.Session | undefined {
    if (this.closed) {
      return undefined;
    }
    if (this.session === undefined) {
      const config: rcp.SessionConfiguration = {
        requestConfiguration: {
          transfer: {
            timeout: {
              connectMs: Math.min(timeoutMs, 10000),
              transferMs: timeoutMs
            }
          }
        }
      };
      try {
        this.session = rcp.createSession(config);
      } catch {
        return undefined;
      }
    }
    return this.session;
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

    const session = this.ensureSession(request.timeoutMs);
    if (session === undefined) {
      return {
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        cancelled: false,
        errorCategory: 'SESSION_UNAVAILABLE'
      };
    }
    const rcpHeaders: rcp.RequestHeaders = {};
    const keys = Object.keys(request.headers);
    for (let i = 0; i < keys.length; i++) {
      const k = keys[i];
      rcpHeaders[k] = request.headers[k];
    }

    const payloadContent: rcp.RequestContent | undefined = request.bodyBytes !== undefined
      ? request.bodyBytes.buffer.slice(
          request.bodyBytes.byteOffset,
          request.bodyBytes.byteOffset + request.bodyBytes.byteLength
        )
      : request.body;

    const rcpRequest = new rcp.Request(
      request.url,
      request.method,
      rcpHeaders,
      payloadContent
    );
    rcpRequest.configuration = {
      transfer: {
        timeout: {
          connectMs: Math.min(request.timeoutMs, 10000),
          transferMs: request.timeoutMs
        }
      }
    };

    const unsubCancel = cancelToken !== undefined
      ? cancelToken.onCancel(() => {
          try {
            session.cancel(rcpRequest);
          } catch {
            // Request may already have finished.
          }
        })
      : undefined;

    try {
      const response: rcp.Response = await session.fetch(rcpRequest);
      if (cancelToken !== undefined && cancelToken.isCancelled()) {
        return {
          statusCode: 0,
          bodyText: '',
          isNetworkError: false,
          cancelled: true,
          errorCategory: 'CANCELLED'
        };
      }
      const bodyText = response.toString() ?? '';
      let etagHeader: string | undefined = undefined;
      const rawHeaders = response.headers;
      if (rawHeaders !== undefined) {
        const rawEtag = rawHeaders['etag'] ?? rawHeaders['ETag'];
        if (typeof rawEtag === 'string' && rawEtag.length > 0) {
          etagHeader = rawEtag;
        } else if (Array.isArray(rawEtag) && rawEtag.length > 0 && typeof rawEtag[0] === 'string') {
          etagHeader = rawEtag[0] as string;
        }
      }
      return {
        statusCode: response.statusCode,
        bodyText,
        isNetworkError: false,
        cancelled: false,
        errorCategory: undefined,
        etag: etagHeader
      };
    } catch {
      if (cancelToken !== undefined && cancelToken.isCancelled()) {
        return {
          statusCode: 0,
          bodyText: '',
          isNetworkError: false,
          cancelled: true,
          errorCategory: 'CANCELLED'
        };
      }
      return {
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        cancelled: false,
        errorCategory: 'NETWORK_FAILURE'
      };
    } finally {
      if (unsubCancel !== undefined) {
        unsubCancel();
      }
    }
  }

  /**
   * Opens a long-lived incremental HTTP SSE stream using `@kit.RemoteCommunicationKit`
   * `httpEventsHandler.onDataReceive` with `transferMs: 0` (no finite transfer timeout)
   * so flushed SSE frames fire `onChunk` live without awaiting response EOF.
   */
  async openEventStream(
    request: HttpRequestSpec,
    onChunk: (chunkText: string) => void,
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
    const session = this.ensureSession(request.timeoutMs);
    if (session === undefined) {
      return {
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        cancelled: false,
        errorCategory: 'SESSION_UNAVAILABLE'
      };
    }
    const rcpHeaders: rcp.RequestHeaders = {};
    const keys = Object.keys(request.headers);
    for (let i = 0; i < keys.length; i++) {
      rcpHeaders[keys[i]] = request.headers[keys[i]];
    }
    const decoder = util.TextDecoder.create('utf-8');
    const rcpRequest = new rcp.Request(request.url, request.method, rcpHeaders, request.body);
    rcpRequest.configuration = {
      transfer: {
        timeout: {
          connectMs: Math.min(request.timeoutMs, 10000),
          transferMs: 0
        }
      },
      tracing: {
        httpEventsHandler: {
          onDataReceive: (incomingData: ArrayBuffer): void => {
            if (cancelToken !== undefined && cancelToken.isCancelled()) {
              return;
            }
            const text = decoder.decodeToString(new Uint8Array(incomingData), { stream: true });
            if (text.length > 0) {
              onChunk(text);
            }
          }
        }
      }
    };

    const unsubCancel = cancelToken !== undefined
      ? cancelToken.onCancel(() => {
          try {
            session.cancel(rcpRequest);
          } catch {
            // Stream may already have closed.
          }
        })
      : undefined;

    try {
      const response: rcp.Response = await session.fetch(rcpRequest);
      if (cancelToken !== undefined && cancelToken.isCancelled()) {
        return {
          statusCode: 0,
          bodyText: '',
          isNetworkError: false,
          cancelled: true,
          errorCategory: 'CANCELLED'
        };
      }
      return {
        statusCode: response.statusCode,
        bodyText: '',
        isNetworkError: false,
        cancelled: false,
        errorCategory: undefined
      };
    } catch {
      if (cancelToken !== undefined && cancelToken.isCancelled()) {
        return {
          statusCode: 0,
          bodyText: '',
          isNetworkError: false,
          cancelled: true,
          errorCategory: 'CANCELLED'
        };
      }
      return {
        statusCode: 0,
        bodyText: '',
        isNetworkError: true,
        cancelled: false,
        errorCategory: 'NETWORK_FAILURE'
      };
    } finally {
      if (unsubCancel !== undefined) {
        unsubCancel();
      }
    }
  }

  close(): void {
    this.closed = true;
    if (this.session !== undefined) {
      try {
        this.session.close();
      } catch {
        // Ignore teardown errors.
      }
      this.session = undefined;
    }
  }
}
