/**
 * Deep-link & shared Web URL router (H1 `behavior-link-router`).
 * Mirrors Web & Android direct-link shapes (`/?catalogId=...`,
 * `/?catalogId=...&image=...#viewer`, `/?feed=inscriptions|calligraphy|timeline|nearby|discover`,
 * `/?workId=...`, `/?articleId=...`, `/?collectionId=...`, `/?authorId=...`,
 * `/#settings`, `/catalog/<id>`, `/search?q=...`, and `artvenn://...`).
 * Associating links with the Production host belongs to Shared task S4.
 */

import { ArticleApprovalCandidate } from '../models/ArticleAuthoringModels';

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
  | 'article_agent_consent'
  | 'article_agent_approval'
  | 'profile'
  | 'settings'
  | 'unknown';

export interface AppDeepLinkRoute {
  readonly kind: AppDeepLinkKind;
  readonly targetId: string | undefined;
  readonly mediaId: string | undefined;
  readonly openViewer: boolean;
  readonly searchQuery: string | undefined;
  readonly timelineYear: number | undefined;
  readonly approvalCandidate?: ArticleApprovalCandidate;
}

const MAX_BOUNDED_DIRECT_ID_LEN: number = 128;

function makeRoute(
  kind: AppDeepLinkKind,
  targetId: string | undefined = undefined,
  mediaId: string | undefined = undefined,
  openViewer: boolean = false,
  searchQuery: string | undefined = undefined,
  timelineYear: number | undefined = undefined,
  approvalCandidate: ArticleApprovalCandidate | undefined = undefined
): AppDeepLinkRoute {
  return { kind, targetId, mediaId, openViewer, searchQuery, timelineYear, approvalCandidate };
}

function strictDecodeComponent(segment: string): string | undefined {
  try {
    return decodeURIComponent(segment);
  } catch {
    return undefined;
  }
}

function isValidBoundedId(value: string | undefined): boolean {
  if (value === undefined || value.length === 0 || value.length > MAX_BOUNDED_DIRECT_ID_LEN) {
    return false;
  }
  for (let i = 0; i < value.length; i++) {
    const code = value.charCodeAt(i);
    // Reject ASCII whitespace, C0/C1 controls, and ideographic space U+3000.
    if (
      code <= 0x20 ||
      (code >= 0x7F && code <= 0x9F) ||
      code === 0x00A0 ||
      code === 0x3000
    ) {
      return false;
    }
  }
  return true;
}

const PREFIXED_ENTITY_RE: RegExp = /^(work|user|article|collection)-[0-9a-f]{32}$/;

function isValidPrefixedId(value: string | undefined, prefix: string): boolean {
  if (value === undefined || !isValidBoundedId(value)) {
    return false;
  }
  return value.startsWith(`${prefix}-`) && PREFIXED_ENTITY_RE.test(value);
}

interface ParsedUrlParts {
  readonly supported: boolean;
  readonly path: string;
  readonly query: string;
  readonly hash: string;
}

function extractUrlParts(rawUrl: string): ParsedUrlParts {
  const trimmed = rawUrl.trim();
  if (trimmed.length === 0) {
    return { supported: false, path: '', query: '', hash: '' };
  }
  let working = trimmed;
  let hash = '';
  const hashIdx = working.indexOf('#');
  if (hashIdx >= 0) {
    hash = working.slice(hashIdx + 1);
    working = working.slice(0, hashIdx);
  }
  const schemeIdx = working.indexOf('://');
  if (schemeIdx >= 0) {
    const lowerScheme = working.slice(0, schemeIdx).toLowerCase();
    const afterScheme = working.slice(schemeIdx + 3);
    const firstSlash = afterScheme.indexOf('/');
    const queryIdx = afterScheme.indexOf('?');
    if (lowerScheme === 'artvenn' || lowerScheme === 'artvenn-dev') {
      working = '/' + afterScheme;
    } else if (lowerScheme === 'http' || lowerScheme === 'https') {
      // Reject empty web authority (e.g. `https:///?catalogId=x`).
      const authorityEnd = firstSlash >= 0 ? firstSlash : (queryIdx >= 0 ? queryIdx : afterScheme.length);
      const authority = afterScheme.slice(0, authorityEnd);
      if (authority.length === 0 || authority.includes(' ')) {
        return { supported: false, path: '', query: '', hash: '' };
      }
      if (firstSlash >= 0) {
        working = afterScheme.slice(firstSlash);
      } else if (queryIdx >= 0) {
        working = '/' + afterScheme.slice(queryIdx);
      } else {
        working = '/';
      }
    } else {
      return { supported: false, path: '', query: '', hash: '' };
    }
  } else if (!working.startsWith('/')) {
    return { supported: false, path: '', query: '', hash: '' };
  }
  const qIdx = working.indexOf('?');
  if (qIdx >= 0) {
    return { supported: true, path: working.slice(0, qIdx), query: working.slice(qIdx + 1), hash };
  }
  return { supported: true, path: working, query: '', hash };
}

