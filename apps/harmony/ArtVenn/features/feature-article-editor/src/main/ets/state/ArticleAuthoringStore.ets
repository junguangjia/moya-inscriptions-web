import {
  ArticleBlock,
  ArticleBlockEdit,
  ArticleBlockType,
  ArticleDocument,
  ArticleDraft,
  ArticleDraftStatus,
  ArticleDraftSummary,
  ArticleInlineColor,
  ArticleInlineContent,
  ArticleLineSpacing,
  ArticleMediaReference,
  ArticlePresentation,
  ArticlePreview,
  ArticleTextAlignment,
  ArticleTextStyles,
  ArticleValidationResult,
  CatalogSummaryItem,
  PublishingMediaItem,
  createEmptyArticleDocument,
  generateRequestUuid
} from '@artvenn/core-model';
import { ArticleAuthoringClient } from '@artvenn/core-network';
import {
  ArticleDraftCryptoStore,
  PersistedLocalArticleDraft
} from '@artvenn/core-storage';
import {
  ArticleUndoHistory,
  ManagedImageFrameUpdate,
  appendSafeLinkToBlock,
  applyLinkToRange,
  applyStyleToRange,
  cloneArticleDocument,
  convertBlockType,
  detectMarkdownBlockShortcut,
  generateStableArticleId,
  indentListItemBlock,
  insertBlockAfter,
  insertImageGalleryIntoDoc,
  insertManagedImageIntoDoc,
  mergeBlockWithPrevious,
  moveBlockSibling,
  outdentListItemBlock,
  pruneUnusedReferencesAndGalleries,
  removeBlockById,
  sanitizeBlockForWire,
  setBlockInlineContent,
  splitBlockAtOffset,
  updateBlockInlineStyle,
  updateBlockTextPreservingStyle,
  updateManagedImageBlockFrame,
  validateArticleDraftLocal
} from '@artvenn/article-editor';

export type EditorToolbarPanel = 'none' | 'style' | 'align' | 'list' | 'link' | 'media' | 'reference';

export interface EditableBlockRow {
  readonly block: ArticleBlock;
  readonly depth: number;
  readonly ordinal: number;
  readonly renderSignature: string;
}

function buildBlockRenderSignature(b: ArticleBlock): string {
  const p = b.props;
  let styleTag = '';
  let linkCount = 0;
  if (b.content !== undefined) {
    for (let i = 0; i < b.content.length; i++) {
      const part = b.content[i];
      if (part.type === 'text' && styleTag.length === 0) {
        const s = part.styles;
        const rawTag = `${s.bold ? 'b' : ''}${s.italic ? 'i' : ''}${s.underline ? 'u' : ''}_${s.textColor ?? ''}_${s.backgroundColor ?? ''}`;
        styleTag = rawTag === '__' ? '' : rawTag;
      } else if (part.type === 'link') {
        linkCount += 1;
      }
    }
  }
  return `${p.level ?? ''}|${p.textAlignment ?? ''}|${p.lineSpacing ?? ''}|${p.displayWidth ?? ''}|${p.cropX ?? ''},${p.cropY ?? ''},${p.cropWidth ?? ''},${p.cropHeight ?? ''}|${p.caption ?? ''}|${styleTag}|L${linkCount}`;
}

function flattenForEditor(blocks: ReadonlyArray<ArticleBlock>, depth: number = 0): EditableBlockRow[] {
  const out: EditableBlockRow[] = [];
  let num = 1;
  for (let i = 0; i < blocks.length; i++) {
    const b = blocks[i];
    let ord = 0;
    if (b.type === 'numberedListItem') {
      if (b.props.start !== undefined && b.props.start >= 1) {
        num = b.props.start;
      }
      ord = num;
      num += 1;
    } else {
      num = 1;
    }
    out.push({ block: b, depth, ordinal: ord, renderSignature: buildBlockRenderSignature(b) });
    if (b.children.length > 0 && depth < 2) {
      const sub = flattenForEditor(b.children, depth + 1);
      for (let j = 0; j < sub.length; j++) {
        out.push(sub[j]);
      }
    }
  }
  return out;
}

/**
 * Pure-native Xuan-paper BlockNote v1 Article Authoring Store (H6):
 * - Drives cloud drafts list, open/create/save/block-edit/delete, version conflicts,
 *   20-step undo/redo, HUKS-encrypted account-isolated local recovery drafts,
 *   ready owned media picker, image resize/crop, dual news/academic cover previews,
 *   and validate -> preview -> publish -> withdraw workflow.
 */
@ObservedV2
export class ArticleAuthoringStore {
  @Trace accountId: string = '';
  @Trace articleId: string | null = null;
  @Trace version: number = 0;
  @Trace fingerprint: string = '';
  @Trace status: ArticleDraftStatus = 'draft';
  @Trace publicVersion: number | null = null;

  @Trace title: string = '';
  @Trace coverRefId: string | null = null;
  @Trace document: ArticleDocument = createEmptyArticleDocument();
  @Trace flattenedBlocks: EditableBlockRow[] = flattenForEditor(createEmptyArticleDocument().blocks);
  @Trace documentEpoch: number = 0;
  @Trace mediaUrlRevision: number = 0;
  @Trace catalogMetaRevision: number = 0;
  @Trace activeBlockId: string = 'start';
  @Trace activeSelectionStart: number = 0;
  @Trace activeSelectionEnd: number = 0;
  @Trace focusTargetBlockId: string = '';
  @Trace focusTargetCaretOffset: number = -1;
  @Trace focusRequestSeq: number = 0;
  @Trace uploadingMedia: boolean = false;
  @Trace dirty: boolean = false;
  @Trace localEncryptedSaved: boolean = false;

