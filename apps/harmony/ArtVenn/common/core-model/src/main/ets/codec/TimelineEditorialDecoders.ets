import {
  DecodeResult,
  JsonRecord,
  decodeFail,
  decodeOk,
  parseJsonRecord,
  readOptionalBoolean,
  readOptionalNumber,
  readOptionalString
} from './TolerantCodec';
import {
  decodeCatalogSummaryRecord,
  decodeMediaItem
} from './CatalogDecoders';
import { decodeWorkMediaRecord } from './AuthProfileDecoders';
import { isSafeExternalLinkUrl, isSafeHttpUrl } from '../url/UrlBoundary';
import {
  ARTICLE_DOCUMENT_LIMITS,
  ArticleBlock,
  ArticleBlockProps,
  ArticleBlockType,
  ArticleCitation,
  ArticleCollectionDetail,
  ArticleCollectionMember,
  ArticleCollectionPage,
  ArticleCollectionSummary,
  ArticleDetail,
  ArticleDocument,
  ArticleGalleryGroup,
  ArticleInlineColor,
  ArticleInlineContent,
  ArticleLineSpacing,
  ArticleMediaReference,
  ArticlePage,
  ArticlePresentation,
  ArticleResolvedReference,
  ArticleSection,
  ArticleStyledText,
  ArticleSummary,
  ArticleTextAlignment,
  ArticleTextStyles,
  ArticleUnavailableReason,
  CATALOG_ZOOM_BLOCK_EDGE,
  CATALOG_ZOOM_BLOCK_OVERLAP,
  CATALOG_ZOOM_BLOCKS_MAX,
  CatalogZoomBlocks,
  ContentTimelineEntryPayload,
  ContentTimelineEntryRef,
  TimelineChapter,
  TimelineEntry,
  TimelineManifest,
  TimelineManifestPart,
  TimelinePartPayload,
  TimelinePayload,
  TimelinePostCounts,
  TimelinePrecision,
  computeCatalogZoomBlockCount
} from '../models/TimelineEditorialModels';

const TIMELINE_CHAPTERS: ReadonlyArray<TimelineChapter> = [
  '商',
  '西周',
  '春秋',
  '战国',
  '秦',
  '西汉',
  '东汉',
  '三国',
  '两晋',
  '南北朝',
  '隋',
  '唐',
  '五代十国',
  '宋辽金夏',
  '元',
  '明',
  '清',
  '民国',
  '当代'
];

const TIMELINE_PRECISIONS: ReadonlyArray<TimelinePrecision> = [
  'year',
  'reign',
  'period',
  'multi',
  'dynasty'
];

const INLINE_COLORS: ReadonlyArray<ArticleInlineColor> = ['default', 'gray', 'red', 'brown'];
const TEXT_ALIGNMENTS: ReadonlyArray<ArticleTextAlignment> = ['left', 'center', 'right', 'justify'];
const LINE_SPACINGS: ReadonlyArray<ArticleLineSpacing> = ['normal', 'compact', 'relaxed'];
const BLOCK_TYPES: ReadonlyArray<ArticleBlockType> = [
  'paragraph',
  'heading',
  'bulletListItem',
  'numberedListItem',
  'quote',
  'divider',
  'managedImage',
  'imageGallery',
  'catalogReference'
];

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

function readNullableString(rec: JsonRecord, key: string): string | null {
  const v = rec[key];
  if (typeof v === 'string' && v.length > 0) {
    return v;
  }
  return null;
}

function parseTimelineChapter(raw: string | undefined): TimelineChapter | undefined {
  if (raw === undefined) {
    return undefined;
  }
  for (let i = 0; i < TIMELINE_CHAPTERS.length; i++) {
    if (TIMELINE_CHAPTERS[i] === raw) {
      return TIMELINE_CHAPTERS[i];
    }
  }
  return undefined;
}

