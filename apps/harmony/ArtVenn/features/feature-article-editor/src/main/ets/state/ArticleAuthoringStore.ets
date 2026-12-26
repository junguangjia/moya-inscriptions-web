import {
  ArticleBlock,
  ArticleBlockEdit,
  ArticleBlockType,
  ArticleDocument,
  ArticleDraft,
  ArticleDraftStatus,
  ArticleDraftSummary,
  ArticleInlineColor,
  ArticleLineSpacing,
  ArticleMediaReference,
  ArticlePresentation,
  ArticlePreview,
  ArticleTextAlignment,
  ArticleTextStyles,
  ArticleValidationResult,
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
  cloneArticleDocument,
  convertBlockType,
  generateStableArticleId,
  indentListItemBlock,
  insertBlockAfter,
  insertImageGalleryIntoDoc,
  insertManagedImageIntoDoc,
  moveBlockSibling,
  outdentListItemBlock,
  removeBlockById,
  sanitizeBlockForWire,
  updateBlockInlineStyle,
  updateBlockTextPreservingStyle,
  updateManagedImageBlockFrame,
  validateArticleDraftLocal
} from '@artvenn/article-editor';

export type EditorToolbarPanel = 'none' | 'style' | 'list' | 'media' | 'reference';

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
  @Trace activeBlockId: string = 'start';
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
  private draftKey: string = 'new_draft';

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

  private snapshotForUndo(): void {
    this.undoHistory.record({
      title: this.title,
      coverRefId: this.coverRefId,
      document: this.document
    });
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
    this.undoHistory.clear();
    this.mediaUrlByItemId.clear();
    this.syncFlattened();
  }

  async openNewDraft(accountId: string): Promise<void> {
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
    this.saving = true;
    this.errorMessage = '';
    const res = await this.client.readOwnedArticleDraft(articleId);
    this.saving = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法打开该草稿。';
      return false;
    }
    this.applyServerDraft(res.data);
    this.draftsDrawerOpen = false;
    if (!ignoreLocalRecovery && this.accountId.length > 0) {
      const recovered = await this.cryptoStore.loadEncryptedDraft(this.accountId, articleId);
      if (recovered !== undefined && recovered.baseVersion === res.data.version) {
        this.title = recovered.title;
        this.coverRefId = recovered.coverRefId;
        this.document = cloneArticleDocument(recovered.document);
        this.dirty = true;
        this.localEncryptedSaved = true;
        this.statusMessage = '已恢复该草稿的本机加密未提交改动。';
        this.syncFlattened();
      }
    }
    if (Object.keys(this.document.references).length > 0 && this.readyMedia.length === 0) {
      this.loadReadyMedia(true);
    }
    return true;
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
    this.undoHistory.clear();
    this.syncFlattened();
  }

  // ---------------------------------------------------------------------------
  // Pure-Native BlockNote v1 Editing Actions + 20-Step Undo/Redo
  // ---------------------------------------------------------------------------

  setTitle(nextTitle: string): void {
    if (nextTitle === this.title) {
      return;
    }
    this.snapshotForUndo();
    this.title = nextTitle;
    this.dirty = true;
    this.syncFlattened();
  }

  selectBlock(blockId: string): void {
    this.activeBlockId = blockId;
  }

  updateBlockText(blockId: string, nextText: string): void {
    this.snapshotForUndo();
    this.document = updateBlockTextPreservingStyle(this.document, blockId, nextText);
    this.dirty = true;
    this.syncFlattened();
  }

  applyStyleToActiveBlock(patch: ArticleTextStyles): void {
    this.snapshotForUndo();
    this.document = updateBlockInlineStyle(this.document, this.activeBlockId, patch);
    this.dirty = true;
    this.syncFlattened();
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
    this.syncFlattened();
  }

  indentActiveList(): void {
    this.snapshotForUndo();
    this.document = indentListItemBlock(this.document, this.activeBlockId);
    this.dirty = true;
    this.syncFlattened();
  }

  outdentActiveList(): void {
    this.snapshotForUndo();
    this.document = outdentListItemBlock(this.document, this.activeBlockId);
    this.dirty = true;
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
    this.syncFlattened();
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
    if (trimmed.length === 0) {
      this.errorMessage = '请输入碑帖档案标识。';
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

  deleteBlock(blockId: string): void {
    this.snapshotForUndo();
    this.document = removeBlockById(this.document, blockId);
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
    this.title = prev.title;
    this.coverRefId = prev.coverRefId;
    this.document = prev.document;
    this.dirty = true;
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
    this.title = next.title;
    this.coverRefId = next.coverRefId;
    this.document = next.document;
    this.dirty = true;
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
    for (let i = 0; i < res.data.items.length; i++) {
      const item = res.data.items[i];
      const previewSrc = item.media?.displaySrc ?? item.media?.thumbSrc;
      if (previewSrc !== undefined && previewSrc.length > 0) {
        this.mediaUrlByItemId.set(item.id, previewSrc);
      }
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
    for (let i = 0; i < items.length; i++) {
      const previewSrc = items[i].media?.displaySrc ?? items[i].media?.thumbSrc;
      if (previewSrc !== undefined && previewSrc.length > 0) {
        this.mediaUrlByItemId.set(items[i].id, previewSrc);
      }
      refs.push({ type: 'managed', itemId: items[i].id });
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
    }
    this.snapshotForUndo();
    const cloned = cloneArticleDocument(this.document);
    const refId = generateStableArticleId('cover');
    cloned.references[refId] = { type: 'managed', itemId: item.id };
    this.document = cloned;
    this.coverRefId = refId;
    this.dirty = true;
    this.syncFlattened();
  }

  clearCover(): void {
    this.snapshotForUndo();
    this.coverRefId = null;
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
    const check = validateArticleDraftLocal(this.title, this.coverRefId, this.document);
    this.localValidationIssues = check.issues.slice();
    if (!check.ok) {
      this.errorMessage = check.issues[0];
      return false;
    }

    this.saving = true;
    this.errorMessage = '';
    const wireDoc = cloneArticleDocument(this.document);

    if (this.articleId === null) {
      const res = await this.client.createOwnedArticleDraft({
        requestId: generateRequestUuid(),
        title: this.title,
        coverRefId: this.coverRefId,
        document: wireDoc
      });
      this.saving = false;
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
    this.saving = false;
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
  }

  async applyRemoteBlockEdits(edits: ReadonlyArray<ArticleBlockEdit>): Promise<boolean> {
    if (this.articleId === null || edits.length === 0) {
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
    const res = await this.client.editOwnedArticleBlocks(this.articleId, {
      requestId: generateRequestUuid(),
      expectedVersion: this.version,
      edits: sanitizedEdits
    });
    this.saving = false;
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
  }

  async deleteCurrentDraft(): Promise<boolean> {
    if (this.articleId === null) {
      this.cryptoStore.deleteDraft(this.accountId, this.draftKey);
      this.title = '';
      this.coverRefId = null;
      this.document = createEmptyArticleDocument();
      this.dirty = false;
      this.syncFlattened();
      return true;
    }
    const res = await this.client.deleteOwnedArticleDraft(this.articleId, {
      requestId: generateRequestUuid(),
      expectedVersion: this.version
    });
    if (!res.ok) {
      this.errorMessage = res.errorMessage ?? '删除草稿失败。';
      return false;
    }
    this.cryptoStore.deleteDraft(this.accountId, this.draftKey);
    await this.openNewDraft(this.accountId);
    this.statusMessage = '草稿已删除';
    return true;
  }

  async runValidateAndPreview(): Promise<boolean> {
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
    const valRes = await this.client.validateOwnedArticleCandidate(this.articleId, {
      requestId: generateRequestUuid(),
      expectedVersion: this.version,
      fingerprint: this.fingerprint
    });
    if (!valRes.ok || valRes.data === undefined) {
      this.publishing = false;
      this.errorMessage = valRes.errorMessage ?? '候选校验失败。';
      return false;
    }
    this.lastValidation = valRes.data;

    const prevRes = await this.client.previewOwnedArticleCandidate(this.articleId, {
      requestId: generateRequestUuid(),
      expectedVersion: this.version,
      fingerprint: this.fingerprint
    });
    this.publishing = false;
    if (!prevRes.ok || prevRes.data === undefined) {
      this.errorMessage = prevRes.errorMessage ?? '预览生成失败。';
      return false;
    }
    this.lastPreview = prevRes.data;
    this.lastValidation = prevRes.data.validation;
    this.publishSheetOpen = true;
    return true;
  }

  async publishCurrentCandidate(): Promise<boolean> {
    if (this.articleId === null) {
      return false;
    }
    this.publishing = true;
    this.errorMessage = '';
    const res = await this.client.publishOwnedArticleCandidate(this.articleId, {
      requestId: generateRequestUuid(),
      expectedVersion: this.version,
      fingerprint: this.fingerprint
    });
    this.publishing = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '发布文章失败，请核对校验项后重试。';
      return false;
    }
    this.applyServerDraft(res.data.draft);
    this.statusMessage = res.data.status === 'published' ? '文章已公开发布' : '文章已提交审核队列';
    this.publishSheetOpen = false;
    this.loadDraftsList(true);
    return true;
  }

  async withdrawCurrentArticle(): Promise<boolean> {
    if (this.articleId === null) {
      return false;
    }
    this.publishing = true;
    this.errorMessage = '';
    const res = await this.client.withdrawOwnedArticle(this.articleId, {
      requestId: generateRequestUuid(),
      expectedVersion: this.version,
      fingerprint: this.fingerprint
    });
    this.publishing = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '撤回文章失败。';
      return false;
    }
    this.applyServerDraft(res.data);
    this.statusMessage = '已撤回公开发布，恢复为草稿状态';
    this.publishSheetOpen = false;
    this.loadDraftsList(true);
    return true;
  }
}
