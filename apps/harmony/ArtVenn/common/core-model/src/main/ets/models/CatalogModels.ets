/**
 * Pure ArkTS domain models for H1 reading surfaces (Discover, Catalog,
 * Search, Filter Options, Content V1 Archive, and Media Renditions).
 */

export type CatalogKind = 'inscription' | 'calligraphy' | 'unknown';
export type CalligraphySubCategory = 'all' | 'ink' | 'rubbing';
export type ContributorRole = 'textAuthor' | 'calligrapher' | 'unknown';
export type CitationScope =
  | 'record'
  | 'description'
  | 'transcription'
  | 'historicalContext'
  | 'scholarlyResearch'
  | 'unknown';
export type ExcerptSource = 'summary' | 'description' | 'transcription' | 'unknown';
export type SearchMatchKind =
  | 'title-exact'
  | 'alias-exact'
  | 'normalized-exact'
  | 'title-alias-partial'
  | 'structured'
  | 'body'
  | 'unknown';
export type DiscoverTargetType = 'catalog' | 'work';
export type InterestDimension = 'category' | 'script' | 'era';
export type MediaContentType = 'image/webp' | 'image/jpeg' | 'unknown';

export interface MediaRendition {
  readonly src: string;
  readonly width: number;
  readonly height: number;
  readonly contentType: MediaContentType;
}

export interface MediaFeedFraming {
  readonly fit: 'contain' | 'cover';
  readonly y: number; // 0..1 when fit === 'cover', 0.5 otherwise
}

export interface MediaZoomExtent {
  readonly width: number;
  readonly height: number;
}

export interface CatalogMediaItem {
  readonly id: string;
  readonly src: string;
  readonly alt: string;
  readonly width: number;
  readonly height: number;
  readonly placeholderColor: string | undefined;
  readonly renditions: ReadonlyArray<MediaRendition>;
  readonly zoom: MediaZoomExtent | undefined;
  readonly feed: MediaFeedFraming | undefined;
  readonly live: boolean;
}

export interface CatalogContributor {
  readonly name: string;
  readonly role: ContributorRole;
  readonly traditionallyAttributed: boolean;
  readonly attribution?: 'traditional';
}

export interface CatalogSourceCitation {
  readonly label: string;
  readonly citation: string | undefined;
  readonly url: string | undefined;
  readonly appliesTo: ReadonlyArray<CitationScope>;
}

export interface CatalogSummaryItem {
  readonly id: string;
  readonly kind: CatalogKind;
  readonly title: string;
  readonly aliases: ReadonlyArray<string>;
  readonly contributors: ReadonlyArray<CatalogContributor>;
  readonly periodLabel: string | undefined;
  readonly province: string | undefined;
  readonly scriptStyle: string | undefined;
  readonly summary: string | undefined;
  readonly excerpt: string | undefined;
  readonly excerptSource: ExcerptSource | undefined;
  readonly representativeMedia: CatalogMediaItem | undefined;
}

export interface CatalogDetail {
  readonly id: string;
  readonly kind: CatalogKind;
  readonly title: string;
  readonly aliases: ReadonlyArray<string>;
  readonly contributors: ReadonlyArray<CatalogContributor>;
  readonly periodLabel: string | undefined;
  readonly dynasty: string | undefined;
  readonly dateText: string | undefined;
  readonly province: string | undefined;
  readonly prefecture: string | undefined;
  readonly county: string | undefined;
  readonly currentLocation: string | undefined;
  readonly currentCustodian: string | undefined;
  readonly scriptStyle: string | undefined;
  readonly summary: string | undefined;
  readonly description: string | undefined;
  readonly transcription: string | undefined;
  readonly historicalContext: string | undefined;
  readonly scholarlyResearch: string | undefined;
  readonly sourceCitations: ReadonlyArray<CatalogSourceCitation>;
  readonly representativeMedia: CatalogMediaItem | undefined;
  readonly media: ReadonlyArray<CatalogMediaItem>;
}

export interface CatalogPageResult {
  readonly items: ReadonlyArray<CatalogSummaryItem>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
  readonly totalPages: number;
}

export interface CatalogSearchItem {
  readonly summary: CatalogSummaryItem;
  readonly matchKind: SearchMatchKind;
}

export interface CatalogSearchResult {
  readonly items: ReadonlyArray<CatalogSearchItem>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
  readonly totalPages: number;
}

export interface FilterDimensionBucket {
  readonly values: ReadonlyArray<string>;
  readonly unknownCount: number;
  readonly unsuppliedCount: number;
}

export interface CatalogFilterOptions {
  readonly dynasty: FilterDimensionBucket;
  readonly script: FilterDimensionBucket;
  readonly originalRegion: FilterDimensionBucket;
  readonly calligrapher: FilterDimensionBucket;
  readonly textAuthor: FilterDimensionBucket;
}

export interface CatalogActiveFilters {
  readonly dynasty: ReadonlyArray<string>;
  readonly script: ReadonlyArray<string>;
  readonly originalRegion: ReadonlyArray<string>;
  readonly calligrapher: ReadonlyArray<string>;
  readonly textAuthor: ReadonlyArray<string>;
}

