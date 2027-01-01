import { ColorMetrics, SymbolGlyphModifier } from '@kit.ArkUI';
import {
  ActionBarButton,
  ActionBarStyle,
  BlurStrategy,
  HdsActionBar
} from '@kit.UIDesignKit';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennPersonalSeal,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  HdsSectionHeader,
  HdsSegmentOption,
  HdsStretchingTabStrip,
  buildBottomBarSlideTransition,
  buildBottomSheetSlideTransition,
  buildSideLeafSlideTransition,
  buildTopBarSlideTransition,
  formatChineseCount,
  resolveHarmonyPalette,
  resolveHdsSpringCurve,
  resolveSmoothSpringCurve,
  resolveSnappySpringCurve
} from '@artvenn/design-system';
import {
  CatalogContributor,
  CatalogDetail,
  CatalogMediaItem,
  CatalogSourceCitation,
  CitationScope,
  PublishedWorkItem,
  formatCatalogPeriodLine,
  formatCatalogRegionLine,
  formatCitationScopeLabel
} from '@artvenn/core-model';
import { DeepZoomTileRect } from '@artvenn/core-media';
import {
  DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG,
  VerticalTextView
} from '@artvenn/vertical-text';
import {
  ColophonScrollView,
  ColophonStore
} from '@artvenn/feature-colophon';
import { WorkPageStateStore } from '../state/WorkPageStateStore';

type RecordTabPartId = 'transcription' | 'archive' | 'research' | 'sources' | 'comments';

/**
 * Pure HarmonyOS 6 HDS 4-in-1 WorkPage fused with iOS v0.3 Paired Reading (`对读`) & RTL Pager:
 * - Combines 整看 (Whole View), 清屏 (Single-Tap Chrome Clear), 细看 (Pinch & Double-Tap Deep-Zoom),
 *   对读 (Undimmed Half-Sheet Paired Reading where artwork smoothly re-centers in the top 48%!),
 *   and full-screen 题跋 (`ColophonPage`, final RTL page in 书法模式) + 题写 (`InscribeDesk`).
 * - Physical Reversed RTL Pager in 书法模式: `[Visual Index 0 (Leftmost): Full-Screen ColophonPage] ,
 *   [Pic N] , ... , [Visual Index N (Rightmost, initial index!): Pic 1]`.
 * - Official HarmonyOS 6 `HdsActionBar` (`BlurStrategy.ADAPTIVE`):
 *   - On artwork pages: `喜欢 · 题跋` | primary vermilion `释文` | `收藏 · 分享`
 *   - On `ColophonPage`: center primary vermilion button dynamically becomes **`写题跋`**!
 * - `RecordSheet` (`对读` undimmed half/full sheet): header has `✕` + `竖排 / 横排` toggle +
 *   `HdsStretchingTabStrip` (`rightToLeft: true` in vertical mode!) across disconnected pages
 *   (`释文` on `Paper.ruled` double `界栏`, `档案`, `研究`, `来源`, plus `评论` in 正常模式).
 */
@ComponentV2
export struct WorkPageScreen {
  @Param @Require store: WorkPageStateStore;
  @Param colophonStore: ColophonStore | undefined = undefined;
  @Param isCalligraphyMode: boolean = true;
  @Param isSignedIn: boolean = false;
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param isHalfFolded: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onBack: () => void = () => {};
  @Param onShare: (title: string, catalogId: string) => void = () => {};
  @Param onOpenUrl: (url: string) => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onRequireSignIn: () => void = () => {};
  @Param onOpenColophonSheet: () => void = () => {};
  @Param onReportComment: (commentId: string) => void = () => {};
  @Param onEditWork: (workId: string) => void = () => {};
  @Param onToggleWorkVisibility: (workId: string, nextVisibility: 'public' | 'self') => void = () => {};
  @Param onDeleteWork: (workId: string) => void = () => {};
  @Param onOpenTimelineEntry: (entryId: string) => void = () => {};

  @Local private playingLiveMediaId: string = '';
  @Local private confirmDeleteWorkId: string = '';
  @Local private recordSheetExpanded: boolean = false;
  @Local private activeRecordPart: RecordTabPartId = 'transcription';
  @Local private onColophonFinalPage: boolean = false;
  @Local private lastArtworkLogicalIdx: number = 0;
  @Local private rootWidthVp: number = 0;
  @Local private rootHeightVp: number = 0;
  @Local private isGestureTransforming: boolean = false;

  private readonly swiperController: SwiperController = new SwiperController();
  private pinchStartScale: number = 1.0;
  private panStartX: number = 0;
  private panStartY: number = 0;

  aboutToAppear(): void {
    this.store.transcriptionMode = this.isCalligraphyMode ? 'vertical' : 'horizontal';
    this.syncSheetAndColophonPosition();
  }

  @Monitor('store.sheetMode', 'store.detail', 'store.publishedWork', 'store.loading')
  onStoreSheetOrContentChanged(): void {
    this.syncSheetAndColophonPosition();
  }

  private syncSheetAndColophonPosition(): void {
    const hasMedia = this.store.mediaList().length > 0;
    if (this.store.sheetMode === 'colophon') {
      if (this.isCalligraphyMode && hasMedia) {
        this.onColophonFinalPage = true;
        this.store.resetZoomAndDeepZoom();
        this.swiperController.changeIndex(0, false);
      } else {
        this.onColophonFinalPage = false;
        this.activeRecordPart = 'comments';
      }
    } else if (this.store.sheetMode === 'archive') {
      if (this.isCalligraphyMode && hasMedia && this.activeRecordPart === 'comments') {
        this.activeRecordPart = 'transcription';
      }
      if (this.onColophonFinalPage) {
        this.onColophonFinalPage = false;
        if (hasMedia) {
          this.swiperController.changeIndex(this.logicalToVisualIndex(this.lastArtworkLogicalIdx), !this.reduceMotion);
        }
      }
    } else if (this.onColophonFinalPage) {
      this.onColophonFinalPage = false;
      if (hasMedia) {
        this.swiperController.changeIndex(this.logicalToVisualIndex(this.lastArtworkLogicalIdx), !this.reduceMotion);
      }
    }
  }

  @Monitor('store.catalogId')
  onCatalogIdChanged(): void {
    this.recordSheetExpanded = false;
    this.isGestureTransforming = false;
    this.lastArtworkLogicalIdx = 0;
    const hasMedia = this.store.mediaList().length > 0;
    this.activeRecordPart = this.store.sheetMode === 'colophon' && !(this.isCalligraphyMode && hasMedia)
      ? 'comments'
      : 'transcription';
    this.syncSheetAndColophonPosition();
  }

