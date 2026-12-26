import { isSafeExternalLinkUrl } from '../url/UrlBoundary';
import { AppDeepLinkRoute, parseAppDeepLink } from './AppLinkRouter';

export type IncomingLinkDisposition =
  | 'in_app_scheme'
  | 'in_app_configured_origin'
  | 'in_app_unverified_origin'
  | 'external_browser_fallback'
  | 'rejected';

export interface IncomingLinkDecision {
  readonly disposition: IncomingLinkDisposition;
  readonly route: AppDeepLinkRoute;
  readonly normalizedUrl: string;
  readonly verifiedHostAssociationPending: boolean;
  readonly fallbackGuidance: string;
}

function normalizedHostOf(rawUrl: string): string {
  const trimmed = rawUrl.trim();
  const idx = trimmed.indexOf('://');
  if (idx < 0) {
    return '';
  }
  const rest = trimmed.slice(idx + 3);
  let end = rest.length;
  const slash = rest.indexOf('/');
  const q = rest.indexOf('?');
  const h = rest.indexOf('#');
  if (slash >= 0 && slash < end) {
    end = slash;
  }
  if (q >= 0 && q < end) {
    end = q;
  }
  if (h >= 0 && h < end) {
    end = h;
  }
  return rest.slice(0, end).toLowerCase();
}

/**
 * Verified-link association & unverified open-in-app fallback classifier
 * (`behavior-verified-link-association`):
 * - `artvenn://` and `artvenn-dev://` custom schemes always open natively in-app.
 * - HTTP(S) URLs matching the configured `webOrigin` host route in-app when recognized,
 *   while truthfully flagging `verifiedHostAssociationPending = true` until Shared task
 *   S4 authorizes Production App Linking (`applinking.json`) host association.
 * - Recognized external `http(s)://` URLs on other hosts offer an explicit browser fallback.
 * - Unsafe schemes (`javascript:`, `file:`, `data:`) are rejected fail-closed.
 */
export function classifyIncomingLink(
  rawUrl: string,
  configuredWebOrigin: string,
  hostAppLinkingVerified: boolean = false
): IncomingLinkDecision {
  const trimmed = rawUrl.trim();
  const lower = trimmed.toLowerCase();
  if (lower.startsWith('artvenn://') || lower.startsWith('artvenn-dev://')) {
    const route = parseAppDeepLink(trimmed);
    return {
      disposition: route.kind === 'unknown' ? 'rejected' : 'in_app_scheme',
      route,
      normalizedUrl: trimmed,
      verifiedHostAssociationPending: false,
      fallbackGuidance: ''
    };
  }

  if (trimmed.startsWith('/')) {
    const route = parseAppDeepLink(trimmed);
    return {
      disposition: route.kind === 'unknown' ? 'rejected' : 'in_app_configured_origin',
      route,
      normalizedUrl: `${configuredWebOrigin}${trimmed}`,
      verifiedHostAssociationPending: !hostAppLinkingVerified,
      fallbackGuidance: ''
    };
  }

  if (!isSafeExternalLinkUrl(trimmed)) {
    return {
      disposition: 'rejected',
      route: parseAppDeepLink(''),
      normalizedUrl: '',
      verifiedHostAssociationPending: false,
      fallbackGuidance: '链接格式不受支持，已阻止打开。'
    };
  }

  const incomingHost = normalizedHostOf(trimmed);
  const configuredHost = normalizedHostOf(configuredWebOrigin);
  const route = parseAppDeepLink(trimmed);
  if (incomingHost.length > 0 && incomingHost === configuredHost) {
    if (route.kind !== 'unknown') {
      return {
        disposition: 'in_app_configured_origin',
        route,
        normalizedUrl: trimmed,
        verifiedHostAssociationPending: !hostAppLinkingVerified,
        fallbackGuidance: hostAppLinkingVerified
          ? ''
          : '已在应用内打开该链接；如在外部浏览器访问，请点按页面提示「在由于艺中打开」。'
      };
    }
  } else if (
    route.kind !== 'unknown' &&
    route.kind !== 'discover' &&
    route.kind !== 'news' &&
    route.kind !== 'search' &&
    route.kind !== 'article_agent_consent' &&
    route.kind !== 'article_agent_approval'
  ) {
    // Explicit ArtVenn deep-link routes handed to the app on an unverified share host route in-app;
    // generic third-party paths (/news, /search) and sensitive Agent OAuth doors require configuredHost.
    return {
      disposition: 'in_app_unverified_origin',
      route,
      normalizedUrl: trimmed,
      verifiedHostAssociationPending: true,
      fallbackGuidance: '已在应用内打开该链接；如在外部浏览器访问，请点按页面提示「在由于艺中打开」。'
    };
  }

  return {
    disposition: 'external_browser_fallback',
    route: parseAppDeepLink(''),
    normalizedUrl: trimmed,
    verifiedHostAssociationPending: !hostAppLinkingVerified,
    fallbackGuidance: '该链接非当前已关联站内页面，将在系统浏览器中安全打开。'
  };
}