function parseTimelinePrecision(raw: string | undefined): TimelinePrecision | undefined {
  if (raw === undefined) {
    return undefined;
  }
  for (let i = 0; i < TIMELINE_PRECISIONS.length; i++) {
    if (TIMELINE_PRECISIONS[i] === raw) {
      return TIMELINE_PRECISIONS[i];
    }
  }
  return undefined;
}

function decodeTimelineEntryRecord(raw: Object | null | undefined): TimelineEntry | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const id = readOptionalString(rec, 'id');
  const title = readOptionalString(rec, 'title');
  const fullTitle = readOptionalString(rec, 'fullTitle');
  const startYear = readOptionalNumber(rec, 'startYear');
  const endYear = readOptionalNumber(rec, 'endYear');
  const precision = parseTimelinePrecision(readOptionalString(rec, 'precision'));
  const chapter = parseTimelineChapter(readOptionalString(rec, 'chapter'));
  if (
    id === undefined ||
    title === undefined ||
    fullTitle === undefined ||
    startYear === undefined ||
    endYear === undefined ||
    precision === undefined ||
    chapter === undefined ||
    endYear < startYear
  ) {
    return undefined;
  }
  const rawMedia = rec['media'];
  const media = rawMedia === null || rawMedia === undefined ? null : (decodeMediaItem(rawMedia) ?? null);
  return {
    id,
    title,
    fullTitle,
    startYear,
    endYear,
    precision,
    dateLabel: readNullableString(rec, 'dateLabel'),
    onAxis: readOptionalBoolean(rec, 'onAxis') ?? true,
    chapter,
    polity: readNullableString(rec, 'polity'),
    disputed: readOptionalBoolean(rec, 'disputed') ?? false,
    groupId: readNullableString(rec, 'groupId'),
    groupTitle: readNullableString(rec, 'groupTitle'),
    province: readNullableString(rec, 'province'),
    holder: readNullableString(rec, 'holder'),
    catalogId: readNullableString(rec, 'catalogId'),
    media
  };
}

export function decodeTimeline(rawJson: string): DecodeResult<TimelinePayload> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'timeline');
  }
  const rawEntries = parsed.value['entries'];
  if (!Array.isArray(rawEntries)) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'entries');
  }
  const entries: TimelineEntry[] = [];
  for (let i = 0; i < rawEntries.length; i++) {
    const entry = decodeTimelineEntryRecord(rawEntries[i] as Object);
    if (entry !== undefined) {
      entries.push(entry);
    }
  }
  const payload: TimelinePayload = { entries };
  return decodeOk(payload);
}

export function decodeTimelineManifest(rawJson: string): DecodeResult<TimelineManifest> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'manifest');
  }
  const version = readOptionalString(parsed.value, 'version');
  const rawParts = parsed.value['parts'];
  if (version === undefined || !Array.isArray(rawParts)) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'version');
  }
  const parts: TimelineManifestPart[] = [];
  for (let i = 0; i < rawParts.length; i++) {
    const pRec = asRecord(rawParts[i] as Object);
    if (pRec === undefined) {
      return decodeFail('WRONG_FIELD_TYPE', 'parts');
    }
    const id = readOptionalString(pRec, 'id');
    const fromYear = readOptionalNumber(pRec, 'fromYear');
    if (id === undefined || fromYear === undefined) {
      return decodeFail('MISSING_REQUIRED_FIELD', 'parts');
    }
    if (parts.length > 0 && fromYear <= parts[parts.length - 1].fromYear) {
      return decodeFail('WRONG_FIELD_TYPE', 'fromYear');
    }
    parts.push({ id, fromYear });
  }
  const manifest: TimelineManifest = { version, parts };
  return decodeOk(manifest);
}

