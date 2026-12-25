import { rcp } from '@kit.RemoteCommunicationKit';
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

    if (cancelToken !== undefined) {
      cancelToken.onCancel(() => {
        try {
          session.cancel(rcpRequest);
        } catch {
          // Request may already have finished.
        }
      });
    }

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
      return {
        statusCode: response.statusCode,
        bodyText,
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
