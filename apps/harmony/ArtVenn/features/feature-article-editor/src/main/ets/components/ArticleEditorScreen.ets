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
  HdsSegmentControl,
  HdsSegmentOption,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  ARTICLE_DOCUMENT_LIMITS,
  ArticleBlock,
  ArticleDraftStatus,
  ArticleDraftSummary,
  ArticleInlineColor,
  ArticleLineSpacing,
  ArticleTextAlignment,
  ArticleValidationIssue,
  PublishingMediaItem,
  countCodePoints
} from '@artvenn/core-model';
import {
  ManagedImageFrameUpdate
} from '@artvenn/article-editor';
import {
  ArticleAuthoringStore,
  EditableBlockRow,
  EditorToolbarPanel
} from '../state/ArticleAuthoringStore';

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

function resolveColorHex(color: ArticleInlineColor | undefined, palette: HarmonyPalette): string {
  switch (color) {
    case 'red':
      return palette.seal;
    case 'gray':
      return palette.inkThird;
    case 'brown':
      return '#7A5438';
    default:
      return palette.ink;
  }
}

function resolveBgHighlightHex(color: ArticleInlineColor | undefined, palette: HarmonyPalette): string {
  switch (color) {
    case 'red':
      return palette.sealWash;
    case 'gray':
      return palette.slot;
    case 'brown':
      return '#EFE4D4';
    default:
      return '#00000000';
  }
}

/**
 * Pure-Native Xuan-Paper BlockNote v1 Article Editor (`HM14` / H6):
 * - Zero WebView in authoring; full BlockNote v1 contract parity across all 9 block types.
 * - Blank Xuan-paper writing surface (`paper` ground, max 720 vp centered measure),
 *   minimal top bar (`✕`, status/drafts pill, `保存`, seal-red `校验发布`),
 *   dual cover preview (`近闻封面` 16:10 vs `专论封面` 4:3),
 *   6-icon restrained keyboard bar (`标` `式` `列` `图` `帖` `撤`),
 *   body-image resize (15%-100%) & crop sheet, cloud drafts drawer,
 *   and validate -> preview -> publish -> withdraw modal sheet.
 */
const COVER_PREVIEW_SEGMENTS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'news', label: '近闻封面' },
  { id: 'academic', label: '专论封面' }
];

@ComponentV2
export struct ArticleEditorScreen {
  @Param @Require store: ArticleAuthoringStore;
  @Param authorDisplayName: string = '作者';
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onClose: () => void = () => {};

  @Local private linkLabelInput: string = '';
  @Local private linkHrefInput: string = '';
  @Local private catalogIdInput: string = '';
  @Local private mediaPickForCover: boolean = false;
  @Local private gallerySelectedIds: string[] = [];

  // Image resize & crop sheet state
  @Local private editDisplayWidthPct: number = 100;
  @Local private editCaption: string = '';
  @Local private editAlt: string = '';
  @Local private editHasCrop: boolean = false;
  @Local private editCropX: number = 0;
  @Local private editCropY: number = 0;
  @Local private editCropW: number = 1;
  @Local private editCropH: number = 1;
  @Local private modalSheetPresented: boolean = false;
  @Local private confirmDeleteDraft: boolean = false;

  @Monitor('activeEditorSheetKind')
  onActiveEditorSheetKindChanged(): void {
    this.modalSheetPresented = this.activeEditorSheetKind.length > 0;
    if (this.activeEditorSheetKind !== 'drafts') {
      this.confirmDeleteDraft = false;
    }
  }