export function decodeTimelinePart(rawJson: string): DecodeResult<TimelinePartPayload> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'part');
  }
  const rawEntries = parsed.value['entries'];
  if (!Array.isArray(rawEntries) || rawEntries.length === 0) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'entries');
  }
  const entries: TimelineEntry[] = [];
  for (let i = 0; i < rawEntries.length; i++) {
    const entry = decodeTimelineEntryRecord(rawEntries[i] as Object);
    if (entry !== undefined) {
      entries.push(entry);
    }
  }
  const part: TimelinePartPayload = { entries };
  return decodeOk(part);
}

export function decodeTimelinePostCounts(rawJson: string): DecodeResult<TimelinePostCounts> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'postCounts');
  }
  const rawCounts = asRecord(parsed.value['counts']);
  if (rawCounts === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'counts');
  }
  const counts: Record<string, number> = {};
  const keys = Object.keys(rawCounts);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    if (k === '__proto__' || k === 'constructor' || k === 'prototype') {
      continue;
    }
    const v = rawCounts[k];
    if (typeof v === 'number' && Number.isInteger(v) && v > 0) {
      counts[k] = v;
    }
  }
  const result: TimelinePostCounts = { counts };
  return decodeOk(result);
}

export function decodeContentTimelineEntry(rawJson: string): DecodeResult<ContentTimelineEntryPayload> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'contentTimelineEntry');
  }
  const rawEntry = parsed.value['entry'];
  if (rawEntry === null || rawEntry === undefined) {
    const emptyPayload: ContentTimelineEntryPayload = { entry: null };
    return decodeOk(emptyPayload);
  }
  const rec = asRecord(rawEntry);
  if (rec === undefined) {
    return decodeFail('WRONG_FIELD_TYPE', 'entry');
  }
  const id = readOptionalString(rec, 'id');
  const title = readOptionalString(rec, 'title');
  const fullTitle = readOptionalString(rec, 'fullTitle');
  if (id === undefined || title === undefined || fullTitle === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'entry');
  }
  const entry: ContentTimelineEntryRef = { id, title, fullTitle };
  const payload: ContentTimelineEntryPayload = { entry };
  return decodeOk(payload);
}

export function decodeCatalogZoomBlocks(rawJson: string): DecodeResult<CatalogZoomBlocks> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'zoomBlocks');
  }
  const width = readOptionalNumber(parsed.value, 'width');
  const height = readOptionalNumber(parsed.value, 'height');
  const edge = readOptionalNumber(parsed.value, 'edge');
  const overlap = readOptionalNumber(parsed.value, 'overlap');
  const rawSrcs = parsed.value['srcs'];
  if (
    width === undefined ||
    height === undefined ||
    width <= 0 ||
    height <= 0 ||
    edge !== CATALOG_ZOOM_BLOCK_EDGE ||
    overlap !== CATALOG_ZOOM_BLOCK_OVERLAP ||
    !Array.isArray(rawSrcs)
  ) {
    return decodeFail('WRONG_FIELD_TYPE', 'zoomBlocks');
  }
  const expectedCount = computeCatalogZoomBlockCount(width, height);
  if (rawSrcs.length < 2 || rawSrcs.length > CATALOG_ZOOM_BLOCKS_MAX || rawSrcs.length !== expectedCount) {
    return decodeFail('WRONG_FIELD_TYPE', 'srcs');
  }
  const srcs: string[] = [];
  for (let i = 0; i < rawSrcs.length; i++) {
    const val: Object = rawSrcs[i] as Object;
    if (typeof val !== 'string' || !isSafeHttpUrl(val as string, true)) {
      return decodeFail('WRONG_FIELD_TYPE', 'srcs');
    }
    srcs.push(val as string);
  }
  const blocks: CatalogZoomBlocks = { width, height, edge, overlap, srcs };
  return decodeOk(blocks);
}

// ---------------------------------------------------------------------------
// Editorial Articles, BlockNote v1 AST & Collections Decoders
// ---------------------------------------------------------------------------

