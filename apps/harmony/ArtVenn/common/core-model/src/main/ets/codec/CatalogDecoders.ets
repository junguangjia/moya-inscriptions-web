import {
  DecodeResult,
  JsonRecord,
  decodeFail,
  decodeOk,
  parseJsonRecord,
  readEnumWithUnknown,
  readOptionalBoolean,
  readOptionalNumber,
  readOptionalString,
  readRequiredString
} from './TolerantCodec';
import {
  CatalogContributor,
  CatalogDetail,
  CatalogFilterOptions,
  CatalogKind,
  CatalogMediaItem,
  CatalogPageResult,
  CatalogSearchItem,
  CatalogSearchResult,
  CatalogSourceCitation,
  CatalogSummaryItem,
  CitationScope,
  ContributorRole,
  DiscoverInterestOption,
  DiscoverItem,
  DiscoverQueueResponse,
  DiscoverScopedResponse,
  DiscoverTarget,
  ExcerptSource,
  FilterDimensionBucket,
  InterestDimension,
  MediaContentType,
  MediaFeedFraming,
  MediaRendition,
  MediaZoomExtent,
  SearchMatchKind
} from '../models/CatalogModels';

const CATALOG_KINDS: ReadonlyArray<CatalogKind> = ['inscription', 'calligraphy', 'unknown'];
const CONTRIBUTOR_ROLES: ReadonlyArray<ContributorRole> = ['textAuthor', 'calligrapher', 'unknown'];
const CITATION_SCOPES: ReadonlyArray<CitationScope> = [
  'record',
  'description',
  'transcription',
  'historicalContext',
  'scholarlyResearch',
  'unknown'
];
const EXCERPT_SOURCES: ReadonlyArray<ExcerptSource> = [
  'summary',
  'description',
  'transcription',
  'unknown'
];
const SEARCH_MATCH_KINDS: ReadonlyArray<SearchMatchKind> = [
  'title-exact',
  'alias-exact',
  'normalized-exact',
  'title-alias-partial',
  'structured',
  'body',
  'unknown'
];
const MEDIA_CONTENT_TYPES: ReadonlyArray<MediaContentType> = [
  'image/webp',
  'image/jpeg',
  'unknown'
];
const INTEREST_DIMENSIONS: ReadonlyArray<InterestDimension> = ['category', 'script', 'era'];

function asRecord(value: Object | null | undefined): JsonRecord | undefined {
  if (value === undefined || value === null || typeof value !== 'object' || Array.isArray(value)) {
    return undefined;
  }
  return value as JsonRecord;
}

function asArray(value: Object | null | undefined): Object[] {
  if (!Array.isArray(value)) {
    return [];
  }
  return value as Object[];
}

function readStringArray(record: JsonRecord, key: string): string[] {
  const arr = asArray(record[key]);
  const out: string[] = [];
  for (let i = 0; i < arr.length; i++) {
    const item = arr[i];
    if (typeof item === 'string' && item.length > 0) {
      out.push(item);
    }
  }
  return out;
}

function readNumberArray(record: JsonRecord, key: string): number[] {
  const arr = asArray(record[key]);
  const out: number[] = [];
  for (let i = 0; i < arr.length; i++) {
    const item = arr[i];
    if (typeof item === 'number' && Number.isFinite(item)) {
      out.push(item);
    }
  }
  return out;
}

function decodeRenditions(raw: Object | null | undefined): MediaRendition[] {
  const arr = asArray(raw);
  const out: MediaRendition[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRecord(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const src = readOptionalString(rec, 'src');
    const width = readOptionalNumber(rec, 'width');
    const height = readOptionalNumber(rec, 'height');
    if (src === undefined || width === undefined || height === undefined || width <= 0 || height <= 0) {
      continue;
    }
    const contentType = readEnumWithUnknown<MediaContentType>(
      rec,
      'contentType',
      MEDIA_CONTENT_TYPES,
      'unknown'
    );
    out.push({ src, width, height, contentType });
  }
  return out;
}

function decodeFeedFraming(raw: Object | null | undefined): MediaFeedFraming | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const fit = readOptionalString(rec, 'fit');
  if (fit === 'contain') {
    return { fit: 'contain', y: 0.5 };
  }
  if (fit === 'cover') {
    const rawY = readOptionalNumber(rec, 'y') ?? 0.5;
    const clampedY = Math.max(0, Math.min(1, rawY));
    return { fit: 'cover', y: clampedY };
  }
  return undefined;
}

function decodeZoomExtent(raw: Object | null | undefined): MediaZoomExtent | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const width = readOptionalNumber(rec, 'width');
  const height = readOptionalNumber(rec, 'height');
  if (width === undefined || height === undefined || width <= 0 || height <= 0) {
    return undefined;
  }
  return { width, height };
}