  // Dual cover preview (`news` vs `academic`)
  @Trace coverPreviewMode: ArticlePresentation = 'news';

  // Cloud drafts & ready media picker
  @Trace drafts: ArticleDraftSummary[] = [];
  @Trace draftsNextCursor: string | null = null;
  @Trace draftsLoading: boolean = false;
  @Trace readyMedia: PublishingMediaItem[] = [];
  @Trace readyMediaNextCursor: string | null = null;
  @Trace readyMediaLoading: boolean = false;

  // Sheets & toolbar panels
  @Trace activeToolbarPanel: EditorToolbarPanel = 'none';
  @Trace draftsDrawerOpen: boolean = false;
  @Trace publishSheetOpen: boolean = false;
  @Trace imageEditBlockId: string = '';

  // Validation / Preview / Conflict / Feedback
  @Trace saving: boolean = false;
  @Trace publishing: boolean = false;
  @Trace conflictDetected: boolean = false;
  @Trace lastValidation: ArticleValidationResult | undefined = undefined;
  @Trace lastPreview: ArticlePreview | undefined = undefined;
  @Trace localValidationIssues: string[] = [];
  @Trace statusMessage: string = '';
  @Trace errorMessage: string = '';
  @Trace undoDepth: number = 0;
  @Trace redoDepth: number = 0;

  private readonly client: ArticleAuthoringClient;
  private readonly cryptoStore: ArticleDraftCryptoStore;
  private readonly undoHistory: ArticleUndoHistory = new ArticleUndoHistory();
  private readonly mediaUrlByItemId: Map<string, string> = new Map<string, string>();
  private readonly catalogTitleById: Map<string, string> = new Map<string, string>();
  private readonly catalogMetaById: Map<string, string> = new Map<string, string>();
  private draftKey: string = 'new_draft';
  private lastTextUndoTarget: string = '';
  private lastTextUndoAtMs: number = 0;
  private pendingCreateRequestId: string = '';
  private pendingPublishRequestId: string = '';
  private pendingPublishFingerprint: string = '';

  constructor(client: ArticleAuthoringClient, cryptoStore: ArticleDraftCryptoStore) {
    this.client = client;
    this.cryptoStore = cryptoStore;
  }

  private syncFlattened(): void {
    this.flattenedBlocks = flattenForEditor(this.document.blocks);
    this.undoDepth = this.undoHistory.undoDepth();
    this.redoDepth = this.undoHistory.redoDepth();
    if (this.flattenedBlocks.length > 0) {
      let found = false;
      for (let i = 0; i < this.flattenedBlocks.length; i++) {
        if (this.flattenedBlocks[i].block.id === this.activeBlockId) {
          found = true;
          break;
        }
      }
      if (!found) {
        this.activeBlockId = this.flattenedBlocks[0].block.id;
      }
    }
  }

  private snapshotForUndo(coalesceKey: string = ''): void {
    const now = Date.now();
    if (
      coalesceKey.length > 0 &&
      coalesceKey === this.lastTextUndoTarget &&
      now - this.lastTextUndoAtMs < 800
    ) {
      this.lastTextUndoAtMs = now;
      return;
    }
    this.lastTextUndoTarget = coalesceKey;
    this.lastTextUndoAtMs = now;
    this.undoHistory.record({
      title: this.title,
      coverRefId: this.coverRefId,
      document: this.document
    });
  }

  private resetUndoCoalescing(): void {
    this.lastTextUndoTarget = '';
    this.lastTextUndoAtMs = 0;
  }

  resetForAccountChange(): void {
    this.accountId = '';
    this.articleId = null;
    this.version = 0;
    this.fingerprint = '';
    this.status = 'draft';
    this.publicVersion = null;
    this.title = '';
    this.coverRefId = null;
    this.document = createEmptyArticleDocument();
    this.activeBlockId = this.document.blocks[0].id;
    this.dirty = false;
    this.localEncryptedSaved = false;
    this.drafts = [];
    this.readyMedia = [];
    this.conflictDetected = false;
    this.lastValidation = undefined;
    this.lastPreview = undefined;
    this.localValidationIssues = [];
    this.statusMessage = '';
    this.errorMessage = '';
    this.activeToolbarPanel = 'none';
    this.draftsDrawerOpen = false;
    this.publishSheetOpen = false;
    this.imageEditBlockId = '';
    this.pendingCreateRequestId = '';
    this.pendingPublishRequestId = '';
    this.pendingPublishFingerprint = '';
    this.resetUndoCoalescing();
    this.undoHistory.clear();
    this.mediaUrlByItemId.clear();
    this.mediaUrlRevision += 1;
    this.documentEpoch += 1;
    this.syncFlattened();
  }

