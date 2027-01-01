import {
  ARTICLE_DOCUMENT_LIMITS,
  ArticleBlock,
  ArticleBlockEdit,
  ArticleBlockProps,
  ArticleBlockType,
  ArticleDocument,
  ArticleGalleryGroup,
  ArticleInlineColor,
  ArticleInlineContent,
  ArticleLineSpacing,
  ArticleMediaReference,
  ArticleStyledText,
  ArticleTextAlignment,
  ArticleTextStyles,
  MEDIA_CROP_MINIMUM,
  countCodePoints,
  createEmptyArticleDocument,
  hasNulOrLoneSurrogate,
  isSafeExternalLinkUrl
} from '@artvenn/core-model';

export const ARTICLE_UNDO_MAX_STEPS: number = 20;

export interface LocalDraftValidationOutcome {
  readonly ok: boolean;
  readonly issues: ReadonlyArray<string>;
  readonly blockCount: number;
  readonly textCodePoints: number;
  readonly documentBytes: number;
}

export interface ArticleEditorSnapshot {
  readonly title: string;
  readonly coverRefId: string | null;
  readonly document: ArticleDocument;
}

export interface ManagedImageFrameUpdate {
  readonly displayWidth?: number;
  readonly caption?: string;
  readonly alt?: string;
  readonly clearCrop?: boolean;
  readonly cropX?: number;
  readonly cropY?: number;
  readonly cropWidth?: number;
  readonly cropHeight?: number;
}

export interface InlineRangeStyleSummary {
  readonly bold: boolean;
  readonly italic: boolean;
  readonly underline: boolean;
  readonly textColor: ArticleInlineColor;
  readonly backgroundColor: ArticleInlineColor;
  readonly linkHref: string;
}

export interface BlockSplitResult {
  readonly doc: ArticleDocument;
  readonly targetBlockId: string;
  readonly caretOffset: number;
}

export interface BlockMergeResult {
  readonly doc: ArticleDocument;
  readonly targetBlockId: string;
  readonly caretOffset: number;
  readonly handled: boolean;
}

export interface MarkdownShortcutMatch {
  readonly kind: 'convert' | 'divider';
  readonly targetType: ArticleBlockType;
  readonly headingLevel: 2 | 3;
  readonly remainingText: string;
}

let blockSeqCounter: number = 0;

export function generateStableArticleId(prefix: string = 'blk'): string {
  blockSeqCounter += 1;
  const ts = Date.now().toString(36);
  const seq = blockSeqCounter.toString(36);
  return `${prefix}_${ts}_${seq}`;
}

export function utf8ByteLength(text: string): number {
  let bytes = 0;
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    if (code < 0x80) {
      bytes += 1;
    } else if (code < 0x800) {
      bytes += 2;
    } else if (code >= 0xd800 && code <= 0xdbff && i + 1 < text.length) {
      const next = text.charCodeAt(i + 1);
      if (next >= 0xdc00 && next <= 0xdfff) {
        bytes += 4;
        i += 1;
      } else {
        bytes += 3;
      }
    } else {
      bytes += 3;
    }
  }
  return bytes;
}

function hasInvalidArticleControl(text: string): boolean {
  if (hasNulOrLoneSurrogate(text)) {
    return true;
  }
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if ((c >= 0 && c <= 8) || c === 0x0b || c === 0x0c || (c >= 0x0e && c <= 0x1f) || c === 0x7f) {
      return true;
    }
  }
  return false;
}

function cloneStyles(s: ArticleTextStyles): ArticleTextStyles {
  const out: Record<string, Object> = {};
  if (s.bold !== undefined) {
    out['bold'] = s.bold;
  }
  if (s.italic !== undefined) {
    out['italic'] = s.italic;
  }
  if (s.underline !== undefined) {
    out['underline'] = s.underline;
  }
  if (s.textColor !== undefined) {
    out['textColor'] = s.textColor;
  }
  if (s.backgroundColor !== undefined) {
    out['backgroundColor'] = s.backgroundColor;
  }
  return out as ArticleTextStyles;
}

function cloneInline(list: ReadonlyArray<ArticleInlineContent> | undefined): ArticleInlineContent[] {
  if (list === undefined) {
    return [];
  }
  const out: ArticleInlineContent[] = [];
  for (let i = 0; i < list.length; i++) {
    const part = list[i];
    if (part.type === 'text') {
      out.push({ type: 'text', text: part.text, styles: cloneStyles(part.styles) });
    } else {
      const children: ArticleStyledText[] = [];
      for (let j = 0; j < part.content.length; j++) {
        const sub = part.content[j];
        children.push({ type: 'text', text: sub.text, styles: cloneStyles(sub.styles) });
      }
      out.push({ type: 'link', href: part.href, content: children });
    }
  }
  return out;
}

/**
 * Strips any extraneous fields per `block.type` so the serialized JSON strictly
 * conforms to `articleDocumentSchema` (`z.strictObject` in `article-authoring.ts`).
 */
export function sanitizeBlockForWire(block: ArticleBlock): ArticleBlock {
  const children: ArticleBlock[] = [];
  if (block.type === 'bulletListItem' || block.type === 'numberedListItem') {
    for (let i = 0; i < block.children.length; i++) {
      const ch = block.children[i];
      if (ch.type === 'bulletListItem' || ch.type === 'numberedListItem') {
        children.push(sanitizeBlockForWire(ch));
      }
    }
  }

  if (block.type === 'divider') {
    const props: ArticleBlockProps = {};
    return { id: block.id, type: 'divider', props, children: [] };
  }
  if (block.type === 'imageGallery') {
    const props: ArticleBlockProps = { groupId: block.props.groupId ?? '' };
    return { id: block.id, type: 'imageGallery', props, children: [] };
  }
  if (block.type === 'catalogReference') {
    const props: ArticleBlockProps = { catalogId: block.props.catalogId ?? '' };
    return { id: block.id, type: 'catalogReference', props, children: [] };
  }
  if (block.type === 'managedImage') {
    const p = block.props;
    const hasFullCrop =
      p.cropX !== undefined &&
      p.cropY !== undefined &&
      p.cropWidth !== undefined &&
      p.cropHeight !== undefined;
    const rawProps: Record<string, Object> = {
      'refId': p.refId ?? '',
      'caption': p.caption ?? '',
      'alt': p.alt ?? ''
    };
    if (p.displayWidth !== undefined) {
      rawProps['displayWidth'] = Math.max(0.15, Math.min(1, p.displayWidth));
    }
    if (hasFullCrop) {
      rawProps['cropX'] = p.cropX!;
      rawProps['cropY'] = p.cropY!;
      rawProps['cropWidth'] = p.cropWidth!;
      rawProps['cropHeight'] = p.cropHeight!;
    }
    return { id: block.id, type: 'managedImage', props: rawProps as ArticleBlockProps, children: [] };
  }

  // Textual blocks: paragraph, heading, bulletListItem, numberedListItem, quote
  const rawProps: Record<string, Object> = {};
  if (block.props.textAlignment !== undefined) {
    rawProps['textAlignment'] = block.props.textAlignment;
  }
  if (block.props.lineSpacing !== undefined) {
    rawProps['lineSpacing'] = block.props.lineSpacing;
  }
  if (block.type === 'heading') {
    rawProps['level'] = block.props.level === 3 ? 3 : 2;
  }
  if (block.type === 'numberedListItem' && block.props.start !== undefined && block.props.start >= 1) {
    rawProps['start'] = Math.floor(block.props.start);
  }
  return {
    id: block.id,
    type: block.type,
    props: rawProps as ArticleBlockProps,
    content: cloneInline(block.content),
    children
  };
}