function parseInlineColor(raw: string | undefined): ArticleInlineColor | undefined {
  if (raw === undefined) {
    return undefined;
  }
  for (let i = 0; i < INLINE_COLORS.length; i++) {
    if (INLINE_COLORS[i] === raw) {
      return INLINE_COLORS[i];
    }
  }
  return undefined;
}

function parseTextAlignment(raw: string | undefined): ArticleTextAlignment | undefined {
  if (raw === undefined) {
    return undefined;
  }
  for (let i = 0; i < TEXT_ALIGNMENTS.length; i++) {
    if (TEXT_ALIGNMENTS[i] === raw) {
      return TEXT_ALIGNMENTS[i];
    }
  }
  return undefined;
}

function parseLineSpacing(raw: string | undefined): ArticleLineSpacing | undefined {
  if (raw === undefined) {
    return undefined;
  }
  for (let i = 0; i < LINE_SPACINGS.length; i++) {
    if (LINE_SPACINGS[i] === raw) {
      return LINE_SPACINGS[i];
    }
  }
  return undefined;
}

function parseBlockType(raw: string | undefined): ArticleBlockType | undefined {
  if (raw === undefined) {
    return undefined;
  }
  for (let i = 0; i < BLOCK_TYPES.length; i++) {
    if (BLOCK_TYPES[i] === raw) {
      return BLOCK_TYPES[i];
    }
  }
  return undefined;
}

function decodeStyledText(raw: Object | null | undefined): ArticleStyledText | undefined {
  const rec = asRecord(raw);
  if (rec === undefined || readOptionalString(rec, 'type') !== 'text') {
    return undefined;
  }
  const rawText = rec['text'];
  if (typeof rawText !== 'string') {
    return undefined;
  }
  const stylesRec = asRecord(rec['styles']);
  const styles: ArticleTextStyles = {
    bold: stylesRec !== undefined ? readOptionalBoolean(stylesRec, 'bold') : undefined,
    italic: stylesRec !== undefined ? readOptionalBoolean(stylesRec, 'italic') : undefined,
    underline: stylesRec !== undefined ? readOptionalBoolean(stylesRec, 'underline') : undefined,
    textColor: stylesRec !== undefined ? parseInlineColor(readOptionalString(stylesRec, 'textColor')) : undefined,
    backgroundColor: stylesRec !== undefined
      ? parseInlineColor(readOptionalString(stylesRec, 'backgroundColor'))
      : undefined
  };
  return { type: 'text', text: rawText, styles };
}