export function decodeMediaItem(raw: Object | null | undefined): CatalogMediaItem | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const id = readOptionalString(rec, 'id');
  const src = readOptionalString(rec, 'src');
  const width = readOptionalNumber(rec, 'width');
  const height = readOptionalNumber(rec, 'height');
  if (id === undefined || src === undefined || width === undefined || height === undefined || width <= 0 || height <= 0) {
    return undefined;
  }
  return {
    id,
    src,
    alt: readOptionalString(rec, 'alt') ?? '',
    width,
    height,
    placeholderColor: readOptionalString(rec, 'placeholderColor'),
    renditions: decodeRenditions(rec['renditions']),
    zoom: decodeZoomExtent(rec['zoom']),
    feed: decodeFeedFraming(rec['feed']),
    live: readOptionalBoolean(rec, 'live') ?? false
  };
}

function decodeContributors(raw: Object | null | undefined): CatalogContributor[] {
  const arr = asArray(raw);
  const out: CatalogContributor[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRecord(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const name = readOptionalString(rec, 'name');
    if (name === undefined || name.trim().length === 0) {
      continue;
    }
    const role = readEnumWithUnknown<ContributorRole>(rec, 'role', CONTRIBUTOR_ROLES, 'unknown');
    const attribution = readOptionalString(rec, 'attribution');
    out.push({
      name,
      role,
      traditionallyAttributed: attribution === 'traditional'
    });
  }
  return out;
}

function decodeSourceCitations(raw: Object | null | undefined): CatalogSourceCitation[] {
  const arr = asArray(raw);
  const out: CatalogSourceCitation[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRecord(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const label = readOptionalString(rec, 'label');
    if (label === undefined || label.trim().length === 0) {
      continue;
    }
    const rawScopes = readStringArray(rec, 'appliesTo');
    const appliesTo: CitationScope[] = [];
    for (let j = 0; j < rawScopes.length; j++) {
      let matched: CitationScope = 'unknown';
      for (let k = 0; k < CITATION_SCOPES.length; k++) {
        if (CITATION_SCOPES[k] === rawScopes[j]) {
          matched = CITATION_SCOPES[k];
          break;
        }
      }
      appliesTo.push(matched);
    }
    out.push({
      label,
      citation: readOptionalString(rec, 'citation'),
      url: readOptionalString(rec, 'url'),
      appliesTo
    });
  }
  return out;
}

export function decodeCatalogSummaryRecord(rec: JsonRecord): CatalogSummaryItem | undefined {
  const id = readOptionalString(rec, 'id');
  const title = readOptionalString(rec, 'title');
  if (id === undefined || title === undefined) {
    return undefined;
  }
  const kind = readEnumWithUnknown<CatalogKind>(rec, 'kind', CATALOG_KINDS, 'unknown');
  const rawExcerptSource = readOptionalString(rec, 'excerptSource');
  const excerptSource = rawExcerptSource !== undefined
    ? readEnumWithUnknown<ExcerptSource>(rec, 'excerptSource', EXCERPT_SOURCES, 'unknown')
    : undefined;
  return {
    id,
    kind,
    title,
    aliases: readStringArray(rec, 'aliases'),
    contributors: decodeContributors(rec['contributors']),
    periodLabel: readOptionalString(rec, 'periodLabel'),
    province: readOptionalString(rec, 'province'),
    scriptStyle: readOptionalString(rec, 'scriptStyle'),
    summary: readOptionalString(rec, 'summary'),
    excerpt: readOptionalString(rec, 'excerpt'),
    excerptSource,
    representativeMedia: decodeMediaItem(rec['representativeMedia'])
  };
}

export function decodeCatalogListResponse(rawJson: string): DecodeResult<CatalogPageResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<CatalogPageResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArray(root.value['items']);
  const items: CatalogSummaryItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRecord(rawItems[i]);
    if (rec !== undefined) {
      const decoded = decodeCatalogSummaryRecord(rec);
      if (decoded !== undefined) {
        items.push(decoded);
      }
    }
  }
  return decodeOk<CatalogPageResult>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? items.length,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1
  });
}