export function cloneArticleDocument(doc: ArticleDocument): ArticleDocument {
  const blocks: ArticleBlock[] = [];
  for (let i = 0; i < doc.blocks.length; i++) {
    blocks.push(sanitizeBlockForWire(doc.blocks[i]));
  }
  const references: Record<string, ArticleMediaReference> = {};
  const refKeys = Object.keys(doc.references);
  for (let i = 0; i < refKeys.length; i++) {
    const k = refKeys[i];
    if (k === '__proto__' || k === 'constructor' || k === 'prototype') {
      continue;
    }
    const r = doc.references[k];
    if (r.type === 'managed' && r.itemId !== undefined) {
      references[k] = { type: 'managed', itemId: r.itemId };
    } else if (r.type === 'catalog' && r.catalogId !== undefined && r.mediaId !== undefined) {
      references[k] = { type: 'catalog', catalogId: r.catalogId, mediaId: r.mediaId };
    }
  }
  const galleries: Record<string, ArticleGalleryGroup> = {};
  const galKeys = Object.keys(doc.galleries);
  for (let i = 0; i < galKeys.length; i++) {
    const k = galKeys[i];
    if (k === '__proto__' || k === 'constructor' || k === 'prototype') {
      continue;
    }
    galleries[k] = { referenceIds: doc.galleries[k].referenceIds.slice() };
  }
  return {
    format: 'blocknote',
    version: 1,
    blocks: blocks.length > 0 ? blocks : createEmptyArticleDocument().blocks,
    references,
    galleries
  };
}

/** Extracts plain visible text from a textual block's inline runs. */
export function extractBlockPlainText(block: ArticleBlock): string {
  if (block.content === undefined) {
    return '';
  }
  let out = '';
  for (let i = 0; i < block.content.length; i++) {
    const part = block.content[i];
    if (part.type === 'text') {
      out += part.text;
    } else {
      for (let j = 0; j < part.content.length; j++) {
        out += part.content[j].text;
      }
    }
  }
  return out;
}

/** Validates a draft strictly against every `ARTICLE_DOCUMENT_LIMITS` contract rule. */
export function validateArticleDraftLocal(
  title: string,
  coverRefId: string | null,
  doc: ArticleDocument
): LocalDraftValidationOutcome {
  const issues: string[] = [];
  if (countCodePoints(title) > ARTICLE_DOCUMENT_LIMITS.titleCodePoints) {
    issues.push(`标题不能超过 ${ARTICLE_DOCUMENT_LIMITS.titleCodePoints} 字。`);
  }
  if (hasInvalidArticleControl(title)) {
    issues.push('标题包含不允许的控制字符。');
  }
  if (doc.format !== 'blocknote' || doc.version !== 1) {
    issues.push('不支持的文档版本。');
  }
  if (coverRefId !== null && doc.references[coverRefId] === undefined) {
    issues.push('封面引用的图片不存在。');
  }

  const refKeys = Object.keys(doc.references);
  if (refKeys.length > ARTICLE_DOCUMENT_LIMITS.imageReferences) {
    issues.push(`图片引用总数不能超过 ${ARTICLE_DOCUMENT_LIMITS.imageReferences} 张。`);
  }
  const catalogIds = new Set<string>();
  for (let i = 0; i < refKeys.length; i++) {
    const r = doc.references[refKeys[i]];
    if (r.type === 'catalog' && r.catalogId !== undefined) {
      catalogIds.add(r.catalogId);
    }
  }

  const galKeys = Object.keys(doc.galleries);
  if (galKeys.length > ARTICLE_DOCUMENT_LIMITS.blocks) {
    issues.push('图集数量超出上限。');
  }
  for (let i = 0; i < galKeys.length; i++) {
    const grp = doc.galleries[galKeys[i]];
    if (grp.referenceIds.length === 0 || grp.referenceIds.length > ARTICLE_DOCUMENT_LIMITS.galleryImages) {
      issues.push(`单个图集须包含 1 至 ${ARTICLE_DOCUMENT_LIMITS.galleryImages} 张图片。`);
    }
    const seenInGal = new Set<string>();
    for (let j = 0; j < grp.referenceIds.length; j++) {
      const refId = grp.referenceIds[j];
      if (doc.references[refId] === undefined) {
        issues.push(`图集 ${galKeys[i]} 引用了缺失图片 ${refId}。`);
      }
      if (seenInGal.has(refId)) {
        issues.push(`图集 ${galKeys[i]} 包含重复图片 ${refId}。`);
      }
      seenInGal.add(refId);
    }
  }

  const seenIds = new Set<string>();
  const stats: number[] = [0, 0]; // [blockCount, textCodePoints]

  const walk = (blocks: ReadonlyArray<ArticleBlock>, depth: number): void => {
    for (let i = 0; i < blocks.length; i++) {
      const b = blocks[i];
      stats[0] += 1;
      if (depth > ARTICLE_DOCUMENT_LIMITS.depth) {
        issues.push(`列表嵌套层级不能超过 ${ARTICLE_DOCUMENT_LIMITS.depth} 层。`);
      }
      if (seenIds.has(b.id)) {
        issues.push(`存在重复块标识 ${b.id}。`);
      }
      seenIds.add(b.id);

      if (b.content !== undefined) {
        for (let j = 0; j < b.content.length; j++) {
          const part = b.content[j];
          if (part.type === 'text') {
            stats[1] += countCodePoints(part.text);
            if (hasInvalidArticleControl(part.text)) {
              issues.push('正文包含不允许的控制字符。');
            }
          } else {
            if (!isSafeExternalLinkUrl(part.href)) {
              issues.push(`链接不受支持：${part.href}`);
            }
            for (let k = 0; k < part.content.length; k++) {
              const t = part.content[k].text;
              stats[1] += countCodePoints(t);
              if (hasInvalidArticleControl(t)) {
                issues.push('链接文本包含不允许的控制字符。');
              }
            }
          }
        }
      }

      if (b.type === 'managedImage') {
        const refId = b.props.refId ?? '';
        if (refId.length === 0 || doc.references[refId] === undefined) {
          issues.push('正文图片缺少有效媒体引用。');
        }
        const caption = b.props.caption ?? '';
        const alt = b.props.alt ?? '';
        if (countCodePoints(caption) > ARTICLE_DOCUMENT_LIMITS.captionCodePoints) {
          issues.push(`图注不能超过 ${ARTICLE_DOCUMENT_LIMITS.captionCodePoints} 字。`);
        }
        if (countCodePoints(alt) > ARTICLE_DOCUMENT_LIMITS.captionCodePoints) {
          issues.push(`替代文本不能超过 ${ARTICLE_DOCUMENT_LIMITS.captionCodePoints} 字。`);
        }
        stats[1] += countCodePoints(caption) + countCodePoints(alt);
        if (b.props.displayWidth !== undefined && (b.props.displayWidth < 0.15 || b.props.displayWidth > 1)) {
          issues.push('图片展示宽度须在 15% 至 100% 之间。');
        }
        const cropPresentCount =
          (b.props.cropX !== undefined ? 1 : 0) +
          (b.props.cropY !== undefined ? 1 : 0) +
          (b.props.cropWidth !== undefined ? 1 : 0) +
          (b.props.cropHeight !== undefined ? 1 : 0);
        if (cropPresentCount > 0) {
          const cx = b.props.cropX;
          const cy = b.props.cropY;
          const cw = b.props.cropWidth;
          const ch = b.props.cropHeight;
          if (
            cropPresentCount !== 4 ||
            cx === undefined || cy === undefined || cw === undefined || ch === undefined ||
            !Number.isFinite(cx) || !Number.isFinite(cy) || !Number.isFinite(cw) || !Number.isFinite(ch) ||
            cx < 0 || cx > 1 ||
            cy < 0 || cy > 1 ||
            cw < MEDIA_CROP_MINIMUM || cw > 1 ||
            ch < MEDIA_CROP_MINIMUM || ch > 1 ||
            cx + cw > 1 + 1e-9 ||
            cy + ch > 1 + 1e-9
          ) {
            issues.push('图片裁剪区域不合法。');
          }
        }
      } else if (b.type === 'imageGallery') {
        const groupId = b.props.groupId ?? '';
        if (groupId.length === 0 || doc.galleries[groupId] === undefined) {
          issues.push('图集块缺少有效图集定义。');
        }
      } else if (b.type === 'catalogReference') {
        const catId = b.props.catalogId ?? '';
        if (catId.length === 0) {
          issues.push('碑帖引用缺少有效标识。');
        } else {
          catalogIds.add(catId);
        }
      }

      if (b.children.length > 0) {
        if (b.type !== 'bulletListItem' && b.type !== 'numberedListItem') {
          issues.push('仅列表项允许嵌套子项。');
        }
        for (let c = 0; c < b.children.length; c++) {
          const ct = b.children[c].type;
          if (ct !== 'bulletListItem' && ct !== 'numberedListItem') {
            issues.push('列表子项只能包含列表项。');
          }
        }
        walk(b.children, depth + 1);
      }
    }
  };

  if (doc.blocks.length === 0) {
    issues.push('正文至少须保留一个段落块。');
  } else {
    walk(doc.blocks, 1);
  }
  if (stats[0] > ARTICLE_DOCUMENT_LIMITS.blocks) {
    issues.push(`总块数不能超过 ${ARTICLE_DOCUMENT_LIMITS.blocks} 个。`);
  }
  if (stats[1] > ARTICLE_DOCUMENT_LIMITS.textCodePoints) {
    issues.push(`正文总字数不能超过 ${ARTICLE_DOCUMENT_LIMITS.textCodePoints} 字。`);
  }
  if (catalogIds.size > ARTICLE_DOCUMENT_LIMITS.catalogRecords) {
    issues.push(`引用碑帖总数不能超过 ${ARTICLE_DOCUMENT_LIMITS.catalogRecords} 件。`);
  }

  const cleanDoc = cloneArticleDocument(doc);
  const bytes = utf8ByteLength(JSON.stringify(cleanDoc));
  if (bytes > ARTICLE_DOCUMENT_LIMITS.documentBytes) {
    issues.push('文档体积超出 1 MiB 上限。');
  }

  return {
    ok: issues.length === 0,
    issues,
    blockCount: stats[0],
    textCodePoints: stats[1],
    documentBytes: bytes
  };
}