function decodeInlineContentList(raw: Object | null | undefined): ArticleInlineContent[] {
  const arr = asArray(raw);
  const out: ArticleInlineContent[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRecord(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const kind = readOptionalString(rec, 'type');
    if (kind === 'text') {
      const styled = decodeStyledText(rec);
      if (styled !== undefined) {
        out.push(styled);
      }
    } else if (kind === 'link') {
      const href = readOptionalString(rec, 'href');
      if (href === undefined || !isSafeExternalLinkUrl(href)) {
        continue;
      }
      const rawChildren = asArray(rec['content']);
      const children: ArticleStyledText[] = [];
      for (let j = 0; j < rawChildren.length; j++) {
        const part = decodeStyledText(rawChildren[j]);
        if (part !== undefined) {
          children.push(part);
        }
      }
      if (children.length > 0) {
        out.push({ type: 'link', href, content: children });
      }
    }
  }
  return out;
}

function decodeBlockList(
  raw: Object | null | undefined,
  depth: number,
  counter: number[]
): ArticleBlock[] {
  if (depth > ARTICLE_DOCUMENT_LIMITS.depth) {
    return [];
  }
  const arr = asArray(raw);
  const out: ArticleBlock[] = [];
  for (let i = 0; i < arr.length; i++) {
    if (counter[0] >= ARTICLE_DOCUMENT_LIMITS.blocks) {
      break;
    }
    const rec = asRecord(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const blockType = parseBlockType(readOptionalString(rec, 'type'));
    if (id === undefined || blockType === undefined) {
      continue;
    }
    counter[0] += 1;
    const pRec = asRecord(rec['props']);
    const rawLevel = pRec !== undefined ? readOptionalNumber(pRec, 'level') : undefined;
    const level: 2 | 3 | undefined = rawLevel === 2 ? 2 : (rawLevel === 3 ? 3 : undefined);
    const props: ArticleBlockProps = {
      backgroundColor: pRec !== undefined && readOptionalString(pRec, 'backgroundColor') === 'default'
        ? 'default'
        : undefined,
      textColor: pRec !== undefined && readOptionalString(pRec, 'textColor') === 'default'
        ? 'default'
        : undefined,
      textAlignment: pRec !== undefined ? parseTextAlignment(readOptionalString(pRec, 'textAlignment')) : undefined,
      lineSpacing: pRec !== undefined ? parseLineSpacing(readOptionalString(pRec, 'lineSpacing')) : undefined,
      level,
      start: pRec !== undefined ? readOptionalNumber(pRec, 'start') : undefined,
      refId: pRec !== undefined ? readOptionalString(pRec, 'refId') : undefined,
      caption: pRec !== undefined && typeof pRec['caption'] === 'string' ? (pRec['caption'] as string) : undefined,
      alt: pRec !== undefined && typeof pRec['alt'] === 'string' ? (pRec['alt'] as string) : undefined,
      displayWidth: pRec !== undefined ? readOptionalNumber(pRec, 'displayWidth') : undefined,
      cropX: pRec !== undefined ? readOptionalNumber(pRec, 'cropX') : undefined,
      cropY: pRec !== undefined ? readOptionalNumber(pRec, 'cropY') : undefined,
      cropWidth: pRec !== undefined ? readOptionalNumber(pRec, 'cropWidth') : undefined,
      cropHeight: pRec !== undefined ? readOptionalNumber(pRec, 'cropHeight') : undefined,
      groupId: pRec !== undefined ? readOptionalString(pRec, 'groupId') : undefined,
      catalogId: pRec !== undefined ? readOptionalString(pRec, 'catalogId') : undefined
    };

    const hasInline =
      blockType === 'paragraph' ||
      blockType === 'heading' ||
      blockType === 'bulletListItem' ||
      blockType === 'numberedListItem' ||
      blockType === 'quote';
    const content = hasInline ? decodeInlineContentList(rec['content']) : undefined;
    const children =
      depth < ARTICLE_DOCUMENT_LIMITS.depth && (blockType === 'bulletListItem' || blockType === 'numberedListItem')
        ? decodeBlockList(rec['children'], depth + 1, counter)
        : [];
    out.push({ id, type: blockType, props, content, children });
  }
  return out;
}

export function decodeArticleDocumentRecord(raw: Object | null | undefined): ArticleDocument | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  if (readOptionalString(rec, 'format') !== 'blocknote' || readOptionalNumber(rec, 'version') !== 1) {
    return undefined;
  }
  const counter: number[] = [0];
  const blocks = decodeBlockList(rec['blocks'], 1, counter);
  if (blocks.length === 0) {
    return undefined;
  }

  const references: Record<string, ArticleMediaReference> = {};
  const refsRec = asRecord(rec['references']);
  if (refsRec !== undefined) {
    const keys = Object.keys(refsRec);
    for (let i = 0; i < keys.length; i++) {
      const k = keys[i];
      if (k === '__proto__' || k === 'constructor' || k === 'prototype') {
        continue;
      }
      const refObj = asRecord(refsRec[k]);
      if (refObj === undefined) {
        continue;
      }
      const rType = readOptionalString(refObj, 'type');
      if (rType === 'managed') {
        const itemId = readOptionalString(refObj, 'itemId');
        if (itemId !== undefined) {
          references[k] = { type: 'managed', itemId };
        }
      } else if (rType === 'catalog') {
        const catalogId = readOptionalString(refObj, 'catalogId');
        const mediaId = readOptionalString(refObj, 'mediaId');
        if (catalogId !== undefined && mediaId !== undefined) {
          references[k] = { type: 'catalog', catalogId, mediaId };
        }
      }
    }
  }

  const galleries: Record<string, ArticleGalleryGroup> = {};
  const galRec = asRecord(rec['galleries']);
  if (galRec !== undefined) {
    const keys = Object.keys(galRec);
    for (let i = 0; i < keys.length; i++) {
      const k = keys[i];
      if (k === '__proto__' || k === 'constructor' || k === 'prototype') {
        continue;
      }
      const gObj = asRecord(galRec[k]);
      if (gObj === undefined) {
        continue;
      }
      const rawRefIds = asArray(gObj['referenceIds']);
      const refIds: string[] = [];
      for (let j = 0; j < rawRefIds.length; j++) {
        if (typeof rawRefIds[j] === 'string' && (rawRefIds[j] as string).length > 0) {
          refIds.push(rawRefIds[j] as string);
        }
      }
      if (refIds.length > 0) {
        galleries[k] = { referenceIds: refIds };
      }
    }
  }

  return { format: 'blocknote', version: 1, blocks, references, galleries };
}

function decodeResolvedReferences(
  raw: Object | null | undefined
): Record<string, ArticleResolvedReference> | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const out: Record<string, ArticleResolvedReference> = {};
  const keys = Object.keys(rec);
  for (let i = 0; i < keys.length; i++) {
    const k = keys[i];
    if (k === '__proto__' || k === 'constructor' || k === 'prototype') {
      continue;
    }
    const entryRec = asRecord(rec[k]);
    if (entryRec === undefined) {
      continue;
    }
    const rType = readOptionalString(entryRec, 'type');
    if (rType === 'managed') {
      const workMedia = decodeWorkMediaRecord(entryRec['media']);
      if (workMedia !== undefined) {
        out[k] = { type: 'managed', workMedia };
      }
    } else if (rType === 'catalog') {
      const catalogMedia = decodeMediaItem(entryRec['media']);
      if (catalogMedia !== undefined) {
        out[k] = { type: 'catalog', catalogMedia };
      }
    } else if (rType === 'unavailable') {
      const rawReason = readOptionalString(entryRec, 'reason');
      const reason: ArticleUnavailableReason =
        rawReason === 'catalog_unavailable' ? 'catalog_unavailable' : 'media_unavailable';
      out[k] = { type: 'unavailable', reason };
    }
  }
  return out;
}