  aboutToAppear(): void {
    this.modalSheetPresented = this.activeEditorSheetKind.length > 0;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private resolveRefImageUrl(refId: string | null | undefined): string {
    const raw = this.store.resolveLocalPreviewForRef(refId);
    if (raw.length === 0) {
      return '';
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
    const update: ManagedImageFrameUpdate = this.editHasCrop
      ? {
          displayWidth: clampedPct / 100,
          caption: this.editCaption,
          alt: this.editAlt,
          cropX: this.editCropX,
          cropY: this.editCropY,
          cropWidth: this.editCropW,
          cropHeight: this.editCropH
        }
      : {
          displayWidth: clampedPct / 100,
          caption: this.editCaption,
          alt: this.editAlt,
          clearCrop: true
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

  private isStyleFlagActive(block: ArticleBlock | undefined, flag: 'bold' | 'italic' | 'underline'): boolean {
    if (block === undefined || block.content === undefined) {
      return false;
    }
    for (let i = 0; i < block.content.length; i++) {
      const part = block.content[i];
      if (part.type === 'text') {
        if (flag === 'bold') return part.styles.bold === true;
        if (flag === 'italic') return part.styles.italic === true;
        return part.styles.underline === true;
      }
    }
    return false;
  }

  private blockLineHeight(block: ArticleBlock): number {
    const base = this.blockFontSize(block);
    if (block.props.lineSpacing === 'compact') {
      return Math.round(base * 1.45);
    }
    if (block.props.lineSpacing === 'relaxed') {
      return Math.round(base * 2.1);
    }
    return Math.round(base * 1.75);
  }

  private primaryTextColor(block: ArticleBlock): string {
    if (block.content !== undefined && block.content.length > 0 && block.content[0].type === 'text') {
      return resolveColorHex(block.content[0].styles.textColor, this.palette);
    }
    return this.palette.ink;
  }

  private primaryHighlightBg(block: ArticleBlock): string {
    if (block.content !== undefined && block.content.length > 0 && block.content[0].type === 'text') {
      return resolveBgHighlightHex(block.content[0].styles.backgroundColor, this.palette);
    }
    return '#00000000';
  }

  private primaryFontWeight(block: ArticleBlock): FontWeight {
    if (block.type === 'heading') {
      return FontWeight.Medium;
    }
    if (block.content !== undefined && block.content.length > 0 && block.content[0].type === 'text' && block.content[0].styles.bold) {
      return FontWeight.Bold;
    }
    return FontWeight.Normal;
  }

  private primaryFontStyle(block: ArticleBlock): FontStyle {
    if (block.content !== undefined && block.content.length > 0 && block.content[0].type === 'text' && block.content[0].styles.italic) {
      return FontStyle.Italic;
    }
    return FontStyle.Normal;
  }

  private blockFontSize(block: ArticleBlock): number {
    if (block.type === 'heading') {
      return block.props.level === 3 ? 18 : 21;
    }
    if (block.type === 'quote') {
      return 15;
    }
    return 16;
  }

  private extractEditableTextOnly(block: ArticleBlock): string {
    if (block.content === undefined) {
      return '';
    }
    let out = '';
    for (let i = 0; i < block.content.length; i++) {
      const part = block.content[i];
      if (part.type === 'text') {
        out += part.text;
      }
    }
    return out;
  }

  private extractInlineLinks(block: ArticleBlock): string[] {
    const out: string[] = [];
    if (block.content === undefined) {
      return out;
    }
    for (let i = 0; i < block.content.length; i++) {
      const part = block.content[i];
      if (part.type === 'link') {
        let label = '';
        for (let j = 0; j < part.content.length; j++) {
          label += part.content[j].text;
        }
        out.push(`${label || part.href} (${part.href})`);
      }
    }
    return out;
  }

  private mapTextAlign(align: ArticleTextAlignment | undefined): TextAlign {
    if (align === 'center') {
      return TextAlign.Center;
    }
    if (align === 'right') {
      return TextAlign.End;
    }
    if (align === 'justify') {
      return TextAlign.JUSTIFY;
    }
    return TextAlign.Start;
  }

  @Builder
  TopBar() {
    Row({ space: 8 }) {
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

      Row() {
        Row({ space: 5 }) {
          Text(
            this.store.articleId !== null
              ? `${statusLabel(this.store.status)} · v${this.store.version}`
              : (this.store.localEncryptedSaved ? '新草稿 · 已加密暂存' : '新草稿')
          )
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .flexShrink(1)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          Text('草稿箱')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .flexShrink(1)
            .maxLines(1)
            .maxFontScale(1.35)
          SymbolGlyph($r('sys.symbol.chevron_down'))
            .fontSize(11)
            .fontColor([this.palette.seal])
        }
        .constraintSize({ maxWidth: '100%', minHeight: 36 })
        .padding({ left: 10, right: 10, top: 6, bottom: 6 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.grouped)
        .border({ width: 0.6, color: this.palette.borderRule })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.draftsDrawerOpen = true;
          this.store.loadDraftsList(true);
        })
      }
      .layoutWeight(1)
      .justifyContent(FlexAlign.Start)

      Button(this.store.saving ? '保存中' : '保存')
        .type(ButtonType.Capsule)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .fontSize(12)
        .height(34)
        .enabled(!this.store.saving && !this.store.publishing)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.saveToCloud();
        })

      Button(this.store.publishing ? '校验中' : '校验发布')
        .type(ButtonType.Capsule)
        .backgroundColor(this.palette.seal)
        .fontColor(this.palette.onSeal)
        .fontSize(12)
        .height(34)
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
  DualCoverPreviewSection() {
    Column({ space: 10 }) {
      Row({ space: 10 }) {
        Column() {
          HdsSegmentControl({
            options: COVER_PREVIEW_SEGMENTS,
            selectedId: this.store.coverPreviewMode,
            isDark: this.isDark,
            onSelect: (id: string) => {
              this.store.coverPreviewMode = id === 'academic' ? 'academic' : 'news';
            }
          })
        }
        .layoutWeight(1)

        Text('选封面')
          .fontSize(12)
          .fontColor(this.palette.seal)
          .maxLines(1)
          .padding({ top: 8, bottom: 8, left: 4, right: 4 })
          .onClick(() => {
            this.mediaPickForCover = true;
            this.store.activeToolbarPanel = 'media';
            if (this.store.readyMedia.length === 0) {
              this.store.loadReadyMedia(true);
            }
          })

        if (this.store.coverRefId !== null) {
          Text('去封面')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .maxLines(1)
            .padding({ top: 8, bottom: 8, left: 4, right: 4 })
            .onClick(() => {
              this.store.clearCover();
            })
        }
      }
      .width('100%')

      // Dual cover preview card (`news` 16:10 editorial strip vs `academic` 4:3 folio preview)
      Stack({ alignContent: Alignment.BottomStart }) {
        if (this.resolveRefImageUrl(this.store.coverRefId).length > 0) {
          Image(this.resolveRefImageUrl(this.store.coverRefId))
            .width('100%')
            .aspectRatio(this.store.coverPreviewMode === 'news' ? 1.6 : 1.33)
            .objectFit(ImageFit.Cover)
            .backgroundColor(this.palette.mat)
        } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticMediaId(this.store.coverRefId).startsWith('qa-m-')) {
          Stack() {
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
          }
          .width('100%')
          .aspectRatio(this.store.coverPreviewMode === 'news' ? 1.6 : 1.33)
        } else {
          Column({ space: 4 }) {
            Text(this.store.coverPreviewMode === 'news' ? '近闻横幅预览（16 : 10）' : '专论函套预览（4 : 3）')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(14)
              .fontColor(this.palette.inkThird)
            Text(this.store.coverRefId !== null ? `已绑定封面引用 · ${this.store.coverRefId}` : '未设置封面图，将按纯字排印展示')
              .fontSize(11)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')
          .aspectRatio(this.store.coverPreviewMode === 'news' ? 1.6 : 1.33)
          .justifyContent(FlexAlign.Center)
          .backgroundColor(this.palette.grouped)
          .border({ width: 0.6, color: this.palette.borderRule })
        }

        Column({ space: 3 }) {
          Text(this.store.coverPreviewMode === 'news' ? '编辑部近闻' : '研究专论')
            .fontSize(10)
            .fontColor(this.palette.seal)
          Text(this.store.title.trim().length > 0 ? this.store.title.trim() : '无题专题')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .fontColor(this.palette.ink)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          Text(this.authorDisplayName)
            .fontSize(11)
            .fontColor(this.palette.inkSecond)
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)
        .padding({ left: 12, right: 12, top: 8, bottom: 10 })
        .backgroundColor(this.isDark ? '#CC24231F' : '#CCF4F0E6')
      }
      .width('100%')
    }
    .width('100%')
  }

  @Builder
  BlockRowView(row: EditableBlockRow) {
    Column({ space: 6 }) {
      if (row.block.type === 'divider') {
        Row({ space: 8 }) {
          Row().layoutWeight(1).height(1).backgroundColor(this.palette.borderRule)
          if (this.store.activeBlockId === row.block.id) {
            Text('删')
              .fontSize(11)
              .fontColor(this.palette.seal)
              .onClick(() => {
                this.store.deleteBlock(row.block.id);
              })
          }
        }
        .width('100%')
        .padding({ top: 10, bottom: 10 })
      } else if (row.block.type === 'catalogReference') {
        Row({ space: 8 }) {
          Column({ space: 2 }) {
            Text('引据碑帖')
              .fontSize(10)
              .fontColor(this.palette.seal)
            Text(row.block.props.catalogId ?? '')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .fontColor(this.palette.ink)
          }
          .alignItems(HorizontalAlign.Start)
          .layoutWeight(1)

          Text('移除')
            .fontSize(11)
            .fontColor(this.palette.inkThird)
            .onClick(() => {
              this.store.deleteBlock(row.block.id);
            })
        }
        .width('100%')
        .padding(12)
        .backgroundColor(this.palette.grouped)
        .border({ width: 0.6, color: this.palette.borderRule })
      } else if (row.block.type === 'managedImage') {
        Column({ space: 8 }) {
          Column() {
            if (this.resolveRefImageUrl(this.liveBlock(row).props.refId).length > 0) {
              Image(this.resolveRefImageUrl(this.liveBlock(row).props.refId))
                .width(`${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%`)
                .aspectRatio(
                  this.liveBlock(row).props.cropWidth !== undefined && this.liveBlock(row).props.cropHeight !== undefined
                    ? Math.max(0.35, Math.min(3.0, this.liveBlock(row).props.cropWidth! / this.liveBlock(row).props.cropHeight!))
                    : 1.5
                )
                .objectFit(ImageFit.Cover)
                .backgroundColor(this.palette.mat)
            } else if (this.qaShowcaseEnabled && this.resolveRefSyntheticMediaId(this.liveBlock(row).props.refId).startsWith('qa-m-')) {
              Column() {
                ArtVennArtworkPlate({
                  itemId: '',
                  mediaId: this.resolveRefSyntheticMediaId(this.liveBlock(row).props.refId),
                  title: this.liveBlock(row).props.caption ?? '',
                  subtitle: '',
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
              }
              .width(`${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%`)
              .aspectRatio(
                this.liveBlock(row).props.cropWidth !== undefined && this.liveBlock(row).props.cropHeight !== undefined
                  ? Math.max(0.35, Math.min(3.0, this.liveBlock(row).props.cropWidth! / this.liveBlock(row).props.cropHeight!))
                  : 1.5
              )
              .borderRadius(12)
              .clip(true)
            } else {
              Column({ space: 4 }) {
                Text(`插图引用 · ${this.liveBlock(row).props.refId ?? ''}`)
                  .fontSize(12)
                  .fontColor(this.palette.inkSecond)
                Text(`宽 ${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%`)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
              }
              .width(`${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%`)
              .height(110)
              .justifyContent(FlexAlign.Center)
              .backgroundColor(this.palette.grouped)
              .border({ width: 0.6, color: this.palette.borderRule })
            }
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

          Row({ space: 10 }) {
            Text(
              `宽度 ${Math.round((this.liveBlock(row).props.displayWidth ?? 1) * 100)}%` +
                (this.liveBlock(row).props.cropWidth !== undefined ? ' · 已裁剪' : '')
            )
              .fontSize(11)
              .fontColor(this.palette.inkThird)
              .layoutWeight(1)
            Text('调整宽度与裁剪')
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
              .fontSize(11)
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
                      .width(88)
                      .height(88)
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
                    .width(88)
                    .height(88)
                    .borderRadius(8)
                    .clip(true)
                  } else {
                    Column() {
                      Text(refId).fontSize(10).fontColor(this.palette.inkThird).maxLines(1)
                    }
                    .width(88)
                    .height(88)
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
        .padding(10)
        .backgroundColor(this.palette.grouped)
        .border({ width: 0.6, color: this.palette.borderRule })
      } else {
        // Textual blocks: paragraph, heading (H2/H3), bulletListItem, numberedListItem, quote
        Row({ space: 8 }) {
          if (row.block.type === 'quote') {
            Column()
              .width(2.5)
              .height(36)
              .backgroundColor(this.palette.borderRule)
              .margin({ top: 6 })
          } else if (row.block.type === 'bulletListItem') {
            Text('•')
              .fontSize(16)
              .fontColor(this.palette.seal)
              .padding({ top: 6 })
          } else if (row.block.type === 'numberedListItem') {
            Text(`${row.ordinal}.`)
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
              .padding({ top: 7 })
          } else if (row.block.type === 'heading') {
            Text(this.liveBlock(row).props.level === 3 ? 'H3' : 'H2')
              .fontSize(10)
              .fontColor(this.palette.seal)
              .padding({ top: 10 })
          }

          TextArea({
            text: this.extractEditableTextOnly(row.block),
            placeholder: row.block.type === 'heading' ? '小节标题…' : '落笔成文…'
          })
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(this.blockFontSize(this.liveBlock(row)))
            .lineHeight(this.blockLineHeight(this.liveBlock(row)))
            .fontWeight(this.primaryFontWeight(this.liveBlock(row)))
            .fontStyle(this.primaryFontStyle(this.liveBlock(row)))
            .decoration({
              type: this.isStyleFlagActive(this.liveBlock(row), 'underline')
                ? TextDecorationType.Underline
                : TextDecorationType.None,
              color: this.primaryTextColor(this.liveBlock(row))
            })
            .fontColor(this.primaryTextColor(this.liveBlock(row)))
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .textAlign(this.mapTextAlign(this.liveBlock(row).props.textAlignment))
            .backgroundColor(this.primaryHighlightBg(this.liveBlock(row)))
            .padding({ left: 4, right: 4, top: 4, bottom: 4 })
            .layoutWeight(1)
            .onFocus(() => {
              this.store.selectBlock(row.block.id);
            })
            .onChange((val: string) => {
              const currentText = this.extractEditableTextOnly(this.liveBlock(row));
              if (val !== currentText) {
                this.store.updateBlockText(row.block.id, val);
              }
            })
        }
        .width('100%')
        .alignItems(VerticalAlign.Top)
        .padding({ left: row.depth * 18 })

        if (this.extractInlineLinks(this.liveBlock(row)).length > 0) {
          Flex({ wrap: FlexWrap.Wrap }) {
            ForEach(this.extractInlineLinks(this.liveBlock(row)), (linkDesc: string, idx: number) => {
              Row({ space: 4 }) {
                SymbolGlyph($r('sys.symbol.link'))
                  .fontSize(11)
                  .fontColor([this.palette.seal])
                Text(linkDesc)
                  .fontSize(11)
                  .fontColor(this.palette.seal)
              }
              .padding({ left: 8, right: 8, top: 3, bottom: 3 })
              .margin({ right: 6, top: 4 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.palette.sealWash)
            }, (linkDesc: string, idx: number) => `lnk_${row.block.id}_${idx}_${linkDesc}`)
          }
          .width('100%')
          .padding({ left: row.depth * 18 + 8 })
        }
      }

      if (this.store.activeBlockId === row.block.id) {
        Row({ space: 12 }) {
          Row({ space: 3 }) {
            SymbolGlyph($r('sys.symbol.chevron_up'))
              .fontSize(11)
              .fontColor([this.palette.inkThird])
            Text('上移')
              .fontSize(11)
              .fontColor(this.palette.inkThird)
          }
          .onClick(() => {
            this.store.moveBlock(row.block.id, -1);
          })

          Row({ space: 3 }) {
            SymbolGlyph($r('sys.symbol.chevron_down'))
              .fontSize(11)
              .fontColor([this.palette.inkThird])
            Text('下移')
              .fontSize(11)
              .fontColor(this.palette.inkThird)
          }
          .onClick(() => {
            this.store.moveBlock(row.block.id, 1);
          })

          Row({ space: 3 }) {
            SymbolGlyph($r('sys.symbol.plus'))
              .fontSize(11)
              .fontColor([this.palette.seal])
            Text('续段')
              .fontSize(11)
              .fontColor(this.palette.seal)
          }
          .onClick(() => {
            this.store.insertNewParagraphAfterActive();
          })
          if (this.store.flattenedBlocks.length > 1) {
            Text('删块')
              .fontSize(11)
              .fontColor(this.palette.inkThird)
              .onClick(() => {
                this.store.deleteBlock(row.block.id);
              })
          }
        }
        .width('100%')
        .padding({ left: 8, bottom: 4 })
      }
    }
    .width('100%')
    .padding({ left: 8, top: 3, bottom: 3 })
    .border({
      width: { left: this.store.activeBlockId === row.block.id ? 2 : 0 },
      color: this.palette.seal
    })
    .onClick(() => {
      this.store.selectBlock(row.block.id);
    })
  }

  @Builder
  StyleToolbarPanel() {
    Column({ space: 10 }) {
      Flex({ wrap: FlexWrap.Wrap }) {
        Button('加粗')
          .type(ButtonType.Capsule)
          .height(32)
          .fontSize(12)
          .backgroundColor(this.isStyleFlagActive(this.store.activeBlock(), 'bold') ? this.palette.seal : this.palette.slot)
          .fontColor(this.isStyleFlagActive(this.store.activeBlock(), 'bold') ? this.palette.onSeal : this.palette.ink)
          .margin({ right: 8, bottom: 4 })
          .onClick(() => {
            this.store.toggleInlineStyleFlag('bold');
          })
        Button('斜体')
          .type(ButtonType.Capsule)
          .height(32)
          .fontSize(12)
          .backgroundColor(this.isStyleFlagActive(this.store.activeBlock(), 'italic') ? this.palette.seal : this.palette.slot)
          .fontColor(this.isStyleFlagActive(this.store.activeBlock(), 'italic') ? this.palette.onSeal : this.palette.ink)
          .margin({ right: 8, bottom: 4 })
          .onClick(() => {
            this.store.toggleInlineStyleFlag('italic');
          })
        Button('下划线')
          .type(ButtonType.Capsule)
          .height(32)
          .fontSize(12)
          .backgroundColor(this.isStyleFlagActive(this.store.activeBlock(), 'underline') ? this.palette.seal : this.palette.slot)
          .fontColor(this.isStyleFlagActive(this.store.activeBlock(), 'underline') ? this.palette.onSeal : this.palette.ink)
          .margin({ right: 8, bottom: 4 })
          .onClick(() => {
            this.store.toggleInlineStyleFlag('underline');
          })
        Button('清样式')
          .type(ButtonType.Capsule)
          .height(32)
          .fontSize(12)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.inkSecond)
          .margin({ bottom: 4 })
          .onClick(() => {
            this.store.applyStyleToActiveBlock({
              bold: false,
              italic: false,
              underline: false,
              textColor: 'default',
              backgroundColor: 'default'
            });
          })
      }
      .width('100%')

      // 4-color ink & highlight palette (`default` / `gray` / `red` / `brown`)
      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
        Text('字色').fontSize(11).fontColor(this.palette.inkThird).margin({ right: 8, bottom: 4 })
        this.ColorSwatchChip('默认', 'default', false)
        this.ColorSwatchChip('墨灰', 'gray', false)
        this.ColorSwatchChip('朱红', 'red', false)
        this.ColorSwatchChip('赭褐', 'brown', false)
      }
      .width('100%')

      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
        Text('底纹').fontSize(11).fontColor(this.palette.inkThird).margin({ right: 8, bottom: 4 })
        this.ColorSwatchChip('无', 'default', true)
        this.ColorSwatchChip('灰', 'gray', true)
        this.ColorSwatchChip('朱', 'red', true)
        this.ColorSwatchChip('褐', 'brown', true)
      }
      .width('100%')

      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
        Text('行距').fontSize(11).fontColor(this.palette.inkThird).margin({ right: 8, bottom: 4 })
        this.LineSpacingChip('紧凑', 'compact')
        this.LineSpacingChip('标准', 'normal')
        this.LineSpacingChip('疏朗', 'relaxed')
      }
      .width('100%')

      Row({ space: 6 }) {
        TextInput({ text: this.linkLabelInput, placeholder: '链接文字' })
          .fontSize(12)
          .height(34)
          .layoutWeight(1)
          .onChange((v: string) => {
            this.linkLabelInput = v;
          })
        TextInput({ text: this.linkHrefInput, placeholder: 'https://...' })
          .fontSize(12)
          .height(34)
          .layoutWeight(1.4)
          .onChange((v: string) => {
            this.linkHrefInput = v;
          })
        Button('加链')
          .type(ButtonType.Capsule)
          .height(32)
          .fontSize(12)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .onClick(() => {
            if (this.store.appendLinkToActiveBlock(this.linkLabelInput, this.linkHrefInput)) {
              this.linkLabelInput = '';
              this.linkHrefInput = '';
            }
          })
      }
      .width('100%')
    }
    .width('100%')
    .padding(12)
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  ColorSwatchChip(label: string, color: ArticleInlineColor, isBg: boolean) {
    Text(label)
      .fontSize(11)
      .fontColor(isBg ? this.palette.ink : resolveColorHex(color, this.palette))
      .padding({ left: 9, right: 9, top: 5, bottom: 5 })
      .margin({ right: 6, bottom: 4 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(isBg && color !== 'default' ? resolveBgHighlightHex(color, this.palette) : this.palette.slot)
      .onClick(() => {
        if (isBg) {
          this.store.applyStyleToActiveBlock({ backgroundColor: color });
        } else {
          this.store.applyStyleToActiveBlock({ textColor: color });
        }
      })
  }

  @Builder
  LineSpacingChip(label: string, spacing: ArticleLineSpacing) {
    Text(label)
      .fontSize(11)
      .fontColor(this.palette.inkSecond)
      .padding({ left: 10, right: 10, top: 5, bottom: 5 })
      .margin({ right: 6, bottom: 4 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.palette.slot)
      .onClick(() => {
        const cur = this.store.activeBlock();
        if (cur !== undefined) {
          this.store.convertActiveBlock(cur.type, cur.props.level ?? 2, cur.props.textAlignment, spacing);
        }
      })
  }

  @Builder
  ListToolbarPanel() {
    Flex({ wrap: FlexWrap.Wrap }) {
      Button('无序')
        .type(ButtonType.Capsule)
        .height(32)
        .fontSize(12)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .margin({ right: 8, bottom: 4 })
        .onClick(() => {
          this.store.convertActiveBlock('bulletListItem');
        })
      Button('有序')
        .type(ButtonType.Capsule)
        .height(32)
        .fontSize(12)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .margin({ right: 8, bottom: 4 })
        .onClick(() => {
          this.store.convertActiveBlock('numberedListItem');
        })
      Button('引文')
        .type(ButtonType.Capsule)
        .height(32)
        .fontSize(12)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .margin({ right: 8, bottom: 4 })
        .onClick(() => {
          this.store.convertActiveBlock('quote');
        })
      Button('缩进')
        .type(ButtonType.Capsule)
        .height(32)
        .fontSize(12)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .margin({ right: 8, bottom: 4 })
        .onClick(() => {
          this.store.indentActiveList();
        })
      Button('退格')
        .type(ButtonType.Capsule)
        .height(32)
        .fontSize(12)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .margin({ bottom: 4 })
        .onClick(() => {
          this.store.outdentActiveList();
        })
    }
    .width('100%')
    .padding(12)
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  MediaPickerPanel() {
    Column({ space: 10 }) {
      Row() {
        Text(this.mediaPickForCover ? '选择已就绪图片作为专题封面' : '我的已就绪图片（点按插图，长按/勾选组图集）')
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .layoutWeight(1)
        if (!this.mediaPickForCover && this.gallerySelectedIds.length > 0) {
          Text(`插入图集 (${this.gallerySelectedIds.length})`)
            .fontSize(12)
            .fontColor(this.palette.seal)
            .onClick(() => {
              this.insertSelectedGallery();
            })
        } else {
          Text('刷新')
            .fontSize(12)
            .fontColor(this.palette.seal)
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
        Text('暂无已就绪图片素材，请先在「发布」上传清晰碑帖照片。')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      } else {
        Scroll() {
          Row({ space: 8 }) {
            ForEach(this.store.readyMedia.slice(), (item: PublishingMediaItem) => {
              Column({ space: 4 }) {
                Stack({ alignContent: Alignment.TopEnd }) {
                  if (item.media !== null && this.resolveMediaUrl(item.media.thumbSrc || item.media.displaySrc).length > 0) {
                    Image(this.resolveMediaUrl(item.media.thumbSrc || item.media.displaySrc))
                      .width(76)
                      .height(76)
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
                    .width(76)
                    .height(76)
                    .borderRadius(8)
                    .clip(true)
                  } else {
                    Column() {
                      Text(item.id.slice(-6)).fontSize(10).fontColor(this.palette.inkThird)
                    }
                    .width(76)
                    .height(76)
                    .justifyContent(FlexAlign.Center)
                    .backgroundColor(this.palette.slot)
                  }

                  if (!this.mediaPickForCover) {
                    Row() {
                      SymbolGlyph(this.isGalleryItemSelected(item.id) ? $r('sys.symbol.checkmark') : $r('sys.symbol.plus'))
                        .fontSize(11)
                        .fontColor([this.isGalleryItemSelected(item.id) ? this.palette.onSeal : this.palette.ink])
                    }
                    .width(20)
                    .height(20)
                    .justifyContent(FlexAlign.Center)
                    .borderRadius(10)
                    .backgroundColor(this.isGalleryItemSelected(item.id) ? this.palette.seal : this.palette.paper)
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

                Text(this.mediaPickForCover ? '设为封面' : '插入正文')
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
    .padding(12)
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  ReferenceToolbarPanel() {
    Column({ space: 8 }) {
      if (this.qaShowcaseEnabled) {
        Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
          Text('快捷样例：').fontSize(11).fontColor(this.palette.inkThird).margin({ right: 6, bottom: 4 })
          Text('石门颂')
            .fontSize(11)
            .fontColor(this.palette.seal)
            .padding({ left: 8, right: 8, top: 4, bottom: 4 })
            .margin({ right: 6, bottom: 4 })
            .borderRadius(12)
            .backgroundColor(this.palette.sealWash)
            .onClick(() => {
              this.catalogIdInput = 'qa-synthetic-shimen';
            })
          Text('兰亭序')
            .fontSize(11)
            .fontColor(this.palette.seal)
            .padding({ left: 8, right: 8, top: 4, bottom: 4 })
            .margin({ right: 6, bottom: 4 })
            .borderRadius(12)
            .backgroundColor(this.palette.sealWash)
            .onClick(() => {
              this.catalogIdInput = 'qa-synthetic-lanting';
            })
          Text('颜勤礼碑')
            .fontSize(11)
            .fontColor(this.palette.seal)
            .padding({ left: 8, right: 8, top: 4, bottom: 4 })
            .margin({ bottom: 4 })
            .borderRadius(12)
            .backgroundColor(this.palette.sealWash)
            .onClick(() => {
              this.catalogIdInput = 'qa-synthetic-yanqinli';
            })
        }
        .width('100%')
      }

      Flex({ wrap: FlexWrap.Wrap, alignItems: ItemAlign.Center }) {
        TextInput({ text: this.catalogIdInput, placeholder: '输入碑帖档案 ID…' })
          .fontSize(12)
          .height(36)
          .constraintSize({ minWidth: 130 })
          .flexGrow(1)
          .margin({ right: 8, bottom: 4 })
          .onChange((v: string) => {
            this.catalogIdInput = v;
          })
        Row({ space: 8 }) {
          Button('引碑帖')
            .type(ButtonType.Capsule)
            .height(34)
            .fontSize(12)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .onClick(() => {
              if (this.store.insertCatalogReferenceAfterActive(this.catalogIdInput)) {
                this.catalogIdInput = '';
                this.store.activeToolbarPanel = 'none';
              }
            })
          Button('分隔线')
            .type(ButtonType.Capsule)
            .height(34)
            .fontSize(12)
            .backgroundColor(this.palette.slot)
            .fontColor(this.palette.ink)
            .onClick(() => {
              this.store.insertDividerAfterActive();
              this.store.activeToolbarPanel = 'none';
            })
        }
        .margin({ bottom: 4 })
      }
      .width('100%')
    }
    .width('100%')
    .padding(12)
    .backgroundColor(this.palette.grouped)
    .border({ width: { top: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  SixIconKeyboardBar() {
    Column() {
      if (this.store.activeToolbarPanel === 'style') {
        this.StyleToolbarPanel()
      } else if (this.store.activeToolbarPanel === 'list') {
        this.ListToolbarPanel()
      } else if (this.store.activeToolbarPanel === 'media') {
        this.MediaPickerPanel()
      } else if (this.store.activeToolbarPanel === 'reference') {
        this.ReferenceToolbarPanel()
      }

      // 6-icon restrained keyboard bar (`标` `式` `列` `图` `帖` `撤`)
      Row() {
        this.KeyboardIcon('标', '标题', false, () => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.cycleActiveBlockHeading();
        })
        this.KeyboardIcon('式', '样式', this.store.activeToolbarPanel === 'style', () => {
          this.togglePanel('style');
        })
        this.KeyboardIcon('列', '列表', this.store.activeToolbarPanel === 'list', () => {
          this.togglePanel('list');
        })
        this.KeyboardIcon('图', '插图', this.store.activeToolbarPanel === 'media', () => {
          this.mediaPickForCover = false;
          this.togglePanel('media');
        })
        this.KeyboardIcon('帖', '引据', this.store.activeToolbarPanel === 'reference', () => {
          this.togglePanel('reference');
        })
        Column({ space: 2 }) {
          Row({ space: 4 }) {
            Text('撤')
              .fontSize(14)
              .maxLines(1)
              .fontColor(this.store.undoDepth > 0 ? this.palette.ink : this.palette.inkThird)
              .onClick(() => {
                if (this.store.undo()) {
                  ArtVennHaptics.trigger('selection_tick');
                }
              })
            Text('重')
              .fontSize(14)
              .maxLines(1)
              .fontColor(this.store.redoDepth > 0 ? this.palette.ink : this.palette.inkThird)
              .onClick(() => {
                if (this.store.redo()) {
                  ArtVennHaptics.trigger('selection_tick');
                }
              })
          }
          Text(`${this.store.undoDepth}/20`)
            .fontSize(9)
            .maxLines(1)
            .fontColor(this.palette.inkThird)
        }
        .layoutWeight(1)
        .height(48)
        .justifyContent(FlexAlign.Center)
      }
      .width('100%')
      .padding({ left: 6, right: 6, top: 4, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp })
      .backgroundColor(this.palette.paper)
      .border({ width: { top: 0.6 }, color: this.palette.borderRule })
    }
    .width('100%')
  }

  @Builder
  KeyboardIcon(glyph: string, label: string, active: boolean, action: () => void) {
    Column({ space: 2 }) {
      Text(glyph)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(16)
        .fontColor(active ? this.palette.seal : this.palette.ink)
      Text(label)
        .fontSize(10)
        .fontColor(active ? this.palette.seal : this.palette.inkThird)
    }
    .layoutWeight(1)
    .height(48)
    .justifyContent(FlexAlign.Center)
    .onClick(action)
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
            Text(this.store.lastValidation.valid ? '校验通过，可以发布' : '存在待修复项')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(18)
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

        if (this.store.lastPreview !== undefined) {
          Column({ space: 6 }) {
            Text(this.store.lastPreview.draft.title || '无题专题')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(20)
              .fontColor(this.palette.ink)
            Text(
              `状态：${statusLabel(this.store.lastPreview.draft.status)} · 共 ${this.store.lastPreview.draft.document.blocks.length} 段落块`
            )
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
          .padding(14)
          .backgroundColor(this.palette.grouped)
          .border({ width: 0.6, color: this.palette.borderRule })
        }

        Button(this.store.publishing ? '发布中…' : '确认公开发布')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .width('100%')
          .height(42)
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
        Row() {
          Text(`图片展示宽度：${this.editDisplayWidthPct}%`)
            .fontSize(14)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Text('15% – 100%')
            .fontSize(12)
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
          .onChange((val: number) => {
            this.editDisplayWidthPct = Math.round(val);
          })

        Column({ space: 8 }) {
          Text('裁剪构图').fontSize(13).fontColor(this.palette.inkSecond).width('100%')
          Flex({ wrap: FlexWrap.Wrap }) {
            this.CropPresetChip('原比例', !this.editHasCrop, () => {
              this.applyCropPreset(0, 0, 1, 1, false);
            })
            this.CropPresetChip('居中 4:3', this.editHasCrop && Math.abs(this.editCropH - 0.75) < 0.02, () => {
              this.applyCropPreset(0, 0.125, 1, 0.75, true);
            })
            this.CropPresetChip('居中 16:9', this.editHasCrop && Math.abs(this.editCropH - 0.56) < 0.02, () => {
              this.applyCropPreset(0, 0.22, 1, 0.56, true);
            })
            this.CropPresetChip('局部分析', this.editHasCrop && Math.abs(this.editCropW - 0.6) < 0.02, () => {
              this.applyCropPreset(0.2, 0.2, 0.6, 0.6, true);
            })
          }
          .width('100%')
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
          .height(42)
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
      .fontColor(active ? this.palette.seal : this.palette.inkSecond)
      .padding({ left: 10, right: 10, top: 7, bottom: 7 })
      .margin({ right: 8, bottom: 6 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(active ? this.palette.sealWash : this.palette.slot)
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
      return '校验、预览与发布';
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
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 4, bottom: 6 })
      }

      // Blank Xuan-paper writing canvas (centered max 720 vp on wide screens)
      Scroll() {
        Column({ space: 14 }) {
          this.DualCoverPreviewSection()

          // Editorial Title Input
          Column({ space: 4 }) {
            TextArea({ text: this.store.title, placeholder: '输入专题标题…' })
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(26)
              .fontColor(this.palette.ink)
              .placeholderColor(this.palette.inkThird)
              .backgroundColor(Color.Transparent)
              .padding({ left: 0, right: 0, top: 6, bottom: 6 })
              .width('100%')
              .onChange((val: string) => {
                if (val !== this.store.title) {
                  this.store.setTitle(val);
                }
              })

            Row() {
              Blank()
              Text(`${countCodePoints(this.store.title)} / ${ARTICLE_DOCUMENT_LIMITS.titleCodePoints}`)
                .fontSize(11)
                .fontColor(
                  countCodePoints(this.store.title) > ARTICLE_DOCUMENT_LIMITS.titleCodePoints
                    ? this.palette.seal
                    : this.palette.inkThird
                )
            }
            .width('100%')
          }
          .width('100%')
          .padding({ bottom: 8 })
          .border({ width: { bottom: 0.6 }, color: this.palette.borderRule })

          // Editable BlockNote v1 blocks (keyed by id/structure/epoch ONLY — zero TextArea teardown while typing or styling!)
          Column({ space: 8 }) {
            ForEach(this.store.flattenedBlocks.slice(), (row: EditableBlockRow) => {
              this.BlockRowView(row)
            }, (row: EditableBlockRow) => `eb_${row.block.id}_${row.block.type}_${row.depth}_${row.ordinal}_${this.store.documentEpoch}`)
          }
          .width('100%')
        }
        .width('100%')
        .constraintSize({ maxWidth: HARMONY_SPACING.readingContainerMaxVp })
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          top: 8,
          bottom: 48
        })
      }
      .layoutWeight(1)
      .width('100%')
      .align(Alignment.Top)

      this.SixIconKeyboardBar()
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