interface QueryLookupResult {
  readonly present: boolean;
  readonly duplicate: boolean;
  readonly value: string | undefined;
}

function readSingleQueryParam(query: string, key: string): QueryLookupResult {
  if (query.length === 0) {
    return { present: false, duplicate: false, value: undefined };
  }
  const pairs = query.split('&');
  let foundCount = 0;
  let decodedVal: string | undefined = undefined;
  for (let i = 0; i < pairs.length; i++) {
    if (pairs[i].length === 0) {
      continue;
    }
    const eqIdx = pairs[i].indexOf('=');
    const rawKey = eqIdx >= 0 ? pairs[i].slice(0, eqIdx) : pairs[i];
    if (rawKey === key) {
      foundCount += 1;
      const rawVal = eqIdx >= 0 ? pairs[i].slice(eqIdx + 1) : '';
      decodedVal = strictDecodeComponent(rawVal.replace(/\+/g, ' '));
    }
  }
  if (foundCount === 0) {
    return { present: false, duplicate: false, value: undefined };
  }
  if (foundCount > 1) {
    return { present: true, duplicate: true, value: undefined };
  }
  return { present: true, duplicate: false, value: decodedVal };
}

function parseTimelineYear(raw: string | undefined): number | undefined {
  if (raw === undefined || raw.length === 0 || raw === '-0') {
    return undefined;
  }
  if (!/^-?\d{1,4}$/.test(raw)) {
    return undefined;
  }
  const n = Number(raw);
  if (!Number.isInteger(n) || n < -3000 || n > 3000) {
    return undefined;
  }
  return n;
}

function parseRootQueryRoute(query: string, hash: string): AppDeepLinkRoute {
  // 1. Direct CatalogId (?catalogId=<id>[&image=<mediaId>#viewer]) wins over feed/hash.
  const catalogParam = readSingleQueryParam(query, 'catalogId');
  if (catalogParam.present) {
    if (catalogParam.duplicate || !isValidBoundedId(catalogParam.value)) {
      return makeRoute('discover');
    }
    const imageParam = readSingleQueryParam(query, 'image');
    const validMediaId =
      imageParam.present &&
      !imageParam.duplicate &&
      isValidBoundedId(imageParam.value) &&
      hash === 'viewer'
        ? imageParam.value
        : undefined;
    return makeRoute('catalog_detail', catalogParam.value, validMediaId, validMediaId !== undefined);
  }

  // 2. Direct WorkId (?workId=<id>)
  const workParam = readSingleQueryParam(query, 'workId');
  if (workParam.present) {
    if (workParam.duplicate || !isValidPrefixedId(workParam.value, 'work')) {
      return makeRoute('discover');
    }
    return makeRoute('work_detail', workParam.value);
  }

  // 3. Direct Editorial (?articleId= / ?collectionId= mutually exclusive)
  const articleParam = readSingleQueryParam(query, 'articleId');
  const collectionParam = readSingleQueryParam(query, 'collectionId');
  if (articleParam.present && collectionParam.present) {
    return makeRoute('discover');
  }
  if (articleParam.present) {
    if (articleParam.duplicate || !isValidPrefixedId(articleParam.value, 'article')) {
      return makeRoute('discover');
    }
    return makeRoute('articles', articleParam.value);
  }
  if (collectionParam.present) {
    if (collectionParam.duplicate || !isValidPrefixedId(collectionParam.value, 'collection')) {
      return makeRoute('discover');
    }
    return makeRoute('articles', collectionParam.value);
  }

  // 4. Direct Author Profile (?authorId=<id>)
  const authorParam = readSingleQueryParam(query, 'authorId');
  if (authorParam.present) {
    if (authorParam.duplicate || !isValidPrefixedId(authorParam.value, 'user')) {
      return makeRoute('discover');
    }
    return makeRoute('profile', authorParam.value);
  }

  // 5. Direct Settings hash (/#settings without direct content param)
  if (hash === 'settings') {
    return makeRoute('settings');
  }

  // 6. Home feed query (?feed=inscriptions|calligraphy|timeline|nearby|discover[&year=...])
  const feedParam = readSingleQueryParam(query, 'feed');
  if (feedParam.present) {
    if (feedParam.duplicate) {
      return makeRoute('discover');
    }
    if (feedParam.value === 'inscriptions') {
      return makeRoute('catalog_inscriptions');
    }
    if (feedParam.value === 'calligraphy') {
      return makeRoute('catalog_calligraphy');
    }
    if (feedParam.value === 'timeline' || feedParam.value === 'nearby') {
      const yearParam = readSingleQueryParam(query, 'year');
      const year = yearParam.present && !yearParam.duplicate
        ? parseTimelineYear(yearParam.value)
        : undefined;
      return makeRoute('timeline', undefined, undefined, false, undefined, year);
    }
    return makeRoute('discover');
  }

  return makeRoute('discover');
}