// ---------------------------------------------------------------------------
// Tree mutation helpers & contract `applyLocalBlockEdits`
// ---------------------------------------------------------------------------

interface BlockSlot {
  readonly siblings: ArticleBlock[];
  readonly index: number;
  readonly block: ArticleBlock;
  readonly depth: number;
}

function findBlockSlot(blocks: ArticleBlock[], blockId: string, depth: number = 1): BlockSlot | undefined {
  for (let i = 0; i < blocks.length; i++) {
    const b = blocks[i];
    if (b.id === blockId) {
      return { siblings: blocks, index: i, block: b, depth };
    }
    const found = findBlockSlot(b.children as ArticleBlock[], blockId, depth + 1);
    if (found !== undefined) {
      return found;
    }
  }
  return undefined;
}

function subtreeContainsId(block: ArticleBlock, targetId: string): boolean {
  if (block.id === targetId) {
    return true;
  }
  for (let i = 0; i < block.children.length; i++) {
    if (subtreeContainsId(block.children[i], targetId)) {
      return true;
    }
  }
  return false;
}

function maxSubtreeDepth(block: ArticleBlock): number {
  let maxChild = 0;
  for (let i = 0; i < block.children.length; i++) {
    const d = maxSubtreeDepth(block.children[i]);
    if (d > maxChild) {
      maxChild = d;
    }
  }
  return 1 + maxChild;
}

export function applyLocalBlockEdits(
  input: ArticleDocument,
  edits: ReadonlyArray<ArticleBlockEdit>
): ArticleDocument | undefined {
  const doc = cloneArticleDocument(input);
  const rootBlocks = doc.blocks as ArticleBlock[];
  for (let i = 0; i < edits.length; i++) {
    const edit = edits[i];
    if (edit.type === 'insert' && edit.block !== undefined) {
      const sanitized = sanitizeBlockForWire(edit.block);
      if (edit.afterBlockId === null || edit.afterBlockId === undefined) {
        rootBlocks.unshift(sanitized);
      } else {
        const after = findBlockSlot(rootBlocks, edit.afterBlockId);
        if (after === undefined) {
          return undefined;
        }
        after.siblings.splice(after.index + 1, 0, sanitized);
      }
    } else if (edit.type === 'replace' && edit.block !== undefined) {
      const slot = findBlockSlot(rootBlocks, edit.block.id);
      if (slot === undefined) {
        return undefined;
      }
      slot.siblings.splice(slot.index, 1, sanitizeBlockForWire(edit.block));
    } else if (edit.type === 'remove' && edit.blockId !== undefined) {
      const slot = findBlockSlot(rootBlocks, edit.blockId);
      if (slot === undefined) {
        return undefined;
      }
      slot.siblings.splice(slot.index, 1);
    } else if (edit.type === 'move' && edit.blockId !== undefined) {
      const slot = findBlockSlot(rootBlocks, edit.blockId);
      if (slot === undefined) {
        return undefined;
      }
      if (edit.afterBlockId !== null && edit.afterBlockId !== undefined) {
        if (subtreeContainsId(slot.block, edit.afterBlockId)) {
          return undefined;
        }
        const after = findBlockSlot(rootBlocks, edit.afterBlockId);
        if (after === undefined || after.siblings !== slot.siblings) {
          return undefined;
        }
      }
      slot.siblings.splice(slot.index, 1);
      if (edit.afterBlockId === null || edit.afterBlockId === undefined) {
        rootBlocks.unshift(slot.block);
      } else {
        const after = findBlockSlot(rootBlocks, edit.afterBlockId);
        if (after === undefined) {
          return undefined;
        }
        after.siblings.splice(after.index + 1, 0, slot.block);
      }
    }
  }
  if (rootBlocks.length === 0) {
    rootBlocks.push({
      id: generateStableArticleId('p'),
      type: 'paragraph',
      props: {},
      content: [],
      children: []
    });
  }
  const check = validateArticleDraftLocal('', null, doc);
  return check.ok ? doc : undefined;
}

