import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  HdsCircularIconButton,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ARTICLE_DOCUMENT_LIMITS,
  ArticleBlock,
  ArticleBlockType,
  ArticleDraftStatus,
  ArticleDraftSummary,
  ArticleInlineColor,
  ArticleInlineContent,
  ArticleLineSpacing,
  ArticleTextAlignment,
  ArticleTextStyles,
  ArticleValidationIssue,
  CatalogSummaryItem,
  MEDIA_CROP_MINIMUM,
  PublishingMediaItem,
  countCodePoints
} from '@artvenn/core-model';
import {
  ManagedImageFrameUpdate,
  extractBlockPlainText,
  extractStyleAtRange
} from '@artvenn/article-editor';
import {
  ArticleAuthoringStore,
  EditableBlockRow,
  EditorToolbarPanel
} from '../state/ArticleAuthoringStore';
import { ArticlePreviewCanvas } from './ArticlePreviewCanvas';
import {
  ActiveTypingStyleState,
  RichBlockItem
} from './RichBlockItem';
import {
  resolveArticleHighlightHex,
  resolveArticleTextColorHex
} from './RichEditorSpanMapper';

function statusLabel(status: ArticleDraftStatus): string {
  switch (status) {
    case 'published':
      return '已发布';
    case 'pending':
      return '审核中';
    case 'withdrawn':
      return '已撤回';
    default:
      return '草稿';
  }
}

function issueLabel(issue: ArticleValidationIssue): string {
  switch (issue.code) {
    case 'title_required':
      return '请填写专题标题后再发布';
    case 'cover_unavailable':
      return '封面图片暂不可用，请重新选择';
    case 'media_unavailable':
      return '正文引用了不可用的图片素材';
    case 'media_not_ready':
      return '正文包含仍在处理中的图片，请稍候重试';
    case 'catalog_unavailable':
      return '引用的碑帖档案暂不可用';
    default:
      return `存在待核对项（${issue.path.join('.')}）`;
  }
}

/**
 * Ground-up native HarmonyOS 6 Xuan-Paper BlockNote v1 Article Editor (`r14`):
 * - True character-level native `RichEditor` blocks (`RichBlockItem`) supporting per-word bold,
 *   italic, underline, 4 ink colors, 4 highlights, inline links, Enter block split, Backspace
 *   merge/outdent, and Markdown triggers (`## `, `### `, `- `, `1. `, `> `, `---`).
 * - Unobstructed Xuan-paper writing surface with a compact collapsible cover bar instead of a
 *   half-screen cover banner, plus top-bar Undo/Redo icons.
 * - Real local album photo upload (`onPickLocalPhoto`), real live Catalog search picker
 *   (`onSearchCatalog`), visual interactive crop frame inside Image Edit sheet, and full-article
 *   WYSIWYG preview (`ArticlePreviewCanvas`) inside the Validate & Publish sheet.
 */
@ComponentV2
export struct ArticleEditorScreen {
  @Param @Require store: ArticleAuthoringStore;
  @Param authorDisplayName: string = '作者';
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onPickLocalPhoto: ((forCover: boolean) => void) | undefined = undefined;
  @Param onSearchCatalog: ((query: string) => Promise<ReadonlyArray<CatalogSummaryItem>>) | undefined = undefined;
  @Param onClose: () => void = () => {};

  // Inline typing & selection style state
  @Local private typingStyle: ActiveTypingStyleState = {
    bold: false,
    italic: false,
    underline: false,
    textColor: 'default',
    backgroundColor: 'default'
  };
  @Local private typingStyleSeq: number = 0;
  @Local private activeLinkHref: string = '';

  // Link panel state
  @Local private linkLabelInput: string = '';
  @Local private linkHrefInput: string = '';

  // Media & Catalog search picker state
  @Local private mediaPickForCover: boolean = false;
  @Local private gallerySelectedIds: string[] = [];
  @Local private catalogSearchInput: string = '';
  @Local private catalogSearchResults: CatalogSummaryItem[] = [];
  @Local private catalogSearching: boolean = false;
  @Local private catalogSearchLoadedOnce: boolean = false;

  // Interactive visual Image resize & crop sheet state
  @Local private editDisplayWidthPct: number = 100;
  @Local private editCaption: string = '';
  @Local private editAlt: string = '';
  @Local private editHasCrop: boolean = false;
  @Local private editCropX: number = 0;
  @Local private editCropY: number = 0;
  @Local private editCropW: number = 1;
  @Local private editCropH: number = 1;
  @Local private imageCropStageW: number = 280;
  @Local private imageCropStageH: number = 186;
  @Local private imageCropDragging: boolean = false;

  @Local private modalSheetPresented: boolean = false;
  @Local private confirmDeleteDraft: boolean = false;

  private catalogSearchSeq: number = 0;
  private cropDragStartX: number = 0;
  private cropDragStartY: number = 0;
  private cropDragStartW: number = 1;
  private cropDragStartH: number = 1;
  private cropDragMode: 'move' | 'tl' | 'tr' | 'br' | 'bl' = 'move';
  private readonly imgCropSettings: RenderingContextSettings = new RenderingContextSettings(true);
  private readonly imgCropCtx: CanvasRenderingContext2D = new CanvasRenderingContext2D(this.imgCropSettings);

  @Monitor('activeEditorSheetKind')
  onActiveEditorSheetKindChanged(): void {
    this.modalSheetPresented = this.activeEditorSheetKind.length > 0;
    if (this.activeEditorSheetKind !== 'drafts') {
      this.confirmDeleteDraft = false;
    }
    if (this.activeEditorSheetKind === 'image_edit') {
      setTimeout(() => {
        this.drawImageEditCropOverlay();
      }, 40);
    }
  }

