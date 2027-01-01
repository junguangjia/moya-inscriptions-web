import BuildProfile from 'BuildProfile';
import {
  HttpCancellationToken,
  HttpRequestSpec,
  HttpResponseData,
  HttpTransport
} from '@artvenn/core-network';
import {
  QaScenarioId,
  QaSimulatedBackend
} from '@artvenn/feature-qa';

/**
 * Debug-only switchable HTTP transport adapter:
 * - In Release builds (`isDebugBuild === false`) or when `getScenario()` returns
 *   `'live_backend'`, forwards 100% verbatim to `liveTransport` with zero interception.
 * - When an offline Debug QA scenario (`'visual'`, `'small_populated'`, `'empty'`,
 *   `'unavailable'`, `'unexpected_error'`) is active, delegates `/v1/**` and synthetic
 *   presigned PUT requests to `QaSimulatedBackend`.
 */
export class QaSwitchableHttpTransport implements HttpTransport {
  private readonly liveTransport: HttpTransport;
  private readonly qaBackend: QaSimulatedBackend;
  private readonly getScenario: () => QaScenarioId;
  private readonly isDebugBuild: boolean;

  constructor(
    liveTransport: HttpTransport,
    qaBackend: QaSimulatedBackend,
    getScenario: () => QaScenarioId,
    isDebugBuild: boolean = BuildProfile.DEBUG
  ) {
    this.liveTransport = liveTransport;
    this.qaBackend = qaBackend;
    this.getScenario = getScenario;
    this.isDebugBuild = isDebugBuild;
  }

  async send(
    request: HttpRequestSpec,
    cancelToken?: HttpCancellationToken
  ): Promise<HttpResponseData> {
    if (!this.isDebugBuild) {
      return this.liveTransport.send(request, cancelToken);
    }
    const scenario = this.getScenario();
    if (scenario === 'live_backend') {
      return this.liveTransport.send(request, cancelToken);
    }
    if (cancelToken !== undefined && cancelToken.isCancelled()) {
      return {
        statusCode: 0,
        bodyText: '',
        isNetworkError: false,
        cancelled: true,
        errorCategory: 'CANCELLED'
      };
    }
    const simulated = this.qaBackend.handleRequest(
      scenario,
      {
        method: request.method,
        url: request.url,
        headers: request.headers,
        body: request.body,
        bodyBytesLength: request.bodyBytes !== undefined ? request.bodyBytes.byteLength : 0
      },
      this.isDebugBuild
    );
    if (simulated === undefined) {
      return this.liveTransport.send(request, cancelToken);
    }
    return {
      statusCode: simulated.statusCode,
      bodyText: simulated.bodyText,
      isNetworkError: simulated.isNetworkError,
      cancelled: false,
      errorCategory: simulated.errorCategory,
      etag: simulated.etag
    };
  }

  async openEventStream(
    request: HttpRequestSpec,
    onChunk: (chunkText: string) => void,
    cancelToken?: HttpCancellationToken
  ): Promise<HttpResponseData> {
    if (!this.isDebugBuild || this.getScenario() === 'live_backend') {
      if (this.liveTransport.openEventStream !== undefined) {
        return this.liveTransport.openEventStream(request, onChunk, cancelToken);
      }
      return this.liveTransport.send(request, cancelToken);
    }
    const res = await this.send(request, cancelToken);
    if (!res.cancelled && !res.isNetworkError && res.statusCode >= 200 && res.statusCode < 300 && res.bodyText.length > 0) {
      onChunk(res.bodyText);
    }
    return res;
  }

  close(): void {
    this.liveTransport.close();
  }
}