  @Monitor('useSideBySidePairedReading', 'isHoverLayout')
  onPostureLayoutChanged(): void {
    this.recordSheetExpanded = false;
    this.isGestureTransforming = false;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get effectiveRootWidthVp(): number {
    return this.rootWidthVp > 180 ? this.rootWidthVp : ART_VENN_ADAPTIVE.windowWidthVp;
  }

  @Computed
  get effectiveRootHeightVp(): number {
    return this.rootHeightVp > 180 ? this.rootHeightVp : ART_VENN_ADAPTIVE.windowHeightVp;
  }

  @Computed
  get isHoverLayout(): boolean {
    return this.isHalfFolded || ART_VENN_ADAPTIVE.isHoverMode;
  }

  @Computed
  get useSideBySidePairedReading(): boolean {
    return !this.isHoverLayout && this.effectiveRootWidthVp >= 600;
  }

  @Computed
  get showTopOrientationChip(): boolean {
    return this.isTextOnlyPublishedNote() && !this.pairedReadingOpen;
  }

  private compactTabItemWidthVp(): number {
    const count = Math.max(1, this.recordTabOptions().length);
    const avail = Math.max(200, this.effectiveRootWidthVp - 24 - ART_VENN_WINDOW_INSETS.leftVp - ART_VENN_WINDOW_INSETS.rightVp);
    return Math.max(54, Math.min(68, Math.floor(avail / count)));
  }

  private topBarAvailableWidthVp(): number {
    if (this.useSideBySidePairedReading && this.pairedReadingOpen) {
      const ratio = this.recordSheetExpanded ? 0.40 : ART_VENN_ADAPTIVE.fullScreenLeftLeafRatio;
      return Math.max(200, Math.round(this.effectiveRootWidthVp * ratio));
    }
    return this.effectiveRootWidthVp;
  }

  private verticalReadingMaxHeightVp(compactFallbackVp: number): number {
    if (this.useSideBySidePairedReading) {
      return Math.max(
        300,
        Math.min(540, Math.round(this.effectiveRootHeightVp - ART_VENN_WINDOW_INSETS.topBarContentOffsetVp - ART_VENN_WINDOW_INSETS.standaloneBottomPadVp - 110))
      );
    }
    if (this.isHoverLayout) {
      return Math.max(170, Math.min(280, Math.round(this.effectiveRootHeightVp * 0.32)));
    }
    return this.recordSheetExpanded ? 420 : compactFallbackVp;
  }

  @Computed
  get reversedMediaSlides(): CatalogMediaItem[] {
    const list = this.store.mediaList().slice();
    if (this.isCalligraphyMode) {
      list.reverse();
    }
    return list;
  }

  @Computed
  get pairedReadingOpen(): boolean {
    if (this.store.sheetMode === 'archive') {
      return true;
    }
    if ((!this.isCalligraphyMode || this.store.mediaList().length === 0) && this.store.sheetMode === 'colophon') {
      return true;
    }
    return false;
  }

  @Computed
  get activeSwiperVisualIndex(): number {
    if (this.isCalligraphyMode && (this.onColophonFinalPage || this.store.sheetMode === 'colophon')) {
      return 0;
    }
    return this.logicalToVisualIndex(this.store.currentMediaIndex);
  }

  private logicalToVisualIndex(logicalIdx: number): number {
    const count = this.store.mediaList().length;
    if (count === 0) {
      return 0;
    }
    const clamped = Math.max(0, Math.min(count - 1, logicalIdx));
    if (this.isCalligraphyMode) {
      // Visual Index 0 = ColophonPage; Visual Index 1..count = Pic count..Pic 1 (so Pic 1 = Visual Index count!)
      return count - clamped;
    }
    return clamped;
  }

  private recordTabOptions(): HdsSegmentOption[] {
    const opts: HdsSegmentOption[] = [];
    if (this.store.detail !== undefined) {
      const d = this.store.detail;
      opts.push({ id: 'transcription', label: '释文' });
      opts.push({ id: 'archive', label: '档案' });
      if (
        (d.historicalContext !== undefined && d.historicalContext.length > 0) ||
        (d.scholarlyResearch !== undefined && d.scholarlyResearch.length > 0)
      ) {
        opts.push({ id: 'research', label: '研究' });
      }
      if (d.sourceCitations.length > 0) {
        opts.push({ id: 'sources', label: '来源' });
      }
    } else {
      opts.push({ id: 'transcription', label: '正文' });
      opts.push({ id: 'archive', label: '档案' });
    }
    if (!this.isCalligraphyMode || this.store.mediaList().length === 0) {
      const labelPrefix = this.isCalligraphyMode ? '题跋' : '评论';
      opts.push({
        id: 'comments',
        label: this.store.commentCount > 0 ? `${labelPrefix} ${this.store.commentCount}` : labelPrefix
      });
    }
    return opts;
  }

  private nextRecordPartAfter(current: RecordTabPartId): HdsSegmentOption | undefined {
    const opts = this.recordTabOptions();
    for (let i = 0; i < opts.length - 1; i++) {
      if (opts[i].id === current) {
        return opts[i + 1];
      }
    }
    return undefined;
  }

  private jumpMenuItems(): MenuElement[] {
    const media = this.store.mediaList();
    const entries: MenuElement[] = [];
    for (let i = 0; i < media.length; i++) {
      const idx = i;
      const alt = media[i].alt.length > 0 ? media[i].alt : `第 ${i + 1} 张`;
      const ticked = !this.onColophonFinalPage && this.store.currentMediaIndex === idx ? '✓ ' : '';
      entries.push({
        value: `${ticked}第 ${i + 1} 张 · ${alt.slice(0, 14)}`,
        action: () => {
          ArtVennHaptics.trigger('selection_tick');
          this.onColophonFinalPage = false;
          this.lastArtworkLogicalIdx = idx;
          this.store.jumpToMedia(idx);
          this.swiperController.changeIndex(this.logicalToVisualIndex(idx), !this.reduceMotion);
        }
      });
    }
    const parts = this.recordTabOptions();
    for (let p = 0; p < parts.length; p++) {
      const part = parts[p];
      entries.push({
        value: `展读 · ${part.label}`,
        action: () => {
          ArtVennHaptics.trigger('selection_tick');
          this.activeRecordPart = part.id as RecordTabPartId;
          this.store.openSheet('archive');
        }
      });
    }
    if (this.isCalligraphyMode && media.length > 0) {
      entries.push({
        value: `${this.onColophonFinalPage ? '✓ ' : ''}题跋 ${this.store.commentCount > 0 ? formatChineseCount(this.store.commentCount) + '则' : ''}`,
        action: () => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenColophonSheet();
          this.store.resetZoomAndDeepZoom();
          this.onColophonFinalPage = true;
          this.swiperController.changeIndex(0, !this.reduceMotion);
        }
      });
    }
    return entries;
  }

  private moreMenuItems(): MenuElement[] {
    const items: MenuElement[] = [];
    if (this.store.publishedWork !== undefined) {
      const w = this.store.publishedWork;
      items.push({
        value: `查看主页 · ${w.authorName}`,
        action: () => {
          this.onOpenAuthor(w.authorId);
        }
      });
      if (w.canEdit) {
        items.push({
          value: '编辑作品',
          action: () => {
            this.onEditWork(w.id);
          }
        });
        items.push({
          value: w.visibility === 'self' ? '可见范围：转为公开' : '可见范围：设为仅自己可见',
          action: () => {
            this.onToggleWorkVisibility(w.id, w.visibility === 'self' ? 'public' : 'self');
          }
        });
      }
    }
    if (this.store.contentTimelineEntry !== null) {
      items.push({
        value: `时间轴 · ${this.store.contentTimelineEntry.title}`,
        action: () => {
          if (this.store.contentTimelineEntry !== null) {
            this.onOpenTimelineEntry(this.store.contentTimelineEntry.id);
          }
        }
      });
    }
    items.push({
      value: '展开释文与全文档案',
      action: () => {
        this.recordSheetExpanded = false;
        this.store.openSheet('archive');
      }
    });
    return items;
  }

  private currentSlideCounter(): string {
    if (this.onColophonFinalPage) {
      return this.store.commentCount > 0 ? `题跋 ${this.store.commentCount} 则` : '题跋';
    }
    const total = this.store.mediaList().length;
    if (total === 0) {
      return this.store.publishedWork !== undefined ? '札记' : '档案';
    }
    return `图 ${this.store.currentMediaIndex + 1} / ${total}`;
  }

  private resolveLiveMotionUrl(mediaId: string): string {
    const work = this.store.publishedWork;
    if (work === undefined) {
      return '';
    }
    for (let i = 0; i < work.media.length; i++) {
      const m = work.media[i];
      if (m.id === mediaId && m.kind === 'live' && m.motionSrc !== undefined && m.motionSrc.length > 0) {
        return this.resolveMediaUrl(m.motionSrc);
      }
    }
    return '';
  }

  private safeColorMetrics(color: string): ColorMetrics | undefined {
    try {
      return ColorMetrics.resourceColor(color);
    } catch (_err) {
      return undefined;
    }
  }

  private resolvePlateSubtitle(): string {
    if (this.store.detail !== undefined) {
      const parts: string[] = [];
      if (this.store.detail.periodLabel !== undefined && this.store.detail.periodLabel.length > 0) {
        parts.push(this.store.detail.periodLabel);
      }
      for (let i = 0; i < this.store.detail.contributors.length; i++) {
        const c = this.store.detail.contributors[i];
        if (c.role === 'calligrapher') {
          parts.push(c.traditionallyAttributed ? `传 ${c.name}` : c.name);
          break;
        }
      }
      if (this.store.detail.scriptStyle !== undefined && this.store.detail.scriptStyle.length > 0) {
        parts.push(this.store.detail.scriptStyle);
      }
      if (this.store.detail.province !== undefined && this.store.detail.province.length > 0) {
        parts.push(this.store.detail.province);
      }
      return parts.join(' · ');
    }
    if (this.store.publishedWork !== undefined) {
      return this.store.publishedWork.authorName;
    }
    return '';
  }