  async openNewDraft(accountId: string): Promise<void> {
    if (this.dirty && this.accountId.length > 0 && this.accountId === accountId) {
      await this.persistLocalEncryptedDraft();
    }
    this.accountId = accountId;
    this.articleId = null;
    this.draftKey = 'new_draft';
    this.version = 0;
    this.fingerprint = '';
    this.status = 'draft';
    this.publicVersion = null;
    this.conflictDetected = false;
    this.lastValidation = undefined;
    this.lastPreview = undefined;
    this.errorMessage = '';
    this.statusMessage = '';
    this.pendingCreateRequestId = '';
    this.pendingPublishRequestId = '';
    this.pendingPublishFingerprint = '';
    this.resetUndoCoalescing();
    this.undoHistory.clear();

    // Attempt HUKS-encrypted local recovery draft for this account first
    const recovered = await this.cryptoStore.loadEncryptedDraft(accountId, this.draftKey);
    if (recovered !== undefined) {
      this.title = recovered.title;
      this.coverRefId = recovered.coverRefId;
      this.document = cloneArticleDocument(recovered.document);
      this.dirty = true;
      this.localEncryptedSaved = true;
      this.statusMessage = '已从本机硬件加密暂存恢复未提交草稿。';
    } else {
      this.title = '';
      this.coverRefId = null;
      this.document = createEmptyArticleDocument();
      this.dirty = false;
      this.localEncryptedSaved = false;
    }
    this.activeBlockId = this.document.blocks[0].id;
    this.documentEpoch += 1;
    this.syncFlattened();
    if (this.accountId.length > 0) {
      this.loadDraftsList(true);
    }
  }

