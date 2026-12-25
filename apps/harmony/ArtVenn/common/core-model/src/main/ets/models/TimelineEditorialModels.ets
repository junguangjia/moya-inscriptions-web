import {
  CatalogMediaItem,
  CatalogSummaryItem
} from './CatalogModels';
import { WorkMediaItem } from './AuthProfileModels';

// ---------------------------------------------------------------------------
// Timeline (#526 independent dynasties + #537 part-based fast-load, no ceiling)
// ---------------------------------------------------------------------------

export type TimelineChapter =
  | '商'
  | '西周'
  | '春秋'
  | '战国'
  | '秦'
  | '西汉'
  | '东汉'
  | '三国'
  | '两晋'
  | '南北朝'
  | '隋'
  | '唐'
  | '五代十国'
  | '宋辽金夏'
  | '元'
  | '明'
  | '清'
  | '民国'
  | '当代';

export type TimelinePrecision = 'year' | 'reign' | 'period' | 'multi' | 'dynasty';

export interface TimelineEntry {
  readonly id: string;
  readonly title: string;
  readonly fullTitle: string;
  readonly startYear: number;
  readonly endYear: number;
  readonly precision: TimelinePrecision;
  readonly dateLabel: string | null;
  readonly onAxis: boolean;
  readonly chapter: TimelineChapter;
  readonly polity: string | null;
  readonly disputed: boolean;
  readonly groupId: string | null;
  readonly groupTitle: string | null;
  readonly province: string | null;
  readonly holder: string | null;
  readonly catalogId: string | null;
  readonly media: CatalogMediaItem | null;
}

export interface TimelinePayload {
  readonly entries: ReadonlyArray<TimelineEntry>;
}

export interface TimelineManifestPart {
  readonly id: string;
  readonly fromYear: number;
}

export interface TimelineManifest {
  readonly version: string;
  readonly parts: ReadonlyArray<TimelineManifestPart>;
}

export interface TimelinePartPayload {
  readonly entries: ReadonlyArray<TimelineEntry>;
}

export interface TimelinePostCounts {
  readonly counts: Record<string, number>;
}

export interface ContentTimelineEntryRef {
  readonly id: string;
  readonly title: string;
  readonly fullTitle: string;
}

export interface ContentTimelineEntryPayload {
  readonly entry: ContentTimelineEntryRef | null;
}

// ---------------------------------------------------------------------------
// Catalog Deep-Zoom 1024 px tiled blocks
// ---------------------------------------------------------------------------

export const CATALOG_ZOOM_BLOCK_EDGE: number = 1024;
export const CATALOG_ZOOM_BLOCK_OVERLAP: number = 2;
export const CATALOG_ZOOM_BLOCKS_MAX: number = 100;

export interface CatalogZoomBlocks {
  readonly width: number;
  readonly height: number;
  readonly edge: number;
  readonly overlap: number;
  readonly srcs: ReadonlyArray<string>;
}

export function computeCatalogZoomBlockCount(width: number, height: number): number {
  if (width <= 0 || height <= 0) {
    return 0;
  }
  return Math.ceil(width / CATALOG_ZOOM_BLOCK_EDGE) * Math.ceil(height / CATALOG_ZOOM_BLOCK_EDGE);
}

// ---------------------------------------------------------------------------
// Editorial Articles, BlockNote v1 AST, and Article Collections
// ---------------------------------------------------------------------------

export interface ArticleDocumentLimits {
  readonly blocks: number;
  readonly depth: number;
  readonly textCodePoints: number;
  readonly documentBytes: number;
  readonly imageReferences: number;
  readonly catalogRecords: number;
  readonly galleryImages: number;
  readonly titleCodePoints: number;
  readonly captionCodePoints: number;
  readonly blockEdits: number;
}

export const ARTICLE_DOCUMENT_LIMITS: ArticleDocumentLimits = {
  blocks: 400,
  depth: 3,
  textCodePoints: 40000,
  documentBytes: 1048576,
  imageReferences: 60,
  catalogRecords: 30,
  galleryImages: 20,
  titleCodePoints: 120,
  captionCodePoints: 200,
  blockEdits: 50
};

export type ArticlePresentation = 'news' | 'academic';
export type ArticleInlineColor = 'default' | 'gray' | 'red' | 'brown';
export type ArticleTextAlignment = 'left' | 'center' | 'right' | 'justify';
export type ArticleLineSpacing = 'normal' | 'compact' | 'relaxed';

export interface ArticleTextStyles {
  readonly bold?: boolean;
  readonly italic?: boolean;
  readonly underline?: boolean;
  readonly textColor?: ArticleInlineColor;
  readonly backgroundColor?: ArticleInlineColor;
}

export interface ArticleStyledText {
  readonly type: 'text';
  readonly text: string;
  readonly styles: ArticleTextStyles;
}

export interface ArticleInlineLink {
  readonly type: 'link';
  readonly href: string;
  readonly content: ReadonlyArray<ArticleStyledText>;
}

export type ArticleInlineContent = ArticleStyledText | ArticleInlineLink;