/** Updates a textual block's plain text while preserving primary style and any existing inline link runs. */
export function updateBlockTextPreservingStyle(
  doc: ArticleDocument,
  blockId: string,
  nextText: string
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined) {
    return cloned;
  }
  let baseStyles: ArticleTextStyles = {};
  let foundFirstTextRun = false;
  const preservedLinks: ArticleInlineContent[] = [];
  if (slot.block.content !== undefined) {
    for (let i = 0; i < slot.block.content.length; i++) {
      const part = slot.block.content[i];
      if (part.type === 'text' && !foundFirstTextRun) {
        baseStyles = cloneStyles(part.styles);
        foundFirstTextRun = true;
      } else if (part.type === 'link') {
        preservedLinks.push(part);
      }
    }
  }
  const nextContent: ArticleInlineContent[] = [];
  if (nextText.length > 0) {
    nextContent.push({ type: 'text', text: nextText, styles: baseStyles });
  }
  for (let i = 0; i < preservedLinks.length; i++) {
    nextContent.push(preservedLinks[i]);
  }
  const nextBlock: ArticleBlock = {
    id: slot.block.id,
    type: slot.block.type,
    props: slot.block.props,
    content: nextContent,
    children: slot.block.children
  };
  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire(nextBlock));
  return cloned;
}

/** Toggles/sets inline text styling across a textual block's content runs. */
export function updateBlockInlineStyle(
  doc: ArticleDocument,
  blockId: string,
  patch: ArticleTextStyles
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined || slot.block.content === undefined) {
    return cloned;
  }
  const mergeStyle = (existing: ArticleTextStyles): ArticleTextStyles => {
    const next: Record<string, Object> = {};
    const bold = patch.bold !== undefined ? patch.bold : existing.bold;
    const italic = patch.italic !== undefined ? patch.italic : existing.italic;
    const underline = patch.underline !== undefined ? patch.underline : existing.underline;
    const textColor = patch.textColor !== undefined ? patch.textColor : existing.textColor;
    const backgroundColor = patch.backgroundColor !== undefined ? patch.backgroundColor : existing.backgroundColor;
    if (bold === true) {
      next['bold'] = true;
    }
    if (italic === true) {
      next['italic'] = true;
    }
    if (underline === true) {
      next['underline'] = true;
    }
    if (textColor !== undefined && textColor !== 'default') {
      next['textColor'] = textColor;
    }
    if (backgroundColor !== undefined && backgroundColor !== 'default') {
      next['backgroundColor'] = backgroundColor;
    }
    return next as ArticleTextStyles;
  };

  const nextContent: ArticleInlineContent[] = [];
  if (slot.block.content.length === 0) {
    nextContent.push({ type: 'text', text: '', styles: mergeStyle({}) });
  } else {
    for (let i = 0; i < slot.block.content.length; i++) {
      const part = slot.block.content[i];
      if (part.type === 'text') {
        nextContent.push({ type: 'text', text: part.text, styles: mergeStyle(part.styles) });
      } else {
        const sub: ArticleStyledText[] = [];
        for (let j = 0; j < part.content.length; j++) {
          sub.push({ type: 'text', text: part.content[j].text, styles: mergeStyle(part.content[j].styles) });
        }
        nextContent.push({ type: 'link', href: part.href, content: sub });
      }
    }
  }
  const nextBlock: ArticleBlock = {
    id: slot.block.id,
    type: slot.block.type,
    props: slot.block.props,
    content: nextContent,
    children: slot.block.children
  };
  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire(nextBlock));
  return cloned;
}

/** Appends a contract-validated safe HTTP(S) inline link to a textual block. */
export function appendSafeLinkToBlock(
  doc: ArticleDocument,
  blockId: string,
  label: string,
  href: string
): ArticleDocument | undefined {
  if (label.trim().length === 0 || !isSafeExternalLinkUrl(href.trim())) {
    return undefined;
  }
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined || slot.block.content === undefined) {
    return undefined;
  }
  const nextContent = cloneInline(slot.block.content);
  nextContent.push({
    type: 'link',
    href: href.trim(),
    content: [{ type: 'text', text: label.trim(), styles: { textColor: 'red' } }]
  });
  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire({
    id: slot.block.id,
    type: slot.block.type,
    props: slot.block.props,
    content: nextContent,
    children: slot.block.children
  }));
  return cloned;
}

function isTextualBlockType(type: ArticleBlockType): boolean {
  return (
    type === 'paragraph' ||
    type === 'heading' ||
    type === 'bulletListItem' ||
    type === 'numberedListItem' ||
    type === 'quote'
  );
}

function isListItemType(type: ArticleBlockType): boolean {
  return type === 'bulletListItem' || type === 'numberedListItem';
}

function findRootAncestorIndex(rootBlocks: ArticleBlock[], blockId: string): number {
  for (let i = 0; i < rootBlocks.length; i++) {
    if (subtreeContainsId(rootBlocks[i], blockId)) {
      return i;
    }
  }
  return -1;
}

export function convertBlockType(
  doc: ArticleDocument,
  blockId: string,
  targetType: ArticleBlockType,
  headingLevel: 2 | 3 = 2,
  alignment?: ArticleTextAlignment,
  lineSpacing?: ArticleLineSpacing
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const rootBlocks = cloned.blocks as ArticleBlock[];
  const slot = findBlockSlot(rootBlocks, blockId);
  if (slot === undefined) {
    return cloned;
  }
  // Never wipe media/gallery/catalogReference/divider blocks via textual conversion!
  if (!isTextualBlockType(slot.block.type) || !isTextualBlockType(targetType)) {
    return cloned;
  }
  const nextProps: ArticleBlockProps = {
    textAlignment: alignment ?? slot.block.props.textAlignment,
    lineSpacing: lineSpacing ?? slot.block.props.lineSpacing,
    level: targetType === 'heading' ? headingLevel : undefined,
    start: targetType === 'numberedListItem' ? slot.block.props.start : undefined
  };
  const nextBlock: ArticleBlock = sanitizeBlockForWire({
    id: slot.block.id,
    type: targetType,
    props: nextProps,
    content: slot.block.content ?? [],
    children: isListItemType(targetType) ? slot.block.children : []
  });
  // If converting a nested list item (depth > 1) into a non-list textual block, lift it to root
  // right after its root list ancestor so BlockNote schema (`list children must be list items`) stays valid!
  if (slot.depth > 1 && !isListItemType(targetType)) {
    const rootIdx = findRootAncestorIndex(rootBlocks, blockId);
    slot.siblings.splice(slot.index, 1);
    if (rootIdx >= 0) {
      rootBlocks.splice(rootIdx + 1, 0, nextBlock);
    } else {
      rootBlocks.push(nextBlock);
    }
    return cloned;
  }
  slot.siblings.splice(slot.index, 1, nextBlock);
  return cloned;
}