  async loadDraftsList(reset: boolean): Promise<void> {
    this.draftsLoading = true;
    const cursor = reset ? undefined : (this.draftsNextCursor ?? undefined);
    const res = await this.client.listOwnedArticleDrafts(cursor, 20);
    this.draftsLoading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '草稿列表暂时无法载入。';
      return;
    }
    this.draftsNextCursor = res.data.nextCursor;
    if (reset) {
      this.drafts = res.data.items.slice();
    } else {
      const merged = this.drafts.slice();
      for (let i = 0; i < res.data.items.length; i++) {
        merged.push(res.data.items[i]);
      }
      this.drafts = merged;
    }
  }

  async openCloudDraft(articleId: string, ignoreLocalRecovery: boolean = false): Promise<boolean> {
    if (this.saving || this.publishing) {
      return false;
    }
    if (this.dirty && this.accountId.length > 0 && this.articleId !== articleId) {
      await this.persistLocalEncryptedDraft();
    }
    this.saving = true;
    this.errorMessage = '';
    try {
      const res = await this.client.readOwnedArticleDraft(articleId);
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '无法打开该草稿。';
        return false;
      }
      this.applyServerDraft(res.data);
      this.draftsDrawerOpen = false;
      if (!ignoreLocalRecovery && this.accountId.length > 0) {
        const recovered = await this.cryptoStore.loadEncryptedDraft(this.accountId, articleId);
        if (recovered !== undefined) {
          this.title = recovered.title;
          this.coverRefId = recovered.coverRefId;
          this.document = cloneArticleDocument(recovered.document);
          this.dirty = true;
          this.localEncryptedSaved = true;
          if (recovered.baseVersion === res.data.version) {
            this.statusMessage = '已恢复该草稿的本机加密未提交改动。';
          } else {
            this.conflictDetected = true;
            this.statusMessage = `已恢复基于 v${recovered.baseVersion} 的本机加密改动（云端已至 v${res.data.version}），可点击「采用云端版本」覆盖。`;
          }
          this.documentEpoch += 1;
          this.syncFlattened();
        }
      }
      if (Object.keys(this.document.references).length > 0 && this.readyMedia.length === 0) {
        this.loadReadyMedia(true);
      }
      return true;
    } finally {
      this.saving = false;
    }
  }

  async reloadCloudDraftDiscardingConflict(): Promise<boolean> {
    if (this.articleId === null) {
      return false;
    }
    if (this.accountId.length > 0) {
      this.cryptoStore.deleteDraft(this.accountId, this.draftKey);
    }
    this.localEncryptedSaved = false;
    const ok = await this.openCloudDraft(this.articleId, true);
    if (ok) {
      this.statusMessage = `已载入云端最新版本 v${this.version}`;
    }
    return ok;
  }

  activeBlock(): ArticleBlock | undefined {
    for (let i = 0; i < this.flattenedBlocks.length; i++) {
      if (this.flattenedBlocks[i].block.id === this.activeBlockId) {
        return this.flattenedBlocks[i].block;
      }
    }
    return undefined;
  }

  findBlockById(blockId: string): ArticleBlock | undefined {
    for (let i = 0; i < this.flattenedBlocks.length; i++) {
      if (this.flattenedBlocks[i].block.id === blockId) {
        return this.flattenedBlocks[i].block;
      }
    }
    return undefined;
  }

  cycleActiveBlockHeading(): void {
    const cur = this.activeBlock();
    if (cur === undefined) {
      return;
    }
    if (cur.type === 'heading' && cur.props.level === 2) {
      this.convertActiveBlock('heading', 3);
    } else if (cur.type === 'heading' && cur.props.level === 3) {
      this.convertActiveBlock('paragraph');
    } else {
      this.convertActiveBlock('heading', 2);
    }
  }

  private applyServerDraft(draft: ArticleDraft): void {
    this.articleId = draft.id;
    this.draftKey = draft.id;
    this.version = draft.version;
    this.fingerprint = draft.fingerprint;
    this.status = draft.status;
    this.publicVersion = draft.publicVersion;
    this.title = draft.title;
    this.coverRefId = draft.coverRefId;
    this.document = cloneArticleDocument(draft.document);
    this.activeBlockId = this.document.blocks[0].id;
    this.dirty = false;
    this.conflictDetected = false;
    this.pendingCreateRequestId = '';
    this.pendingPublishRequestId = '';
    this.pendingPublishFingerprint = '';
    this.resetUndoCoalescing();
    this.undoHistory.clear();
    this.documentEpoch += 1;
    this.syncFlattened();
  }

  // ---------------------------------------------------------------------------
  // Pure-Native BlockNote v1 Editing Actions + 20-Step Undo/Redo
  // ---------------------------------------------------------------------------

  setTitle(nextTitle: string): void {
    if (nextTitle === this.title) {
      return;
    }
    this.snapshotForUndo('__title__');
    this.title = nextTitle;
    this.dirty = true;
    this.syncFlattened();
  }

  selectBlock(blockId: string): void {
    if (this.activeBlockId !== blockId) {
      this.activeBlockId = blockId;
      this.activeSelectionStart = 0;
      this.activeSelectionEnd = 0;
    }
  }

  updateActiveSelection(blockId: string, start: number, end: number): void {
    this.activeBlockId = blockId;
    this.activeSelectionStart = Math.max(0, Math.floor(start));
    this.activeSelectionEnd = Math.max(this.activeSelectionStart, Math.floor(end));
  }

  requestFocusOnBlock(blockId: string, caretOffset: number = 0): void {
    this.activeBlockId = blockId;
    this.focusTargetBlockId = blockId;
    this.focusTargetCaretOffset = Math.max(0, Math.floor(caretOffset));
    this.focusRequestSeq += 1;
  }

  updateBlockText(blockId: string, nextText: string): void {
    this.snapshotForUndo(`blk:${blockId}`);
    this.document = updateBlockTextPreservingStyle(this.document, blockId, nextText);
    this.dirty = true;
    this.syncFlattened();
  }

  /**
   * Synchronizes character-level rich spans read back from native `RichEditor` without
   * incrementing `documentEpoch`, preserving IME composition and caret smoothness.
   */
  syncBlockInlineContent(
    blockId: string,
    content: ReadonlyArray<ArticleInlineContent>,
    coalesce: boolean = true
  ): void {
    this.snapshotForUndo(coalesce ? `blk:${blockId}` : '');
    this.document = setBlockInlineContent(this.document, blockId, content);
    this.dirty = true;
    this.syncFlattened();
  }

  /** Applies inline style strictly to `[start, end)` inside `blockId`, keeping untouched text intact. */
  applyStyleToSelectionRange(blockId: string, start: number, end: number, patch: ArticleTextStyles): boolean {
    if (end <= start) {
      return false;
    }
    this.snapshotForUndo();
    this.document = applyStyleToRange(this.document, blockId, start, end, patch);
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
    this.requestFocusOnBlock(blockId, end);
    return true;
  }

  /** Wraps selected `[start, end)` with an inline link (or unlinks when `href === ''`). */
  applyLinkToSelectionRange(blockId: string, start: number, end: number, href: string): boolean {
    const next = applyLinkToRange(this.document, blockId, start, end, href);
    if (next === undefined) {
      this.errorMessage = '请先选中文字并输入有效的 http:// 或 https:// 链接。';
      return false;
    }
    this.snapshotForUndo();
    this.document = next;
    this.dirty = true;
    this.errorMessage = '';
    this.documentEpoch += 1;
    this.syncFlattened();
    this.requestFocusOnBlock(blockId, end);
    return true;
  }

  /** Splits the active textual block at UTF-16 `offset` on natural `Enter` key press. */
  handleEnterKeyInBlock(blockId: string, offset: number): string {
    this.snapshotForUndo();
    const res = splitBlockAtOffset(this.document, blockId, offset);
    this.document = res.doc;
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
    this.requestFocusOnBlock(res.targetBlockId, res.caretOffset);
    return res.targetBlockId;
  }

  /** Handles natural `Backspace` at offset 0 (outdent / unwrap to paragraph / merge with previous block). */
  handleBackspaceAtStartOfBlock(blockId: string): boolean {
    const res = mergeBlockWithPrevious(this.document, blockId);
    if (!res.handled) {
      return false;
    }
    this.snapshotForUndo();
    this.document = res.doc;
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
    this.requestFocusOnBlock(res.targetBlockId, res.caretOffset);
    return true;
  }

  /** Applies Markdown block shortcuts (`## `, `### `, `- `, `1. `, `> `, `---`) seamlessly while typing. */
  tryApplyMarkdownShortcut(blockId: string, plainText: string): boolean {
    const cur = this.findBlockById(blockId);
    if (cur === undefined || cur.type !== 'paragraph') {
      return false;
    }
    const match = detectMarkdownBlockShortcut(plainText);
    if (match === undefined) {
      return false;
    }
    this.snapshotForUndo();
    if (match.kind === 'divider') {
      const divBlock: ArticleBlock = {
        id: generateStableArticleId('div'),
        type: 'divider',
        props: {},
        children: []
      };
      const newParaId = generateStableArticleId('p');
      const nextPara: ArticleBlock = {
        id: newParaId,
        type: 'paragraph',
        props: {},
        content: [],
        children: []
      };
      let nextDoc = updateBlockTextPreservingStyle(this.document, blockId, '');
      nextDoc = insertBlockAfter(nextDoc, blockId, divBlock);
      nextDoc = insertBlockAfter(nextDoc, divBlock.id, nextPara);
      nextDoc = removeBlockById(nextDoc, blockId);
      this.document = nextDoc;
      this.dirty = true;
      this.documentEpoch += 1;
      this.syncFlattened();
      this.requestFocusOnBlock(newParaId, 0);
      return true;
    }
    let nextDoc = convertBlockType(this.document, blockId, match.targetType, match.headingLevel);
    nextDoc = updateBlockTextPreservingStyle(nextDoc, blockId, match.remainingText);
    this.document = nextDoc;
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
    this.requestFocusOnBlock(blockId, match.remainingText.length);
    return true;
  }

  setActiveBlockAlignment(alignment: ArticleTextAlignment): void {
    const cur = this.activeBlock();
    if (cur === undefined) {
      return;
    }
    this.convertActiveBlock(cur.type, cur.props.level === 3 ? 3 : 2, alignment, cur.props.lineSpacing);
  }

  setActiveBlockLineSpacing(spacing: ArticleLineSpacing): void {
    const cur = this.activeBlock();
    if (cur === undefined) {
      return;
    }
    this.convertActiveBlock(cur.type, cur.props.level === 3 ? 3 : 2, cur.props.textAlignment, spacing);
  }

  applyStyleToActiveBlock(patch: ArticleTextStyles): void {
    this.snapshotForUndo();
    this.document = updateBlockInlineStyle(this.document, this.activeBlockId, patch);
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
  }

  toggleInlineStyleFlag(flag: 'bold' | 'italic' | 'underline'): void {
    const cur = this.activeBlock();
    if (cur === undefined || cur.content === undefined) {
      return;
    }
    let currentlyOn = false;
    for (let i = 0; i < cur.content.length; i++) {
      const part = cur.content[i];
      if (part.type === 'text') {
        currentlyOn = flag === 'bold'
          ? part.styles.bold === true
          : (flag === 'italic' ? part.styles.italic === true : part.styles.underline === true);
        break;
      }
    }
    if (flag === 'bold') {
      this.applyStyleToActiveBlock({ bold: !currentlyOn });
    } else if (flag === 'italic') {
      this.applyStyleToActiveBlock({ italic: !currentlyOn });
    } else {
      this.applyStyleToActiveBlock({ underline: !currentlyOn });
    }
  }

  appendLinkToActiveBlock(label: string, href: string): boolean {
    const next = appendSafeLinkToBlock(this.document, this.activeBlockId, label, href);
    if (next === undefined) {
      this.errorMessage = '请输入有效的 http:// 或 https:// 链接与显示文字。';
      return false;
    }
    this.snapshotForUndo();
    this.document = next;
    this.dirty = true;
    this.errorMessage = '';
    this.documentEpoch += 1;
    this.syncFlattened();
    return true;
  }

  convertActiveBlock(
    targetType: ArticleBlockType,
    headingLevel: 2 | 3 = 2,
    alignment?: ArticleTextAlignment,
    lineSpacing?: ArticleLineSpacing
  ): void {
    this.snapshotForUndo();
    this.document = convertBlockType(
      this.document,
      this.activeBlockId,
      targetType,
      headingLevel,
      alignment,
      lineSpacing
    );
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
  }

  indentActiveList(): void {
    this.snapshotForUndo();
    this.document = indentListItemBlock(this.document, this.activeBlockId);
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
  }

  outdentActiveList(): void {
    this.snapshotForUndo();
    this.document = outdentListItemBlock(this.document, this.activeBlockId);
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
  }

  insertNewParagraphAfterActive(): void {
    this.snapshotForUndo();
    const newId = generateStableArticleId('p');
    const block: ArticleBlock = {
      id: newId,
      type: 'paragraph',
      props: {},
      content: [],
      children: []
    };
    this.document = insertBlockAfter(this.document, this.activeBlockId, block);
    this.activeBlockId = newId;
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
    this.requestFocusOnBlock(newId, 0);
  }

  insertDividerAfterActive(): void {
    this.snapshotForUndo();
    const block: ArticleBlock = {
      id: generateStableArticleId('div'),
      type: 'divider',
      props: {},
      children: []
    };
    this.document = insertBlockAfter(this.document, this.activeBlockId, block);
    this.dirty = true;
    this.syncFlattened();
  }

  insertCatalogReferenceAfterActive(catalogId: string): boolean {
    const trimmed = catalogId.trim();
    if (trimmed.length === 0 || /\s/.test(trimmed)) {
      this.errorMessage = '请输入不含空白字符的有效碑帖档案标识。';
      return false;
    }
    this.snapshotForUndo();
    const block: ArticleBlock = {
      id: generateStableArticleId('catref'),
      type: 'catalogReference',
      props: { catalogId: trimmed },
      children: []
    };
    this.document = insertBlockAfter(this.document, this.activeBlockId, block);
    this.dirty = true;
    this.errorMessage = '';
    this.syncFlattened();
    return true;
  }

  cacheCatalogSummary(item: CatalogSummaryItem): void {
    this.catalogTitleById.set(item.id, item.title);
    const metaParts: string[] = [];
    if (item.periodLabel !== undefined && item.periodLabel.length > 0) {
      metaParts.push(item.periodLabel);
    }
    if (item.scriptStyle !== undefined && item.scriptStyle.length > 0) {
      metaParts.push(item.scriptStyle);
    }
    if (item.province !== undefined && item.province.length > 0) {
      metaParts.push(item.province);
    }
    this.catalogMetaById.set(item.id, metaParts.join(' · '));
    this.catalogMetaRevision += 1;
  }

  resolveCatalogDisplayTitle(catalogId: string | undefined): string {
    if (this.catalogMetaRevision < 0 || catalogId === undefined || catalogId.length === 0) {
      return '碑帖档案';
    }
    return this.catalogTitleById.get(catalogId) ?? catalogId;
  }

  resolveCatalogDisplayMeta(catalogId: string | undefined): string {
    if (this.catalogMetaRevision < 0 || catalogId === undefined || catalogId.length === 0) {
      return '';
    }
    return this.catalogMetaById.get(catalogId) ?? '';
  }

  insertCatalogReferenceWithSummary(item: CatalogSummaryItem): boolean {
    this.cacheCatalogSummary(item);
    return this.insertCatalogReferenceAfterActive(item.id);
  }

  /** Registers a newly uploaded local album image into `readyMedia` and inserts it immediately. */
  registerUploadedMediaItem(
    item: PublishingMediaItem,
    forCover: boolean,
    localPreviewUri?: string
  ): void {
    const previewSrc =
      (item.media?.displaySrc ?? item.media?.thumbSrc) ??
      (localPreviewUri !== undefined ? localPreviewUri : '');
    if (previewSrc.length > 0) {
      this.mediaUrlByItemId.set(item.id, previewSrc);
      this.mediaUrlRevision += 1;
    }
    if (!this.readyMedia.some((m: PublishingMediaItem) => m.id === item.id)) {
      const next = this.readyMedia.slice();
      next.unshift(item);
      this.readyMedia = next;
    }
    if (forCover) {
      this.setCoverFromMediaItem(item);
    } else {
      this.insertManagedMediaItem(item);
    }
  }

  deleteBlock(blockId: string): void {
    this.snapshotForUndo();
    this.document = pruneUnusedReferencesAndGalleries(removeBlockById(this.document, blockId), this.coverRefId);
    this.dirty = true;
    this.syncFlattened();
  }

  moveBlock(blockId: string, delta: -1 | 1): void {
    this.snapshotForUndo();
    this.document = moveBlockSibling(this.document, blockId, delta);
    this.dirty = true;
    this.syncFlattened();
  }

  undo(): boolean {
    const prev = this.undoHistory.undo({
      title: this.title,
      coverRefId: this.coverRefId,
      document: this.document
    });
    if (prev === undefined) {
      return false;
    }
    this.resetUndoCoalescing();
    this.title = prev.title;
    this.coverRefId = prev.coverRefId;
    this.document = prev.document;
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
    return true;
  }

  redo(): boolean {
    const next = this.undoHistory.redo({
      title: this.title,
      coverRefId: this.coverRefId,
      document: this.document
    });
    if (next === undefined) {
      return false;
    }
    this.resetUndoCoalescing();
    this.title = next.title;
    this.coverRefId = next.coverRefId;
    this.document = next.document;
    this.dirty = true;
    this.documentEpoch += 1;
    this.syncFlattened();
    return true;
  }

  // ---------------------------------------------------------------------------
  // Owned Ready Media Picker, Cover & Image Placement / Resize / Crop
  // ---------------------------------------------------------------------------

  async loadReadyMedia(reset: boolean): Promise<void> {
    this.readyMediaLoading = true;
    const cursor = reset ? undefined : (this.readyMediaNextCursor ?? undefined);
    const res = await this.client.listOwnReadyArticleMedia(cursor, 20);
    this.readyMediaLoading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入已就绪图片素材。';
      return;
    }
    this.readyMediaNextCursor = res.data.nextCursor;
    let urlMapUpdated = false;
    for (let i = 0; i < res.data.items.length; i++) {
      const item = res.data.items[i];
      const previewSrc = item.media?.displaySrc ?? item.media?.thumbSrc;
      if (previewSrc !== undefined && previewSrc.length > 0) {
        this.mediaUrlByItemId.set(item.id, previewSrc);
        urlMapUpdated = true;
      }
    }
    if (urlMapUpdated) {
      this.mediaUrlRevision += 1;
    }
    if (reset) {
      this.readyMedia = res.data.items.slice();
    } else {
      const merged = this.readyMedia.slice();
      for (let i = 0; i < res.data.items.length; i++) {
        merged.push(res.data.items[i]);
      }
      this.readyMedia = merged;
    }
  }

  resolveLocalPreviewForRef(refId: string | null | undefined): string {
    if (this.mediaUrlRevision < 0) {
      return '';
    }
    if (refId === null || refId === undefined) {
      return '';
    }
    const ref = this.document.references[refId];
    if (ref === undefined) {
      return '';
    }
    if (ref.type === 'managed' && ref.itemId !== undefined) {
      return this.mediaUrlByItemId.get(ref.itemId) ?? '';
    }
    return '';
  }

  insertManagedMediaItem(item: PublishingMediaItem, caption: string = ''): void {
    const previewSrc = item.media?.displaySrc ?? item.media?.thumbSrc;
    if (previewSrc !== undefined && previewSrc.length > 0) {
      this.mediaUrlByItemId.set(item.id, previewSrc);
      this.mediaUrlRevision += 1;
    }
    this.snapshotForUndo();
    const ref: ArticleMediaReference = { type: 'managed', itemId: item.id };
    this.document = insertManagedImageIntoDoc(this.document, this.activeBlockId, ref, caption, caption, 1.0);
    this.dirty = true;
    this.syncFlattened();
  }

  insertGalleryFromReadyItems(items: ReadonlyArray<PublishingMediaItem>): void {
    if (items.length === 0) {
      return;
    }
    const refs: ArticleMediaReference[] = [];
    let urlMapUpdated = false;
    for (let i = 0; i < items.length; i++) {
      const previewSrc = items[i].media?.displaySrc ?? items[i].media?.thumbSrc;
      if (previewSrc !== undefined && previewSrc.length > 0) {
        this.mediaUrlByItemId.set(items[i].id, previewSrc);
        urlMapUpdated = true;
      }
      refs.push({ type: 'managed', itemId: items[i].id });
    }
    if (urlMapUpdated) {
      this.mediaUrlRevision += 1;
    }
    this.snapshotForUndo();
    this.document = insertImageGalleryIntoDoc(this.document, this.activeBlockId, refs);
    this.dirty = true;
    this.syncFlattened();
  }

  setCoverFromMediaItem(item: PublishingMediaItem): void {
    const previewSrc = item.media?.displaySrc ?? item.media?.thumbSrc;
    if (previewSrc !== undefined && previewSrc.length > 0) {
      this.mediaUrlByItemId.set(item.id, previewSrc);
      this.mediaUrlRevision += 1;
    }
    this.snapshotForUndo();
    const cloned = cloneArticleDocument(this.document);
    const refId = generateStableArticleId('cover');
    cloned.references[refId] = { type: 'managed', itemId: item.id };
    this.document = pruneUnusedReferencesAndGalleries(cloned, refId);
    this.coverRefId = refId;
    this.dirty = true;
    this.syncFlattened();
  }

  clearCover(): void {
    this.snapshotForUndo();
    this.coverRefId = null;
    this.document = pruneUnusedReferencesAndGalleries(this.document, null);
    this.dirty = true;
    this.syncFlattened();
  }

  updateImageBlockFrame(blockId: string, update: ManagedImageFrameUpdate): void {
    this.snapshotForUndo();
    this.document = updateManagedImageBlockFrame(this.document, blockId, update);
    this.dirty = true;
    this.syncFlattened();
  }

  // ---------------------------------------------------------------------------
  // HUKS-Encrypted Local Autosave & Cloud Draft / Block-Edit / Publish Lifecycle
  // ---------------------------------------------------------------------------

  async persistLocalEncryptedDraft(nowMs: number = Date.now()): Promise<boolean> {
    if (this.accountId.length === 0) {
      return false;
    }
    const record: PersistedLocalArticleDraft = {
      accountId: this.accountId,
      draftKey: this.draftKey,
      articleId: this.articleId,
      baseVersion: this.version,
      title: this.title,
      coverRefId: this.coverRefId,
      document: cloneArticleDocument(this.document),
      savedAtMs: nowMs
    };
    const ok = await this.cryptoStore.saveEncryptedDraft(record);
    this.localEncryptedSaved = ok;
    return ok;
  }

  async saveToCloud(): Promise<boolean> {
    if (this.saving || this.publishing) {
      return false;
    }
    const wireDoc = pruneUnusedReferencesAndGalleries(this.document, this.coverRefId);
    const check = validateArticleDraftLocal(this.title, this.coverRefId, wireDoc);
    this.localValidationIssues = check.issues.slice();
    if (!check.ok) {
      this.errorMessage = check.issues[0];
      return false;
    }

    this.saving = true;
    this.errorMessage = '';
    try {
      if (this.articleId === null) {
        if (this.pendingCreateRequestId.length === 0) {
          this.pendingCreateRequestId = generateRequestUuid();
        }
        const res = await this.client.createOwnedArticleDraft({
          requestId: this.pendingCreateRequestId,
          title: this.title,
          coverRefId: this.coverRefId,
          document: wireDoc
        });
        if (!res.ok || res.data === undefined) {
          await this.persistLocalEncryptedDraft();
          this.errorMessage = res.errorMessage ?? '创建云端草稿失败，已暂存本机加密草稿。';
          return false;
        }
        this.cryptoStore.deleteDraft(this.accountId, this.draftKey);
        this.applyServerDraft(res.data);
        this.localEncryptedSaved = false;
        this.statusMessage = `已保存云端草稿 v${res.data.version}`;
        this.loadDraftsList(true);
        return true;
      }

      const res = await this.client.saveOwnedArticleDraft(this.articleId, {
        requestId: generateRequestUuid(),
        expectedVersion: this.version,
        title: this.title,
        coverRefId: this.coverRefId,
        document: wireDoc
      });
      if (!res.ok || res.data === undefined) {
        if (res.errorCode === 'article_changed' || res.statusCode === 409) {
          this.conflictDetected = true;
          await this.persistLocalEncryptedDraft();
          this.errorMessage = '该草稿已在其他端更新，请先载入云端最新版本以防覆盖。';
        } else {
          await this.persistLocalEncryptedDraft();
          this.errorMessage = res.errorMessage ?? '保存失败，已本机加密暂存。';
        }
        return false;
      }
      this.cryptoStore.deleteDraft(this.accountId, this.draftKey);
      this.applyServerDraft(res.data);
      this.localEncryptedSaved = false;
      this.statusMessage = `已保存云端草稿 v${res.data.version}`;
      return true;
    } finally {
      this.saving = false;
    }
  }

  async applyRemoteBlockEdits(edits: ReadonlyArray<ArticleBlockEdit>): Promise<boolean> {
    if (this.saving || this.publishing || this.articleId === null || edits.length === 0) {
      return false;
    }
    const sanitizedEdits: ArticleBlockEdit[] = [];
    for (let i = 0; i < edits.length; i++) {
      const e = edits[i];
      if ((e.type === 'insert' || e.type === 'replace') && e.block !== undefined) {
        sanitizedEdits.push({
          type: e.type,
          afterBlockId: e.afterBlockId,
          blockId: e.blockId,
          block: sanitizeBlockForWire(e.block)
        });
      } else {
        sanitizedEdits.push(e);
      }
    }
    this.saving = true;
    this.errorMessage = '';
    try {
      const res = await this.client.editOwnedArticleBlocks(this.articleId, {
        requestId: generateRequestUuid(),
        expectedVersion: this.version,
        edits: sanitizedEdits
      });
      if (!res.ok || res.data === undefined) {
        if (res.errorCode === 'article_changed' || res.statusCode === 409) {
          this.conflictDetected = true;
        }
        this.errorMessage = res.errorMessage ?? '块级更新失败。';
        return false;
      }
      this.applyServerDraft(res.data);
      this.statusMessage = `已同步块级编辑 v${res.data.version}`;
      return true;
    } finally {
      this.saving = false;
    }
  }

  async deleteCurrentDraft(): Promise<boolean> {
    if (this.saving || this.publishing) {
      return false;
    }
    if (this.articleId === null) {
      this.cryptoStore.deleteDraft(this.accountId, this.draftKey);
      this.title = '';
      this.coverRefId = null;
      this.document = createEmptyArticleDocument();
      this.activeBlockId = this.document.blocks[0].id;
      this.dirty = false;
      this.localEncryptedSaved = false;
      this.pendingCreateRequestId = '';
      this.resetUndoCoalescing();
      this.undoHistory.clear();
      this.documentEpoch += 1;
      this.syncFlattened();
      this.statusMessage = '已清空未保存草稿';
      return true;
    }
    this.saving = true;
    try {
      const res = await this.client.deleteOwnedArticleDraft(this.articleId, {
        requestId: generateRequestUuid(),
        expectedVersion: this.version
      });
      if (!res.ok) {
        this.errorMessage = res.errorMessage ?? '删除草稿失败。';
        return false;
      }
      this.cryptoStore.deleteDraft(this.accountId, this.draftKey);
    } finally {
      this.saving = false;
    }
    await this.openNewDraft(this.accountId);
    this.statusMessage = '草稿已删除';
    return true;
  }

  async runValidateAndPreview(): Promise<boolean> {
    if (this.saving || this.publishing) {
      return false;
    }
    if (this.dirty || this.articleId === null) {
      const saved = await this.saveToCloud();
      if (!saved) {
        return false;
      }
    }
    if (this.articleId === null) {
      return false;
    }
    this.publishing = true;
    this.errorMessage = '';
    try {
      const valRes = await this.client.validateOwnedArticleCandidate(this.articleId, {
        requestId: generateRequestUuid(),
        expectedVersion: this.version,
        fingerprint: this.fingerprint
      });
      if (!valRes.ok || valRes.data === undefined) {
        this.errorMessage = valRes.errorMessage ?? '候选校验失败。';
        return false;
      }
      this.lastValidation = valRes.data;

      const prevRes = await this.client.previewOwnedArticleCandidate(this.articleId, {
        requestId: generateRequestUuid(),
        expectedVersion: this.version,
        fingerprint: this.fingerprint
      });
      if (!prevRes.ok || prevRes.data === undefined) {
        this.errorMessage = prevRes.errorMessage ?? '预览生成失败。';
        return false;
      }
      this.lastPreview = prevRes.data;
      this.lastValidation = prevRes.data.validation;
      this.publishSheetOpen = true;
      return true;
    } finally {
      this.publishing = false;
    }
  }

  async publishCurrentCandidate(): Promise<boolean> {
    if (this.saving || this.publishing || this.articleId === null) {
      return false;
    }
    if (this.pendingPublishFingerprint !== this.fingerprint || this.pendingPublishRequestId.length === 0) {
      this.pendingPublishFingerprint = this.fingerprint;
      this.pendingPublishRequestId = generateRequestUuid();
    }
    this.publishing = true;
    this.errorMessage = '';
    try {
      const res = await this.client.publishOwnedArticleCandidate(this.articleId, {
        requestId: this.pendingPublishRequestId,
        expectedVersion: this.version,
        fingerprint: this.fingerprint
      });
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '发布文章失败，请核对校验项后重试。';
        return false;
      }
      this.applyServerDraft(res.data.draft);
      this.statusMessage = res.data.status === 'published' ? '文章已公开发布' : '文章已提交审核队列';
      this.publishSheetOpen = false;
      this.loadDraftsList(true);
      return true;
    } finally {
      this.publishing = false;
    }
  }

  async withdrawCurrentArticle(): Promise<boolean> {
    if (this.saving || this.publishing || this.articleId === null) {
      return false;
    }
    this.publishing = true;
    this.errorMessage = '';
    try {
      const res = await this.client.withdrawOwnedArticle(this.articleId, {
        requestId: generateRequestUuid(),
        expectedVersion: this.version,
        fingerprint: this.fingerprint
      });
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '撤回文章失败。';
        return false;
      }
      this.applyServerDraft(res.data);
      this.statusMessage = '已撤回公开发布，恢复为草稿状态';
      this.publishSheetOpen = false;
      this.loadDraftsList(true);
      return true;
    } finally {
      this.publishing = false;
    }
  }
}