export type ArticleBlockType =
  | 'paragraph'
  | 'heading'
  | 'bulletListItem'
  | 'numberedListItem'
  | 'quote'
  | 'divider'
  | 'managedImage'
  | 'imageGallery'
  | 'catalogReference';

export interface ArticleBlockProps {
  readonly backgroundColor?: 'default';
  readonly textColor?: 'default';
  readonly textAlignment?: ArticleTextAlignment;
  readonly lineSpacing?: ArticleLineSpacing;
  readonly level?: 2 | 3;
  readonly start?: number;
  readonly refId?: string;
  readonly caption?: string;
  readonly alt?: string;
  readonly displayWidth?: number;
  readonly cropX?: number;
  readonly cropY?: number;
  readonly cropWidth?: number;
  readonly cropHeight?: number;
  readonly groupId?: string;
  readonly catalogId?: string;
}

export interface ArticleBlock {
  readonly id: string;
  readonly type: ArticleBlockType;
  readonly props: ArticleBlockProps;
  readonly content?: ReadonlyArray<ArticleInlineContent>;
  readonly children: ReadonlyArray<ArticleBlock>;
}

export interface ArticleMediaReference {
  readonly type: 'managed' | 'catalog';
  readonly itemId?: string;
  readonly catalogId?: string;
  readonly mediaId?: string;
}

export interface ArticleGalleryGroup {
  readonly referenceIds: ReadonlyArray<string>;
}

export interface ArticleDocument {
  readonly format: 'blocknote';
  readonly version: 1;
  readonly blocks: ReadonlyArray<ArticleBlock>;
  readonly references: Record<string, ArticleMediaReference>;
  readonly galleries: Record<string, ArticleGalleryGroup>;
}

export type ArticleUnavailableReason = 'media_unavailable' | 'catalog_unavailable';

export interface ArticleResolvedReference {
  readonly type: 'managed' | 'catalog' | 'unavailable';
  readonly workMedia?: WorkMediaItem;
  readonly catalogMedia?: CatalogMediaItem;
  readonly reason?: ArticleUnavailableReason;
}

export interface ArticleSummary {
  readonly id: string;
  readonly presentation: ArticlePresentation;
  readonly title: string;
  readonly subtitle: string | null;
  readonly summary: string | null;
  readonly section: string | null;
  readonly issue: string | null;
  readonly byline: string;
  readonly cover: CatalogMediaItem | null;
  readonly managedCover?: WorkMediaItem | null;
  readonly firstPublishedAt: string;
  readonly publishedAt: string;
  readonly updatedAt: string;
}

export interface ArticleSection {
  readonly heading: string | null;
  readonly paragraphs: ReadonlyArray<string>;
  readonly image: CatalogMediaItem | null;
  readonly imageCaption: string | null;
}

export interface ArticleCitation {
  readonly text: string;
  readonly url: string | null;
}

export interface ArticleDetail {
  readonly id: string;
  readonly presentation: ArticlePresentation;
  readonly title: string;
  readonly subtitle: string | null;
  readonly summary: string | null;
  readonly section: string | null;
  readonly issue: string | null;
  readonly byline: string;
  readonly cover: CatalogMediaItem | null;
  readonly managedCover?: WorkMediaItem | null;
  readonly firstPublishedAt: string;
  readonly publishedAt: string;
  readonly updatedAt: string;
  readonly intro: string | null;
  readonly sections: ReadonlyArray<ArticleSection>;
  readonly citations: ReadonlyArray<ArticleCitation>;
  readonly document?: ArticleDocument;
  readonly resolvedReferences?: Record<string, ArticleResolvedReference>;
}

export interface ArticlePage {
  readonly items: ReadonlyArray<ArticleSummary>;
  readonly total: number;
  readonly page: number;
  readonly pageSize: number;
  readonly totalPages: number;
}

export interface ArticleCollectionSummary {
  readonly id: string;
  readonly title: string;
  readonly subtitle: string | null;
  readonly summary: string | null;
  readonly category: string | null;
  readonly issue: string | null;
  readonly cover: CatalogMediaItem | null;
  readonly memberTotal: number;
  readonly firstPublishedAt: string;
  readonly publishedAt: string;
  readonly updatedAt: string;
}

export interface ArticleCollectionMember {
  readonly kind: 'article' | 'catalog';
  readonly position: number;
  readonly article?: ArticleSummary;
  readonly record?: CatalogSummaryItem;
}

export interface ArticleCollectionDetail {
  readonly id: string;
  readonly title: string;
  readonly subtitle: string | null;
  readonly summary: string | null;
  readonly category: string | null;
  readonly issue: string | null;
  readonly cover: CatalogMediaItem | null;
  readonly memberTotal: number;
  readonly firstPublishedAt: string;
  readonly publishedAt: string;
  readonly updatedAt: string;
  readonly members: ReadonlyArray<ArticleCollectionMember>;
}

export interface ArticleCollectionPage {
  readonly items: ReadonlyArray<ArticleCollectionSummary>;
  readonly total: number;
  readonly page: number;
  readonly pageSize: number;
  readonly totalPages: number;
}