  aboutToAppear(): void {
    this.modalSheetPresented = this.activeEditorSheetKind.length > 0;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get hasActiveSelectionRange(): boolean {
    return this.store.activeSelectionEnd > this.store.activeSelectionStart;
  }

  private resolveRefImageUrl(refId: string | null | undefined): string {
    const raw = this.store.resolveLocalPreviewForRef(refId);
    if (raw.length === 0) {
      return '';
    }
    if (raw.startsWith('file://') || raw.startsWith('datashare://')) {
      return raw;
    }
    return this.resolveMediaUrl(raw);
  }

  private resolveRefSyntheticMediaId(refId: string | null | undefined): string {
    if (refId === null || refId === undefined || refId.length === 0) {
      return '';
    }
    const ref = this.store.document.references[refId];
    if (ref === undefined) {
      return '';
    }
    return ref.type === 'managed' ? (ref.itemId ?? '') : (ref.mediaId ?? '');
  }

  private syncToolbarStyleFromSelection(blockId: string, start: number, end: number): void {
    this.store.updateActiveSelection(blockId, start, end);
    const blk = this.store.findBlockById(blockId);
    const summary = extractStyleAtRange(blk?.content, start, end);
    this.typingStyle = {
      bold: summary.bold,
      italic: summary.italic,
      underline: summary.underline,
      textColor: summary.textColor,
      backgroundColor: summary.backgroundColor
    };
    this.activeLinkHref = summary.linkHref;
  }

  private applyInlineFormatting(patch: ArticleTextStyles): void {
    ArtVennHaptics.trigger('selection_tick');
    const nextTyping: ActiveTypingStyleState = {
      bold: patch.bold !== undefined ? patch.bold === true : this.typingStyle.bold,
      italic: patch.italic !== undefined ? patch.italic === true : this.typingStyle.italic,
      underline: patch.underline !== undefined ? patch.underline === true : this.typingStyle.underline,
      textColor: patch.textColor !== undefined ? patch.textColor : this.typingStyle.textColor,
      backgroundColor: patch.backgroundColor !== undefined ? patch.backgroundColor : this.typingStyle.backgroundColor
    };
    this.typingStyle = nextTyping;
    if (this.hasActiveSelectionRange) {
      this.store.applyStyleToSelectionRange(
        this.store.activeBlockId,
        this.store.activeSelectionStart,
        this.store.activeSelectionEnd,
        patch
      );
    } else {
      // Collapsed cursor: update RichEditor typing style so subsequent typed characters inherit it cleanly!
      this.typingStyleSeq += 1;
    }
  }

  private togglePanel(panel: EditorToolbarPanel): void {
    ArtVennHaptics.trigger('selection_tick');
    if (this.store.activeToolbarPanel === panel) {
      this.store.activeToolbarPanel = 'none';
      this.mediaPickForCover = false;
      return;
    }
    this.store.activeToolbarPanel = panel;
    if (panel === 'media' && this.store.readyMedia.length === 0 && !this.store.readyMediaLoading) {
      this.store.loadReadyMedia(true);
    } else if (panel === 'reference' && !this.catalogSearchLoadedOnce) {
      this.runCatalogSearch(this.catalogSearchInput);
    } else if (panel === 'link') {
      const blk = this.store.activeBlock();
      if (blk !== undefined && this.hasActiveSelectionRange) {
        const plain = extractBlockPlainText(blk);
        this.linkLabelInput = plain.slice(this.store.activeSelectionStart, this.store.activeSelectionEnd);
      }
      if (this.activeLinkHref.length > 0) {
        this.linkHrefInput = this.activeLinkHref;
      }
    }
  }

  private async runCatalogSearch(query: string): Promise<void> {
    if (this.onSearchCatalog === undefined) {
      return;
    }
    const seq = ++this.catalogSearchSeq;
    this.catalogSearching = true;
    try {
      const results = await this.onSearchCatalog(query);
      if (seq !== this.catalogSearchSeq) {
        return;
      }
      this.catalogSearchResults = results.slice();
      this.catalogSearchLoadedOnce = true;
      for (let i = 0; i < results.length; i++) {
        this.store.cacheCatalogSummary(results[i]);
      }
    } catch {
      if (seq === this.catalogSearchSeq) {
        this.catalogSearchResults = [];
      }
    } finally {
      if (seq === this.catalogSearchSeq) {
        this.catalogSearching = false;
      }
    }
  }

  private openImageEditSheet(block: ArticleBlock): void {
    this.editDisplayWidthPct = Math.round((block.props.displayWidth ?? 1.0) * 100);
    this.editCaption = block.props.caption ?? '';
    this.editAlt = block.props.alt ?? '';
    const cropped =
      block.props.cropX !== undefined &&
      block.props.cropY !== undefined &&
      block.props.cropWidth !== undefined &&
      block.props.cropHeight !== undefined;
    this.editHasCrop = cropped;
    this.editCropX = cropped ? block.props.cropX! : 0;
    this.editCropY = cropped ? block.props.cropY! : 0;
    this.editCropW = cropped ? block.props.cropWidth! : 1;
    this.editCropH = cropped ? block.props.cropHeight! : 1;
    this.store.imageEditBlockId = block.id;
  }

  private commitImageEdit(): void {
    const blockId = this.store.imageEditBlockId;
    if (blockId.length === 0) {
      return;
    }
    const clampedPct = Math.max(15, Math.min(100, this.editDisplayWidthPct));
    const isFull =
      !this.editHasCrop ||
      (this.editCropX <= 0.005 && this.editCropY <= 0.005 && this.editCropW >= 0.995 && this.editCropH >= 0.995);
    const update: ManagedImageFrameUpdate = isFull
      ? {
          displayWidth: clampedPct / 100,
          caption: this.editCaption,
          alt: this.editAlt,
          clearCrop: true
        }
      : {
          displayWidth: clampedPct / 100,
          caption: this.editCaption,
          alt: this.editAlt,
          cropX: Math.round(this.editCropX * 1000) / 1000,
          cropY: Math.round(this.editCropY * 1000) / 1000,
          cropWidth: Math.round(this.editCropW * 1000) / 1000,
          cropHeight: Math.round(this.editCropH * 1000) / 1000
        };
    this.store.updateImageBlockFrame(blockId, update);
    this.store.imageEditBlockId = '';
  }

  private applyCropPreset(x: number, y: number, w: number, h: number, enable: boolean): void {
    ArtVennHaptics.trigger('selection_tick');
    this.editHasCrop = enable;
    this.editCropX = x;
    this.editCropY = y;
    this.editCropW = w;
    this.editCropH = h;
    this.drawImageEditCropOverlay();
  }

  private drawImageEditCropOverlay(): void {
    const w = this.imgCropCtx.width;
    const h = this.imgCropCtx.height;
    if (w <= 8 || h <= 8) {
      return;
    }
    this.imgCropCtx.clearRect(0, 0, w, h);
    const l = this.editCropX * w;
    const t = this.editCropY * h;
    const cw = this.editCropW * w;
    const ch = this.editCropH * h;
    const r = l + cw;
    const b = t + ch;

    // Dim outside area
    this.imgCropCtx.fillStyle = 'rgba(18, 16, 14, 0.58)';
    this.imgCropCtx.fillRect(0, 0, w, t);
    this.imgCropCtx.fillRect(0, b, w, Math.max(0, h - b));
    this.imgCropCtx.fillRect(0, t, l, ch);
    this.imgCropCtx.fillRect(r, t, Math.max(0, w - r), ch);

    // Subtle thirds grid
    this.imgCropCtx.strokeStyle = 'rgba(244, 240, 230, 0.34)';
    this.imgCropCtx.lineWidth = 0.75;
    for (let i = 1; i <= 2; i++) {
      const gx = l + (cw * i) / 3;
      const gy = t + (ch * i) / 3;
      this.imgCropCtx.beginPath();
      this.imgCropCtx.moveTo(gx, t);
      this.imgCropCtx.lineTo(gx, b);
      this.imgCropCtx.moveTo(l, gy);
      this.imgCropCtx.lineTo(r, gy);
      this.imgCropCtx.stroke();
    }

    // Crisp crop border + L corners
    this.imgCropCtx.strokeStyle = '#FCFAF5';
    this.imgCropCtx.lineWidth = 1.4;
    this.imgCropCtx.strokeRect(l, t, cw, ch);

    const arm = Math.min(16, cw * 0.25, ch * 0.25);
    const drawCorner = (cx: number, cy: number, dx: number, dy: number): void => {
      this.imgCropCtx.beginPath();
      this.imgCropCtx.moveTo(cx + dx * arm, cy);
      this.imgCropCtx.lineTo(cx, cy);
      this.imgCropCtx.lineTo(cx, cy + dy * arm);
      this.imgCropCtx.strokeStyle = this.imageCropDragging ? '#CE6F54' : '#FCFAF5';
      this.imgCropCtx.lineWidth = 3.0;
      this.imgCropCtx.stroke();
    };
    drawCorner(l, t, 1, 1);
    drawCorner(r, t, -1, 1);
    drawCorner(r, b, -1, -1);
    drawCorner(l, b, 1, -1);
  }

  private isGalleryItemSelected(itemId: string): boolean {
    return this.gallerySelectedIds.indexOf(itemId) >= 0;
  }

  private toggleGallerySelection(itemId: string): void {
    const idx = this.gallerySelectedIds.indexOf(itemId);
    if (idx >= 0) {
      const next = this.gallerySelectedIds.slice();
      next.splice(idx, 1);
      this.gallerySelectedIds = next;
    } else if (this.gallerySelectedIds.length < ARTICLE_DOCUMENT_LIMITS.galleryImages) {
      const next = this.gallerySelectedIds.slice();
      next.push(itemId);
      this.gallerySelectedIds = next;
    }
  }

  private insertSelectedGallery(): void {
    const chosen: PublishingMediaItem[] = [];
    for (let i = 0; i < this.store.readyMedia.length; i++) {
      if (this.gallerySelectedIds.indexOf(this.store.readyMedia[i].id) >= 0) {
        chosen.push(this.store.readyMedia[i]);
      }
    }
    if (chosen.length > 0) {
      this.store.insertGalleryFromReadyItems(chosen);
      this.gallerySelectedIds = [];
      this.store.activeToolbarPanel = 'none';
    }
  }

  private liveBlock(row: EditableBlockRow): ArticleBlock {
    return this.store.findBlockById(row.block.id) ?? row.block;
  }

  private activeHeadingBadge(): string {
    const cur = this.store.activeBlock();
    if (cur !== undefined && cur.type === 'heading') {
      return cur.props.level === 3 ? 'H3' : 'H2';
    }
    return 'H';
  }

  @Builder
  TopBar() {
    Row({ space: 6 }) {
      HdsCircularIconButton({
        symbol: $r('sys.symbol.xmark'),
        label: '关闭专题编辑器',
        isDark: this.isDark,
        onTap: async () => {
          if (this.store.dirty) {
            await this.store.persistLocalEncryptedDraft();
          }
          this.onClose();
        }
      })

      Row({ space: 4 }) {
        Text(
          this.store.articleId !== null
            ? `${statusLabel(this.store.status)} v${this.store.version}`
            : (this.store.localEncryptedSaved ? '草稿 · 已加密' : '草稿箱')
        )
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .flexShrink(1)
        SymbolGlyph($r('sys.symbol.chevron_down'))
          .fontSize(11)
          .fontColor([this.palette.seal])
      }
      .height(34)
      .padding({ left: 10, right: 9 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.palette.grouped)
      .border({ width: 0.6, color: this.palette.borderRule })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.draftsDrawerOpen = true;
        this.store.loadDraftsList(true);
      })

      Blank()

      // Native Undo / Redo buttons in top bar (freeing keyboard bar space!)
      Row({ space: 2 }) {
        Row() {
          SymbolGlyph($r('sys.symbol.arrowshape_turn_up_left'))
            .fontSize(16)
            .fontColor([this.store.undoDepth > 0 ? this.palette.ink : this.palette.inkThird])
        }
        .width(34)
        .height(34)
        .borderRadius(17)
        .justifyContent(FlexAlign.Center)
        .onClick(() => {
          if (this.store.undo()) {
            ArtVennHaptics.trigger('selection_tick');
          }
        })

        Row() {
          SymbolGlyph($r('sys.symbol.arrowshape_turn_up_right'))
            .fontSize(16)
            .fontColor([this.store.redoDepth > 0 ? this.palette.ink : this.palette.inkThird])
        }
        .width(34)
        .height(34)
        .borderRadius(17)
        .justifyContent(FlexAlign.Center)
        .onClick(() => {
          if (this.store.redo()) {
            ArtVennHaptics.trigger('selection_tick');
          }
        })
      }

      Button(this.store.saving ? '存中' : '保存')
        .type(ButtonType.Capsule)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .fontSize(12)
        .height(32)
        .padding({ left: 12, right: 12 })
        .enabled(!this.store.saving && !this.store.publishing)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.saveToCloud();
        })

