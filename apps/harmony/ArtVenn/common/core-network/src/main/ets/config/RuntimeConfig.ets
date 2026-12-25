import { isSafeHttpUrl } from '@artvenn/core-model';

export type RuntimeEnvironment = 'development' | 'production';

export interface NetworkConfig {
  readonly environment: RuntimeEnvironment;
  readonly backendOrigin: string;
  readonly mediaOrigin: string;
  readonly webOrigin: string;
  readonly allowLoopbackHttp: boolean;
  readonly timeoutMs: number;
}

/**
 * Default Development loopback origins forwarded through `hdc rport`:
 * - 3001: Public API Backend
 * - 3002: Admin-origin Development media
 * - 3000: Web origin (policy and rule links per HD12)
 */
export const DEFAULT_DEV_NETWORK_CONFIG: NetworkConfig = {
  environment: 'development',
  backendOrigin: 'http://127.0.0.1:3001',
  mediaOrigin: 'http://127.0.0.1:3002',
  webOrigin: 'http://127.0.0.1:3000',
  allowLoopbackHttp: true,
  timeoutMs: 15000
};

/**
 * Production configuration enforces HTTPS-only origins and never commits
 * real Production hosts into source (S1 owns production ingress).
 */
export function createProductionNetworkConfig(
  backendOrigin: string,
  webOrigin: string,
  mediaOrigin?: string
): NetworkConfig {
  if (!isSafeHttpUrl(backendOrigin, false) || !isSafeHttpUrl(webOrigin, false)) {
    throw new Error('PRODUCTION_REQUIRES_HTTPS_ORIGINS');
  }
  const resolvedMedia = mediaOrigin ?? backendOrigin;
  if (!isSafeHttpUrl(resolvedMedia, false)) {
    throw new Error('PRODUCTION_MEDIA_REQUIRES_HTTPS');
  }
  return {
    environment: 'production',
    backendOrigin,
    mediaOrigin: resolvedMedia,
    webOrigin,
    allowLoopbackHttp: false,
    timeoutMs: 15000
  };
}
