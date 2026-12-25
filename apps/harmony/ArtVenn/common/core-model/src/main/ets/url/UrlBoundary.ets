/**
 * HD4 & HD6 (D25) runtime URL boundary.
 * - Maps ONLY `/api/community/...` relative media paths (strictly checked
 *   against path traversal, empty segments, whitespace, query/fragment, and
 *   backslash) to `<backendOrigin>/v1/community/...`.
 * - Every other backend-resolved URL must be an absolute HTTP(S) URL with no
 *   userinfo and is fetched verbatim. No other URL rewriting is permitted.
 * - Identifies presigned external upload targets so auth headers are never leaked.
 */

const RELAY_PREFIX: string = '/api/community/';
const BACKEND_PREFIX: string = '/v1/community/';

interface ParsedOriginResult {
  readonly scheme: string;
  readonly authority: string;
  readonly hasTail: boolean;
}

function parseHttpOrigin(rawUrl: string): ParsedOriginResult | null {
  const lower = rawUrl.toLowerCase();
  let scheme: string = '';
  let schemeEnd: number = -1;
  if (lower.startsWith('https://')) {
    scheme = 'https';
    schemeEnd = 8;
  } else if (lower.startsWith('http://')) {
    scheme = 'http';
    schemeEnd = 7;
  } else {
    return null;
  }
  const rest = rawUrl.slice(schemeEnd);
  if (rest.length === 0) {
    return null;
  }
  let authorityEnd = rest.length;
  for (let i = 0; i < rest.length; i++) {
    const ch = rest.charAt(i);
    if (ch === '/' || ch === '?' || ch === '#') {
      authorityEnd = i;
      break;
    }
  }
  const authority = rest.slice(0, authorityEnd);
  if (authority.length === 0 || authority.includes('@') || authority.includes('\\') || /\s/.test(authority)) {
    return null;
  }
  return {
    scheme,
    authority: authority.toLowerCase(),
    hasTail: authorityEnd < rest.length
  };
}

function isLoopbackAuthority(authorityLower: string): boolean {
  return (
    authorityLower === '127.0.0.1' ||
    authorityLower.startsWith('127.0.0.1:') ||
    authorityLower === 'localhost' ||
    authorityLower.startsWith('localhost:') ||
    authorityLower === '[::1]' ||
    authorityLower.startsWith('[::1]:')
  );
}

function isValidBackendOrigin(origin: string, allowLoopbackHttp: boolean): boolean {
  if (origin.length === 0 || /[\r\n\0\s]/.test(origin)) {
    return false;
  }
  const parsed = parseHttpOrigin(origin);
  if (parsed === null || parsed.hasTail) {
    return false;
  }
  if (parsed.scheme === 'https') {
    return true;
  }
  return allowLoopbackHttp && isLoopbackAuthority(parsed.authority);
}

function isDotSegment(segment: string): boolean {
  const normalized = segment.replace(/%2e/gi, '.');
  return normalized === '.' || normalized === '..';
}

function stripSingleTrailingSlash(origin: string): string {
  return origin.endsWith('/') ? origin.slice(0, origin.length - 1) : origin;
}

export function isSafeHttpUrl(rawUrl: string, allowLoopbackHttp: boolean = false): boolean {
  if (rawUrl.length === 0 || /[\r\n\0]/.test(rawUrl) || rawUrl !== rawUrl.trim()) {
    return false;
  }
  const parsed = parseHttpOrigin(rawUrl);
  if (parsed === null) {
    return false;
  }
  if (parsed.scheme === 'https') {
    return true;
  }
  return allowLoopbackHttp && isLoopbackAuthority(parsed.authority);
}

/**
 * Matches `articleSafeLinkSchema` (`packages/contracts/src/article-authoring.ts`):
 * allows external `http://` and `https://` URLs with valid authority, no userinfo,
 * no whitespace/control characters (`<= 0x20` or `0x7F`), and length <= 2048.
 */
export function isSafeExternalLinkUrl(rawUrl: string): boolean {
  if (rawUrl.length === 0 || rawUrl.length > 2048 || rawUrl !== rawUrl.trim()) {
    return false;
  }
  if (/[\u0000-\u0020\u007F]/.test(rawUrl)) {
    return false;
  }
  const parsed = parseHttpOrigin(rawUrl);
  return parsed !== null && (parsed.scheme === 'http' || parsed.scheme === 'https');
}

export function resolveBackendMediaUrl(
  rawUrl: string,
  backendOrigin: string,
  allowLoopbackHttp: boolean = false
): string | null {
  if (rawUrl.length === 0 || /[\r\n\0]/.test(rawUrl)) {
    return null;
  }

  // HD6 (D25): ONLY `/api/community/...` relative relay paths are rewritten.
  if (rawUrl.startsWith(RELAY_PREFIX)) {
    const cleanOrigin = stripSingleTrailingSlash(backendOrigin);
    if (!isValidBackendOrigin(cleanOrigin, allowLoopbackHttp)) {
      return null;
    }
    const rest = rawUrl.slice(RELAY_PREFIX.length);
    if (rest.length === 0 || /[\s?#\\]/.test(rest)) {
      return null;
    }
    const segments = rest.split('/');
    for (let i = 0; i < segments.length; i++) {
      const seg = segments[i];
      if (seg.length === 0 || isDotSegment(seg) || /%2f|%5c/i.test(seg)) {
        return null;
      }
    }
    return `${cleanOrigin}${BACKEND_PREFIX}${rest}`;
  }

  // Every other backend-resolved URL must be an absolute HTTP(S) URL fetched verbatim.
  if (isSafeHttpUrl(rawUrl, allowLoopbackHttp)) {
    return rawUrl;
  }

  return null;
}

/** Stable cache key without volatile signature query or fragment. */
export function mediaCacheIdentity(url: string): string {
  const hashIdx = url.indexOf('#');
  const noHash = hashIdx >= 0 ? url.slice(0, hashIdx) : url;
  const queryIdx = noHash.indexOf('?');
  return queryIdx >= 0 ? noHash.slice(0, queryIdx) : noHash;
}

/**
 * Returns true when uploadUrl targets a different origin than backendOrigin
 * (for example a Backend-issued presigned COS part URL). Callers MUST NOT
 * attach Authorization or x-author-account headers to presigned PUT requests.
 */
export function isPresignedExternalUploadUrl(uploadUrl: string, backendOrigin: string): boolean {
  const uploadParsed = parseHttpOrigin(uploadUrl.trim());
  const apiParsed = parseHttpOrigin(stripSingleTrailingSlash(backendOrigin.trim()));
  if (uploadParsed === null || apiParsed === null || apiParsed.hasTail) {
    return false;
  }
  return uploadParsed.scheme !== apiParsed.scheme || uploadParsed.authority !== apiParsed.authority;
}