export const EMPTY_ACTIVE_FILTERS: CatalogActiveFilters = {
  dynasty: [],
  script: [],
  originalRegion: [],
  calligrapher: [],
  textAuthor: []
};

export const MAX_ACTIVE_FILTER_SELECTIONS: number = 25;
export const MAX_DISCOVER_INTERESTS: number = 12;

export function countActiveFilterSelections(filters: CatalogActiveFilters): number {
  return (
    filters.dynasty.length +
    filters.script.length +
    filters.originalRegion.length +
    filters.calligrapher.length +
    filters.textAuthor.length
  );
}

export interface DiscoverTarget {
  readonly type: DiscoverTargetType;
  readonly id: string;
}

export interface DiscoverItem {
  readonly target: DiscoverTarget;
  readonly title: string;
  readonly kind: CatalogKind | undefined;
  readonly periodLabel: string | undefined;
  readonly province: string | undefined;
  readonly scriptStyle: string | undefined;
  readonly excerpt: string | undefined;
  readonly excerptSource: ExcerptSource | undefined;
  readonly aliases: ReadonlyArray<string>;
  readonly contributors: ReadonlyArray<CatalogContributor>;
  readonly authorId: string | undefined;
  readonly authorStudioName?: string;
  readonly firstPublishedAt: string | undefined;
  readonly media: CatalogMediaItem | undefined;
  readonly gallery: ReadonlyArray<CatalogMediaItem>;
  readonly mediaCount: number;
  readonly live: boolean;
}

export interface DiscoverInterestOption {
  readonly dimension: InterestDimension;
  readonly value: string;
  readonly label: string;
  readonly count: number;
}

export interface DiscoverInterestSelection {
  readonly category: ReadonlyArray<string>;
  readonly era: ReadonlyArray<string>;
  readonly script: ReadonlyArray<string>;
}

export const EMPTY_INTEREST_SELECTION: DiscoverInterestSelection = {
  category: [],
  era: [],
  script: []
};

export function countDiscoverInterests(selection: DiscoverInterestSelection): number {
  return selection.category.length + selection.era.length + selection.script.length;
}

export interface DiscoverQueueRequest {
  readonly after: number;
  readonly pageSize: number;
  readonly passed: ReadonlyArray<number>;
  readonly queue: string | undefined;
  readonly token: string | undefined;
  readonly interests: DiscoverInterestSelection | undefined;
  readonly personalizationOff: boolean;
}

export interface DiscoverQueueResponse {
  readonly items: ReadonlyArray<DiscoverItem>;
  readonly ordinals: ReadonlyArray<number>;
  readonly queue: string;
  readonly token: string | undefined;
  readonly rankingVersion: string;
  readonly hasMore: boolean;
}

export interface DiscoverScopedResponse {
  readonly items: ReadonlyArray<DiscoverItem>;
  readonly sequence: string;
  readonly nextAfter: number;
  readonly hasMore: boolean;
}

/** Constitution §4 identity separation: synthetic QA IDs use a dedicated prefix. */
export const QA_SYNTHETIC_ID_PREFIX: string = 'qa-synthetic-';

export function isQaSyntheticId(id: string): boolean {
  return id.startsWith(QA_SYNTHETIC_ID_PREFIX);
}

/**
 * Formats period metadata for Content V1 Basic Info: when `periodLabel` is
 * present, dynasty and dateText are deduplicated instead of repeated.
 */
export function formatCatalogPeriodLine(detail: CatalogDetail): string {
  if (detail.periodLabel !== undefined && detail.periodLabel.trim().length > 0) {
    return detail.periodLabel.trim();
  }
  const parts: string[] = [];
  if (detail.dynasty !== undefined && detail.dynasty.trim().length > 0) {
    parts.push(detail.dynasty.trim());
  }
  if (detail.dateText !== undefined && detail.dateText.trim().length > 0) {
    parts.push(detail.dateText.trim());
  }
  return parts.join(' · ');
}

export function formatCatalogRegionLine(detail: CatalogDetail): string {
  const parts: string[] = [];
  if (detail.province !== undefined && detail.province.trim().length > 0) {
    parts.push(detail.province.trim());
  }
  if (detail.prefecture !== undefined && detail.prefecture.trim().length > 0) {
    parts.push(detail.prefecture.trim());
  }
  if (detail.county !== undefined && detail.county.trim().length > 0) {
    parts.push(detail.county.trim());
  }
  return parts.join(' · ');
}

export function formatCitationScopeLabel(scope: CitationScope): string {
  switch (scope) {
    case 'record':
      return '条目';
    case 'description':
      return '简介';
    case 'transcription':
      return '释文';
    case 'historicalContext':
      return '历史背景';
    case 'scholarlyResearch':
      return '学术研究';
    default:
      return '资料';
  }
}

export function formatSearchMatchBadge(matchKind: SearchMatchKind): string {
  switch (matchKind) {
    case 'title-exact':
      return '标题精确匹配';
    case 'alias-exact':
      return '别名精确匹配';
    case 'normalized-exact':
      return '规范化精确匹配';
    case 'title-alias-partial':
      return '标题或别名匹配';
    case 'structured':
      return '基本资料匹配';
    case 'body':
      return '正文匹配';
    default:
      return '匹配';
  }
}