export function decodeCatalogDetail(rawJson: string): DecodeResult<CatalogDetail> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<CatalogDetail>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rec = root.value;
  const idRes = readRequiredString(rec, 'id');
  if (!idRes.ok || idRes.value === undefined) {
    return decodeFail<CatalogDetail>(idRes.failureCategory ?? 'MISSING_REQUIRED_FIELD', 'id');
  }
  const titleRes = readRequiredString(rec, 'title');
  if (!titleRes.ok || titleRes.value === undefined) {
    return decodeFail<CatalogDetail>(titleRes.failureCategory ?? 'MISSING_REQUIRED_FIELD', 'title');
  }

  const rawMedia = asArray(rec['media']);
  const media: CatalogMediaItem[] = [];
  for (let i = 0; i < rawMedia.length; i++) {
    const item = decodeMediaItem(rawMedia[i]);
    if (item !== undefined) {
      media.push(item);
    }
  }

  return decodeOk<CatalogDetail>({
    id: idRes.value,
    kind: readEnumWithUnknown<CatalogKind>(rec, 'kind', CATALOG_KINDS, 'unknown'),
    title: titleRes.value,
    aliases: readStringArray(rec, 'aliases'),
    contributors: decodeContributors(rec['contributors']),
    periodLabel: readOptionalString(rec, 'periodLabel'),
    dynasty: readOptionalString(rec, 'dynasty'),
    dateText: readOptionalString(rec, 'dateText'),
    province: readOptionalString(rec, 'province'),
    prefecture: readOptionalString(rec, 'prefecture'),
    county: readOptionalString(rec, 'county'),
    currentLocation: readOptionalString(rec, 'currentLocation'),
    currentCustodian: readOptionalString(rec, 'currentCustodian'),
    scriptStyle: readOptionalString(rec, 'scriptStyle'),
    summary: readOptionalString(rec, 'summary'),
    description: readOptionalString(rec, 'description'),
    transcription: readOptionalString(rec, 'transcription'),
    historicalContext: readOptionalString(rec, 'historicalContext'),
    scholarlyResearch: readOptionalString(rec, 'scholarlyResearch'),
    sourceCitations: decodeSourceCitations(rec['sourceCitations']),
    representativeMedia: decodeMediaItem(rec['representativeMedia']),
    media
  });
}

export function decodeCatalogSearchResponse(rawJson: string): DecodeResult<CatalogSearchResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<CatalogSearchResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArray(root.value['items']);
  const items: CatalogSearchItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRecord(rawItems[i]);
    if (rec === undefined) {
      continue;
    }
    const summary = decodeCatalogSummaryRecord(rec);
    if (summary === undefined) {
      continue;
    }
    const matchKind = readEnumWithUnknown<SearchMatchKind>(
      rec,
      'matchKind',
      SEARCH_MATCH_KINDS,
      'unknown'
    );
    items.push({ summary, matchKind });
  }
  return decodeOk<CatalogSearchResult>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? items.length,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1
  });
}

function decodeDiscoverTarget(raw: Object | null | undefined): DiscoverTarget | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const type = readOptionalString(rec, 'type');
  const id = readOptionalString(rec, 'id');
  if (id === undefined || id.length === 0) {
    return undefined;
  }
  // D24: omit list items whose target type is unfamiliar to this client version.
  if (type === 'catalog' || type === 'work') {
    return { type, id };
  }
  return undefined;
}

export function decodeDiscoverItemRecord(rec: JsonRecord): DiscoverItem | undefined {
  const target = decodeDiscoverTarget(rec['target']);
  if (target === undefined) {
    return undefined;
  }
  const title = readOptionalString(rec, 'title') ?? '';
  const rawKind = readOptionalString(rec, 'kind');
  const kind = rawKind !== undefined
    ? readEnumWithUnknown<CatalogKind>(rec, 'kind', CATALOG_KINDS, 'unknown')
    : undefined;
  const rawExcerptSource = readOptionalString(rec, 'excerptSource');
  const excerptSource = rawExcerptSource !== undefined
    ? readEnumWithUnknown<ExcerptSource>(rec, 'excerptSource', EXCERPT_SOURCES, 'unknown')
    : undefined;

  const rawGallery = asArray(rec['gallery']);
  const gallery: CatalogMediaItem[] = [];
  for (let i = 0; i < rawGallery.length; i++) {
    const g = decodeMediaItem(rawGallery[i]);
    if (g !== undefined) {
      gallery.push(g);
    }
  }
  const media = decodeMediaItem(rec['media']);
  const mediaCount = readOptionalNumber(rec, 'mediaCount') ?? (gallery.length > 0 ? gallery.length : (media !== undefined ? 1 : 0));

  return {
    target,
    title,
    kind,
    periodLabel: readOptionalString(rec, 'periodLabel'),
    province: readOptionalString(rec, 'province'),
    scriptStyle: readOptionalString(rec, 'scriptStyle'),
    excerpt: readOptionalString(rec, 'excerpt'),
    excerptSource,
    aliases: readStringArray(rec, 'aliases'),
    contributors: decodeContributors(rec['contributors']),
    authorId: readOptionalString(rec, 'authorId'),
    authorStudioName: readOptionalString(rec, 'authorStudioName'),
    firstPublishedAt: readOptionalString(rec, 'firstPublishedAt'),
    media,
    gallery,
    mediaCount,
    live: readOptionalBoolean(rec, 'live') ?? false
  };
}