/** Indents a list item under its preceding list sibling if total depth stays <= 3. */
export function indentListItemBlock(doc: ArticleDocument, blockId: string): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (
    slot === undefined ||
    slot.index === 0 ||
    (slot.block.type !== 'bulletListItem' && slot.block.type !== 'numberedListItem')
  ) {
    return cloned;
  }
  const prevSibling = slot.siblings[slot.index - 1];
  if (prevSibling.type !== 'bulletListItem' && prevSibling.type !== 'numberedListItem') {
    return cloned;
  }
  if (slot.depth + maxSubtreeDepth(slot.block) > ARTICLE_DOCUMENT_LIMITS.depth) {
    return cloned;
  }
  slot.siblings.splice(slot.index, 1);
  (prevSibling.children as ArticleBlock[]).push(slot.block);
  return cloned;
}

/** Outdents a nested list item one level up. */
export function outdentListItemBlock(doc: ArticleDocument, blockId: string): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const rootBlocks = cloned.blocks as ArticleBlock[];
  const lift = (siblings: ArticleBlock[]): boolean => {
    for (let i = 0; i < siblings.length; i++) {
      const parent = siblings[i];
      const children = parent.children as ArticleBlock[];
      for (let j = 0; j < children.length; j++) {
        if (children[j].id === blockId) {
          const moved = children.splice(j, 1)[0];
          siblings.splice(i + 1, 0, moved);
          return true;
        }
      }
      if (lift(children)) {
        return true;
      }
    }
    return false;
  };
  lift(rootBlocks);
  return cloned;
}

export function insertBlockAfter(
  doc: ArticleDocument,
  afterBlockId: string | null,
  newBlock: ArticleBlock
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const root = cloned.blocks as ArticleBlock[];
  const sanitized = sanitizeBlockForWire(newBlock);
  if (afterBlockId === null) {
    root.push(sanitized);
    return cloned;
  }
  const slot = findBlockSlot(root, afterBlockId);
  if (slot === undefined) {
    root.push(sanitized);
  } else if (slot.depth > 1 && !isListItemType(sanitized.type)) {
    // Nested list children may ONLY contain list items; insert non-list blocks after the root list ancestor!
    const rootIdx = findRootAncestorIndex(root, afterBlockId);
    if (rootIdx >= 0) {
      root.splice(rootIdx + 1, 0, sanitized);
    } else {
      root.push(sanitized);
    }
  } else {
    slot.siblings.splice(slot.index + 1, 0, sanitized);
  }
  return cloned;
}

/**
 * Prunes unreferenced `galleries` and `references` entries not cited by any
 * active block or `coverRefId`, preventing orphaned entries from exhausting
 * `ARTICLE_DOCUMENT_LIMITS.imageReferences` or `documentBytes`.
 */
export function pruneUnusedReferencesAndGalleries(
  doc: ArticleDocument,
  coverRefId: string | null
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const usedRefs = new Set<string>();
  const usedGalleries = new Set<string>();
  if (coverRefId !== null && coverRefId.length > 0 && cloned.references[coverRefId] !== undefined) {
    usedRefs.add(coverRefId);
  }
  const collect = (blocks: ReadonlyArray<ArticleBlock>): void => {
    for (let i = 0; i < blocks.length; i++) {
      const b = blocks[i];
      if (b.type === 'managedImage' && b.props.refId !== undefined && b.props.refId.length > 0) {
        usedRefs.add(b.props.refId);
      } else if (b.type === 'imageGallery' && b.props.groupId !== undefined && b.props.groupId.length > 0) {
        usedGalleries.add(b.props.groupId);
        const gal = cloned.galleries[b.props.groupId];
        if (gal !== undefined) {
          for (let j = 0; j < gal.referenceIds.length; j++) {
            usedRefs.add(gal.referenceIds[j]);
          }
        }
      }
      if (b.children.length > 0) {
        collect(b.children);
      }
    }
  };
  collect(cloned.blocks);

  const nextRefs: Record<string, ArticleMediaReference> = {};
  const refKeys = Object.keys(cloned.references);
  for (let i = 0; i < refKeys.length; i++) {
    const k = refKeys[i];
    if (usedRefs.has(k)) {
      nextRefs[k] = cloned.references[k];
    }
  }
  const nextGalleries: Record<string, ArticleGalleryGroup> = {};
  const galKeys = Object.keys(cloned.galleries);
  for (let i = 0; i < galKeys.length; i++) {
    const k = galKeys[i];
    if (usedGalleries.has(k)) {
      nextGalleries[k] = cloned.galleries[k];
    }
  }
  return {
    format: 'blocknote',
    version: 1,
    blocks: cloned.blocks,
    references: nextRefs,
    galleries: nextGalleries
  };
}

export function removeBlockById(doc: ArticleDocument, blockId: string): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const root = cloned.blocks as ArticleBlock[];
  const slot = findBlockSlot(root, blockId);
  if (slot !== undefined) {
    slot.siblings.splice(slot.index, 1);
  }
  if (root.length === 0) {
    root.push({
      id: generateStableArticleId('p'),
      type: 'paragraph',
      props: {},
      content: [],
      children: []
    });
  }
  return cloned;
}

export function moveBlockSibling(doc: ArticleDocument, blockId: string, delta: -1 | 1): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined) {
    return cloned;
  }
  const nextIndex = slot.index + delta;
  if (nextIndex < 0 || nextIndex >= slot.siblings.length) {
    return cloned;
  }
  const moved = slot.siblings.splice(slot.index, 1)[0];
  slot.siblings.splice(nextIndex, 0, moved);
  return cloned;
}

export function insertManagedImageIntoDoc(
  doc: ArticleDocument,
  afterBlockId: string | null,
  ref: ArticleMediaReference,
  caption: string = '',
  alt: string = '',
  displayWidth: number = 1.0
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const refId = generateStableArticleId('ref');
  cloned.references[refId] = ref;
  const imgBlock: ArticleBlock = {
    id: generateStableArticleId('img'),
    type: 'managedImage',
    props: {
      refId,
      caption,
      alt: alt.length > 0 ? alt : caption,
      displayWidth: Math.max(0.15, Math.min(1, displayWidth))
    },
    children: []
  };
  return insertBlockAfter(cloned, afterBlockId, imgBlock);
}

export function updateManagedImageBlockFrame(
  doc: ArticleDocument,
  blockId: string,
  update: ManagedImageFrameUpdate
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined || slot.block.type !== 'managedImage') {
    return cloned;
  }
  const prev = slot.block.props;
  const clearCrop = update.clearCrop === true;
  const nextProps: ArticleBlockProps = {
    refId: prev.refId,
    caption: update.caption !== undefined ? update.caption : prev.caption,
    alt: update.alt !== undefined ? update.alt : prev.alt,
    displayWidth: update.displayWidth !== undefined
      ? Math.max(0.15, Math.min(1, update.displayWidth))
      : prev.displayWidth,
    cropX: clearCrop ? undefined : (update.cropX !== undefined ? update.cropX : prev.cropX),
    cropY: clearCrop ? undefined : (update.cropY !== undefined ? update.cropY : prev.cropY),
    cropWidth: clearCrop ? undefined : (update.cropWidth !== undefined ? update.cropWidth : prev.cropWidth),
    cropHeight: clearCrop ? undefined : (update.cropHeight !== undefined ? update.cropHeight : prev.cropHeight)
  };
  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire({
    id: slot.block.id,
    type: 'managedImage',
    props: nextProps,
    children: []
  }));
  return cloned;
}