function decodeArticleSummaryRecord(raw: Object | null | undefined): ArticleSummary | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const id = readOptionalString(rec, 'id');
  const rawPres = readOptionalString(rec, 'presentation');
  const title = readOptionalString(rec, 'title');
  const byline = readOptionalString(rec, 'byline');
  const firstPublishedAt = readOptionalString(rec, 'firstPublishedAt');
  const publishedAt = readOptionalString(rec, 'publishedAt');
  const updatedAt = readOptionalString(rec, 'updatedAt');
  if (
    id === undefined ||
    (rawPres !== 'news' && rawPres !== 'academic') ||
    title === undefined ||
    byline === undefined ||
    firstPublishedAt === undefined ||
    publishedAt === undefined ||
    updatedAt === undefined
  ) {
    return undefined;
  }
  const presentation: ArticlePresentation = rawPres;
  const cover = rec['cover'] === null || rec['cover'] === undefined ? null : (decodeMediaItem(rec['cover']) ?? null);
  const rawManaged = rec['managedCover'];
  const managedCover = rawManaged === undefined
    ? undefined
    : (rawManaged === null ? null : (decodeWorkMediaRecord(rawManaged) ?? null));
  return {
    id,
    presentation,
    title,
    subtitle: readNullableString(rec, 'subtitle'),
    summary: readNullableString(rec, 'summary'),
    section: readNullableString(rec, 'section'),
    issue: readNullableString(rec, 'issue'),
    byline,
    cover,
    managedCover,
    firstPublishedAt,
    publishedAt,
    updatedAt
  };
}