      Button(this.store.publishing ? '校验' : '发布')
        .type(ButtonType.Capsule)
        .backgroundColor(this.palette.seal)
        .fontColor(this.palette.onSeal)
        .fontSize(12)
        .fontWeight(FontWeight.Medium)
        .height(32)
        .padding({ left: 13, right: 13 })
        .enabled(!this.store.saving && !this.store.publishing)
        .onClick(() => {
          ArtVennHaptics.trigger('toggle_on');
          this.store.runValidateAndPreview();
        })
    }
    .width('100%')
    .padding({
      left: Math.max(10, ART_VENN_WINDOW_INSETS.leftVp),
      right: Math.max(HARMONY_SPACING.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
      top: ART_VENN_WINDOW_INSETS.topBarPadVp,
      bottom: 6
    })
  }

  @Builder
  CompactCoverHeader() {
    if (this.store.coverRefId === null) {
      // Unobtrusive 1-line cover invitation so Title + Body appear immediately on first screen!
      Row({ space: 8 }) {
        SymbolGlyph($r('sys.symbol.picture'))
          .fontSize(15)
          .fontColor([this.palette.inkThird])
        Text('添加专题封面图（可选）')
          .fontSize(13)
          .fontColor(this.palette.inkSecond)
          .layoutWeight(1)
        if (this.onPickLocalPhoto !== undefined) {
          Text('相册上传')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .padding({ left: 10, right: 10, top: 5, bottom: 5 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.sealWash)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              if (this.onPickLocalPhoto !== undefined) {
                this.onPickLocalPhoto(true);
              }
            })
        }
        Text('素材库')
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 9, right: 9, top: 5, bottom: 5 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.slot)
          .onClick(() => {
            this.mediaPickForCover = true;
            this.store.activeToolbarPanel = 'media';
            if (this.store.readyMedia.length === 0) {
              this.store.loadReadyMedia(true);
            }
          })
      }
      .width('100%')
      .padding({ left: 12, right: 10, top: 8, bottom: 8 })
      .borderRadius(12)
      .backgroundColor(this.palette.grouped)
      .border({ width: 0.6, color: this.palette.borderRule, style: BorderStyle.Dashed })
    } else {
      // Sleek compact cover preview strip with 16:10 / 4:3 switcher
      Row({ space: 12 }) {
        Stack({ alignContent: Alignment.Center }) {
          if (this.resolveRefImageUrl(this.store.coverRefId).length > 0) {
            Image(this.resolveRefImageUrl(this.store.coverRefId))
              .width('100%')
              .height('100%')
              .objectFit(ImageFit.Cover)
          } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticMediaId(this.store.coverRefId).startsWith('qa-m-')) {
            ArtVennArtworkPlate({
              itemId: '',
              mediaId: this.resolveRefSyntheticMediaId(this.store.coverRefId),
              title: this.store.title,
              subtitle: '',
              isDark: this.isDark,
              allowQaShowcase: this.qaShowcaseEnabled
            })
              .width('100%')
              .height('100%')
          } else {
            Text('封面').fontSize(11).fontColor(this.palette.inkThird)
          }
        }
        .width(this.store.coverPreviewMode === 'news' ? 116 : 98)
        .height(74)
        .borderRadius(8)
        .clip(true)
        .backgroundColor(this.palette.mat)
        .border({ width: 0.6, color: this.palette.borderRule })

        Column({ space: 6 }) {
          Row({ space: 6 }) {
            Text('近闻 16:10')
              .fontSize(11)
              .fontColor(this.store.coverPreviewMode === 'news' ? this.palette.onSeal : this.palette.inkSecond)
              .padding({ left: 8, right: 8, top: 3, bottom: 3 })
              .borderRadius(10)
              .backgroundColor(this.store.coverPreviewMode === 'news' ? this.palette.seal : this.palette.slot)
              .onClick(() => {
                this.store.coverPreviewMode = 'news';
              })
            Text('专论 4:3')
              .fontSize(11)
              .fontColor(this.store.coverPreviewMode === 'academic' ? this.palette.onSeal : this.palette.inkSecond)
              .padding({ left: 8, right: 8, top: 3, bottom: 3 })
              .borderRadius(10)
              .backgroundColor(this.store.coverPreviewMode === 'academic' ? this.palette.seal : this.palette.slot)
              .onClick(() => {
                this.store.coverPreviewMode = 'academic';
              })
          }

          Row({ space: 10 }) {
            Text('更换封面')
              .fontSize(12)
              .fontColor(this.palette.seal)
              .onClick(() => {
                this.mediaPickForCover = true;
                this.store.activeToolbarPanel = 'media';
                if (this.store.readyMedia.length === 0) {
                  this.store.loadReadyMedia(true);
                }
              })
            Text('移除')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .onClick(() => {
                this.store.clearCover();
              })
          }
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)
      }
      .width('100%')
      .padding(10)
      .borderRadius(12)
      .backgroundColor(this.palette.grouped)
      .border({ width: 0.6, color: this.palette.borderRule })
    }
  }

  @Builder
  NonTextualBlockRow(row: EditableBlockRow) {
    Column({ space: 6 }) {
      if (row.block.type === 'divider') {
        Row({ space: 10 }) {
          Row().layoutWeight(1).height(1).backgroundColor(this.palette.borderRule)
          Text('· · ·').fontSize(11).fontColor(this.palette.inkThird)
          Row().layoutWeight(1).height(1).backgroundColor(this.palette.borderRule)
          if (this.store.activeBlockId === row.block.id) {
            SymbolGlyph($r('sys.symbol.trash'))
              .fontSize(14)
              .fontColor([this.palette.seal])
              .onClick(() => {
                this.store.deleteBlock(row.block.id);
              })
          }
        }
        .width('100%')
        .padding({ top: 12, bottom: 12 })
      } else if (row.block.type === 'catalogReference') {
        Row({ space: 10 }) {
          Column({ space: 3 }) {
            Text('引据碑帖档案')
              .fontSize(10)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
            Text(this.store.resolveCatalogDisplayTitle(row.block.props.catalogId))
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(16)
              .fontColor(this.palette.ink)
            if (this.store.resolveCatalogDisplayMeta(row.block.props.catalogId).length > 0) {
              Text(this.store.resolveCatalogDisplayMeta(row.block.props.catalogId))
                .fontSize(11)
                .fontColor(this.palette.inkThird)
            }
          }
          .alignItems(HorizontalAlign.Start)
          .layoutWeight(1)

          SymbolGlyph($r('sys.symbol.trash'))
            .fontSize(15)
            .fontColor([this.palette.inkThird])
            .onClick(() => {
              this.store.deleteBlock(row.block.id);
            })
        }
        .width('100%')
        .padding(14)
        .borderRadius(12)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.7, color: this.store.activeBlockId === row.block.id ? this.palette.seal : this.palette.borderRule })
      } else if (row.block.type === 'managedImage') {
        Column({ space: 7 }) {
          Column() {
            Stack({ alignContent: Alignment.TopStart }) {
              if (this.resolveRefImageUrl(this.liveBlock(row).props.refId).length > 0) {
                if (
                  this.liveBlock(row).props.cropWidth !== undefined &&
                  this.liveBlock(row).props.cropHeight !== undefined &&
                  this.liveBlock(row).props.cropX !== undefined &&
                  this.liveBlock(row).props.cropY !== undefined
                ) {
                  Image(this.resolveRefImageUrl(this.liveBlock(row).props.refId))
                    .width(`${(100 / Math.max(0.05, this.liveBlock(row).props.cropWidth!)).toFixed(2)}%`)
                    .height(`${(100 / Math.max(0.05, this.liveBlock(row).props.cropHeight!)).toFixed(2)}%`)
                    .position({
                      x: `${((-this.liveBlock(row).props.cropX! / Math.max(0.05, this.liveBlock(row).props.cropWidth!)) * 100).toFixed(2)}%`,
                      y: `${((-this.liveBlock(row).props.cropY! / Math.max(0.05, this.liveBlock(row).props.cropHeight!)) * 100).toFixed(2)}%`
                    })
                    .objectFit(ImageFit.Fill)
                } else {
                  Image(this.resolveRefImageUrl(this.liveBlock(row).props.refId))
                    .width('100%')
                    .height('100%')
                    .objectFit(ImageFit.Cover)
                }
              } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticMediaId(this.liveBlock(row).props.refId).startsWith('qa-m-')) {
                ArtVennArtworkPlate({
                  itemId: '',
                  mediaId: this.resolveRefSyntheticMediaId(this.liveBlock(row).props.refId),
                  title: this.liveBlock(row).props.caption ?? '',
                  subtitle: '',
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
                  .width('100%')
                  .height('100%')
              } else {
                Column({ space: 4 }) {
                  SymbolGlyph($r('sys.symbol.picture')).fontSize(22).fontColor([this.palette.inkThird])
                  Text(`插图 · 宽 ${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%`)
                    .fontSize(11)
                    .fontColor(this.palette.inkThird)
                }
                .width('100%')
                .height('100%')
                .justifyContent(FlexAlign.Center)
              }
            }
            .width(`${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%`)
            .aspectRatio(
              this.liveBlock(row).props.cropWidth !== undefined && this.liveBlock(row).props.cropHeight !== undefined
                ? Math.max(0.4, Math.min(2.6, (1.5 * this.liveBlock(row).props.cropWidth!) / Math.max(0.05, this.liveBlock(row).props.cropHeight!)))
                : 1.5
            )
            .borderRadius(8)
            .clip(true)
            .backgroundColor(this.palette.mat)
            .border({ width: 0.7, color: this.store.activeBlockId === row.block.id ? this.palette.seal : this.palette.borderRule })
            .onClick(() => {
              this.openImageEditSheet(this.liveBlock(row));
            })
          }
          .width('100%')
          .alignItems(HorizontalAlign.Center)

          if ((this.liveBlock(row).props.caption ?? '').length > 0) {
            Text(this.liveBlock(row).props.caption ?? '')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .textAlign(TextAlign.Center)
              .width('100%')
          }

          Row({ space: 12 }) {
            Text(
              `宽 ${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%` +
                (this.liveBlock(row).props.cropWidth !== undefined ? ' · 已裁剪' : '')
            )
              .fontSize(11)
              .fontColor(this.palette.inkThird)
              .layoutWeight(1)
            Text('调整尺寸与裁剪')
              .fontSize(12)
              .fontColor(this.palette.seal)
              .onClick(() => {
                this.openImageEditSheet(this.liveBlock(row));
              })
            Text('删除')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .onClick(() => {
                this.store.deleteBlock(row.block.id);
              })
          }
          .width('100%')
        }
        .width('100%')
        .padding({ top: 6, bottom: 6 })
      } else if (row.block.type === 'imageGallery') {
        Column({ space: 8 }) {
          Row() {
            Text(`图集 · ${(this.store.document.galleries[row.block.props.groupId ?? '']?.referenceIds.length ?? 0)} 张`)
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
              .layoutWeight(1)
            Text('移除')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .onClick(() => {
                this.store.deleteBlock(row.block.id);
              })
          }
          .width('100%')

          Scroll() {
            Row({ space: 8 }) {
              ForEach(
                (this.store.document.galleries[row.block.props.groupId ?? '']?.referenceIds ?? []).slice(),
                (refId: string) => {
                  if (this.resolveRefImageUrl(refId).length > 0) {
                    Image(this.resolveRefImageUrl(refId))
                      .width(96)
                      .height(96)
                      .borderRadius(8)
                      .objectFit(ImageFit.Cover)
                      .backgroundColor(this.palette.mat)
                  } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticMediaId(refId).startsWith('qa-m-')) {
                    Column() {
                      ArtVennArtworkPlate({
                        itemId: '',
                        mediaId: this.resolveRefSyntheticMediaId(refId),
                        title: '',
                        subtitle: '',
                        isDark: this.isDark,
                        allowQaShowcase: this.qaShowcaseEnabled
                      })
                    }
                    .width(96)
                    .height(96)
                    .borderRadius(8)
                    .clip(true)
                  } else {
                    Column() {
                      SymbolGlyph($r('sys.symbol.picture')).fontSize(18).fontColor([this.palette.inkThird])
                    }
                    .width(96)
                    .height(96)
                    .borderRadius(8)
                    .justifyContent(FlexAlign.Center)
                    .backgroundColor(this.palette.slot)
                  }
                },
                (refId: string) => `gal_${row.block.id}_${refId}`
              )
            }
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Off)
          .width('100%')
        }
        .width('100%')
        .padding(12)
        .borderRadius(12)
        .backgroundColor(this.palette.grouped)
        .border({ width: 0.6, color: this.palette.borderRule })
      }
    }
    .width('100%')
    .onClick(() => {
      this.store.selectBlock(row.block.id);
    })
  }

  @Builder
  ColorSwatchChip(label: string, color: ArticleInlineColor, isBg: boolean) {
    Row({ space: 5 }) {
      Column()
        .width(12)
        .height(12)
        .borderRadius(6)
        .backgroundColor(
          isBg
            ? (color === 'default' ? this.palette.paper : resolveArticleHighlightHex(color, this.palette, this.isDark))
            : resolveArticleTextColorHex(color, this.palette, this.isDark)
        )
        .border({ width: 0.7, color: this.palette.borderRule })
      Text(label)
        .fontSize(12)
        .fontColor(this.palette.ink)
    }
    .padding({ left: 10, right: 10, top: 6, bottom: 6 })
    .borderRadius(HARMONY_RADII.capsuleVp)
    .backgroundColor(
      (isBg ? this.typingStyle.backgroundColor === color : this.typingStyle.textColor === color)
        ? this.palette.sealWash
        : this.palette.slot
    )
    .border({
      width: (isBg ? this.typingStyle.backgroundColor === color : this.typingStyle.textColor === color) ? 1 : 0,
      color: this.palette.seal
    })
    .onClick(() => {
      if (isBg) {
        this.applyInlineFormatting({ backgroundColor: color });
      } else {
        this.applyInlineFormatting({ textColor: color });
      }
    })
  }

  @Builder
  StyleColorDrawer() {
    Column({ space: 10 }) {
      Row({ space: 6 }) {
        Text('字色').fontSize(11).fontColor(this.palette.inkThird).width(30)
        Scroll() {
          Row({ space: 8 }) {
            this.ColorSwatchChip('默认', 'default', false)
            this.ColorSwatchChip('墨灰', 'gray', false)
            this.ColorSwatchChip('朱红', 'red', false)
            this.ColorSwatchChip('赭褐', 'brown', false)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .layoutWeight(1)
      }
      .width('100%')

      Row({ space: 6 }) {
        Text('底纹').fontSize(11).fontColor(this.palette.inkThird).width(30)
        Scroll() {
          Row({ space: 8 }) {
            this.ColorSwatchChip('无', 'default', true)
            this.ColorSwatchChip('灰笺', 'gray', true)
            this.ColorSwatchChip('朱晕', 'red', true)
            this.ColorSwatchChip('褐染', 'brown', true)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .layoutWeight(1)
      }
      .width('100%')

      Row() {
        Text(this.hasActiveSelectionRange ? '已选中文字，点选色块仅作用于选区' : '未选文字时，将为后续输入套用此样式')
          .fontSize(11)
          .fontColor(this.palette.inkThird)
          .layoutWeight(1)
        Text('清除格式')
          .fontSize(12)
          .fontColor(this.palette.seal)
          .onClick(() => {
            this.applyInlineFormatting({
              bold: false,
              italic: false,
              underline: false,
              textColor: 'default',
              backgroundColor: 'default'
            });
          })
      }
      .width('100%')
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 10, bottom: 10 })
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  AlignAndSpacingDrawer() {
    Column({ space: 10 }) {
      Row({ space: 8 }) {
        Text('对齐').fontSize(11).fontColor(this.palette.inkThird).width(32)
        this.AlignOptionChip('左齐', 'left', $r('sys.symbol.text_alignleft'))
        this.AlignOptionChip('居中', 'center', $r('sys.symbol.text_aligncenter'))
        this.AlignOptionChip('右齐', 'right', $r('sys.symbol.text_alignright'))
        this.AlignOptionChip('两端', 'justify', $r('sys.symbol.doc_plaintext'))
      }
      .width('100%')

      Row({ space: 8 }) {
        Text('行距').fontSize(11).fontColor(this.palette.inkThird).width(32)
        this.SpacingOptionChip('紧凑', 'compact')
        this.SpacingOptionChip('标准', 'normal')
        this.SpacingOptionChip('疏朗', 'relaxed')
      }
      .width('100%')
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 10, bottom: 10 })
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  AlignOptionChip(label: string, align: ArticleTextAlignment, sym: Resource) {
    Row({ space: 4 }) {
      SymbolGlyph(sym)
        .fontSize(13)
        .fontColor([(this.store.activeBlock()?.props.textAlignment ?? 'left') === align ? this.palette.onSeal : this.palette.ink])
      Text(label)
        .fontSize(12)
        .fontColor([(this.store.activeBlock()?.props.textAlignment ?? 'left') === align ? this.palette.onSeal : this.palette.ink][0])
    }
    .layoutWeight(1)
    .justifyContent(FlexAlign.Center)
    .padding({ top: 7, bottom: 7 })
    .borderRadius(HARMONY_RADII.capsuleVp)
    .backgroundColor((this.store.activeBlock()?.props.textAlignment ?? 'left') === align ? this.palette.seal : this.palette.slot)
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.store.setActiveBlockAlignment(align);
    })
  }

  @Builder
  SpacingOptionChip(label: string, spacing: ArticleLineSpacing) {
    Text(label)
      .fontSize(12)
      .fontColor((this.store.activeBlock()?.props.lineSpacing ?? 'normal') === spacing ? this.palette.onSeal : this.palette.ink)
      .layoutWeight(1)
      .textAlign(TextAlign.Center)
      .padding({ top: 7, bottom: 7 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor((this.store.activeBlock()?.props.lineSpacing ?? 'normal') === spacing ? this.palette.seal : this.palette.slot)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.setActiveBlockLineSpacing(spacing);
      })
  }

  @Builder
  ListDrawer() {
    Row({ space: 8 }) {
      this.ListActionChip('无序', $r('sys.symbol.list_bullet'), this.store.activeBlock()?.type === 'bulletListItem', () => {
        this.store.convertActiveBlock(
          this.store.activeBlock()?.type === 'bulletListItem' ? 'paragraph' : 'bulletListItem'
        );
      })
      this.ListActionChip('有序', $r('sys.symbol.list_number'), this.store.activeBlock()?.type === 'numberedListItem', () => {
        this.store.convertActiveBlock(
          this.store.activeBlock()?.type === 'numberedListItem' ? 'paragraph' : 'numberedListItem'
        );
      })
      this.ListActionChip('引文', $r('sys.symbol.doc_text'), this.store.activeBlock()?.type === 'quote', () => {
        this.store.convertActiveBlock(
          this.store.activeBlock()?.type === 'quote' ? 'paragraph' : 'quote'
        );
      })
      Text('缩进')
        .fontSize(12)
        .fontColor(this.palette.ink)
        .padding({ left: 10, right: 10, top: 7, bottom: 7 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.slot)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.indentActiveList();
        })
      Text('退格')
        .fontSize(12)
        .fontColor(this.palette.ink)
        .padding({ left: 10, right: 10, top: 7, bottom: 7 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.slot)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.outdentActiveList();
        })
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 10, bottom: 10 })
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  ListActionChip(label: string, sym: Resource, active: boolean, action: () => void) {
    Row({ space: 4 }) {
      SymbolGlyph(sym).fontSize(13).fontColor([active ? this.palette.onSeal : this.palette.ink])
      Text(label).fontSize(12).fontColor(active ? this.palette.onSeal : this.palette.ink)
    }
    .padding({ left: 10, right: 10, top: 7, bottom: 7 })
    .borderRadius(HARMONY_RADII.capsuleVp)
    .backgroundColor(active ? this.palette.seal : this.palette.slot)
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      action();
    })
  }

  @Builder
  InlineLinkDrawer() {
    Column({ space: 8 }) {
      Row() {
        Text(this.hasActiveSelectionRange ? `为选中的「${this.linkLabelInput.slice(0, 12)}」添加行内链接` : '在当前段末插入行内链接')
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .layoutWeight(1)
        if (this.hasActiveSelectionRange && this.activeLinkHref.length > 0) {
          Text('移除链接')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .onClick(() => {
              this.store.applyLinkToSelectionRange(
                this.store.activeBlockId,
                this.store.activeSelectionStart,
                this.store.activeSelectionEnd,
                ''
              );
              this.linkHrefInput = '';
              this.store.activeToolbarPanel = 'none';
            })
        }
      }
      .width('100%')

      Row({ space: 8 }) {
        if (!this.hasActiveSelectionRange) {
          TextInput({ text: this.linkLabelInput, placeholder: '显示文字' })
            .fontSize(13)
            .height(36)
            .layoutWeight(1)
            .backgroundColor(this.palette.paper)
            .borderRadius(10)
            .onChange((v: string) => {
              this.linkLabelInput = v;
            })
        }
        TextInput({ text: this.linkHrefInput, placeholder: 'https://...' })
          .fontSize(13)
          .height(36)
          .layoutWeight(1.5)
          .backgroundColor(this.palette.paper)
          .borderRadius(10)
          .onChange((v: string) => {
            this.linkHrefInput = v;
          })
        Button('应用')
          .type(ButtonType.Capsule)
          .height(34)
          .fontSize(12)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .onClick(() => {
            let ok = false;
            if (this.hasActiveSelectionRange) {
              ok = this.store.applyLinkToSelectionRange(
                this.store.activeBlockId,
                this.store.activeSelectionStart,
                this.store.activeSelectionEnd,
                this.linkHrefInput
              );
            } else {
              ok = this.store.appendLinkToActiveBlock(this.linkLabelInput, this.linkHrefInput);
            }
            if (ok) {
              this.linkLabelInput = '';
              this.linkHrefInput = '';
              this.store.activeToolbarPanel = 'none';
            }
          })
      }
      .width('100%')
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 10, bottom: 10 })
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  MediaPickerDrawer() {
    Column({ space: 10 }) {
      Row({ space: 8 }) {
        Text(this.mediaPickForCover ? '选择封面图' : '插入图片或图集')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.ink)
          .layoutWeight(1)

        if (this.onPickLocalPhoto !== undefined) {
          Row({ space: 4 }) {
            if (this.store.uploadingMedia) {
              LoadingProgress().width(13).height(13).color(this.palette.onSeal)
            } else {
              SymbolGlyph($r('sys.symbol.plus')).fontSize(12).fontColor([this.palette.onSeal])
            }
            Text(this.store.uploadingMedia ? '上传中…' : '相册直传')
              .fontSize(12)
              .fontColor(this.palette.onSeal)
          }
          .padding({ left: 10, right: 10, top: 5, bottom: 5 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.seal)
          .enabled(!this.store.uploadingMedia)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            if (this.onPickLocalPhoto !== undefined) {
              this.onPickLocalPhoto(this.mediaPickForCover);
            }
          })
        }

        if (!this.mediaPickForCover && this.gallerySelectedIds.length > 0) {
          Text(`插入图集 (${this.gallerySelectedIds.length})`)
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .padding({ left: 8, right: 8, top: 5, bottom: 5 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.sealWash)
            .onClick(() => {
              this.insertSelectedGallery();
            })
        } else {
          Text('刷新')
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .onClick(() => {
              this.store.loadReadyMedia(true);
            })
        }
      }
      .width('100%')

      if (this.store.readyMediaLoading) {
        Row({ space: 8 }) {
          LoadingProgress().width(16).height(16).color(this.palette.seal)
          Text('正在读取已就绪素材…').fontSize(12).fontColor(this.palette.inkThird)
        }
      } else if (this.store.readyMedia.length === 0) {
        Text('云端暂无已就绪图片，点击右上角「相册直传」即可直接挑选手机照片插入。')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .width('100%')
      } else {
        Scroll() {
          Row({ space: 10 }) {
            ForEach(this.store.readyMedia.slice(), (item: PublishingMediaItem) => {
              Column({ space: 4 }) {
                Stack({ alignContent: Alignment.TopEnd }) {
                  if (item.media !== null && this.resolveMediaUrl(item.media.thumbSrc || item.media.displaySrc).length > 0) {
                    Image(this.resolveMediaUrl(item.media.thumbSrc || item.media.displaySrc))
                      .width(74)
                      .height(74)
                      .borderRadius(8)
                      .objectFit(ImageFit.Cover)
                      .backgroundColor(this.palette.mat)
                  } else if (this.qaShowcaseEnabled && item.id.startsWith('qa-m-')) {
                    Column() {
                      ArtVennArtworkPlate({
                        itemId: '',
                        mediaId: item.id,
                        title: '',
                        subtitle: '',
                        isDark: this.isDark,
                        allowQaShowcase: this.qaShowcaseEnabled
                      })
                    }
                    .width(74)
                    .height(74)
                    .borderRadius(8)
                    .clip(true)
                  } else {
                    Column() {
                      SymbolGlyph($r('sys.symbol.picture')).fontSize(18).fontColor([this.palette.inkThird])
                    }
                    .width(74)
                    .height(74)
                    .borderRadius(8)
                    .justifyContent(FlexAlign.Center)
                    .backgroundColor(this.palette.slot)
                  }

                  if (!this.mediaPickForCover) {
                    Row() {
                      SymbolGlyph(this.isGalleryItemSelected(item.id) ? $r('sys.symbol.checkmark') : $r('sys.symbol.plus'))
                        .fontSize(11)
                        .fontColor([this.isGalleryItemSelected(item.id) ? this.palette.onSeal : this.palette.ink])
                    }
                    .width(22)
                    .height(22)
                    .justifyContent(FlexAlign.Center)
                    .borderRadius(11)
                    .backgroundColor(this.isGalleryItemSelected(item.id) ? this.palette.seal : '#E6FCFAF5')
                    .margin(3)
                    .onClick(() => {
                      this.toggleGallerySelection(item.id);
                    })
                  }
                }
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  if (this.mediaPickForCover) {
                    this.store.setCoverFromMediaItem(item);
                    this.mediaPickForCover = false;
                    this.store.activeToolbarPanel = 'none';
                  } else {
                    this.store.insertManagedMediaItem(item);
                    this.store.activeToolbarPanel = 'none';
                  }
                })

                Text(this.mediaPickForCover ? '设为封面' : '单图插入')
                  .fontSize(10)
                  .fontColor(this.palette.inkThird)
              }
            }, (item: PublishingMediaItem) => `rm_${item.id}`)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      }
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 10, bottom: 10 })
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  CatalogReferenceDrawer() {
    Column({ space: 10 }) {
      Row({ space: 8 }) {
        Row({ space: 6 }) {
          SymbolGlyph($r('sys.symbol.magnifyingglass'))
            .fontSize(14)
            .fontColor([this.palette.inkThird])
          TextInput({ text: this.catalogSearchInput, placeholder: '搜索碑帖名称、朝代、书体…' })
            .fontSize(13)
            .height(34)
            .layoutWeight(1)
            .backgroundColor(Color.Transparent)
            .padding({ left: 0, right: 0 })
            .onChange((v: string) => {
              this.catalogSearchInput = v;
              this.runCatalogSearch(v);
            })
        }
        .layoutWeight(1)
        .padding({ left: 10, right: 10 })
        .borderRadius(18)
        .backgroundColor(this.palette.paper)
        .border({ width: 0.6, color: this.palette.borderRule })

        Button('分隔线')
          .type(ButtonType.Capsule)
          .height(34)
          .fontSize(12)
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.insertDividerAfterActive();
            this.store.activeToolbarPanel = 'none';
          })
      }
      .width('100%')

      if (this.catalogSearching) {
        Row({ space: 8 }) {
          LoadingProgress().width(15).height(15).color(this.palette.seal)
          Text('检索碑帖馆藏中…').fontSize(12).fontColor(this.palette.inkThird)
        }
      } else if (this.catalogSearchResults.length === 0) {
        Text('未找到匹配的碑帖档案，可换一个关键词检索。')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .width('100%')
      } else {
        Scroll() {
          Row({ space: 10 }) {
            ForEach(this.catalogSearchResults.slice(), (item: CatalogSummaryItem) => {
              Row({ space: 8 }) {
                Column({ space: 3 }) {
                  Text(item.title)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(14)
                    .fontColor(this.palette.ink)
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                  Text([item.periodLabel ?? '', item.scriptStyle ?? '', item.province ?? ''].filter((s: string) => s.length > 0).join(' · ') || '馆藏碑帖')
                    .fontSize(10)
                    .fontColor(this.palette.inkThird)
                    .maxLines(1)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                }
                .alignItems(HorizontalAlign.Start)
                .constraintSize({ maxWidth: 148 })

                SymbolGlyph($r('sys.symbol.plus'))
                  .fontSize(13)
                  .fontColor([this.palette.seal])
              }
              .padding({ left: 11, right: 10, top: 8, bottom: 8 })
              .borderRadius(10)
              .backgroundColor(this.palette.paper)
              .border({ width: 0.6, color: this.palette.borderRule })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.store.insertCatalogReferenceWithSummary(item);
                this.store.activeToolbarPanel = 'none';
              })
            }, (item: CatalogSummaryItem) => `catsel_${item.id}`)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      }
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 10, bottom: 10 })
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  ToolbarIconButton(
    sym: Resource,
    label: string,
    active: boolean,
    action: () => void
  ) {
    Column({ space: 2 }) {
      SymbolGlyph(sym)
        .fontSize(16)
        .fontColor([active ? this.palette.seal : this.palette.ink])
      Text(label)
        .fontSize(9.5)
        .fontColor(active ? this.palette.seal : this.palette.inkThird)
        .maxLines(1)
    }
    .constraintSize({ minWidth: 38 })
    .height(42)
    .padding({ left: 4, right: 4 })
    .borderRadius(9)
    .justifyContent(FlexAlign.Center)
    .backgroundColor(active ? this.palette.sealWash : Color.Transparent)
    .onClick(action)
  }

  @Builder
  NativeFormattingBar() {
    Column() {
      if (this.store.activeToolbarPanel === 'style') {
        this.StyleColorDrawer()
      } else if (this.store.activeToolbarPanel === 'align') {
        this.AlignAndSpacingDrawer()
      } else if (this.store.activeToolbarPanel === 'list') {
        this.ListDrawer()
      } else if (this.store.activeToolbarPanel === 'link') {
        this.InlineLinkDrawer()
      } else if (this.store.activeToolbarPanel === 'media') {
        this.MediaPickerDrawer()
      } else if (this.store.activeToolbarPanel === 'reference') {
        this.CatalogReferenceDrawer()
      }

      Row({ space: 2 }) {
        Scroll() {
          Row({ space: 2 }) {
            // Heading cycle badge (H / H2 / H3)
            Column({ space: 2 }) {
              Text(this.activeHeadingBadge())
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(14.5)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.activeHeadingBadge() !== 'H' ? this.palette.seal : this.palette.ink)
              Text('标题')
                .fontSize(9.5)
                .fontColor(this.activeHeadingBadge() !== 'H' ? this.palette.seal : this.palette.inkThird)
            }
            .constraintSize({ minWidth: 38 })
            .height(42)
            .borderRadius(9)
            .justifyContent(FlexAlign.Center)
            .backgroundColor(this.activeHeadingBadge() !== 'H' ? this.palette.sealWash : Color.Transparent)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.cycleActiveBlockHeading();
            })

            // High-frequency formatting & signature ArtVenn insert actions visible immediately on Phone!
            this.ToolbarIconButton($r('sys.symbol.bold'), '加粗', this.typingStyle.bold, () => {
              this.applyInlineFormatting({ bold: !this.typingStyle.bold });
            })
            this.ToolbarIconButton($r('sys.symbol.italic'), '斜体', this.typingStyle.italic, () => {
              this.applyInlineFormatting({ italic: !this.typingStyle.italic });
            })
            this.ToolbarIconButton(
              $r('sys.symbol.paintpalette'),
              '色墨',
              this.store.activeToolbarPanel === 'style' || this.typingStyle.textColor !== 'default' || this.typingStyle.backgroundColor !== 'default',
              () => {
                this.togglePanel('style');
              }
            )
            this.ToolbarIconButton(
              $r('sys.symbol.list_bullet'),
              '列表',
              this.store.activeToolbarPanel === 'list',
              () => {
                this.togglePanel('list');
              }
            )

            // Image / Gallery / Local Album Upload drawer (front-and-center on Phone!)
            this.ToolbarIconButton(
              $r('sys.symbol.picture'),
              '插图',
              this.store.activeToolbarPanel === 'media',
              () => {
                this.mediaPickForCover = false;
                this.togglePanel('media');
              }
            )

            // Live searchable Catalog Reference drawer (front-and-center on Phone!)
            this.ToolbarIconButton(
              $r('sys.symbol.book'),
              '引帖',
              this.store.activeToolbarPanel === 'reference',
              () => {
                this.togglePanel('reference');
              }
            )

            // Underline, Alignment & Inline Link cleanly peeking on right edge for horizontal scroll
            this.ToolbarIconButton($r('sys.symbol.underline'), '下划', this.typingStyle.underline, () => {
              this.applyInlineFormatting({ underline: !this.typingStyle.underline });
            })
            this.ToolbarIconButton(
              $r('sys.symbol.text_alignleft'),
              '对齐',
              this.store.activeToolbarPanel === 'align',
              () => {
                this.togglePanel('align');
              }
            )
            this.ToolbarIconButton(
              $r('sys.symbol.link'),
              '链接',
              this.store.activeToolbarPanel === 'link' || this.activeLinkHref.length > 0,
              () => {
                this.togglePanel('link');
              }
            )
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .layoutWeight(1)

        // Quiet collapse drawer / dismiss keyboard button
        Row() {
          SymbolGlyph(this.store.activeToolbarPanel !== 'none' ? $r('sys.symbol.chevron_down') : $r('sys.symbol.keyboard'))
            .fontSize(16)
            .fontColor([this.palette.inkSecond])
        }
        .width(36)
        .height(40)
        .borderRadius(10)
        .justifyContent(FlexAlign.Center)
        .onClick(() => {
          if (this.store.activeToolbarPanel !== 'none') {
            this.store.activeToolbarPanel = 'none';
          } else {
            try {
              this.getUIContext().getFocusController().clearFocus();
            } catch {
              // Ignore if no focus active.
            }
          }
        })
      }
      .width('100%')
      .padding({
        left: 8,
        right: 8,
        top: 4,
        bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 2
      })
      .backgroundColor(this.palette.paper)
      .border({ width: { top: 0.6 }, color: this.palette.borderRule })
    }
    .width('100%')
  }

  @Builder
  DraftsDrawerSheetBuilder() {
    Scroll() {
      Column({ space: 12 }) {
        Row({ space: 10 }) {
          Button('+ 新建空白草稿')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .fontSize(13)
            .height(36)
            .layoutWeight(1)
            .onClick(() => {
              this.store.draftsDrawerOpen = false;
              this.store.openNewDraft(this.store.accountId);
            })

          if (this.confirmDeleteDraft) {
            Button('取消')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.grouped)
              .fontColor(this.palette.inkSecond)
              .fontSize(13)
              .height(36)
              .onClick(() => {
                this.confirmDeleteDraft = false;
              })
            Button('确认删除')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .fontSize(13)
              .height(36)
              .onClick(async () => {
                this.confirmDeleteDraft = false;
                await this.store.deleteCurrentDraft();
                this.store.draftsDrawerOpen = false;
              })
          } else {
            Button('删除当前草稿')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.seal)
              .fontSize(13)
              .height(36)
              .onClick(() => {
                this.confirmDeleteDraft = true;
              })
          }
        }
        .width('100%')

        if (this.store.draftsLoading) {
          Row({ space: 8 }) {
            LoadingProgress().width(18).height(18).color(this.palette.seal)
            Text('正在读取云端草稿…').fontSize(13).fontColor(this.palette.inkThird)
          }
          .padding({ top: 18 })
        } else if (this.store.drafts.length === 0) {
          Text('云端暂无已保存草稿。').fontSize(13).fontColor(this.palette.inkThird).padding({ top: 16 })
        } else {
          ForEach(this.store.drafts.slice(), (draft: ArticleDraftSummary) => {
            Row({ space: 10 }) {
              Column({ space: 3 }) {
                Text(draft.title.trim().length > 0 ? draft.title : '无题草稿')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(16)
                  .fontColor(this.palette.ink)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                Text(`${statusLabel(draft.status)} · v${draft.version} · ${draft.updatedAt.slice(0, 16).replace('T', ' ')}`)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
              }
              .alignItems(HorizontalAlign.Start)
              .layoutWeight(1)

              if (draft.id === this.store.articleId) {
                Text('当前')
                  .fontSize(12)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.seal)
              } else {
                Row({ space: 2 }) {
                  Text('打开')
                    .fontSize(12)
                    .fontColor(this.palette.inkSecond)
                  SymbolGlyph($r('sys.symbol.chevron_right'))
                    .fontSize(12)
                    .fontColor([this.palette.inkSecond])
                }
              }
            }
            .width('100%')
            .padding({ top: 10, bottom: 10 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.openCloudDraft(draft.id);
            })
          }, (draft: ArticleDraftSummary) => `dr_${draft.id}_${draft.version}`)
        }
      }
      .padding({ left: 16, right: 16, top: 8, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  PublishPreviewSheetBuilder() {
    Scroll() {
      Column({ space: 14 }) {
        if (this.store.lastValidation !== undefined) {
          Row({ space: 8 }) {
            SymbolGlyph(this.store.lastValidation.valid ? $r('sys.symbol.checkmark') : $r('sys.symbol.exclamationmark_circle'))
              .fontSize(16)
              .fontColor([this.store.lastValidation.valid ? this.palette.ink : this.palette.seal])
            Text(this.store.lastValidation.valid ? '校验通过，成文可发布' : '存在待修复项')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.store.lastValidation.valid ? this.palette.ink : this.palette.seal)
              .layoutWeight(1)
            Text(`v${this.store.lastValidation.version}`)
              .fontSize(12)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')

          if (this.store.lastValidation.issues.length > 0) {
            Column({ space: 6 }) {
              ForEach(this.store.lastValidation.issues.slice(), (iss: ArticleValidationIssue, idx: number) => {
                Text(`• ${issueLabel(iss)}`)
                  .fontSize(13)
                  .fontColor(this.palette.seal)
                  .width('100%')
              }, (iss: ArticleValidationIssue, idx: number) => `iss_${idx}_${iss.code}`)
            }
            .width('100%')
            .padding(12)
            .backgroundColor(this.palette.sealWash)
            .borderRadius(HARMONY_RADII.filterCellVp)
          }
        }

        // Full-article WYSIWYG BlockNote v1 preview!
        ArticlePreviewCanvas({
          title: this.store.lastPreview?.draft.title ?? this.store.title,
          authorDisplayName: this.authorDisplayName,
          document: this.store.lastPreview?.draft.document ?? this.store.document,
          coverRefId: this.store.lastPreview?.draft.coverRefId ?? this.store.coverRefId,
          isDark: this.isDark,
          qaShowcaseEnabled: this.qaShowcaseEnabled,
          resolveRefImageUrl: (refId: string | null | undefined) => this.resolveRefImageUrl(refId),
          resolveRefSyntheticId: (refId: string | null | undefined) => this.resolveRefSyntheticMediaId(refId),
          resolveCatalogTitle: (catId: string | undefined) => this.store.resolveCatalogDisplayTitle(catId),
          resolveCatalogMeta: (catId: string | undefined) => this.store.resolveCatalogDisplayMeta(catId)
        })

        Button(this.store.publishing ? '发布中…' : '确认公开发布')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .width('100%')
          .height(44)
          .enabled(!this.store.publishing && (this.store.lastValidation?.valid ?? false))
          .onClick(() => {
            ArtVennHaptics.trigger('toggle_on');
            this.store.publishCurrentCandidate();
          })

        if (this.store.status === 'published' || this.store.status === 'pending') {
          Button('撤回公开发布')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.seal)
            .width('100%')
            .height(40)
            .enabled(!this.store.publishing)
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.store.withdrawCurrentArticle();
            })
        }
      }
      .padding({ left: 16, right: 16, top: 8, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  ImageEditSheetBuilder() {
    Scroll() {
      Column({ space: 14 }) {
        // Live visual interactive crop & width preview on the actual image!
        Column() {
          Stack({ alignContent: Alignment.TopStart }) {
            if (this.resolveRefImageUrl(this.store.findBlockById(this.store.imageEditBlockId)?.props.refId).length > 0) {
              Image(this.resolveRefImageUrl(this.store.findBlockById(this.store.imageEditBlockId)?.props.refId))
                .width('100%')
                .height('100%')
                .objectFit(ImageFit.Cover)
            } else if (
              this.qaShowcaseEnabled &&
              this.resolveRefSyntheticMediaId(this.store.findBlockById(this.store.imageEditBlockId)?.props.refId).startsWith('qa-m-')
            ) {
              ArtVennArtworkPlate({
                itemId: '',
                mediaId: this.resolveRefSyntheticMediaId(this.store.findBlockById(this.store.imageEditBlockId)?.props.refId),
                title: this.editCaption,
                subtitle: '',
                isDark: this.isDark,
                allowQaShowcase: this.qaShowcaseEnabled
              })
                .width('100%')
                .height('100%')
            } else {
              Column()
                .width('100%')
                .height('100%')
                .backgroundColor(this.palette.mat)
            }

            Canvas(this.imgCropCtx)
              .width('100%')
              .height('100%')
              .onReady(() => {
                this.drawImageEditCropOverlay();
              })
              .onAreaChange((_oldArea: Area, newArea: Area) => {
                const w = Number(newArea.width);
                const h = Number(newArea.height);
                if (Number.isFinite(w) && Number.isFinite(h) && w > 20 && h > 20) {
                  this.imageCropStageW = w;
                  this.imageCropStageH = h;
                  this.drawImageEditCropOverlay();
                }
              })
              .gesture(
                PanGesture({ distance: 2 })
                  .onActionStart((e: GestureEvent) => {
                    this.imageCropDragging = true;
                    this.cropDragStartX = this.editCropX;
                    this.cropDragStartY = this.editCropY;
                    this.cropDragStartW = this.editCropW;
                    this.cropDragStartH = this.editCropH;
                    const fx = e.fingerList.length > 0 ? e.fingerList[0].localX : this.imageCropStageW * 0.5;
                    const fy = e.fingerList.length > 0 ? e.fingerList[0].localY : this.imageCropStageH * 0.5;
                    const l = this.editCropX * this.imageCropStageW;
                    const t = this.editCropY * this.imageCropStageH;
                    const r = l + this.editCropW * this.imageCropStageW;
                    const b = t + this.editCropH * this.imageCropStageH;
                    const tol = 28;
                    if (Math.hypot(fx - l, fy - t) <= tol) this.cropDragMode = 'tl';
                    else if (Math.hypot(fx - r, fy - t) <= tol) this.cropDragMode = 'tr';
                    else if (Math.hypot(fx - r, fy - b) <= tol) this.cropDragMode = 'br';
                    else if (Math.hypot(fx - l, fy - b) <= tol) this.cropDragMode = 'bl';
                    else this.cropDragMode = 'move';
                    this.editHasCrop = true;
                    this.drawImageEditCropOverlay();
                  })
                  .onActionUpdate((e: GestureEvent) => {
                    const dx = e.offsetX / Math.max(1, this.imageCropStageW);
                    const dy = e.offsetY / Math.max(1, this.imageCropStageH);
                    const minSz = Math.max(0.12, MEDIA_CROP_MINIMUM);
                    let l = this.cropDragStartX;
                    let t = this.cropDragStartY;
                    let r = this.cropDragStartX + this.cropDragStartW;
                    let b = this.cropDragStartY + this.cropDragStartH;
                    if (this.cropDragMode === 'move') {
                      const nx = Math.max(0, Math.min(1 - this.cropDragStartW, this.cropDragStartX + dx));
                      const ny = Math.max(0, Math.min(1 - this.cropDragStartH, this.cropDragStartY + dy));
                      this.editCropX = nx;
                      this.editCropY = ny;
                    } else {
                      if (this.cropDragMode === 'tl' || this.cropDragMode === 'bl') {
                        l = Math.max(0, Math.min(r - minSz, l + dx));
                      }
                      if (this.cropDragMode === 'tr' || this.cropDragMode === 'br') {
                        r = Math.min(1, Math.max(l + minSz, r + dx));
                      }
                      if (this.cropDragMode === 'tl' || this.cropDragMode === 'tr') {
                        t = Math.max(0, Math.min(b - minSz, t + dy));
                      }
                      if (this.cropDragMode === 'bl' || this.cropDragMode === 'br') {
                        b = Math.min(1, Math.max(t + minSz, b + dy));
                      }
                      this.editCropX = l;
                      this.editCropY = t;
                      this.editCropW = r - l;
                      this.editCropH = b - t;
                    }
                    this.drawImageEditCropOverlay();
                  })
                  .onActionEnd(() => {
                    this.imageCropDragging = false;
                    this.drawImageEditCropOverlay();
                  })
                  .onActionCancel(() => {
                    this.imageCropDragging = false;
                    this.drawImageEditCropOverlay();
                  })
              )
          }
          .width(`${Math.max(36, this.editDisplayWidthPct)}%`)
          .aspectRatio(1.5)
          .borderRadius(10)
          .clip(true)
          .backgroundColor('#171613')
        }
        .width('100%')
        .alignItems(HorizontalAlign.Center)
        .padding({ top: 6, bottom: 6 })
        .borderRadius(12)
        .backgroundColor(this.palette.mat)

        Row() {
          Text(`版面宽度：${this.editDisplayWidthPct}%`)
            .fontSize(13)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Text('拖动上方四角可自由裁剪')
            .fontSize(11)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')

        Slider({
          value: this.editDisplayWidthPct,
          min: 15,
          max: 100,
          step: 5
        })
          .selectedColor(this.palette.seal)
          .trackColor(this.palette.slot)
          .onChange((val: number) => {
            this.editDisplayWidthPct = Math.round(val);
          })

        Flex({ wrap: FlexWrap.Wrap }) {
          this.CropPresetChip('原比例', !this.editHasCrop || (this.editCropW >= 0.99 && this.editCropH >= 0.99), () => {
            this.applyCropPreset(0, 0, 1, 1, false);
          })
          this.CropPresetChip('4:3', this.editHasCrop && Math.abs(this.editCropH - 0.75) < 0.03, () => {
            this.applyCropPreset(0, 0.125, 1, 0.75, true);
          })
          this.CropPresetChip('16:9', this.editHasCrop && Math.abs(this.editCropH - 0.56) < 0.03, () => {
            this.applyCropPreset(0, 0.22, 1, 0.56, true);
          })
          this.CropPresetChip('1:1', this.editHasCrop && Math.abs(this.editCropW - 0.67) < 0.04, () => {
            this.applyCropPreset(0.165, 0, 0.67, 1, true);
          })
          this.CropPresetChip('局部细节', this.editHasCrop && Math.abs(this.editCropW - 0.6) < 0.03, () => {
            this.applyCropPreset(0.2, 0.2, 0.6, 0.6, true);
          })
        }
        .width('100%')

        Column({ space: 6 }) {
          Text(`图注（${countCodePoints(this.editCaption)}/${ARTICLE_DOCUMENT_LIMITS.captionCodePoints}）`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .width('100%')
          TextInput({ text: this.editCaption, placeholder: '输入图注说明…' })
            .fontSize(14)
            .onChange((v: string) => {
              this.editCaption = v;
            })
        }
        .width('100%')

        Column({ space: 6 }) {
          Text(`替代文本（${countCodePoints(this.editAlt)}/${ARTICLE_DOCUMENT_LIMITS.captionCodePoints}）`)
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .width('100%')
          TextInput({ text: this.editAlt, placeholder: '供读屏使用的画面说明…' })
            .fontSize(14)
            .onChange((v: string) => {
              this.editAlt = v;
            })
        }
        .width('100%')

        Button('应用调整')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .width('100%')
          .height(44)
          .onClick(() => {
            ArtVennHaptics.trigger('toggle_on');
            this.commitImageEdit();
          })
      }
      .padding({ left: 16, right: 16, top: 8, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  CropPresetChip(label: string, active: boolean, action: () => void) {
    Text(label)
      .fontSize(12)
      .fontColor(active ? this.palette.onSeal : this.palette.inkSecond)
      .padding({ left: 11, right: 11, top: 6, bottom: 6 })
      .margin({ right: 8, bottom: 6 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(active ? this.palette.seal : this.palette.slot)
      .onClick(action)
  }

  @Computed
  get activeEditorSheetKind(): string {
    if (this.store.imageEditBlockId.length > 0) {
      return 'image_edit';
    }
    if (this.store.publishSheetOpen) {
      return 'publish';
    }
    if (this.store.draftsDrawerOpen) {
      return 'drafts';
    }
    return '';
  }

  private activeEditorSheetTitle(): string {
    if (this.activeEditorSheetKind === 'image_edit') {
      return '插图尺寸与裁剪';
    }
    if (this.activeEditorSheetKind === 'publish') {
      return '成文预览与发布';
    }
    if (this.activeEditorSheetKind === 'drafts') {
      return '专题草稿箱';
    }
    return '';
  }

  @Builder
  ActiveEditorSheetBuilder() {
    if (this.activeEditorSheetKind === 'image_edit') {
      this.ImageEditSheetBuilder()
    } else if (this.activeEditorSheetKind === 'publish') {
      this.PublishPreviewSheetBuilder()
    } else if (this.activeEditorSheetKind === 'drafts') {
      this.DraftsDrawerSheetBuilder()
    }
  }

  private isTextualBlock(type: ArticleBlockType): boolean {
    return (
      type === 'paragraph' ||
      type === 'heading' ||
      type === 'quote' ||
      type === 'bulletListItem' ||
      type === 'numberedListItem'
    );
  }

  build() {
    Column() {
      this.TopBar()

      if (this.store.conflictDetected) {
        Row({ space: 10 }) {
          Text('草稿版本冲突：云端已有较新版本，本机改动已硬件加密暂存。')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .layoutWeight(1)
          Text('采用云端版本')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .padding({ left: 10, right: 10, top: 5, bottom: 5 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.paper)
            .onClick(() => {
              this.store.reloadCloudDraftDiscardingConflict();
            })
        }
        .width('100%')
        .padding({ left: 16, right: 16, top: 8, bottom: 8 })
        .backgroundColor(this.palette.sealWash)
      }

      if (this.store.errorMessage.length > 0 || this.store.statusMessage.length > 0) {
        Text(this.store.errorMessage.length > 0 ? this.store.errorMessage : this.store.statusMessage)
          .fontSize(12)
          .fontColor(this.store.errorMessage.length > 0 ? this.palette.seal : this.palette.inkSecond)
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 2, bottom: 4 })
      }

      // Unobstructed Xuan-paper writing canvas (centered max 720 vp on wide screens)
      Scroll() {
        Column({ space: 12 }) {
          this.CompactCoverHeader()

          // Editorial Title (`26fp` Song)
          Column({ space: 2 }) {
            TextArea({ text: this.store.title, placeholder: '无题专题' })
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(26)
              .lineHeight(34)
              .fontColor(this.palette.ink)
              .placeholderColor(this.palette.inkThird)
              .caretColor(this.palette.seal)
              .backgroundColor(Color.Transparent)
              .padding({ left: 0, right: 0, top: 4, bottom: 4 })
              .width('100%')
              .onChange((val: string) => {
                if (val !== this.store.title) {
                  this.store.setTitle(val);
                }
              })

            if (countCodePoints(this.store.title) > ARTICLE_DOCUMENT_LIMITS.titleCodePoints * 0.75) {
              Text(`${countCodePoints(this.store.title)} / ${ARTICLE_DOCUMENT_LIMITS.titleCodePoints}`)
                .fontSize(11)
                .fontColor(
                  countCodePoints(this.store.title) > ARTICLE_DOCUMENT_LIMITS.titleCodePoints
                    ? this.palette.seal
                    : this.palette.inkThird
                )
                .width('100%')
                .textAlign(TextAlign.End)
            }
          }
          .width('100%')
          .padding({ bottom: 8 })
          .border({ width: { bottom: 0.6 }, color: this.palette.borderRule })

          // BlockNote v1 blocks: native RichEditor for textual blocks + WYSIWYG media/catalog cards
          Column({ space: 6 }) {
            ForEach(this.store.flattenedBlocks.slice(), (row: EditableBlockRow) => {
              if (this.isTextualBlock(row.block.type)) {
                RichBlockItem({
                  block: this.liveBlock(row),
                  depth: row.depth,
                  ordinal: row.ordinal,
                  isActive: this.store.activeBlockId === row.block.id,
                  isDark: this.isDark,
                  documentEpoch: this.store.documentEpoch,
                  focusTargetBlockId: this.store.focusTargetBlockId,
                  focusTargetCaretOffset: this.store.focusTargetCaretOffset,
                  focusRequestSeq: this.store.focusRequestSeq,
                  typingStyle: this.typingStyle,
                  typingStyleSeq: this.typingStyleSeq,
                  canDelete: this.store.flattenedBlocks.length > 1,
                  onSelectBlock: (blkId: string) => {
                    this.store.selectBlock(blkId);
                  },
                  onSelectionChanged: (blkId: string, start: number, end: number) => {
                    this.syncToolbarStyleFromSelection(blkId, start, end);
                  },
                  onSyncContent: (blkId: string, content: ReadonlyArray<ArticleInlineContent>) => {
                    this.store.syncBlockInlineContent(blkId, content, true);
                  },
                  onEnterSplit: (blkId: string, offset: number) => {
                    this.store.handleEnterKeyInBlock(blkId, offset);
                  },
                  onBackspaceAtStart: (blkId: string) => {
                    this.store.handleBackspaceAtStartOfBlock(blkId);
                  },
                  onCheckMarkdownShortcut: (blkId: string, plainText: string): boolean => {
                    return this.store.tryApplyMarkdownShortcut(blkId, plainText);
                  },
                  onConvertBlock: (blkId: string, type: ArticleBlockType, level?: 2 | 3) => {
                    this.store.selectBlock(blkId);
                    this.store.convertActiveBlock(type, level ?? 2);
                  },
                  onMoveBlock: (blkId: string, delta: -1 | 1) => {
                    this.store.moveBlock(blkId, delta);
                  },
                  onInsertBelow: (blkId: string) => {
                    this.store.selectBlock(blkId);
                    this.store.insertNewParagraphAfterActive();
                  },
                  onDeleteBlock: (blkId: string) => {
                    this.store.deleteBlock(blkId);
                  }
                })
              } else {
                this.NonTextualBlockRow(row)
              }
            }, (row: EditableBlockRow) => `eb_${row.block.id}_${row.block.type}_${row.depth}_${row.ordinal}`)
          }
          .width('100%')

          // Generous tap-below writing area to continue naturally
          Column()
            .width('100%')
            .height(96)
            .onClick(() => {
              const last = this.store.flattenedBlocks.length > 0
                ? this.store.flattenedBlocks[this.store.flattenedBlocks.length - 1]
                : undefined;
              if (last !== undefined && this.isTextualBlock(last.block.type)) {
                this.store.requestFocusOnBlock(last.block.id, extractBlockPlainText(last.block).length);
              } else {
                this.store.insertNewParagraphAfterActive();
              }
            })
        }
        .width('100%')
        .constraintSize({ maxWidth: HARMONY_SPACING.readingContainerMaxVp })
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          top: 8,
          bottom: 24
        })
      }
      .edgeEffect(EdgeEffect.Spring)
      .layoutWeight(1)
      .width('100%')
      .align(Alignment.Top)

      this.NativeFormattingBar()
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .bindSheet($$this.modalSheetPresented, this.ActiveEditorSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      preferType: ART_VENN_ADAPTIVE.sheetPreferType,
      enableHoverMode: true,
      hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
      title: { title: this.activeEditorSheetTitle() },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        if (!this.modalSheetPresented) {
          if (this.activeEditorSheetKind === 'image_edit') {
            this.store.imageEditBlockId = '';
          } else if (this.activeEditorSheetKind === 'publish') {
            this.store.publishSheetOpen = false;
          } else if (this.activeEditorSheetKind === 'drafts') {
            this.store.draftsDrawerOpen = false;
          }
        }
      }
    })
  }
}