export function parseAppDeepLink(rawUrl: string): AppDeepLinkRoute {
  const parts = extractUrlParts(rawUrl);
  if (!parts.supported) {
    return makeRoute('unknown');
  }
  const rawSegments = parts.path.split('/');
  const segments: string[] = [];
  for (let i = 0; i < rawSegments.length; i++) {
    if (rawSegments[i].length > 0) {
      const decoded = strictDecodeComponent(rawSegments[i]);
      if (decoded === undefined) {
        return makeRoute('discover');
      }
      segments.push(decoded);
    }
  }

  if (segments.length === 0) {
    return parseRootQueryRoute(parts.query, parts.hash);
  }
  if (segments.length === 1 && segments[0] === 'discover') {
    return makeRoute('discover');
  }

  const head = segments[0];
  if (head === 'catalog') {
    // `/catalog/<id>` drops query/hash (matching Web route.ts redirect); rejects extra segments/invalid IDs.
    if (segments.length === 2 && isValidBoundedId(segments[1])) {
      return makeRoute('catalog_detail', segments[1]);
    }
    if (segments.length === 1) {
      return makeRoute('discover');
    }
    return makeRoute('discover');
  }
  if (head === 'inscriptions') {
    if (segments.length === 2 && isValidBoundedId(segments[1])) {
      return makeRoute('catalog_detail', segments[1]);
    }
    return makeRoute('catalog_inscriptions');
  }
  if (head === 'calligraphy') {
    if (segments.length === 2 && isValidBoundedId(segments[1])) {
      return makeRoute('catalog_detail', segments[1]);
    }
    return makeRoute('catalog_calligraphy');
  }
  if (head === 'works' && segments.length === 2 && isValidBoundedId(segments[1])) {
    return makeRoute('work_detail', segments[1]);
  }
  if (head === 'search') {
    const qParam = readSingleQueryParam(parts.query, 'q');
    return makeRoute('search', undefined, undefined, false, qParam.duplicate ? undefined : qParam.value);
  }
  if (head === 'timeline') {
    return makeRoute('timeline', segments.length === 2 && isValidBoundedId(segments[1]) ? segments[1] : undefined);
  }
  if (head === 'news') {
    return makeRoute('news', segments.length === 2 && isValidBoundedId(segments[1]) ? segments[1] : undefined);
  }
  if (head === 'threads') {
    return makeRoute('threads', segments.length === 2 && isValidBoundedId(segments[1]) ? segments[1] : undefined);
  }
  if (head === 'articles') {
    return makeRoute('articles', segments.length === 2 && isValidBoundedId(segments[1]) ? segments[1] : undefined);
  }
  if (head === 'article-authoring') {
    if (
      segments.length === 3 &&
      segments[1] === 'consent' &&
      /^[A-Za-z0-9_-]{1,256}$/.test(segments[2])
    ) {
      return makeRoute('article_agent_consent', segments[2]);
    }
    if (segments.length === 2 && segments[1] === 'approval') {
      const conn = readSingleQueryParam(parts.query, 'connection');
      const art = readSingleQueryParam(parts.query, 'article');
      const ver = readSingleQueryParam(parts.query, 'version');
      const fp = readSingleQueryParam(parts.query, 'fingerprint');
      const verOk = ver.present && !ver.duplicate && ver.value !== undefined && /^[1-9][0-9]{0,9}$/.test(ver.value);
      const verNum = verOk ? Number(ver.value!) : NaN;
      if (
        conn.present && !conn.duplicate && conn.value !== undefined && /^article-connection-[0-9a-f]{32}$/.test(conn.value) &&
        art.present && !art.duplicate && isValidPrefixedId(art.value, 'article') &&
        verOk && Number.isInteger(verNum) && verNum >= 1 && verNum <= 2147483647 &&
        fp.present && !fp.duplicate && fp.value !== undefined && /^[0-9a-f]{64}$/.test(fp.value)
      ) {
        const cand: ArticleApprovalCandidate = {
          connectionId: conn.value,
          articleId: art.value!,
          expectedVersion: verNum,
          fingerprint: fp.value
        };
        return makeRoute('article_agent_approval', art.value, undefined, false, undefined, undefined, cand);
      }
      return makeRoute('unknown');
    }
  }
  if (head === 'authors' || head === 'profile' || head === 'me') {
    return makeRoute('profile', segments.length === 2 && isValidBoundedId(segments[1]) ? segments[1] : undefined);
  }
  return makeRoute('unknown');
}