  private buildStartActionButtons(): Array<ActionBarButton> {
    const likeIcon = this.store.liked ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart');
    const likeTint = this.store.liked ? this.palette.seal : this.palette.ink;
    const colophonLabel = this.isCalligraphyMode ? '题跋' : '评论';
    const colophonTint = this.onColophonFinalPage ? this.palette.seal : this.palette.ink;

    return [
      new ActionBarButton({
        baseIconSymbolGlyphModifier: new SymbolGlyphModifier(likeIcon).fontColor([likeTint]),
        accessibilityText: this.store.likeCount > 0 ? `喜欢 ${this.store.likeCount}` : '喜欢',
        onClick: async () => {
          ArtVennHaptics.trigger('toggle_on');
          const ok = await this.store.toggleLike();
          if (!ok && this.store.inlineNotice === '登录后可以喜欢内容') {
            this.onRequireSignIn();
          }
        }
      }),
      new ActionBarButton({
        baseIconSymbolGlyphModifier: new SymbolGlyphModifier($r('sys.symbol.ellipsis_message'))
          .fontColor([colophonTint]),
        accessibilityText: this.store.commentCount > 0 ? `${colophonLabel} ${this.store.commentCount}` : colophonLabel,
        onClick: () => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenColophonSheet();
          if (this.isCalligraphyMode && this.store.mediaList().length > 0) {
            if (this.onColophonFinalPage) {
              // Tapping `题跋` while already on ColophonPage toggles back to the last viewed artwork page!
              this.onColophonFinalPage = false;
              this.store.closeSheet();
              this.swiperController.changeIndex(this.logicalToVisualIndex(this.lastArtworkLogicalIdx), !this.reduceMotion);
            } else {
              this.lastArtworkLogicalIdx = this.store.currentMediaIndex;
              this.store.resetZoomAndDeepZoom();
              this.onColophonFinalPage = true;
              this.store.openSheet('colophon');
              this.swiperController.changeIndex(0, !this.reduceMotion);
            }
          } else {
            if (this.store.sheetMode === 'colophon' && this.activeRecordPart === 'comments') {
              this.store.closeSheet();
            } else {
              this.activeRecordPart = 'comments';
              this.store.openSheet('colophon');
            }
          }
        }
      })
    ];
  }

  private buildPrimaryActionButton(): ActionBarButton {
    // On ColophonPage in Calligraphy Mode, the primary vermilion button dynamically becomes `写题跋`!
    if (this.isCalligraphyMode && this.onColophonFinalPage) {
      return new ActionBarButton({
        baseIconSymbolGlyphModifier: new SymbolGlyphModifier($r('sys.symbol.paintbrush_pointed'))
          .fontColor([this.palette.onSeal]),
        backgroundColor: this.safeColorMetrics(this.palette.seal),
        accessibilityText: '写题跋',
        onClick: () => {
          ArtVennHaptics.trigger('selection_tick');
          if (!this.isSignedIn) {
            this.onRequireSignIn();
            return;
          }
          if (this.colophonStore !== undefined) {
            this.colophonStore.beginInscribe();
          }
        }
      });
    }

    return new ActionBarButton({
      baseIconSymbolGlyphModifier: new SymbolGlyphModifier($r('sys.symbol.doc_text'))
        .fontColor([this.palette.onSeal]),
      backgroundColor: this.safeColorMetrics(this.palette.seal),
      accessibilityText: '释文与对读',
      onClick: () => {
        ArtVennHaptics.trigger('selection_tick');
        if (this.pairedReadingOpen) {
          this.store.closeSheet();
        } else {
          this.recordSheetExpanded = false;
          if (this.isCalligraphyMode && this.store.mediaList().length > 0 && this.activeRecordPart === 'comments') {
            this.activeRecordPart = 'transcription';
          }
          this.store.openSheet('archive');
        }
      }
    });
  }

  private buildEndActionButtons(): Array<ActionBarButton> {
    const favIcon = this.store.favorited ? $r('sys.symbol.star_fill') : $r('sys.symbol.star');
    const favTint = this.store.favorited ? this.palette.seal : this.palette.ink;

    return [
      new ActionBarButton({
        baseIconSymbolGlyphModifier: new SymbolGlyphModifier(favIcon).fontColor([favTint]),
        accessibilityText: this.store.favorited ? '已收藏' : '收藏',
        onClick: async () => {
          ArtVennHaptics.trigger('toggle_on');
          await this.store.toggleFavorite();
        }
      }),
      new ActionBarButton({
        baseIconSymbolGlyphModifier: new SymbolGlyphModifier($r('sys.symbol.share'))
          .fontColor([this.palette.ink]),
        accessibilityText: '分享',
        onClick: () => {
          ArtVennHaptics.trigger('selection_tick');
          this.onShare(this.store.detail?.title ?? this.store.titleHint, this.store.catalogId);
        }
      })
    ];
  }

  private artworkTopClearanceVp(): number {
    if (this.store.zoomScale > 1.05 || !this.store.chromeVisible || this.onColophonFinalPage) {
      return 0;
    }
    if (this.pairedReadingOpen) {
      return ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4;
    }
    return ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 6;
  }

  private artworkBottomClearanceVp(): number {
    if (this.store.zoomScale > 1.05 || !this.store.chromeVisible || this.onColophonFinalPage) {
      return 0;
    }
    if (this.isHoverLayout) {
      return 8;
    }
    if (this.pairedReadingOpen) {
      return this.useSideBySidePairedReading ? (78 + ART_VENN_WINDOW_INSETS.actionBarBottomPadVp) : 10;
    }
    return 154 + ART_VENN_WINDOW_INSETS.actionBarBottomPadVp;
  }

  private fitArtworkWidthVp(media: CatalogMediaItem): number {
    const availW = Math.max(120, this.store.stageWidthVp - (this.store.zoomScale > 1.05 ? 0 : 20));
    const availH = Math.max(120, this.store.stageHeightVp - this.artworkTopClearanceVp() - this.artworkBottomClearanceVp());
    const ratio = media.width > 0 && media.height > 0
      ? Math.max(0.45, Math.min(2.8, media.width / media.height))
      : 0.85;
    let w = availW;
    const h = w / ratio;
    if (h > availH) {
      w = availH * ratio;
    }
    return Math.max(80, Math.round(w));
  }

  private fitArtworkHeightVp(media: CatalogMediaItem): number {
    const availW = Math.max(120, this.store.stageWidthVp - (this.store.zoomScale > 1.05 ? 0 : 20));
    const availH = Math.max(120, this.store.stageHeightVp - this.artworkTopClearanceVp() - this.artworkBottomClearanceVp());
    const ratio = media.width > 0 && media.height > 0
      ? Math.max(0.45, Math.min(2.8, media.width / media.height))
      : 0.85;
    let h = availW / ratio;
    if (h > availH) {
      h = availH;
    }
    return Math.max(80, Math.round(h));
  }

  private isTextOnlyPublishedNote(): boolean {
    return this.store.mediaList().length === 0 &&
      this.store.publishedWork !== undefined &&
      this.store.publishedWork.text.length > 0;
  }

  private canToggleVerticalInRecordSheet(): boolean {
    if (this.activeRecordPart === 'comments' || this.activeRecordPart === 'sources') {
      return false;
    }
    if (this.activeRecordPart === 'transcription') {
      return this.store.detail !== undefined || this.store.publishedWork !== undefined;
    }
    if (this.activeRecordPart === 'research') {
      return this.store.detail !== undefined;
    }
    if (this.activeRecordPart === 'archive') {
      return this.store.detail !== undefined &&
        this.store.detail.description !== undefined &&
        this.store.detail.description.length > 0;
    }
    return false;
  }

  private catalogResearchCombinedText(detail: CatalogDetail): string {
    const parts: string[] = [];
    if (detail.historicalContext !== undefined && detail.historicalContext.length > 0) {
      parts.push(`【历史背景】\n${detail.historicalContext}`);
    }
    if (detail.scholarlyResearch !== undefined && detail.scholarlyResearch.length > 0) {
      parts.push(`【学术研究与考辨】\n${detail.scholarlyResearch}`);
    }
    return parts.join('\n\n');
  }

  @Builder
  OrientationToggleChip() {
    // 44vp accessible touch hit target wrapping the sleek 32vp visual pill (`behavior-accessibility-pass`)
    Row() {
      Row({ space: 4 }) {
        SymbolGlyph(
          this.store.transcriptionMode === 'vertical'
            ? $r('sys.symbol.text_alignright')
            : $r('sys.symbol.text_alignleft')
        )
          .fontSize(12)
          .fontColor([this.store.transcriptionMode === 'vertical' ? this.palette.seal : this.palette.inkSecond])
        Text(this.store.transcriptionMode === 'vertical' ? '竖排' : '横排')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.store.transcriptionMode === 'vertical' ? this.palette.seal : this.palette.ink)
      }
      .height(32)
      .padding({ left: 10, right: 10 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.store.transcriptionMode === 'vertical' ? this.palette.sealWash : this.palette.grouped)
    }
    .height(44)
    .alignItems(VerticalAlign.Center)
    .accessibilityText(this.store.transcriptionMode === 'vertical' ? '当前竖排，轻点切换横排' : '当前横排，轻点切换竖排')
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.store.toggleTranscriptionOrientation();
    })
  }

  @Builder
  FloatingTopBar() {
    Stack({ alignContent: Alignment.Center }) {
      Row({ space: 8 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_left'),
          label: '返回',
          isDark: this.isDark,
          highContrast: this.highContrast,
          onTap: () => {
            this.onBack();
          }
        })

        Blank()

        if (this.showTopOrientationChip) {
          this.OrientationToggleChip()
        }

        Row() {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.ellipsis_circle'),
            label: '更多与时间轴',
            isDark: this.isDark,
            highContrast: this.highContrast,
            onTap: () => {}
          })
        }
        .bindMenu(this.moreMenuItems())
      }
      .width('100%')
      .alignItems(VerticalAlign.Center)

      Row({ space: 4 }) {
        Text(this.currentSlideCounter())
          .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
        SymbolGlyph($r('sys.symbol.chevron_down'))
          .fontSize(12)
          .fontColor([this.palette.inkSecond])
      }
      .height(36)
      .padding({ left: 12, right: 10 })
      .constraintSize({
        maxWidth: Math.max(
          64,
          this.topBarAvailableWidthVp() - (this.showTopOrientationChip ? 268 : 140)
        )
      })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(
        this.store.zoomScale > 1.05
          ? (this.highContrast ? this.palette.raised : Color.Transparent)
          : Color.Transparent
      )
      .backgroundBlurStyle(
        this.store.zoomScale > 1.05 && !this.highContrast
          ? BlurStyle.COMPONENT_THICK
          : BlurStyle.NONE
      )
      .bindMenu(this.jumpMenuItems())
    }
    .width('100%')
    .padding({
      left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.leftVp),
      right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
      top: ART_VENN_WINDOW_INSETS.topBarPadVp,
      bottom: 4
    })
    .transition(buildTopBarSlideTransition(this.reduceMotion))
  }

  @Builder
  BottomTitleAndActionBar() {
    Column({ space: 6 }) {
      // Quiet paper-native caption strip strictly BELOW the unobstructed artwork frame (ZERO overlay on artwork!)
      if (this.store.mediaList().length > 0 && !this.onColophonFinalPage && !this.pairedReadingOpen && this.store.zoomScale <= 1.05) {
        Column({ space: 3 }) {
          Row({ space: 8 }) {
            Text(this.store.detail?.title ?? this.store.publishedWork?.title ?? this.store.titleHint)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(20)
              .lineHeight(26)
              .fontColor(this.palette.ink)
              .textShadow(ArtVennFontRegistry.computeHairlineShadow(20, this.palette.ink))
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .layoutWeight(1)

            if (this.store.detail !== undefined) {
              Text(this.store.detail.kind === 'inscription' ? '碑刻' : '书帖')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(11)
                .fontColor(this.palette.seal)
                .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .border({ width: 0.8, color: this.palette.seal })
            }
          }
          .width('100%')

          if (this.store.publishedWork !== undefined) {
            Row({ space: 8 }) {
              Text(this.store.publishedWork.authorName)
                .fontSize(12.5)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .flexShrink(1)
              if (
                this.store.publishedWork.authorStudioName !== undefined &&
                this.store.publishedWork.authorStudioName.length > 0
              ) {
                ArtVennWoodenPlaque({
                  studioName: this.store.publishedWork.authorStudioName,
                  isDark: this.isDark,
                  vertical: false,
                  fontSizeFp: 10
                })
              }
              Blank()
              Text(this.useSideBySidePairedReading ? '双页展读 ▸' : '上滑展读 ⌃')
                .fontSize(11.5)
                .fontColor(this.palette.inkThird)
            }
            .width('100%')
          } else if (this.resolvePlateSubtitle().length > 0) {
            Row({ space: 8 }) {
              Text(this.resolvePlateSubtitle())
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .layoutWeight(1)
              Text(this.useSideBySidePairedReading ? '双页对读 ▸' : '上滑对读 ⌃')
                .fontSize(11.5)
                .fontColor(this.palette.inkThird)
            }
            .width('100%')
          }
        }
        .width('100%')
        .padding({
          left: Math.max(18, ART_VENN_ADAPTIVE.sideMarginVp + 2, ART_VENN_WINDOW_INSETS.leftVp),
          right: Math.max(18, ART_VENN_ADAPTIVE.sideMarginVp + 2, ART_VENN_WINDOW_INSETS.rightVp),
          top: 4,
          bottom: 2
        })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.recordSheetExpanded = false;
          this.store.openSheet('archive');
        })
      }

      if (this.store.inlineNotice.length > 0) {
        Text(this.store.inlineNotice)
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.ink)
          .padding({ left: 14, right: 14, top: 6, bottom: 6 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.6, color: this.palette.borderRule })
      }

      HdsActionBar({
        primaryButton: this.buildPrimaryActionButton(),
        startButtons: this.buildStartActionButtons(),
        endButtons: this.buildEndActionButtons(),
        actionBarStyle: new ActionBarStyle({
          backgroundBlurStyle: this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK,
          backgroundColor: this.highContrast ? this.safeColorMetrics(this.palette.raised) : undefined,
          isHorizontal: true
        }),
        isExpand: true,
        blurStrategy: this.highContrast ? BlurStrategy.DISABLE : BlurStrategy.ADAPTIVE
      })
    }
    .width('100%')
    .alignItems(HorizontalAlign.Center)
    .padding({
      left: Math.max(0, ART_VENN_WINDOW_INSETS.leftVp),
      right: Math.max(0, ART_VENN_WINDOW_INSETS.rightVp),
      bottom: ART_VENN_WINDOW_INSETS.actionBarBottomPadVp
    })
    .transition(buildBottomBarSlideTransition(this.reduceMotion))
  }

  @Builder
  FullScreenColophonRollSlide() {
    Column() {
      if (this.colophonStore !== undefined) {
        Scroll() {
          Column() {
            ColophonScrollView({
              store: this.colophonStore,
              isCalligraphyMode: true,
              isDark: this.isDark,
              isSignedIn: this.isSignedIn,
              reduceMotion: this.reduceMotion,
              qaShowcaseEnabled: this.qaShowcaseEnabled,
              artworkItemId: this.store.catalogId,
              artworkMediaId: this.store.mediaList().length > 0 ? this.store.mediaList()[0].id : '',
              fullHeightRoll: true,
              customColumnHeightVp: Math.min(
                520,
                Math.max(
                  240,
                  Math.round(
                    this.effectiveRootHeightVp -
                    ART_VENN_WINDOW_INSETS.topBarContentOffsetVp -
                    ART_VENN_WINDOW_INSETS.standaloneBottomPadVp -
                    120
                  )
                )
              ),
              resolveMediaUrl: (rawSrc: string) => this.resolveMediaUrl(rawSrc),
              onRequestSignIn: () => {
                this.onRequireSignIn();
              },
              onOpenAuthor: (authorId: string) => {
                this.onOpenAuthor(authorId);
              },
              onReportComment: (commentId: string) => {
                this.onReportComment(commentId);
              }
            })
          }
          .padding({
            left: ART_VENN_WINDOW_INSETS.leftVp,
            right: ART_VENN_WINDOW_INSETS.rightVp,
            top: this.colophonStore.composerOpen
              ? ART_VENN_WINDOW_INSETS.topBarContentOffsetVp
              : (ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 6),
            bottom: this.colophonStore.composerOpen
              ? (ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 16)
              : (ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 72)
          })
        }
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .height('100%')
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  SingleArtworkZoomSlide(media: CatalogMediaItem, logicalIdx: number) {
    Stack({ alignContent: Alignment.Center }) {
      if (
        this.playingLiveMediaId === media.id &&
        this.resolveLiveMotionUrl(media.id).length > 0
      ) {
        Video({ src: this.resolveLiveMotionUrl(media.id) })
          .autoPlay(true)
          .loop(true)
          .muted(false)
          .controls(false)
          .objectFit(ImageFit.Contain)
          .width('100%')
          .height('100%')
      } else if (this.store.selectMediaRendition(media, 1200) !== null) {
        Stack({ alignContent: Alignment.Center }) {
          Image(this.store.selectMediaRendition(media, 1200)!.resolvedUrl)
            .width('100%')
            .height('100%')
            .objectFit(ImageFit.Contain)

          if (
            logicalIdx === this.store.currentMediaIndex &&
            this.store.deepZoomActive &&
            this.store.visibleZoomTiles.length > 0 &&
            media.zoom !== undefined
          ) {
            Stack({ alignContent: Alignment.TopStart }) {
              ForEach(this.store.visibleZoomTiles.slice(), (tile: DeepZoomTileRect) => {
                Image(tile.resolvedUrl)
                  .width(`${(tile.normWidth * 100).toFixed(3)}%`)
                  .height(`${(tile.normHeight * 100).toFixed(3)}%`)
                  .position({
                    x: `${(tile.normX * 100).toFixed(3)}%`,
                    y: `${(tile.normY * 100).toFixed(3)}%`
                  })
                  .objectFit(ImageFit.Fill)
                  .onComplete(() => {
                    this.store.onDeepZoomTileLoaded(tile);
                  })
                  .onError(() => {
                    this.store.onDeepZoomTileFailed(tile);
                  })
              }, (tile: DeepZoomTileRect) => `dz_${media.id}_${tile.index}`)
            }
            .width(this.store.fittedMediaBox().fitWidth)
            .height(this.store.fittedMediaBox().fitHeight)
            .clip(true)
          }
        }
        .width('100%')
        .height('100%')
        .scale({
          x: logicalIdx === this.store.currentMediaIndex ? this.store.zoomScale : 1.0,
          y: logicalIdx === this.store.currentMediaIndex ? this.store.zoomScale : 1.0
        })
        .translate({
          x: logicalIdx === this.store.currentMediaIndex ? this.store.panOffsetX : 0,
          y: logicalIdx === this.store.currentMediaIndex ? this.store.panOffsetY : 0
        })
        .animation(
          this.isGestureTransforming || this.reduceMotion
            ? { duration: 0, curve: Curve.Linear }
            : { curve: resolveSnappySpringCurve(false) }
        )
      } else {
        // Frameless square-cornered high-DPI procedural calligraphy / rubbing plate strictly fitted inside unobstructed stage
        Column() {
          ArtVennArtworkPlate({
            itemId: this.store.catalogId,
            mediaId: media.id,
            title: media.alt.length > 0 ? media.alt : (this.store.detail?.title ?? this.store.titleHint),
            subtitle: this.resolvePlateSubtitle(),
            isDark: this.isDark,
            allowQaShowcase: this.qaShowcaseEnabled
          })
        }
        .width(this.fitArtworkWidthVp(media))
        .height(this.fitArtworkHeightVp(media))
        .scale({
          x: logicalIdx === this.store.currentMediaIndex ? this.store.zoomScale : 1.0,
          y: logicalIdx === this.store.currentMediaIndex ? this.store.zoomScale : 1.0
        })
        .translate({
          x: logicalIdx === this.store.currentMediaIndex ? this.store.panOffsetX : 0,
          y: logicalIdx === this.store.currentMediaIndex ? this.store.panOffsetY : 0
        })
        .animation(
          this.isGestureTransforming || this.reduceMotion
            ? { duration: 0, curve: Curve.Linear }
            : { curve: resolveSnappySpringCurve(false) }
        )
      }

      if (logicalIdx === this.store.currentMediaIndex && this.resolveLiveMotionUrl(media.id).length > 0) {
        Row({ space: 4 }) {
          SymbolGlyph(this.playingLiveMediaId === media.id ? $r('sys.symbol.pause_fill') : $r('sys.symbol.play_fill'))
            .fontSize(11)
            .fontColor(['#F4F0E6'])
          Text(this.playingLiveMediaId === media.id ? '实况中' : '实况')
            .fontSize(11)
            .fontColor('#F4F0E6')
        }
        .padding({ left: 10, right: 10, top: 5, bottom: 5 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor('#A81A1917')
        .position({
          x: Math.max(16, ART_VENN_WINDOW_INSETS.leftVp + 16),
          y: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 6
        })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.playingLiveMediaId = this.playingLiveMediaId === media.id ? '' : media.id;
        })
      }

      if (
        logicalIdx === this.store.currentMediaIndex &&
        this.store.deepZoomActive &&
        this.store.visibleZoomTiles.length > 0
      ) {
        Row({ space: 4 }) {
          SymbolGlyph($r('sys.symbol.magnifyingglass'))
            .fontSize(12)
            .fontColor([this.palette.seal])
          Text(`高清瓦片 · ${this.store.zoomScale.toFixed(1)}×`)
            .fontSize(11)
            .fontColor(this.palette.ink)
        }
        .padding({ left: 10, right: 10, top: 5, bottom: 5 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.raised)
        .position({
          x: Math.max(16, ART_VENN_WINDOW_INSETS.leftVp + 16),
          y: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 6
        })
      }
    }
    .width('100%')
    .height('100%')
    .padding({
      left: this.store.zoomScale > 1.05 ? 0 : 10,
      right: this.store.zoomScale > 1.05 ? 0 : 10,
      top: this.artworkTopClearanceVp(),
      bottom: this.artworkBottomClearanceVp()
    })
    .animation(
      this.isGestureTransforming || this.reduceMotion
        ? { duration: 0, curve: Curve.Linear }
        : { curve: resolveSmoothSpringCurve(false) }
    )
    .gesture(
      GestureGroup(
        GestureMode.Exclusive,
        TapGesture({ count: 2 }).onAction(() => {
          this.isGestureTransforming = false;
          this.store.toggleDoubleTapZoom();
        }),
        TapGesture({ count: 1 }).onAction(() => {
          if (this.pairedReadingOpen) {
            ArtVennHaptics.trigger('selection_tick');
            this.store.closeSheet();
          } else {
            this.store.toggleChrome();
          }
        }),
        GestureGroup(
          GestureMode.Parallel,
          PinchGesture()
            .onActionStart(() => {
              this.isGestureTransforming = true;
              this.pinchStartScale = this.store.zoomScale;
            })
            .onActionUpdate((event: GestureEvent) => {
              this.store.updateZoomScale(this.pinchStartScale * event.scale);
            })
            .onActionEnd(() => {
              this.isGestureTransforming = false;
            })
            .onActionCancel(() => {
              this.isGestureTransforming = false;
            }),
          PanGesture({
            direction: this.store.zoomScale > 1.05 ? PanDirection.All : PanDirection.Vertical,
            distance: 10
          })
            .onActionStart(() => {
              if (this.store.zoomScale > 1.05) {
                this.isGestureTransforming = true;
              }
              this.panStartX = this.store.panOffsetX;
              this.panStartY = this.store.panOffsetY;
            })
            .onActionUpdate((event: GestureEvent) => {
              if (this.store.zoomScale > 1.05) {
                this.store.updatePanOffset(this.panStartX + event.offsetX, this.panStartY + event.offsetY);
              }
            })
            .onActionEnd((event: GestureEvent) => {
              this.isGestureTransforming = false;
              if (this.store.zoomScale <= 1.05) {
                if (!this.pairedReadingOpen && (event.offsetY < -28 || event.velocityY < -650)) {
                  ArtVennHaptics.trigger('selection_tick');
                  this.recordSheetExpanded = false;
                  if (this.isCalligraphyMode && this.store.mediaList().length > 0 && this.activeRecordPart === 'comments') {
                    this.activeRecordPart = 'transcription';
                  }
                  this.store.openSheet('archive');
                } else if (this.pairedReadingOpen && (event.offsetY > 28 || event.velocityY > 650)) {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.closeSheet();
                }
              }
            })
            .onActionCancel(() => {
              this.isGestureTransforming = false;
            })
        )
      )
    )
  }

  @Builder
  MediaStage() {
    Stack({ alignContent: Alignment.Center }) {
      if (this.store.loading) {
        Column({ space: 10 }) {
          LoadingProgress().width(28).height(28).color(this.palette.seal)
          Text('正在展阅作品…')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.inkThird)
        }
      } else if (this.store.errorMessage.length > 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '作品暂不可展阅',
            body: this.store.errorMessage,
            primaryActionLabel: '重试',
            isDark: this.isDark,
            onPrimaryAction: () => {
              if (this.store.targetType === 'work') {
                this.store.openWork(this.store.catalogId, this.store.titleHint);
              } else {
                this.store.openCatalog(this.store.catalogId, this.store.titleHint);
              }
            }
          })
        }
        .padding(24)
      } else if (this.store.mediaList().length === 0) {
        if (this.store.publishedWork !== undefined && this.store.publishedWork.text.length > 0) {
          Scroll() {
            Column({ space: 18 }) {
              if (this.store.publishedWork.title.length > 0) {
                Text(this.store.publishedWork.title)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(26)
                  .lineHeight(34)
                  .fontColor(this.palette.ink)
                  .width('100%')
              }
              Row({ space: 8 }) {
                Text(this.store.publishedWork.authorName)
                  .fontSize(14)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.inkSecond)
                if (
                  this.store.publishedWork.authorStudioName !== undefined &&
                  this.store.publishedWork.authorStudioName.length > 0
                ) {
                  ArtVennWoodenPlaque({ studioName: this.store.publishedWork.authorStudioName, isDark: this.isDark })
                }
              }
              .width('100%')
              .onClick(() => {
                if (this.store.publishedWork !== undefined) {
                  this.onOpenAuthor(this.store.publishedWork.authorId);
                }
              })

              if (this.store.transcriptionMode === 'vertical') {
                VerticalTextView({
                  text: this.store.publishedWork.text,
                  config: {
                    fontSizeFp: 20,
                    columnWidthVp: 38,
                    maxColumnHeightVp: this.verticalReadingMaxHeightVp(356),
                    glyphStepVp: 24,
                    showColumnRules: true,
                    indentTopChars: 0,
                    showRuledFrame: false
                  },
                  isDark: this.isDark
                })
              } else {
                Text(this.store.publishedWork.text)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(18)
                  .lineHeight(31)
                  .fontColor(this.palette.ink)
                  .copyOption(CopyOptions.LocalDevice)
                  .width('100%')
              }

              Row() {
                ArtVennPersonalSeal({
                  label: this.store.publishedWork.authorStudioName ?? this.store.publishedWork.authorName,
                  sizeVp: 26,
                  isDark: this.isDark
                })
              }
              .width('100%')
              .padding({ top: 8 })
            }
            .width('100%')
            .padding({
              left: Math.max(22, ART_VENN_ADAPTIVE.sideMarginVp + 4, ART_VENN_WINDOW_INSETS.leftVp),
              right: Math.max(22, ART_VENN_ADAPTIVE.sideMarginVp + 4, ART_VENN_WINDOW_INSETS.rightVp),
              top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 10,
              bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 82
            })
          }
          .edgeEffect(EdgeEffect.Spring)
          .scrollBar(BarState.Off)
          .width('100%')
          .height('100%')
          .align(Alignment.Top)
        } else {
          Column() {
            HdsEmptyStateView({
              symbol: $r('sys.symbol.book_pages'),
              headline: this.store.detail?.title ?? this.store.publishedWork?.title ?? this.store.titleHint,
              body: '此条目暂无公开图像，可打开释文档案或直接展阅题跋。',
              primaryActionLabel: '打开释文档案',
              secondaryActionLabel: this.isCalligraphyMode ? '展阅题跋' : '查看评论',
              isDark: this.isDark,
              onPrimaryAction: () => {
                this.recordSheetExpanded = false;
                this.activeRecordPart = 'transcription';
                this.store.openSheet('archive');
              },
              onSecondaryAction: () => {
                this.recordSheetExpanded = false;
                this.onOpenColophonSheet();
                this.activeRecordPart = 'comments';
                this.store.openSheet('colophon');
              }
            })
          }
          .padding(24)
        }
      } else {
        Swiper(this.swiperController) {
          // In Calligraphy Mode, Visual Index 0 (Leftmost) is the Full-Screen Vertical ColophonPage!
          if (this.isCalligraphyMode) {
            this.FullScreenColophonRollSlide()
          }

          ForEach(this.reversedMediaSlides, (media: CatalogMediaItem, revIdx: number) => {
            this.SingleArtworkZoomSlide(
              media,
              this.isCalligraphyMode ? (this.reversedMediaSlides.length - 1 - revIdx) : revIdx
            )
          }, (media: CatalogMediaItem, revIdx: number) => `wp_rtl_${media.id}_${revIdx}`)
        }
        .index(this.activeSwiperVisualIndex)
        .loop(false)
        .indicator(false)
        .cachedCount(1)
        .effectMode(EdgeEffect.Spring)
        .curve(resolveSmoothSpringCurve(this.reduceMotion))
        .duration(this.reduceMotion ? 0 : 280)
        .disableSwipe(this.store.zoomScale > 1.05)
        .width('100%')
        .height('100%')
        .onChange((visualIdx: number) => {
          this.playingLiveMediaId = '';
          ArtVennHaptics.trigger('selection_tick');
          const count = this.store.mediaList().length;
          if (this.isCalligraphyMode) {
            if (visualIdx === 0) {
              this.store.resetZoomAndDeepZoom();
              this.onColophonFinalPage = true;
              this.store.openSheet('colophon');
              this.onOpenColophonSheet();
            } else {
              this.onColophonFinalPage = false;
              if (this.store.sheetMode === 'colophon') {
                this.store.closeSheet();
              }
              const logicalIdx = Math.max(0, Math.min(count - 1, count - visualIdx));
              this.lastArtworkLogicalIdx = logicalIdx;
              this.store.jumpToMedia(logicalIdx);
            }
          } else {
            this.onColophonFinalPage = false;
            this.lastArtworkLogicalIdx = visualIdx;
            this.store.jumpToMedia(visualIdx);
          }
          // Turning pages restores chrome if previously cleared
          if (!this.store.chromeVisible) {
            this.store.chromeVisible = true;
          }
        })
      }
    }
    .id('workStage')
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      const h = Number(newArea.height);
      if (Number.isFinite(w) && Number.isFinite(h) && w > 0 && h > 0) {
        this.store.updateStageMetrics(w, h);
      }
    })
  }

  @Builder
  PullOnNextPartFooter() {
    if (this.nextRecordPartAfter(this.activeRecordPart) !== undefined) {
      Row({ space: 6 }) {
        Text(`轻点或继续浏览 · 看${this.nextRecordPartAfter(this.activeRecordPart)!.label}`)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(14)
          .fontColor(this.palette.seal)
        SymbolGlyph($r('sys.symbol.chevron_right'))
          .fontSize(13)
          .fontColor([this.palette.seal])
      }
      .width('100%')
      .justifyContent(FlexAlign.Center)
      .padding({ top: 18, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 14 })
      .onClick(() => {
        const nxt = this.nextRecordPartAfter(this.activeRecordPart);
        if (nxt !== undefined) {
          ArtVennHaptics.trigger('selection_tick');
          this.activeRecordPart = nxt.id as RecordTabPartId;
        }
      })
    }
  }

  @Builder
  PairedReadingHeaderBar(inSideLeaf: boolean) {
    if (inSideLeaf) {
      // Unfolded Two-Leaf Header: dedicated full-width scrollable tab row so all 4–5 tabs
      // stay 100% reachable without clipping, paired with a compact utility bar below for `竖排/横排` & leaf width.
      Column({ space: 4 }) {
        Row({ space: 6 }) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.xmark'),
            label: '收起对读',
            isDark: this.isDark,
            buttonSizeVp: 32,
            iconSizeFp: 14,
            onTap: () => {
              this.store.closeSheet();
            }
          })

          Scroll() {
            Row() {
              HdsStretchingTabStrip({
                options: this.recordTabOptions(),
                selectedId: this.activeRecordPart,
                rightToLeft: this.isCalligraphyMode && this.store.transcriptionMode === 'vertical',
                isDark: this.isDark,
                reduceMotion: this.reduceMotion,
                itemWidthVp: 52,
                onSelect: (id: string) => {
                  this.activeRecordPart = id as RecordTabPartId;
                  if (id === 'comments') {
                    this.onOpenColophonSheet();
                  }
                }
              })
            }
            .constraintSize({ minWidth: '100%' })
            .justifyContent(FlexAlign.End)
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Off)
          .layoutWeight(1)
        }
        .width('100%')

        Row({ space: 8 }) {
          if (this.canToggleVerticalInRecordSheet()) {
            this.OrientationToggleChip()
          }
          Blank()
          Row({ space: 4 }) {
            SymbolGlyph(
              this.recordSheetExpanded
                ? $r('sys.symbol.arrow_down_right_and_arrow_up_left')
                : $r('sys.symbol.arrow_up_left_and_arrow_down_right')
            )
              .fontSize(12)
              .fontColor([this.palette.inkSecond])
            Text(this.recordSheetExpanded ? '均衡双页' : '加宽阅读')
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
          }
          .constraintSize({ minHeight: 36 })
          .padding({ left: 10, right: 10, top: 5, bottom: 5 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.grouped)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.recordSheetExpanded = !this.recordSheetExpanded;
          })
        }
        .width('100%')
      }
      .width('100%')
      .padding({
        left: 12,
        right: Math.max(12, ART_VENN_WINDOW_INSETS.rightVp),
        top: ART_VENN_WINDOW_INSETS.topBarPadVp,
        bottom: 6
      })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
    } else if (this.effectiveRootWidthVp < 500 || this.recordTabOptions().length >= 4) {
      // Compact `sm` / multi-tab Paired Reading Header: 2-row responsive layout so Close +
      // OrientationToggleChip + 4–5 tabs never clip horizontally even at larger font scales.
      Column({ space: 4 }) {
        Row({ space: 8 }) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.xmark'),
            label: '收起对读',
            isDark: this.isDark,
            buttonSizeVp: 36,
            iconSizeFp: 16,
            onTap: () => {
              this.store.closeSheet();
            }
          })

          Blank()

          if (this.canToggleVerticalInRecordSheet()) {
            this.OrientationToggleChip()
          }
        }
        .width('100%')

        Scroll() {
          Row() {
            HdsStretchingTabStrip({
              options: this.recordTabOptions(),
              selectedId: this.activeRecordPart,
              rightToLeft: this.isCalligraphyMode && this.store.transcriptionMode === 'vertical',
              isDark: this.isDark,
              reduceMotion: this.reduceMotion,
              itemWidthVp: this.compactTabItemWidthVp(),
              onSelect: (id: string) => {
                this.activeRecordPart = id as RecordTabPartId;
                if (id === 'comments') {
                  this.onOpenColophonSheet();
                }
              }
            })
          }
          .constraintSize({ minWidth: '100%' })
          .justifyContent(
            this.isCalligraphyMode && this.store.transcriptionMode === 'vertical'
              ? FlexAlign.End
              : FlexAlign.Start
          )
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      }
      .width('100%')
      .padding({
        left: Math.max(12, ART_VENN_WINDOW_INSETS.leftVp),
        right: Math.max(12, ART_VENN_WINDOW_INSETS.rightVp),
        top: 0,
        bottom: 6
      })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
    } else {
      Row({ space: 8 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.xmark'),
          label: '收起对读',
          isDark: this.isDark,
          buttonSizeVp: 36,
          iconSizeFp: 16,
          onTap: () => {
            this.store.closeSheet();
          }
        })

        if (this.canToggleVerticalInRecordSheet()) {
          this.OrientationToggleChip()
        }

        Scroll() {
          Row() {
            HdsStretchingTabStrip({
              options: this.recordTabOptions(),
              selectedId: this.activeRecordPart,
              rightToLeft: this.isCalligraphyMode && this.store.transcriptionMode === 'vertical',
              isDark: this.isDark,
              reduceMotion: this.reduceMotion,
              itemWidthVp: 58,
              onSelect: (id: string) => {
                this.activeRecordPart = id as RecordTabPartId;
                if (id === 'comments') {
                  this.onOpenColophonSheet();
                }
              }
            })
          }
          .constraintSize({ minWidth: '100%' })
          .justifyContent(FlexAlign.End)
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .layoutWeight(1)
      }
      .width('100%')
      .padding({
        left: Math.max(12, ART_VENN_WINDOW_INSETS.leftVp),
        right: Math.max(12, ART_VENN_WINDOW_INSETS.rightVp),
        top: 0,
        bottom: 6
      })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
    }
  }

  @Builder
  PairedReadingBodyScroll() {
    Scroll() {
      Column({ space: 14 }) {
        if (this.activeRecordPart === 'comments' && this.colophonStore !== undefined) {
          ColophonScrollView({
            store: this.colophonStore,
            isCalligraphyMode: this.isCalligraphyMode,
            isDark: this.isDark,
            isSignedIn: this.isSignedIn,
            reduceMotion: this.reduceMotion,
            qaShowcaseEnabled: this.qaShowcaseEnabled,
            customColumnHeightVp: this.useSideBySidePairedReading ? this.verticalReadingMaxHeightVp(356) : 0,
            resolveMediaUrl: (rawSrc: string) => this.resolveMediaUrl(rawSrc),
            onRequestSignIn: () => {
              this.onRequireSignIn();
            },
            onOpenAuthor: (authorId: string) => {
              this.store.closeSheet();
              this.onOpenAuthor(authorId);
            },
            onReportComment: (commentId: string) => {
              this.onReportComment(commentId);
            }
          })
        } else if (this.store.detail !== undefined) {
          if (this.activeRecordPart === 'transcription') {
            if (this.store.detail.transcription !== undefined && this.store.detail.transcription.length > 0) {
              if (this.store.transcriptionMode === 'vertical') {
                // Catalog `释文` uses `Paper.ruled` (double top/bottom `界栏` lines + column hairlines)
                VerticalTextView({
                  text: this.store.detail.transcription,
                  config: {
                    fontSizeFp: 20,
                    columnWidthVp: 36,
                    maxColumnHeightVp: this.verticalReadingMaxHeightVp(244),
                    glyphStepVp: 24,
                    showColumnRules: true,
                    indentTopChars: 0,
                    showRuledFrame: true
                  },
                  isDark: this.isDark
                })
              } else {
                Text(this.store.detail.transcription)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(18)
                  .lineHeight(32)
                  .fontColor(this.palette.ink)
                  .copyOption(CopyOptions.LocalDevice)
                  .width('100%')
              }
            } else {
              if (this.store.transcriptionMode === 'vertical') {
                VerticalTextView({
                  text: this.store.detail.description ?? this.store.detail.summary ?? '此碑帖暂未录入逐字释文。',
                  config: {
                    fontSizeFp: 19,
                    columnWidthVp: 35,
                    maxColumnHeightVp: this.verticalReadingMaxHeightVp(244),
                    glyphStepVp: 23,
                    showColumnRules: true,
                    indentTopChars: 0,
                    showRuledFrame: true
                  },
                  isDark: this.isDark
                })
              } else {
                Text(this.store.detail.description ?? this.store.detail.summary ?? '此碑帖暂未录入逐字释文。')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(17)
                  .lineHeight(30)
                  .fontColor(this.palette.inkSecond)
                  .width('100%')
              }
            }
            this.PullOnNextPartFooter()
          } else if (this.activeRecordPart === 'archive') {
            this.CatalogArchivePartView(this.store.detail)
            this.PullOnNextPartFooter()
          } else if (this.activeRecordPart === 'research') {
            this.CatalogResearchPartView(this.store.detail)
            this.PullOnNextPartFooter()
          } else if (this.activeRecordPart === 'sources') {
            this.CatalogSourcesPartView(this.store.detail)
          }
        } else if (this.store.publishedWork !== undefined) {
          if (this.activeRecordPart === 'transcription') {
            if (this.store.transcriptionMode === 'vertical') {
              VerticalTextView({
                text: this.store.publishedWork.text.length > 0 ? this.store.publishedWork.text : '作者未附文字札记。',
                config: {
                  fontSizeFp: 19,
                  columnWidthVp: 36,
                  maxColumnHeightVp: this.verticalReadingMaxHeightVp(244),
                  glyphStepVp: 23,
                  showColumnRules: true,
                  indentTopChars: 0,
                  showRuledFrame: false
                },
                isDark: this.isDark
              })
            } else {
              Text(this.store.publishedWork.text.length > 0 ? this.store.publishedWork.text : '作者未附文字札记。')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(18)
                .lineHeight(31)
                .fontColor(this.palette.ink)
                .copyOption(CopyOptions.LocalDevice)
                .width('100%')
            }
            this.PullOnNextPartFooter()
          } else {
            this.PublishedWorkArchivePartView(this.store.publishedWork)
          }
        }
      }
      .padding({ left: 16, right: 16, top: 12, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 16 })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('100%')
    .layoutWeight(1)
  }

  @Builder
  PairedReadingRecordSheet() {
    Column({ space: 0 }) {
      // Draggable grabber handle (tap or drag up/down toggles 52% paired-reading <-> 88% full-sheet or dismisses)
      Column() {
        Row()
          .width(38)
          .height(4.5)
          .borderRadius(2.5)
          .backgroundColor(this.palette.borderStrong)
      }
      .width('100%')
      .padding({ top: 8, bottom: 6 })
      .alignItems(HorizontalAlign.Center)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.recordSheetExpanded = !this.recordSheetExpanded;
      })
      .gesture(
        PanGesture({ direction: PanDirection.Vertical, distance: 6 })
          .onActionEnd((e: GestureEvent) => {
            if (e.offsetY < -24) {
              ArtVennHaptics.trigger('selection_tick');
              this.recordSheetExpanded = true;
            } else if (e.offsetY > 30) {
              ArtVennHaptics.trigger('selection_tick');
              if (this.recordSheetExpanded) {
                this.recordSheetExpanded = false;
              } else {
                this.store.closeSheet();
              }
            }
          })
      )

      this.PairedReadingHeaderBar(false)
      this.PairedReadingBodyScroll()
    }
    .width('100%')
    .height(this.recordSheetExpanded ? '88%' : '52%')
    .backgroundColor(this.palette.raised)
    .borderRadius({ topLeft: 22, topRight: 22 })
    .border({ width: { top: 0.8 }, color: this.palette.borderRule })
    .animation(
      this.reduceMotion
        ? { duration: 100, curve: Curve.Linear }
        : { curve: resolveSmoothSpringCurve(false) }
    )
    .transition(buildBottomSheetSlideTransition(this.reduceMotion))
  }

  @Builder
  HoverLowerControlDesk() {
    Column({ space: 0 }) {
      if (this.pairedReadingOpen) {
        Column() {
          this.PairedReadingHeaderBar(false)
        }
        .width('100%')
        .padding({ top: 12 })
        this.PairedReadingBodyScroll()
      } else {
        // Tabletop hover-mode control desk cleanly seated below the physical horizontal crease
        Column({ space: 14 }) {
          Column({ space: 6 }) {
            Row({ space: 8 }) {
              Text(this.store.detail?.title ?? this.store.publishedWork?.title ?? this.store.titleHint)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(22)
                .lineHeight(28)
                .fontColor(this.palette.ink)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .layoutWeight(1)

              if (this.store.detail !== undefined) {
                Text(this.store.detail.kind === 'inscription' ? '碑刻' : '书帖')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(11)
                  .fontColor(this.palette.seal)
                  .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                  .borderRadius(HARMONY_RADII.sealStampVp)
                  .border({ width: 0.8, color: this.palette.seal })
              }
            }
            .width('100%')

            if (this.resolvePlateSubtitle().length > 0) {
              Text(this.resolvePlateSubtitle())
                .fontSize(13)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')
            }
          }
          .width('100%')

          Row({ space: 10 }) {
            Button(this.store.detail !== undefined ? '展读释文与档案' : '展读正文与档案')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.sealWash)
              .fontColor(this.palette.seal)
              .fontSize(13)
              .height(38)
              .layoutWeight(1)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.activeRecordPart = 'transcription';
                this.store.openSheet('archive');
              })

            Button(this.isCalligraphyMode ? '展阅题跋' : '查看评论')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.grouped)
              .fontColor(this.palette.ink)
              .fontSize(13)
              .height(38)
              .layoutWeight(1)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onOpenColophonSheet();
                if (this.isCalligraphyMode && this.store.mediaList().length > 0 && !this.isHoverLayout) {
                  this.store.resetZoomAndDeepZoom();
                  this.onColophonFinalPage = true;
                  this.store.openSheet('colophon');
                  this.swiperController.changeIndex(0, !this.reduceMotion);
                } else {
                  this.activeRecordPart = 'comments';
                  this.store.openSheet('colophon');
                }
              })
          }
          .width('100%')

          Blank()

          if (!(this.onColophonFinalPage && this.colophonStore !== undefined && this.colophonStore.composerOpen)) {
            HdsActionBar({
              primaryButton: this.buildPrimaryActionButton(),
              startButtons: this.buildStartActionButtons(),
              endButtons: this.buildEndActionButtons(),
              actionBarStyle: new ActionBarStyle({
                backgroundBlurStyle: this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK,
                backgroundColor: this.highContrast ? this.safeColorMetrics(this.palette.raised) : undefined,
                isHorizontal: true
              }),
              isExpand: true,
              blurStrategy: this.highContrast ? BlurStrategy.DISABLE : BlurStrategy.ADAPTIVE
            })
          }
        }
        .width('100%')
        .layoutWeight(1)
        .padding({
          left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.leftVp),
          right: Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
          top: 12,
          bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 8
        })
        .alignItems(HorizontalAlign.Center)
      }
    }
    .width('100%')
    .layoutWeight(1)
    .clip(true)
    .backgroundColor(this.palette.raised)
    .border({ width: { top: 0.6 }, color: this.palette.borderRule })
  }

  @Builder
  CatalogArchivePartView(detail: CatalogDetail) {
    Column({ space: 12 }) {
      Text(detail.title)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(22)
        .fontColor(this.palette.ink)
        .width('100%')

      if (detail.aliases.length > 0) {
        Text(`又名：${detail.aliases.join('、')}`)
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .width('100%')
      }

      if (this.store.contentTimelineEntry !== null) {
        Row({ space: 6 }) {
          SymbolGlyph($r('sys.symbol.clock'))
            .fontSize(13)
            .fontColor([this.palette.seal])
          Text(`收录于时间轴 · ${this.store.contentTimelineEntry.title}`)
            .fontSize(13)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .flexShrink(1)
          SymbolGlyph($r('sys.symbol.chevron_right'))
            .fontSize(12)
            .fontColor([this.palette.seal])
        }
        .padding({ left: 12, right: 12, top: 7, bottom: 7 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.sealWash)
        .onClick(() => {
          if (this.store.contentTimelineEntry !== null) {
            const entryId = this.store.contentTimelineEntry.id;
            ArtVennHaptics.trigger('selection_tick');
            this.store.closeSheet();
            this.onOpenTimelineEntry(entryId);
          }
        })
      }

      if (detail.contributors.length > 0) {
        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(detail.contributors.slice(), (c: CatalogContributor) => {
            Row({ space: 4 }) {
              if (c.traditionallyAttributed) {
                Text('传')
                  .fontSize(11)
                  .fontColor(this.palette.seal)
                  .padding({ left: 4, right: 4, top: 1, bottom: 1 })
                  .borderRadius(HARMONY_RADII.sealStampVp)
                  .border({ width: 0.7, color: this.palette.seal })
              }
              Text(`${c.name}（${c.role === 'calligrapher' ? '书' : c.role === 'textAuthor' ? '撰' : '题'}）`)
                .fontSize(14)
                .fontColor(this.palette.inkSecond)
            }
            .margin({ right: 12, bottom: 6 })
          }, (c: CatalogContributor) => `${c.role}:${c.name}`)
        }
      }

      if (formatCatalogPeriodLine(detail).length > 0) {
        Text(`年代：${formatCatalogPeriodLine(detail)}`).fontSize(14).fontColor(this.palette.inkSecond)
      }
      if (detail.scriptStyle !== undefined && detail.scriptStyle.length > 0) {
        Text(`书体：${detail.scriptStyle}`).fontSize(14).fontColor(this.palette.inkSecond)
      }
      if (formatCatalogRegionLine(detail).length > 0) {
        Text(`原刻地域：${formatCatalogRegionLine(detail)}`).fontSize(14).fontColor(this.palette.inkSecond)
      }
      if (detail.currentLocation !== undefined && detail.currentLocation.length > 0) {
        Text(`现存地：${detail.currentLocation}`).fontSize(14).fontColor(this.palette.inkSecond)
      }
      if (detail.currentCustodian !== undefined && detail.currentCustodian.length > 0) {
        Text(`收藏机构：${detail.currentCustodian}`).fontSize(14).fontColor(this.palette.inkSecond)
      }
      if (detail.description !== undefined && detail.description.length > 0) {
        if (this.store.transcriptionMode === 'vertical') {
          VerticalTextView({
            text: detail.description,
            config: {
              fontSizeFp: 18,
              columnWidthVp: 34,
              maxColumnHeightVp: this.recordSheetExpanded ? 320 : 200,
              glyphStepVp: 22,
              showColumnRules: true,
              indentTopChars: 0,
              showRuledFrame: true
            },
            isDark: this.isDark
          })
        } else {
          Text(detail.description)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .lineHeight(27)
            .fontColor(this.palette.ink)
            .padding({ top: 6 })
        }
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  CatalogResearchPartView(detail: CatalogDetail) {
    Column({ space: 14 }) {
      if (this.store.transcriptionMode === 'vertical' && this.catalogResearchCombinedText(detail).length > 0) {
        VerticalTextView({
          text: this.catalogResearchCombinedText(detail),
          config: {
            fontSizeFp: 18,
            columnWidthVp: 34,
            maxColumnHeightVp: this.recordSheetExpanded ? 420 : 244,
            glyphStepVp: 22,
            showColumnRules: true,
            indentTopChars: 0,
            showRuledFrame: false
          },
          isDark: this.isDark
        })
      } else {
        if (detail.historicalContext !== undefined && detail.historicalContext.length > 0) {
          HdsSectionHeader({ title: '历史背景', isDark: this.isDark })
          Text(detail.historicalContext)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16.5)
            .lineHeight(29)
            .fontColor(this.palette.ink)
            .width('100%')
        }
        if (detail.scholarlyResearch !== undefined && detail.scholarlyResearch.length > 0) {
          HdsSectionHeader({ title: '学术研究与考辨', isDark: this.isDark })
          Text(detail.scholarlyResearch)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16.5)
            .lineHeight(29)
            .fontColor(this.palette.ink)
            .width('100%')
        }
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  @Builder
  CatalogSourcesPartView(detail: CatalogDetail) {
    Column({ space: 10 }) {
      ForEach(detail.sourceCitations.slice(), (cite: CatalogSourceCitation, idx: number) => {
        Column({ space: 6 }) {
          Text(cite.label)
            .fontSize(14.5)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.ink)
          if (cite.citation !== undefined && cite.citation.length > 0) {
            Text(cite.citation).fontSize(13).fontColor(this.palette.inkSecond)
          }
          if (cite.url !== undefined && cite.url.length > 0) {
            Row({ space: 4 }) {
              Text('查看著录原文')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
              SymbolGlyph($r('sys.symbol.arrow_up_right'))
                .fontSize(12)
                .fontColor([this.palette.seal])
            }
            .onClick(() => {
              if (cite.url !== undefined) {
                this.onOpenUrl(cite.url);
              }
            })
          }
          if (cite.appliesTo.length > 0) {
            Flex({ wrap: FlexWrap.Wrap }) {
              ForEach(cite.appliesTo.slice(), (scope: CitationScope) => {
                Text(formatCitationScopeLabel(scope))
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
                  .padding({ left: 8, right: 8, top: 3, bottom: 3 })
                  .margin({ right: 6, bottom: 4 })
                  .borderRadius(HARMONY_RADII.capsuleVp)
                  .backgroundColor(this.palette.slot)
              }, (scope: CitationScope) => `${idx}_${scope}`)
            }
          }
        }
        .width('100%')
        .padding(14)
        .borderRadius(HDS_INNER_RADIUS_VP)
        .backgroundColor(this.palette.grouped)
        .alignItems(HorizontalAlign.Start)
      }, (cite: CatalogSourceCitation, idx: number) => `cite_${idx}_${cite.label}`)
    }
    .width('100%')
  }

  @Builder
  PublishedWorkArchivePartView(work: PublishedWorkItem) {
    Column({ space: 14 }) {
      Row({ space: 8 }) {
        Text(work.authorName)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
        if (work.authorStudioName !== undefined && work.authorStudioName.length > 0) {
          ArtVennWoodenPlaque({
            studioName: work.authorStudioName,
            isDark: this.isDark,
            vertical: false,
            fontSizeFp: 11
          })
        }
        Blank()
        Text('查看主页 ›')
          .fontSize(12.5)
          .fontColor(this.palette.seal)
      }
      .width('100%')
      .onClick(() => {
        this.store.closeSheet();
        this.onOpenAuthor(work.authorId);
      })

      if (this.store.contentTimelineEntry !== null) {
        Row({ space: 6 }) {
          SymbolGlyph($r('sys.symbol.clock'))
            .fontSize(13)
            .fontColor([this.palette.seal])
          Text(`收录于时间轴 · ${this.store.contentTimelineEntry.title}`)
            .fontSize(12.5)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .flexShrink(1)
          SymbolGlyph($r('sys.symbol.chevron_right'))
            .fontSize(12)
            .fontColor([this.palette.seal])
        }
        .padding({ left: 12, right: 12, top: 6, bottom: 6 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.sealWash)
        .onClick(() => {
          if (this.store.contentTimelineEntry !== null) {
            const entryId = this.store.contentTimelineEntry.id;
            this.store.closeSheet();
            this.onOpenTimelineEntry(entryId);
          }
        })
      }

      if (work.authorship !== undefined) {
        Column({ space: 4 }) {
          Text(
            work.authorship.kind === 'original'
              ? '作品性质：原创'
              : work.authorship.kind === 'copy_practice'
                ? '作品性质：临摹习作'
                : work.authorship.kind === 'material_sharing'
                  ? '作品性质：资料分享'
                  : '作品性质：署名说明'
          )
            .fontSize(13.5)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.inkSecond)
          if (work.authorship.originalAuthor !== undefined) {
            Text(`原作者：${work.authorship.originalAuthor}`).fontSize(13).fontColor(this.palette.inkThird)
          }
          if (work.authorship.referenceTitle !== undefined) {
            Text(`原作题名：${work.authorship.referenceTitle}`).fontSize(13).fontColor(this.palette.inkThird)
          }
          if (work.authorship.sourceNote !== undefined) {
            Text(`出处：${work.authorship.sourceNote}`).fontSize(13).fontColor(this.palette.inkThird)
          }
        }
        .width('100%')
        .padding(14)
        .borderRadius(14)
        .backgroundColor(this.palette.grouped)
        .alignItems(HorizontalAlign.Start)
      }

      if (work.canEdit) {
        Column({ space: 10 }) {
          HdsSectionHeader({ title: '作者管理', isDark: this.isDark })
          Row({ space: 10 }) {
            Button('编辑作品')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.grouped)
              .fontColor(this.palette.ink)
              .height(38)
              .fontSize(13)
              .layoutWeight(1)
              .onClick(() => {
                this.store.closeSheet();
                this.onEditWork(work.id);
              })

            Button(work.visibility === 'self' ? '转为公开' : '仅自己可见')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.grouped)
              .fontColor(this.palette.ink)
              .height(38)
              .fontSize(13)
              .layoutWeight(1)
              .onClick(() => {
                const nextVis: 'public' | 'self' = work.visibility === 'self' ? 'public' : 'self';
                this.onToggleWorkVisibility(work.id, nextVis);
              })
          }
          .width('100%')

          if (this.confirmDeleteWorkId === work.id) {
            Row({ space: 10 }) {
              Button('取消')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.grouped)
                .fontColor(this.palette.ink)
                .height(38)
                .layoutWeight(1)
                .onClick(() => {
                  this.confirmDeleteWorkId = '';
                })
              Button('确认永久删除')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.seal)
                .fontColor(this.palette.onSeal)
                .height(38)
                .layoutWeight(1)
                .onClick(() => {
                  this.confirmDeleteWorkId = '';
                  this.store.closeSheet();
                  this.onDeleteWork(work.id);
                })
            }
            .width('100%')
          } else {
            Text('永久删除此作品')
              .fontSize(13)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.seal)
              .padding({ top: 4 })
              .onClick(() => {
                this.confirmDeleteWorkId = work.id;
              })
          }
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)
      }
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
  }

  build() {
    Column() {
      if (this.isHoverLayout) {
        // Explicit deterministic crease-aware Tabletop Hover Mode (`悬停态`):
        // Upper pane = unobstructed viewing stage + back bar; Crease spacer; Lower pane = control desk below hinge.
        Column({ space: 0 }) {
          Stack({ alignContent: Alignment.Top }) {
            this.MediaStage()
            if (this.store.chromeVisible) {
              this.FloatingTopBar()
            }
          }
          .id('workHoverUpperStage')
          .width('100%')
          .height(
            ART_VENN_ADAPTIVE.hoverUpperHeightVp > 0
              ? Math.max(160, ART_VENN_ADAPTIVE.hoverUpperHeightVp)
              : '46%'
          )
          .clip(true)

          Column()
            .width('100%')
            .height(ART_VENN_ADAPTIVE.hoverCreaseHeightVp > 0 ? ART_VENN_ADAPTIVE.hoverCreaseHeightVp : 24)
            .backgroundColor(this.palette.paper)

          this.HoverLowerControlDesk()
        }
        .width('100%')
        .height('100%')
      } else if (this.useSideBySidePairedReading) {
        // Unfolded Book-Fold Persistent Two-Leaf Paired Reading (`左右双页对读` — physical center hinge = book spine!):
        // Keeps MediaStage mounted in one persistent Row so opening/closing paired reading preserves exact zoom/slide state.
        Row({ space: 0 }) {
          Stack({ alignContent: Alignment.Bottom }) {
            Stack({ alignContent: Alignment.Top }) {
              this.MediaStage()
              if (this.store.chromeVisible) {
                this.FloatingTopBar()
              }
            }
            .width('100%')
            .height('100%')

            if (
              this.store.chromeVisible &&
              !(this.onColophonFinalPage && this.colophonStore !== undefined && this.colophonStore.composerOpen)
            ) {
              this.BottomTitleAndActionBar()
            }
          }
          .layoutWeight(
            this.pairedReadingOpen
              ? (
                  this.recordSheetExpanded
                    ? 40
                    : Math.round(ART_VENN_ADAPTIVE.fullScreenLeftLeafRatio * 100)
                )
              : 100
          )
          .height('100%')

          if (this.pairedReadingOpen) {
            // Book spine avoiding any vertical physical fold crease
            Column() {
              Column()
                .width(0.6)
                .height('100%')
                .backgroundColor(this.palette.borderRule)
            }
            .width(ART_VENN_ADAPTIVE.verticalSpineGapVp)
            .height('100%')
            .alignItems(HorizontalAlign.Center)
            .backgroundColor(this.palette.paper)

            Column({ space: 0 }) {
              this.PairedReadingHeaderBar(true)
              this.PairedReadingBodyScroll()
            }
            .layoutWeight(
              this.recordSheetExpanded
                ? 60
                : (100 - Math.round(ART_VENN_ADAPTIVE.fullScreenLeftLeafRatio * 100))
            )
            .height('100%')
            .backgroundColor(this.palette.raised)
            .transition(buildSideLeafSlideTransition(this.reduceMotion))
          }
        }
        .width('100%')
        .height('100%')
        .backgroundColor(this.palette.paper)
        .animation(
          this.reduceMotion
            ? { duration: 100, curve: Curve.Linear }
            : { curve: resolveSmoothSpringCurve(false) }
        )
      } else {
        // Folded Phone / Compact Undimmed 4-in-1 Paired Reading Layout (and Full-Canvas Unfolded Viewing when sheet closed)
        Stack({ alignContent: Alignment.Bottom }) {
          Column() {
            Stack({ alignContent: Alignment.Top }) {
              this.MediaStage()
              if (this.store.chromeVisible) {
                this.FloatingTopBar()
              }
            }
            .width('100%')
            .height(
              this.pairedReadingOpen
                ? (this.recordSheetExpanded ? '12%' : '48%')
                : '100%'
            )
            .animation(
              this.reduceMotion
                ? { duration: 100, curve: Curve.Linear }
                : { curve: resolveSmoothSpringCurve(false) }
            )
            Blank()
          }
          .width('100%')
          .height('100%')

          if (this.pairedReadingOpen) {
            this.PairedReadingRecordSheet()
          } else if (
            this.store.chromeVisible &&
            !(this.onColophonFinalPage && this.colophonStore !== undefined && this.colophonStore.composerOpen)
          ) {
            this.BottomTitleAndActionBar()
          }
        }
        .width('100%')
        .height('100%')
        .backgroundColor(this.palette.paper)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      const h = Number(newArea.height);
      if (Number.isFinite(w) && Number.isFinite(h) && w > 180 && h > 180) {
        if (Math.abs(w - this.rootWidthVp) >= 1 || Math.abs(h - this.rootHeightVp) >= 1) {
          this.rootWidthVp = w;
          this.rootHeightVp = h;
        }
      }
    })
  }
}