export function decodeArticlePage(rawJson: string): DecodeResult<ArticlePage> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articlePage');
  }
  const rawItems = asArray(parsed.value['items']);
  const items: ArticleSummary[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const summary = decodeArticleSummaryRecord(rawItems[i]);
    if (summary !== undefined) {
      items.push(summary);
    }
  }
  const page: ArticlePage = {
    items,
    total: readOptionalNumber(parsed.value, 'total') ?? items.length,
    page: readOptionalNumber(parsed.value, 'page') ?? 1,
    pageSize: readOptionalNumber(parsed.value, 'pageSize') ?? 12,
    totalPages: readOptionalNumber(parsed.value, 'totalPages') ?? 0
  };
  return decodeOk(page);
}

export function decodeArticleDetail(rawJson: string): DecodeResult<ArticleDetail> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleDetail');
  }
  const summary = decodeArticleSummaryRecord(parsed.value);
  if (summary === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'articleSummary');
  }
  const rawSections = asArray(parsed.value['sections']);
  const sections: ArticleSection[] = [];
  for (let i = 0; i < rawSections.length; i++) {
    const sRec = asRecord(rawSections[i]);
    if (sRec === undefined) {
      continue;
    }
    const rawParas = asArray(sRec['paragraphs']);
    const paragraphs: string[] = [];
    for (let j = 0; j < rawParas.length; j++) {
      if (typeof rawParas[j] === 'string' && (rawParas[j] as string).length > 0) {
        paragraphs.push(rawParas[j] as string);
      }
    }
    if (paragraphs.length === 0) {
      continue;
    }
    sections.push({
      heading: readNullableString(sRec, 'heading'),
      paragraphs,
      image: sRec['image'] === null || sRec['image'] === undefined ? null : (decodeMediaItem(sRec['image']) ?? null),
      imageCaption: readNullableString(sRec, 'imageCaption')
    });
  }

  const rawCitations = asArray(parsed.value['citations']);
  const citations: ArticleCitation[] = [];
  for (let i = 0; i < rawCitations.length; i++) {
    const cRec = asRecord(rawCitations[i]);
    if (cRec === undefined) {
      continue;
    }
    const text = readOptionalString(cRec, 'text');
    if (text === undefined) {
      continue;
    }
    const rawUrl = readNullableString(cRec, 'url');
    const url = rawUrl !== null && isSafeExternalLinkUrl(rawUrl) ? rawUrl : null;
    citations.push({ text, url });
  }

  const doc = parsed.value['document'] !== undefined
    ? decodeArticleDocumentRecord(parsed.value['document'])
    : undefined;
  const resolvedReferences = parsed.value['resolvedReferences'] !== undefined
    ? decodeResolvedReferences(parsed.value['resolvedReferences'])
    : undefined;

  const detail: ArticleDetail = {
    id: summary.id,
    presentation: summary.presentation,
    title: summary.title,
    subtitle: summary.subtitle,
    summary: summary.summary,
    section: summary.section,
    issue: summary.issue,
    byline: summary.byline,
    cover: summary.cover,
    managedCover: summary.managedCover,
    firstPublishedAt: summary.firstPublishedAt,
    publishedAt: summary.publishedAt,
    updatedAt: summary.updatedAt,
    intro: readNullableString(parsed.value, 'intro'),
    sections,
    citations,
    document: doc,
    resolvedReferences
  };
  return decodeOk(detail);
}