export function insertImageGalleryIntoDoc(
  doc: ArticleDocument,
  afterBlockId: string | null,
  refs: ReadonlyArray<ArticleMediaReference>
): ArticleDocument {
  if (refs.length === 0) {
    return doc;
  }
  const cloned = cloneArticleDocument(doc);
  const refIds: string[] = [];
  const limit = Math.min(refs.length, ARTICLE_DOCUMENT_LIMITS.galleryImages);
  for (let i = 0; i < limit; i++) {
    const refId = generateStableArticleId('gref');
    cloned.references[refId] = refs[i];
    refIds.push(refId);
  }
  const groupId = generateStableArticleId('gal');
  cloned.galleries[groupId] = { referenceIds: refIds };
  const galBlock: ArticleBlock = {
    id: generateStableArticleId('galblk'),
    type: 'imageGallery',
    props: { groupId },
    children: []
  };
  return insertBlockAfter(cloned, afterBlockId, galBlock);
}

/** 20-step immutable undo/redo stack for the native Xuan-paper BlockNote v1 editor. */
export class ArticleUndoHistory {
  private readonly past: ArticleEditorSnapshot[] = [];
  private readonly future: ArticleEditorSnapshot[] = [];
  private readonly maxSteps: number;

  constructor(maxSteps: number = ARTICLE_UNDO_MAX_STEPS) {
    this.maxSteps = Math.max(1, maxSteps);
  }

  canUndo(): boolean {
    return this.past.length > 0;
  }

  canRedo(): boolean {
    return this.future.length > 0;
  }

  undoDepth(): number {
    return this.past.length;
  }

  redoDepth(): number {
    return this.future.length;
  }

  record(current: ArticleEditorSnapshot): void {
    this.past.push({
      title: current.title,
      coverRefId: current.coverRefId,
      document: cloneArticleDocument(current.document)
    });
    if (this.past.length > this.maxSteps) {
      this.past.shift();
    }
    this.future.length = 0;
  }

  undo(current: ArticleEditorSnapshot): ArticleEditorSnapshot | undefined {
    const prev = this.past.pop();
    if (prev === undefined) {
      return undefined;
    }
    this.future.push({
      title: current.title,
      coverRefId: current.coverRefId,
      document: cloneArticleDocument(current.document)
    });
    return prev;
  }

  redo(current: ArticleEditorSnapshot): ArticleEditorSnapshot | undefined {
    const next = this.future.pop();
    if (next === undefined) {
      return undefined;
    }
    this.past.push({
      title: current.title,
      coverRefId: current.coverRefId,
      document: cloneArticleDocument(current.document)
    });
    return next;
  }

  clear(): void {
    this.past.length = 0;
    this.future.length = 0;
  }
}

// ---------------------------------------------------------------------------
// Character-range inline rich text, block split/merge & Markdown shortcuts (r14)
// ---------------------------------------------------------------------------

function normalizeTextStyles(s: ArticleTextStyles): ArticleTextStyles {
  const out: Record<string, Object> = {};
  if (s.bold === true) {
    out['bold'] = true;
  }
  if (s.italic === true) {
    out['italic'] = true;
  }
  if (s.underline === true) {
    out['underline'] = true;
  }
  if (s.textColor !== undefined && s.textColor !== 'default') {
    out['textColor'] = s.textColor;
  }
  if (s.backgroundColor !== undefined && s.backgroundColor !== 'default') {
    out['backgroundColor'] = s.backgroundColor;
  }
  return out as ArticleTextStyles;
}

function areTextStylesEqual(a: ArticleTextStyles, b: ArticleTextStyles): boolean {
  return (
    (a.bold === true) === (b.bold === true) &&
    (a.italic === true) === (b.italic === true) &&
    (a.underline === true) === (b.underline === true) &&
    (a.textColor ?? 'default') === (b.textColor ?? 'default') &&
    (a.backgroundColor ?? 'default') === (b.backgroundColor ?? 'default')
  );
}

function mergeStylePatch(existing: ArticleTextStyles, patch: ArticleTextStyles): ArticleTextStyles {
  const next: Record<string, Object> = {};
  const bold = patch.bold !== undefined ? patch.bold : existing.bold;
  const italic = patch.italic !== undefined ? patch.italic : existing.italic;
  const underline = patch.underline !== undefined ? patch.underline : existing.underline;
  const textColor = patch.textColor !== undefined ? patch.textColor : existing.textColor;
  const backgroundColor = patch.backgroundColor !== undefined ? patch.backgroundColor : existing.backgroundColor;
  if (bold === true) {
    next['bold'] = true;
  }
  if (italic === true) {
    next['italic'] = true;
  }
  if (underline === true) {
    next['underline'] = true;
  }
  if (textColor !== undefined && textColor !== 'default') {
    next['textColor'] = textColor;
  }
  if (backgroundColor !== undefined && backgroundColor !== 'default') {
    next['backgroundColor'] = backgroundColor;
  }
  return next as ArticleTextStyles;
}

interface FlatCharRun {
  readonly text: string;
  readonly styles: ArticleTextStyles;
  readonly href: string | undefined;
}

function flattenInlineToCharRuns(content: ReadonlyArray<ArticleInlineContent> | undefined): FlatCharRun[] {
  const out: FlatCharRun[] = [];
  if (content === undefined) {
    return out;
  }
  for (let i = 0; i < content.length; i++) {
    const part = content[i];
    if (part.type === 'text') {
      if (part.text.length > 0) {
        out.push({ text: part.text, styles: normalizeTextStyles(part.styles), href: undefined });
      }
    } else if (part.type === 'link') {
      const safeHref = isSafeExternalLinkUrl(part.href) ? part.href : undefined;
      for (let j = 0; j < part.content.length; j++) {
        const sub = part.content[j];
        if (sub.text.length > 0) {
          out.push({ text: sub.text, styles: normalizeTextStyles(sub.styles), href: safeHref });
        }
      }
    }
  }
  return out;
}

function unflattenCharRunsToInline(runs: ReadonlyArray<FlatCharRun>): ArticleInlineContent[] {
  const out: ArticleInlineContent[] = [];
  for (let i = 0; i < runs.length; i++) {
    const run = runs[i];
    if (run.text.length === 0) {
      continue;
    }
    const styles = normalizeTextStyles(run.styles);
    if (run.href === undefined) {
      const prev = out.length > 0 ? out[out.length - 1] : undefined;
      if (prev !== undefined && prev.type === 'text' && areTextStylesEqual(prev.styles, styles)) {
        out[out.length - 1] = { type: 'text', text: prev.text + run.text, styles };
      } else {
        out.push({ type: 'text', text: run.text, styles });
      }
    } else {
      const prev = out.length > 0 ? out[out.length - 1] : undefined;
      if (prev !== undefined && prev.type === 'link' && prev.href === run.href) {
        const subList = prev.content.slice();
        const lastSub = subList.length > 0 ? subList[subList.length - 1] : undefined;
        if (lastSub !== undefined && areTextStylesEqual(lastSub.styles, styles)) {
          subList[subList.length - 1] = { type: 'text', text: lastSub.text + run.text, styles };
        } else {
          subList.push({ type: 'text', text: run.text, styles });
        }
        out[out.length - 1] = { type: 'link', href: prev.href, content: subList };
      } else {
        out.push({
          type: 'link',
          href: run.href,
          content: [{ type: 'text', text: run.text, styles }]
        });
      }
    }
  }
  return out;
}

