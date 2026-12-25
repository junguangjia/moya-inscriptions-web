/**
 * Deep-link & shared Web URL router (H1 `behavior-link-router`).
 * Accepts Web URL shapes so shared links resolve to the exact native surface.
 * Associating links with the Production host belongs to Shared task S4.
 */

export type AppDeepLinkKind =
  | 'discover'
  | 'catalog_all'
  | 'catalog_inscriptions'
  | 'catalog_calligraphy'
  | 'catalog_detail'
  | 'work_detail'
  | 'search'
  | 'timeline'
  | 'news'
  | 'threads'
  | 'articles'
  | 'profile'
  | 'unknown';

export interface AppDeepLinkRoute {
  readonly kind: AppDeepLinkKind;
  readonly targetId: string | undefined;
  readonly searchQuery: string | undefined;
}

function decodeSegment(segment: string): string {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}

function extractPathAndQuery(rawUrl: string): string[] {
  const trimmed = rawUrl.trim();
  if (trimmed.length === 0) {
    return ['', ''];
  }
  let working = trimmed;
  const hashIdx = working.indexOf('#');
  if (hashIdx >= 0) {
    working = working.slice(0, hashIdx);
  }
  const schemeIdx = working.indexOf('://');
  if (schemeIdx >= 0) {
    const afterScheme = working.slice(schemeIdx + 3);
    const firstSlash = afterScheme.indexOf('/');
    const queryIdx = afterScheme.indexOf('?');
    if (working.toLowerCase().startsWith('artvenn://')) {
      // Custom scheme: artvenn://catalog/cat-1 -> /catalog/cat-1
      working = '/' + afterScheme;
    } else if (firstSlash >= 0) {
      working = afterScheme.slice(firstSlash);
    } else if (queryIdx >= 0) {
      working = '/' + afterScheme.slice(queryIdx);
    } else {
      working = '/';
    }
  }
  const qIdx = working.indexOf('?');
  if (qIdx >= 0) {
    return [working.slice(0, qIdx), working.slice(qIdx + 1)];
  }
  return [working, ''];
}

function readQueryParam(query: string, key: string): string | undefined {
  if (query.length === 0) {
    return undefined;
  }
  const pairs = query.split('&');
  for (let i = 0; i < pairs.length; i++) {
    const eqIdx = pairs[i].indexOf('=');
    const k = eqIdx >= 0 ? pairs[i].slice(0, eqIdx) : pairs[i];
    if (k === key) {
      const rawVal = eqIdx >= 0 ? pairs[i].slice(eqIdx + 1) : '';
      return decodeSegment(rawVal.replace(/\+/g, ' '));
    }
  }
  return undefined;
}

export function parseAppDeepLink(rawUrl: string): AppDeepLinkRoute {
  const parts = extractPathAndQuery(rawUrl);
  const path = parts[0];
  const query = parts[1];
  const rawSegments = path.split('/');
  const segments: string[] = [];
  for (let i = 0; i < rawSegments.length; i++) {
    if (rawSegments[i].length > 0) {
      segments.push(decodeSegment(rawSegments[i]));
    }
  }

  if (segments.length === 0 || (segments.length === 1 && segments[0] === 'discover')) {
    return { kind: 'discover', targetId: undefined, searchQuery: undefined };
  }
  const head = segments[0];
  if (head === 'catalog') {
    if (segments.length === 2 && segments[1].length > 0) {
      return { kind: 'catalog_detail', targetId: segments[1], searchQuery: undefined };
    }
    return { kind: 'catalog_all', targetId: undefined, searchQuery: undefined };
  }
  if (head === 'inscriptions') {
    if (segments.length === 2 && segments[1].length > 0) {
      return { kind: 'catalog_detail', targetId: segments[1], searchQuery: undefined };
    }
    return { kind: 'catalog_inscriptions', targetId: undefined, searchQuery: undefined };
  }
  if (head === 'calligraphy') {
    if (segments.length === 2 && segments[1].length > 0) {
      return { kind: 'catalog_detail', targetId: segments[1], searchQuery: undefined };
    }
    return { kind: 'catalog_calligraphy', targetId: undefined, searchQuery: undefined };
  }
  if (head === 'works' && segments.length === 2 && segments[1].length > 0) {
    return { kind: 'work_detail', targetId: segments[1], searchQuery: undefined };
  }
  if (head === 'search') {
    return { kind: 'search', targetId: undefined, searchQuery: readQueryParam(query, 'q') };
  }
  if (head === 'timeline') {
    return { kind: 'timeline', targetId: segments.length === 2 ? segments[1] : undefined, searchQuery: undefined };
  }
  if (head === 'news') {
    return { kind: 'news', targetId: segments.length === 2 ? segments[1] : undefined, searchQuery: undefined };
  }
  if (head === 'threads') {
    return { kind: 'threads', targetId: segments.length === 2 ? segments[1] : undefined, searchQuery: undefined };
  }
  if (head === 'articles') {
    return { kind: 'articles', targetId: segments.length === 2 ? segments[1] : undefined, searchQuery: undefined };
  }
  if (head === 'authors' || head === 'profile' || head === 'me') {
    return { kind: 'profile', targetId: segments.length === 2 ? segments[1] : undefined, searchQuery: undefined };
  }
  return { kind: 'unknown', targetId: undefined, searchQuery: undefined };
}