function decodeCollectionSummaryRecord(raw: Object | null | undefined): ArticleCollectionSummary | undefined {
  const rec = asRecord(raw);
  if (rec === undefined) {
    return undefined;
  }
  const id = readOptionalString(rec, 'id');
  const title = readOptionalString(rec, 'title');
  const firstPublishedAt = readOptionalString(rec, 'firstPublishedAt');
  const publishedAt = readOptionalString(rec, 'publishedAt');
  const updatedAt = readOptionalString(rec, 'updatedAt');
  if (
    id === undefined ||
    title === undefined ||
    firstPublishedAt === undefined ||
    publishedAt === undefined ||
    updatedAt === undefined
  ) {
    return undefined;
  }
  return {
    id,
    title,
    subtitle: readNullableString(rec, 'subtitle'),
    summary: readNullableString(rec, 'summary'),
    category: readNullableString(rec, 'category'),
    issue: readNullableString(rec, 'issue'),
    cover: rec['cover'] === null || rec['cover'] === undefined ? null : (decodeMediaItem(rec['cover']) ?? null),
    memberTotal: readOptionalNumber(rec, 'memberTotal') ?? 0,
    firstPublishedAt,
    publishedAt,
    updatedAt
  };
}

export function decodeArticleCollectionPage(rawJson: string): DecodeResult<ArticleCollectionPage> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleCollectionPage');
  }
  const rawItems = asArray(parsed.value['items']);
  const items: ArticleCollectionSummary[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const col = decodeCollectionSummaryRecord(rawItems[i]);
    if (col !== undefined) {
      items.push(col);
    }
  }
  const page: ArticleCollectionPage = {
    items,
    total: readOptionalNumber(parsed.value, 'total') ?? items.length,
    page: readOptionalNumber(parsed.value, 'page') ?? 1,
    pageSize: readOptionalNumber(parsed.value, 'pageSize') ?? 12,
    totalPages: readOptionalNumber(parsed.value, 'totalPages') ?? 0
  };
  return decodeOk(page);
}

export function decodeArticleCollectionDetail(rawJson: string): DecodeResult<ArticleCollectionDetail> {
  const parsed = parseJsonRecord(rawJson);
  if (!parsed.ok || parsed.value === undefined) {
    return decodeFail(parsed.failureCategory ?? 'INVALID_JSON', parsed.fieldName ?? 'articleCollectionDetail');
  }
  const summary = decodeCollectionSummaryRecord(parsed.value);
  if (summary === undefined) {
    return decodeFail('MISSING_REQUIRED_FIELD', 'collectionSummary');
  }
  const rawMembers = asArray(parsed.value['members']);
  const members: ArticleCollectionMember[] = [];
  for (let i = 0; i < rawMembers.length; i++) {
    const mRec = asRecord(rawMembers[i]);
    if (mRec === undefined) {
      continue;
    }
    const kind = readOptionalString(mRec, 'kind');
    const position = readOptionalNumber(mRec, 'position') ?? i;
    if (kind === 'article') {
      const article = decodeArticleSummaryRecord(mRec['article']);
      if (article !== undefined) {
        members.push({ kind: 'article', position, article });
      }
    } else if (kind === 'catalog') {
      const catRec = asRecord(mRec['record']);
      const record = catRec !== undefined ? decodeCatalogSummaryRecord(catRec) : undefined;
      if (record !== undefined) {
        members.push({ kind: 'catalog', position, record });
      }
    }
  }
  members.sort((a: ArticleCollectionMember, b: ArticleCollectionMember) => a.position - b.position);
  const colDetail: ArticleCollectionDetail = {
    id: summary.id,
    title: summary.title,
    subtitle: summary.subtitle,
    summary: summary.summary,
    category: summary.category,
    issue: summary.issue,
    cover: summary.cover,
    memberTotal: summary.memberTotal,
    firstPublishedAt: summary.firstPublishedAt,
    publishedAt: summary.publishedAt,
    updatedAt: summary.updatedAt,
    members
  };
  return decodeOk(colDetail);
}