/** Drops empty runs and merges adjacent runs sharing identical styles / hrefs. */
export function normalizeInlineRuns(content: ReadonlyArray<ArticleInlineContent>): ArticleInlineContent[] {
  return unflattenCharRunsToInline(flattenInlineToCharRuns(content));
}

/** Replaces a textual block's inline content with normalized character-level runs. */
export function setBlockInlineContent(
  doc: ArticleDocument,
  blockId: string,
  content: ReadonlyArray<ArticleInlineContent>
): ArticleDocument {
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined || !isTextualBlockType(slot.block.type)) {
    return cloned;
  }
  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire({
    id: slot.block.id,
    type: slot.block.type,
    props: slot.block.props,
    content: normalizeInlineRuns(content),
    children: slot.block.children
  }));
  return cloned;
}

/**
 * Applies `patch` ONLY to UTF-16 character range `[start, end)` inside `blockId`,
 * splitting straddling runs cleanly and leaving text outside `[start, end)` untouched.
 */
export function applyStyleToRange(
  doc: ArticleDocument,
  blockId: string,
  start: number,
  end: number,
  patch: ArticleTextStyles
): ArticleDocument {
  const safeStart = Math.max(0, Math.floor(start));
  const safeEnd = Math.max(safeStart, Math.floor(end));
  if (safeEnd <= safeStart) {
    return cloneArticleDocument(doc);
  }
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined || !isTextualBlockType(slot.block.type)) {
    return cloned;
  }
  const runs = flattenInlineToCharRuns(slot.block.content);
  const outRuns: FlatCharRun[] = [];
  let cursor = 0;
  for (let i = 0; i < runs.length; i++) {
    const run = runs[i];
    const runStart = cursor;
    const runEnd = cursor + run.text.length;
    cursor = runEnd;

    if (runEnd <= safeStart || runStart >= safeEnd) {
      outRuns.push(run);
      continue;
    }
    const overlapStart = Math.max(runStart, safeStart) - runStart;
    const overlapEnd = Math.min(runEnd, safeEnd) - runStart;
    if (overlapStart > 0) {
      outRuns.push({ text: run.text.slice(0, overlapStart), styles: run.styles, href: run.href });
    }
    if (overlapEnd > overlapStart) {
      outRuns.push({
        text: run.text.slice(overlapStart, overlapEnd),
        styles: mergeStylePatch(run.styles, patch),
        href: run.href
      });
    }
    if (overlapEnd < run.text.length) {
      outRuns.push({ text: run.text.slice(overlapEnd), styles: run.styles, href: run.href });
    }
  }
  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire({
    id: slot.block.id,
    type: slot.block.type,
    props: slot.block.props,
    content: unflattenCharRunsToInline(outRuns),
    children: slot.block.children
  }));
  return cloned;
}

/**
 * Wraps UTF-16 selection `[start, end)` in `blockId` with a safe inline HTTP(S) link,
 * or removes links overlapping `[start, end)` when `href` is empty.
 */
export function applyLinkToRange(
  doc: ArticleDocument,
  blockId: string,
  start: number,
  end: number,
  href: string
): ArticleDocument | undefined {
  const safeStart = Math.max(0, Math.floor(start));
  const safeEnd = Math.max(safeStart, Math.floor(end));
  if (safeEnd <= safeStart) {
    return undefined;
  }
  const trimmedHref = href.trim();
  const removing = trimmedHref.length === 0;
  if (!removing && !isSafeExternalLinkUrl(trimmedHref)) {
    return undefined;
  }
  const cloned = cloneArticleDocument(doc);
  const slot = findBlockSlot(cloned.blocks as ArticleBlock[], blockId);
  if (slot === undefined || !isTextualBlockType(slot.block.type)) {
    return undefined;
  }
  const runs = flattenInlineToCharRuns(slot.block.content);
  const outRuns: FlatCharRun[] = [];
  let cursor = 0;
  for (let i = 0; i < runs.length; i++) {
    const run = runs[i];
    const runStart = cursor;
    const runEnd = cursor + run.text.length;
    cursor = runEnd;

    if (runEnd <= safeStart || runStart >= safeEnd) {
      outRuns.push(run);
      continue;
    }
    const overlapStart = Math.max(runStart, safeStart) - runStart;
    const overlapEnd = Math.min(runEnd, safeEnd) - runStart;
    if (overlapStart > 0) {
      outRuns.push({ text: run.text.slice(0, overlapStart), styles: run.styles, href: run.href });
    }
    if (overlapEnd > overlapStart) {
      outRuns.push({
        text: run.text.slice(overlapStart, overlapEnd),
        styles: removing ? run.styles : mergeStylePatch(run.styles, { textColor: 'red', underline: true }),
        href: removing ? undefined : trimmedHref
      });
    }
    if (overlapEnd < run.text.length) {
      outRuns.push({ text: run.text.slice(overlapEnd), styles: run.styles, href: run.href });
    }
  }
  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire({
    id: slot.block.id,
    type: slot.block.type,
    props: slot.block.props,
    content: unflattenCharRunsToInline(outRuns),
    children: slot.block.children
  }));
  return cloned;
}

/** Summarizes the active inline styles at caret/selection `[start, end)` for toolbar state sync. */
export function extractStyleAtRange(
  content: ReadonlyArray<ArticleInlineContent> | undefined,
  start: number,
  end: number
): InlineRangeStyleSummary {
  const runs = flattenInlineToCharRuns(content);
  if (runs.length === 0) {
    return {
      bold: false,
      italic: false,
      underline: false,
      textColor: 'default',
      backgroundColor: 'default',
      linkHref: ''
    };
  }
  const probe = end > start ? start : Math.max(0, start - 1);
  let cursor = 0;
  let chosen = runs[runs.length - 1];
  for (let i = 0; i < runs.length; i++) {
    const runEnd = cursor + runs[i].text.length;
    if (probe >= cursor && probe < runEnd) {
      chosen = runs[i];
      break;
    }
    cursor = runEnd;
  }
  return {
    bold: chosen.styles.bold === true,
    italic: chosen.styles.italic === true,
    underline: chosen.styles.underline === true,
    textColor: chosen.styles.textColor ?? 'default',
    backgroundColor: chosen.styles.backgroundColor ?? 'default',
    linkHref: chosen.href ?? ''
  };
}

/**
 * Handles natural `Enter` inside a textual block:
 * - Empty list item or quote converts cleanly into a normal `paragraph`.
 * - Non-empty block splits inline runs at UTF-16 `offset` preserving every style & link
 *   on both halves, continuing lists or creating a new `paragraph` below headings/quotes.
 */