export function decodeDiscoverQueueResponse(rawJson: string): DecodeResult<DiscoverQueueResponse> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscoverQueueResponse>(root.failureCategory ?? 'INVALID_JSON');
  }
  const queueRes = readRequiredString(root.value, 'queue');
  if (!queueRes.ok || queueRes.value === undefined) {
    return decodeFail<DiscoverQueueResponse>(queueRes.failureCategory ?? 'MISSING_REQUIRED_FIELD', 'queue');
  }
  // OpenAPI DiscoverQueuePage: `token` is emitted once on queue creation and omitted on continuation responses.
  const resumeVal = readOptionalString(root.value, 'token');
  const rawItems = asArray(root.value['items']);
  const rawOrdinals = readNumberArray(root.value, 'ordinals');
  const items: DiscoverItem[] = [];
  const alignedOrdinals: number[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRecord(rawItems[i]);
    if (rec !== undefined) {
      const decoded = decodeDiscoverItemRecord(rec);
      if (decoded !== undefined) {
        items.push(decoded);
        if (i < rawOrdinals.length) {
          alignedOrdinals.push(rawOrdinals[i]);
        }
      }
    }
  }
  return decodeOk<DiscoverQueueResponse>({
    items,
    ordinals: alignedOrdinals,
    queue: queueRes.value,
    token: resumeVal,
    rankingVersion: readOptionalString(root.value, 'rankingVersion') ?? 'd1',
    hasMore: readOptionalBoolean(root.value, 'hasMore') ?? false
  });
}

export function decodeDiscoverScopedResponse(rawJson: string): DecodeResult<DiscoverScopedResponse> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscoverScopedResponse>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArray(root.value['items']);
  const items: DiscoverItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRecord(rawItems[i]);
    if (rec !== undefined) {
      const decoded = decodeDiscoverItemRecord(rec);
      if (decoded !== undefined) {
        items.push(decoded);
      }
    }
  }
  return decodeOk<DiscoverScopedResponse>({
    items,
    sequence: readOptionalString(root.value, 'sequence') ?? '',
    nextAfter: readOptionalNumber(root.value, 'nextAfter') ?? items.length,
    hasMore: readOptionalBoolean(root.value, 'hasMore') ?? false
  });
}

export function decodeContentCard(rawJson: string): DecodeResult<DiscoverItem> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscoverItem>(root.failureCategory ?? 'INVALID_JSON');
  }
  const item = decodeDiscoverItemRecord(root.value);
  if (item === undefined) {
    return decodeFail<DiscoverItem>('MISSING_REQUIRED_FIELD', 'target');
  }
  return decodeOk<DiscoverItem>(item);
}

export function decodeDiscoverInterestOptions(rawJson: string): DecodeResult<DiscoverInterestOption[]> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscoverInterestOption[]>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawOptions = asArray(root.value['options']);
  const out: DiscoverInterestOption[] = [];
  for (let i = 0; i < rawOptions.length; i++) {
    const rec = asRecord(rawOptions[i]);
    if (rec === undefined) {
      continue;
    }
    const rawDim = readOptionalString(rec, 'dimension');
    let dim: InterestDimension | undefined = undefined;
    for (let j = 0; j < INTEREST_DIMENSIONS.length; j++) {
      if (INTEREST_DIMENSIONS[j] === rawDim) {
        dim = INTEREST_DIMENSIONS[j];
        break;
      }
    }
    const value = readOptionalString(rec, 'value');
    const label = readOptionalString(rec, 'label');
    const count = readOptionalNumber(rec, 'count');
    if (dim === undefined || value === undefined || label === undefined || count === undefined) {
      continue;
    }
    out.push({ dimension: dim, value, label, count });
  }
  return decodeOk<DiscoverInterestOption[]>(out);
}

function decodeFilterBucket(raw: Object | null | undefined): FilterDimensionBucket {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return { values: [], unknownCount: 0, unsuppliedCount: 0 };
  }
  return {
    values: readStringArray(rec, 'values'),
    unknownCount: readOptionalNumber(rec, 'unknown') ?? 0,
    unsuppliedCount: readOptionalNumber(rec, 'unsupplied') ?? 0
  };
}

export function decodeFilterOptions(rawJson: string): DecodeResult<CatalogFilterOptions> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<CatalogFilterOptions>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<CatalogFilterOptions>({
    dynasty: decodeFilterBucket(root.value['dynasty']),
    script: decodeFilterBucket(root.value['script']),
    originalRegion: decodeFilterBucket(root.value['originalRegion']),
    calligrapher: decodeFilterBucket(root.value['calligrapher']),
    textAuthor: decodeFilterBucket(root.value['textAuthor'])
  });
}
