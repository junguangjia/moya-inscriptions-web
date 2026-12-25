/**
 * HD4 & HD6 (D25) runtime URL boundary.
 * - Maps `/api/community/...` relative media paths to `<backendOrigin>/v1/community/...`.
 * - Fetches all other safe backend-resolved HTTP(S) URLs verbatim.
 * - Never constructs provider object keys or bucket URLs.
 * - Identifies presigned external upload targets so auth headers are never leaked.
 */

function stripTrailingSlashes(origin: string): string {
  let end = origin.length;
  while (end > 0 && origin.charAt(end - 1) === '/') {
    end -= 1;
  }
  return origin.slice(0, end);
}

function extractOrigin(url: string): string | null {
  const lower = url.toLowerCase();
  let schemeEnd = -1;
  if (lower.startsWith('https://')) {
    schemeEnd = 8;
  } else if (lower.startsWith('http://')) {
    schemeEnd = 7;
  } else {
    return null;
  }
  const rest = url.slice(schemeEnd);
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
  if (authority.length === 0 || authority.includes('@') || /\s/.test(authority)) {
    return null;
  }
  return `${url.slice(0, schemeEnd)}${authority}`.toLowerCase();
}

function isLoopbackHost(originLower: string): boolean {
  const hostPort = originLower.startsWith('https://')
    ? originLower.slice(8)
    : originLower.startsWith('http://')
      ? originLower.slice(7)
      : '';
  return (
    hostPort === '127.0.0.1' ||
    hostPort.startsWith('127.0.0.1:') ||
    hostPort === 'localhost' ||
    hostPort.startsWith('localhost:') ||
    hostPort === '[::1]' ||
    hostPort.startsWith('[::1]:')
  );
}

export function isSafeHttpUrl(rawUrl: string, allowLoopbackHttp: boolean = false): boolean {
  const trimmed = rawUrl.trim();
  if (trimmed.length === 0 || /[\r\n\0]/.test(trimmed)) {
    return false;
  }
  const origin = extractOrigin(trimmed);
  if (origin === null) {
    return false;
  }
  if (origin.startsWith('https://')) {
    return true;
  }
  return allowLoopbackHttp && isLoopbackHost(origin);
}

export function resolveBackendMediaUrl(
  rawUrl: string,
  backendOrigin: string,
  allowLoopbackHttp: boolean = false
): string | null {
  const trimmed = rawUrl.trim();
  if (trimmed.length === 0 || /[\r\n\0]/.test(trimmed)) {
    return null;
  }
  const normalizedOrigin = stripTrailingSlashes(backendOrigin.trim());
  if (!isSafeHttpUrl(normalizedOrigin, allowLoopbackHttp)) {
    return null;
  }

  // HD6 (D25): exact `/api/community/` -> `/v1/community/` mapping on configured Backend origin.
  if (trimmed.startsWith('/api/community/')) {
    return `${normalizedOrigin}/v1/community/${trimmed.slice('/api/community/'.length)}`;
  }

  // Relative `/v1/` paths from the Backend origin stay on the same Backend origin verbatim.
  if (trimmed.startsWith('/v1/')) {
    return `${normalizedOrigin}${trimmed}`;
  }

  // All other absolute URLs are fetched verbatim iff they pass HTTP(S) safety checks.
  if (isSafeHttpUrl(trimmed, allowLoopbackHttp)) {
    return trimmed;
  }

  return null;
}

/**
 * Returns true when uploadUrl targets a different origin than backendOrigin
 * (for example a Backend-issued presigned COS part URL). Callers MUST NOT
 * attach Authorization or x-author-account headers to presigned PUT requests.
 */
export function isPresignedExternalUploadUrl(uploadUrl: string, backendOrigin: string): boolean {
  const uploadOrigin = extractOrigin(uploadUrl.trim());
  const apiOrigin = extractOrigin(backendOrigin.trim());
  if (uploadOrigin === null || apiOrigin === null) {
    return false;
  }
  return uploadOrigin !== apiOrigin;
}