export function splitBlockAtOffset(
  doc: ArticleDocument,
  blockId: string,
  offset: number
): BlockSplitResult {
  const cloned = cloneArticleDocument(doc);
  const root = cloned.blocks as ArticleBlock[];
  const slot = findBlockSlot(root, blockId);
  if (slot === undefined || !isTextualBlockType(slot.block.type)) {
    return { doc: cloned, targetBlockId: blockId, caretOffset: 0 };
  }
  const plain = extractBlockPlainText(slot.block);
  if (
    plain.length === 0 &&
    (slot.block.type === 'bulletListItem' || slot.block.type === 'numberedListItem' || slot.block.type === 'quote')
  ) {
    const converted = convertBlockType(cloned, blockId, 'paragraph');
    return { doc: converted, targetBlockId: blockId, caretOffset: 0 };
  }

  const safeOffset = Math.max(0, Math.min(plain.length, Math.floor(offset)));
  const runs = flattenInlineToCharRuns(slot.block.content);
  const beforeRuns: FlatCharRun[] = [];
  const afterRuns: FlatCharRun[] = [];
  let cursor = 0;
  for (let i = 0; i < runs.length; i++) {
    const run = runs[i];
    const runStart = cursor;
    const runEnd = cursor + run.text.length;
    cursor = runEnd;
    if (runEnd <= safeOffset) {
      beforeRuns.push(run);
    } else if (runStart >= safeOffset) {
      afterRuns.push(run);
    } else {
      const cut = safeOffset - runStart;
      if (cut > 0) {
        beforeRuns.push({ text: run.text.slice(0, cut), styles: run.styles, href: run.href });
      }
      if (cut < run.text.length) {
        afterRuns.push({ text: run.text.slice(cut), styles: run.styles, href: run.href });
      }
    }
  }

  slot.siblings.splice(slot.index, 1, sanitizeBlockForWire({
    id: slot.block.id,
    type: slot.block.type,
    props: slot.block.props,
    content: unflattenCharRunsToInline(beforeRuns),
    children: slot.block.children
  }));

  const newId = generateStableArticleId('p');
  const nextType: ArticleBlockType =
    slot.block.type === 'bulletListItem' || slot.block.type === 'numberedListItem'
      ? slot.block.type
      : 'paragraph';
  const nextBlock: ArticleBlock = sanitizeBlockForWire({
    id: newId,
    type: nextType,
    props: {
      textAlignment: slot.block.props.textAlignment,
      lineSpacing: slot.block.props.lineSpacing
    },
    content: unflattenCharRunsToInline(afterRuns),
    children: []
  });
  const inserted = insertBlockAfter(cloned, blockId, nextBlock);
  return { doc: inserted, targetBlockId: newId, caretOffset: 0 };
}

function collectOrderedBlocks(blocks: ReadonlyArray<ArticleBlock>, out: ArticleBlock[]): void {
  for (let i = 0; i < blocks.length; i++) {
    out.push(blocks[i]);
    if (blocks[i].children.length > 0) {
      collectOrderedBlocks(blocks[i].children, out);
    }
  }
}

/**
 * Handles natural `Backspace` at offset 0 of a textual block:
 * - Nested list item (`depth > 1`) -> outdents one level.
 * - Heading / quote / top-level list item -> converts cleanly to `paragraph`.
 * - Paragraph -> merges its inline runs onto the end of the preceding textual block (or deletes preceding divider).
 */
export function mergeBlockWithPrevious(doc: ArticleDocument, blockId: string): BlockMergeResult {
  const cloned = cloneArticleDocument(doc);
  const root = cloned.blocks as ArticleBlock[];
  const slot = findBlockSlot(root, blockId);
  if (slot === undefined || !isTextualBlockType(slot.block.type)) {
    return { doc: cloned, targetBlockId: blockId, caretOffset: 0, handled: false };
  }
  if (slot.depth > 1 && isListItemType(slot.block.type)) {
    return {
      doc: outdentListItemBlock(cloned, blockId),
      targetBlockId: blockId,
      caretOffset: 0,
      handled: true
    };
  }
  if (slot.block.type !== 'paragraph') {
    return {
      doc: convertBlockType(cloned, blockId, 'paragraph'),
      targetBlockId: blockId,
      caretOffset: 0,
      handled: true
    };
  }

  const ordered: ArticleBlock[] = [];
  collectOrderedBlocks(root, ordered);
  let curPos = -1;
  for (let i = 0; i < ordered.length; i++) {
    if (ordered[i].id === blockId) {
      curPos = i;
      break;
    }
  }
  if (curPos <= 0) {
    return { doc: cloned, targetBlockId: blockId, caretOffset: 0, handled: false };
  }
  const prev = ordered[curPos - 1];
  if (prev.type === 'divider') {
    return {
      doc: removeBlockById(cloned, prev.id),
      targetBlockId: blockId,
      caretOffset: 0,
      handled: true
    };
  }
  if (!isTextualBlockType(prev.type)) {
    return { doc: cloned, targetBlockId: blockId, caretOffset: 0, handled: false };
  }
  const prevLen = extractBlockPlainText(prev).length;
  const mergedRuns = flattenInlineToCharRuns(prev.content).concat(flattenInlineToCharRuns(slot.block.content));
  let updated = setBlockInlineContent(cloned, prev.id, unflattenCharRunsToInline(mergedRuns));
  updated = removeBlockById(updated, blockId);
  return {
    doc: updated,
    targetBlockId: prev.id,
    caretOffset: prevLen,
    handled: true
  };
}

/** Detects intuitive Markdown prefixes (`## `, `### `, `- `, `* `, `1. `, `> `, `---`). */
export function detectMarkdownBlockShortcut(plainText: string): MarkdownShortcutMatch | undefined {
  if (plainText.startsWith('### ')) {
    return { kind: 'convert', targetType: 'heading', headingLevel: 3, remainingText: plainText.slice(4) };
  }
  if (plainText.startsWith('## ')) {
    return { kind: 'convert', targetType: 'heading', headingLevel: 2, remainingText: plainText.slice(3) };
  }
  if (plainText.startsWith('- ') || plainText.startsWith('* ') || plainText.startsWith('• ')) {
    return { kind: 'convert', targetType: 'bulletListItem', headingLevel: 2, remainingText: plainText.slice(2) };
  }
  if (plainText.startsWith('1. ')) {
    return { kind: 'convert', targetType: 'numberedListItem', headingLevel: 2, remainingText: plainText.slice(3) };
  }
  if (plainText.startsWith('1、')) {
    return { kind: 'convert', targetType: 'numberedListItem', headingLevel: 2, remainingText: plainText.slice(2) };
  }
  if (plainText.startsWith('> ') || plainText.startsWith('》 ')) {
    return { kind: 'convert', targetType: 'quote', headingLevel: 2, remainingText: plainText.slice(2) };
  }
  const trimmed = plainText.trim();
  if (trimmed === '---' || trimmed === '———') {
    return { kind: 'divider', targetType: 'divider', headingLevel: 2, remainingText: '' };
  }
  return undefined;
}
