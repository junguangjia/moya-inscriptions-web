import { ColorMetrics, SymbolGlyphModifier } from '@kit.ArkUI';
import {
  ActionBarButton,
  ActionBarStyle,
  BlurStrategy,
  HdsActionBar
} from '@kit.UIDesignKit';
import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  HdsSectionHeader,
  HdsSegmentControl,
  HdsSegmentOption,
  resolveHarmonyPalette,
  resolveHdsSpringCurve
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

const TRANSCRIPTION_SEGMENTS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'vertical', label: '竖排释文' },
  { id: 'horizontal', label: '横排释文' }
];

/**
 * Pure HarmonyOS 6 HDS 4-in-1 WorkPage (`HdsActionBar` + `HdsCircularIconButton` + `ArtVennArtworkPlate`):
 * - Frameless zoomable artwork stage on `mat` ground with pinch/double-tap deep-zoom and Live Photo playback.
 * - Tap clears tools; swipe up raises `释文与档案` native `bindSheet`.
 * - Centered optical-material capsule `图 n / total` with `SymbolGlyph` chevron and native `bindMenu`.
 * - Official HarmonyOS 6 `HdsActionBar` (`BlurStrategy.ADAPTIVE`) carrying the 5 strict actions:
 *   `喜欢 · 题跋` | primary vermilion `释文` | `收藏 · 分享`.
 * - Content V1 archive rebuilt in 20 vp rounded HarmonyOS grouped cards with `HdsSegmentControl`
 *   vertical/horizontal transcription switch and foldable `FolderStack` half-fold split.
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
  @Local private modalSheetPresented: boolean = false;
  private readonly swiperController: SwiperController = new SwiperController();
  private pinchStartScale: number = 1.0;
  private panStartX: number = 0;
  private panStartY: number = 0;

  @Computed
  get activeWorkSheetOpen(): boolean {
    return this.store.sheetMode !== 'none';
  }

  @Monitor('activeWorkSheetOpen')
  onActiveWorkSheetOpenChanged(): void {
    this.modalSheetPresented = this.activeWorkSheetOpen;
  }

  aboutToAppear(): void {
    this.modalSheetPresented = this.activeWorkSheetOpen;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private jumpMenuItems(): MenuElement[] {
    const media = this.store.mediaList();
    const entries: MenuElement[] = [];
    for (let i = 0; i < media.length; i++) {
      const idx = i;
      const alt = media[i].alt.length > 0 ? media[i].alt : `第 ${i + 1} 图`;
      entries.push({
        value: `图 ${i + 1} · ${alt.slice(0, 16)}`,
        action: () => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.jumpToMedia(idx);
          this.swiperController.changeIndex(idx, true);
        }
      });
    }
    return entries;
  }

  private currentSlideCounter(): string {
    const total = this.store.mediaList().length;
    if (total === 0) {
      return this.store.detail?.title ?? this.store.titleHint;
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
      if (this.store.detail.scriptStyle !== undefined && this.store.detail.scriptStyle.length > 0) {
        parts.push(this.store.detail.scriptStyle);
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
          .fontColor([this.palette.ink]),
        accessibilityText: this.store.commentCount > 0 ? `${colophonLabel} ${this.store.commentCount}` : colophonLabel,
        onClick: () => {
          ArtVennHaptics.trigger('selection_tick');
          this.onOpenColophonSheet();
          this.store.openSheet('colophon');
        }
      })
    ];
  }

  private buildPrimaryActionButton(): ActionBarButton {
    return new ActionBarButton({
      baseIconSymbolGlyphModifier: new SymbolGlyphModifier($r('sys.symbol.doc_text'))
        .fontColor([this.palette.onSeal]),
      backgroundColor: this.safeColorMetrics(this.palette.seal),
      accessibilityText: '释文与档案',
      onClick: () => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.openSheet('archive');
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

  private buildSummaryCaption(): string {
    const parts: string[] = [];
    if (this.store.likeCount > 0) {
      parts.push(`喜欢 ${this.store.likeCount}`);
    }
    const commentWord = this.isCalligraphyMode ? '题跋' : '评论';
    if (this.store.commentCount > 0) {
      parts.push(`${commentWord} ${this.store.commentCount}`);
    }
    parts.push('上滑展读释文');
    return parts.join(' · ');
  }

  @Builder
  FloatingTopBar() {
    Row({ space: 10 }) {
      HdsCircularIconButton({
        symbol: $r('sys.symbol.chevron_left'),
        label: '返回',
        isDark: this.isDark,
        highContrast: this.highContrast,
        onTap: () => {
          this.onBack();
        }
      })

      Row() {
        if (this.store.mediaList().length > 1) {
          Row({ space: 4 }) {
            Text(this.currentSlideCounter())
              .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
              .fontSize(14)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.ink)
            SymbolGlyph($r('sys.symbol.chevron_down'))
              .fontSize(13)
              .fontColor([this.palette.inkSecond])
          }
          .height(38)
          .padding({ left: 16, right: 14 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.highContrast ? this.palette.raised : Color.Transparent)
          .backgroundBlurStyle(this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK)
          .border({ width: 0.6, color: this.palette.borderRule })
          .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
          .bindMenu(this.jumpMenuItems())
        } else {
          Text(this.store.detail?.title ?? this.store.titleHint)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .height(38)
            .padding({ left: 16, right: 16 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.highContrast ? this.palette.raised : Color.Transparent)
            .backgroundBlurStyle(this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK)
            .border({ width: 0.6, color: this.palette.borderRule })
            .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
        }
      }
      .layoutWeight(1)
      .justifyContent(FlexAlign.Center)

      HdsCircularIconButton({
        symbol: $r('sys.symbol.ellipsis_circle'),
        label: '释文与档案',
        isDark: this.isDark,
        highContrast: this.highContrast,
        onTap: () => {
          this.store.openSheet('archive');
        }
      })
    }
    .width('100%')
    .padding({ left: 16, right: 16, top: 12, bottom: 8 })
  }

  @Builder
  BottomActionBar() {
    Column({ space: 8 }) {
      if (this.store.inlineNotice.length > 0) {
        Text(this.store.inlineNotice)
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.ink)
          .padding({ left: 14, right: 14, top: 6, bottom: 6 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.highContrast ? this.palette.raised : Color.Transparent)
          .backgroundBlurStyle(this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK)
          .border({ width: 0.6, color: this.palette.borderRule })
      } else {
        Text(this.buildSummaryCaption())
          .fontSize(11)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 12, right: 12, top: 4, bottom: 4 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.highContrast ? this.palette.raised : Color.Transparent)
          .backgroundBlurStyle(this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_ULTRA_THIN)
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
    .padding({ bottom: 20 })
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
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.book_pages'),
            headline: this.store.detail?.title ?? this.store.titleHint,
            body: '此条目暂无公开图像，上滑或点击下方朱红释文按钮即可展读全文档案。',
            primaryActionLabel: '打开释文档案',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.openSheet('archive');
            }
          })
        }
        .padding(24)
      } else {
        Swiper(this.swiperController) {
          ForEach(this.store.mediaList().slice(), (media: CatalogMediaItem, mediaIdx: number) => {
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
                    mediaIdx === this.store.currentMediaIndex &&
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
                .scale({ x: this.store.zoomScale, y: this.store.zoomScale })
                .translate({ x: this.store.panOffsetX, y: this.store.panOffsetY })
                .animation({
                  duration: this.reduceMotion ? 120 : 240,
                  curve: resolveHdsSpringCurve(this.reduceMotion)
                })
              } else {
                // High-DPI museum-grade procedural calligraphy / rubbing plate for QA & offline showcase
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
                .width('92%')
                .aspectRatio(
                  media.height > 0 && media.width > 0
                    ? Math.max(0.68, Math.min(1.42, media.width / media.height))
                    : 0.85
                )
                .borderRadius(10)
                .clip(true)
                .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_SM)
                .scale({ x: this.store.zoomScale, y: this.store.zoomScale })
                .translate({ x: this.store.panOffsetX, y: this.store.panOffsetY })
                .animation({
                  duration: this.reduceMotion ? 120 : 240,
                  curve: resolveHdsSpringCurve(this.reduceMotion)
                })
              }

              // Deep-zoom tile status badge strictly on active slide
              if (
                mediaIdx === this.store.currentMediaIndex &&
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
                .backgroundColor(this.highContrast ? this.palette.raised : Color.Transparent)
                .backgroundBlurStyle(this.highContrast ? BlurStyle.NONE : BlurStyle.COMPONENT_THICK)
                .position({ x: 16, y: 112 })
              }

              // Live Photo motion toggle pill when work exposes motionSrc (`behavior-live-photo-playback`)
              if (this.resolveLiveMotionUrl(media.id).length > 0) {
                Row({ space: 4 }) {
                  SymbolGlyph(this.playingLiveMediaId === media.id ? $r('sys.symbol.eye_slash') : $r('sys.symbol.eye'))
                    .fontSize(13)
                    .fontColor([this.playingLiveMediaId === media.id ? this.palette.onSeal : this.palette.ink])
                  Text(this.playingLiveMediaId === media.id ? '实况播放中 · 停' : '实况 · 播')
                    .fontSize(12)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(this.playingLiveMediaId === media.id ? this.palette.onSeal : this.palette.ink)
                }
                .padding({ left: 12, right: 12, top: 6, bottom: 6 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(
                  this.playingLiveMediaId === media.id
                    ? this.palette.seal
                    : (this.highContrast ? this.palette.raised : Color.Transparent)
                )
                .backgroundBlurStyle(
                  this.playingLiveMediaId === media.id || this.highContrast
                    ? BlurStyle.NONE
                    : BlurStyle.COMPONENT_THICK
                )
                .position({ x: 16, y: 68 })
                .onClick(() => {
                  ArtVennHaptics.trigger('toggle_on');
                  this.playingLiveMediaId = this.playingLiveMediaId === media.id ? '' : media.id;
                })
              }
            }
            .width('100%')
            .height('100%')
          }, (media: CatalogMediaItem) => `wp_${media.id}_${this.playingLiveMediaId === media.id ? 'live' : 'still'}`)
        }
        .index(this.store.currentMediaIndex)
        .direction(Direction.Rtl)
        .loop(false)
        .indicator(false)
        .disableSwipe(this.store.zoomScale > 1.05)
        .width('100%')
        .height('100%')
        .onChange((idx: number) => {
          this.playingLiveMediaId = '';
          ArtVennHaptics.trigger('selection_tick');
          this.store.jumpToMedia(idx);
        })
      }
    }
    .id('workStage')
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.mat)
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      const h = Number(newArea.height);
      if (Number.isFinite(w) && Number.isFinite(h) && w > 0 && h > 0) {
        this.store.updateStageMetrics(w, h);
      }
    })
    .gesture(
      GestureGroup(
        GestureMode.Exclusive,
        TapGesture({ count: 2 }).onAction(() => {
          this.store.toggleDoubleTapZoom();
        }),
        TapGesture({ count: 1 }).onAction(() => {
          this.store.toggleChrome();
        }),
        PinchGesture()
          .onActionStart(() => {
            this.pinchStartScale = this.store.zoomScale;
          })
          .onActionUpdate((event: GestureEvent) => {
            this.store.updateZoomScale(this.pinchStartScale * event.scale);
          }),
        PanGesture({
          direction: this.store.zoomScale > 1.05 ? PanDirection.All : PanDirection.Vertical,
          distance: 12
        })
          .onActionStart(() => {
            this.panStartX = this.store.panOffsetX;
            this.panStartY = this.store.panOffsetY;
          })
          .onActionUpdate((event: GestureEvent) => {
            if (this.store.zoomScale > 1.05) {
              this.store.updatePanOffset(this.panStartX + event.offsetX, this.panStartY + event.offsetY);
            }
          })
          .onActionEnd((event: GestureEvent) => {
            if (this.store.zoomScale <= 1.05 && event.offsetY < -36) {
              ArtVennHaptics.trigger('selection_tick');
              this.store.openSheet('archive');
            }
          })
      )
    )
  }

  @Builder
  ArchiveContentBody(detail: CatalogDetail) {
    Scroll() {
      Column({ space: 16 }) {
        // 1. 题要卡片
        Column({ space: 8 }) {
          Text(detail.title)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.workTitleFp)
            .fontColor(this.palette.ink)
          if (detail.aliases.length > 0) {
            Text(`又名：${detail.aliases.join('、')}`)
              .fontSize(13)
              .fontColor(this.palette.inkThird)
          }
          if (this.store.contentTimelineEntry !== null) {
            Row({ space: 6 }) {
              SymbolGlyph($r('sys.symbol.clock'))
                .fontSize(13)
                .fontColor([this.palette.seal])
              Text(`收录于时间轴 · ${this.store.contentTimelineEntry.title}`)
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
              SymbolGlyph($r('sys.symbol.chevron_right'))
                .fontSize(12)
                .fontColor([this.palette.seal])
            }
            .padding({ left: 12, right: 12, top: 6, bottom: 6 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.sealWash)
            .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
            .onClick(() => {
              if (this.store.contentTimelineEntry !== null) {
                const entryId = this.store.contentTimelineEntry.id;
                ArtVennHaptics.trigger('selection_tick');
                this.store.closeSheet();
                this.onOpenTimelineEntry(entryId);
              }
            })
          }
        }
        .width('100%')
        .padding(18)
        .borderRadius(HDS_CARD_RADIUS_VP)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.5, color: this.palette.borderRule })
        .alignItems(HorizontalAlign.Start)

        // 2. 基本资料 (with `传` badge and auto-deduped periodLabel)
        Column({ space: 10 }) {
          HdsSectionHeader({ title: '基本资料', isDark: this.isDark })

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
            Text(`年代：${formatCatalogPeriodLine(detail)}`)
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
          }
          if (detail.scriptStyle !== undefined && detail.scriptStyle.length > 0) {
            Text(`书体：${detail.scriptStyle}`)
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
          }
          if (formatCatalogRegionLine(detail).length > 0) {
            Text(`地域：${formatCatalogRegionLine(detail)}`)
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
          }
          if (detail.currentLocation !== undefined && detail.currentLocation.length > 0) {
            Text(`现存：${detail.currentLocation}`)
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
          }
          if (detail.currentCustodian !== undefined && detail.currentCustodian.length > 0) {
            Text(`现藏：${detail.currentCustodian}`)
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
          }
        }
        .width('100%')
        .padding(18)
        .borderRadius(HDS_CARD_RADIUS_VP)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.5, color: this.palette.borderRule })
        .alignItems(HorizontalAlign.Start)

        // 3. 简介
        if (
          (detail.description !== undefined && detail.description.length > 0) ||
          (detail.summary !== undefined && detail.summary.length > 0)
        ) {
          Column({ space: 8 }) {
            HdsSectionHeader({ title: '简介', isDark: this.isDark })
            if (detail.description !== undefined && detail.description.length > 0) {
              Text(detail.description)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.bodyFp)
                .lineHeight(28)
                .fontColor(this.palette.inkSecond)
            } else if (detail.summary !== undefined && detail.summary.length > 0) {
              Text(detail.summary)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.bodyFp)
                .lineHeight(28)
                .fontColor(this.palette.inkSecond)
            }
          }
          .width('100%')
          .padding(18)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
          .alignItems(HorizontalAlign.Start)
        }

        // 4. 释文 (vertical classical engine <-> horizontal HdsSegmentControl switch)
        if (detail.transcription !== undefined && detail.transcription.length > 0) {
          Column({ space: 12 }) {
            HdsSectionHeader({ title: '释文', isDark: this.isDark })

            HdsSegmentControl({
              options: TRANSCRIPTION_SEGMENTS,
              selectedId: this.store.transcriptionMode,
              isDark: this.isDark,
              reduceMotion: this.reduceMotion,
              onSelect: (id: string) => {
                if ((id === 'vertical' || id === 'horizontal') && id !== this.store.transcriptionMode) {
                  this.store.toggleTranscriptionOrientation();
                }
              }
            })

            if (this.store.transcriptionMode === 'vertical') {
              VerticalTextView({
                text: detail.transcription,
                config: DEFAULT_TRANSCRIPTION_VERTICAL_CONFIG,
                isDark: this.isDark
              })
            } else {
              Text(detail.transcription)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(17)
                .lineHeight(30)
                .fontColor(this.palette.ink)
                .width('100%')
            }
          }
          .width('100%')
          .padding(18)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
          .alignItems(HorizontalAlign.Start)
        }

        // 5. 历史背景
        if (detail.historicalContext !== undefined && detail.historicalContext.length > 0) {
          Column({ space: 8 }) {
            HdsSectionHeader({ title: '历史背景', isDark: this.isDark })
            Text(detail.historicalContext)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .lineHeight(26)
              .fontColor(this.palette.inkSecond)
          }
          .width('100%')
          .padding(18)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
          .alignItems(HorizontalAlign.Start)
        }

        // 6. 学术研究
        if (detail.scholarlyResearch !== undefined && detail.scholarlyResearch.length > 0) {
          Column({ space: 8 }) {
            HdsSectionHeader({ title: '学术研究', isDark: this.isDark })
            Text(detail.scholarlyResearch)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .lineHeight(26)
              .fontColor(this.palette.inkSecond)
          }
          .width('100%')
          .padding(18)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
          .alignItems(HorizontalAlign.Start)
        }

        // 7. 资料来源 (5 scope badges)
        if (detail.sourceCitations.length > 0) {
          Column({ space: 12 }) {
            HdsSectionHeader({ title: '资料来源', isDark: this.isDark })
            ForEach(detail.sourceCitations.slice(), (cite: CatalogSourceCitation, idx: number) => {
              Column({ space: 6 }) {
                Text(cite.label)
                  .fontSize(14)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.ink)
                if (cite.citation !== undefined && cite.citation.length > 0) {
                  Text(cite.citation)
                    .fontSize(13)
                    .fontColor(this.palette.inkThird)
                }
                if (cite.url !== undefined && cite.url.length > 0) {
                  Row({ space: 4 }) {
                    Text('查看来源链接')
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
              .padding(12)
              .borderRadius(HDS_INNER_RADIUS_VP)
              .backgroundColor(this.palette.grouped)
              .alignItems(HorizontalAlign.Start)
            }, (cite: CatalogSourceCitation, idx: number) => `cite_${idx}_${cite.label}`)
          }
          .width('100%')
          .padding(18)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
          .alignItems(HorizontalAlign.Start)
        }
      }
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 12,
        bottom: 40
      })
    }
    .edgeEffect(EdgeEffect.Spring)
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Off)
  }

  @Builder
  PublishedWorkArchiveBody(work: PublishedWorkItem) {
    Scroll() {
      Column({ space: 16 }) {
        Column({ space: 10 }) {
          Text(work.title.length > 0 ? work.title : '无题作品')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.workTitleFp)
            .fontColor(this.palette.ink)
            .width('100%')

          if (this.store.contentTimelineEntry !== null) {
            Row({ space: 6 }) {
              SymbolGlyph($r('sys.symbol.clock'))
                .fontSize(13)
                .fontColor([this.palette.seal])
              Text(`收录于时间轴 · ${this.store.contentTimelineEntry.title}`)
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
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
                ArtVennHaptics.trigger('selection_tick');
                this.store.closeSheet();
                this.onOpenTimelineEntry(entryId);
              }
            })
          }

          Row({ space: 8 }) {
            Text(work.authorName)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .fontColor(this.palette.ink)
            if (work.authorStudioName !== undefined && work.authorStudioName.length > 0) {
              Text(work.authorStudioName)
                .fontSize(11)
                .fontColor(this.palette.seal)
                .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                .borderRadius(HARMONY_RADII.sealStampVp)
                .border({ width: 0.6, color: this.palette.seal })
            }
            Blank()
            Row({ space: 2 }) {
              Text('查看主页')
                .fontSize(12)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
              SymbolGlyph($r('sys.symbol.chevron_right'))
                .fontSize(12)
                .fontColor([this.palette.seal])
            }
          }
          .width('100%')
          .padding({ top: 6 })
          .onClick(() => {
            this.store.closeSheet();
            this.onOpenAuthor(work.authorId);
          })
        }
        .width('100%')
        .padding(18)
        .borderRadius(HDS_CARD_RADIUS_VP)
        .backgroundColor(this.palette.raised)
        .border({ width: 0.5, color: this.palette.borderRule })
        .alignItems(HorizontalAlign.Start)

        if (work.authorship !== undefined || work.text.length > 0) {
          Column({ space: 10 }) {
            if (work.authorship !== undefined) {
              Column({ space: 4 }) {
                Text(
                  work.authorship.kind === 'original'
                    ? '创作方式：原创'
                    : work.authorship.kind === 'copy_practice'
                      ? '创作方式：临摹 / 习作'
                      : work.authorship.kind === 'material_sharing'
                        ? '创作方式：资料分享'
                        : '创作方式：署名说明'
                )
                  .fontSize(13)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.inkSecond)
                if (work.authorship.originalAuthor !== undefined) {
                  Text(`原作者：${work.authorship.originalAuthor}`).fontSize(13).fontColor(this.palette.inkThird)
                }
                if (work.authorship.referenceTitle !== undefined) {
                  Text(`参考碑帖：${work.authorship.referenceTitle}`).fontSize(13).fontColor(this.palette.inkThird)
                }
                if (work.authorship.sourceNote !== undefined) {
                  Text(work.authorship.sourceNote).fontSize(13).fontColor(this.palette.inkThird)
                }
              }
              .width('100%')
              .alignItems(HorizontalAlign.Start)
            }

            if (work.text.length > 0) {
              Text(work.text)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.bodyFp)
                .lineHeight(28)
                .fontColor(this.palette.ink)
                .width('100%')
            }
          }
          .width('100%')
          .padding(18)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
          .alignItems(HorizontalAlign.Start)
        }

        if (work.canEdit) {
          Column({ space: 12 }) {
            HdsSectionHeader({ title: '作者管理', isDark: this.isDark })
            Row({ space: 10 }) {
              Button('编辑作品')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.ink)
                .height(40)
                .fontSize(13)
                .layoutWeight(1)
                .onClick(() => {
                  this.store.closeSheet();
                  this.onEditWork(work.id);
                })

              Button(work.visibility === 'self' ? '转为公开' : '仅自己可见')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
                .fontColor(this.palette.ink)
                .height(40)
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
                  .backgroundColor(this.palette.slot)
                  .fontColor(this.palette.ink)
                  .height(40)
                  .layoutWeight(1)
                  .onClick(() => {
                    this.confirmDeleteWorkId = '';
                  })
                Button('确认永久删除')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.seal)
                  .fontColor(this.palette.onSeal)
                  .height(40)
                  .layoutWeight(1)
                  .onClick(() => {
                    this.confirmDeleteWorkId = '';
                    this.store.closeSheet();
                    this.onDeleteWork(work.id);
                  })
              }
              .width('100%')
            } else {
              Row({ space: 6 }) {
                SymbolGlyph($r('sys.symbol.trash'))
                  .fontSize(14)
                  .fontColor([this.palette.seal])
                Text('永久删除此作品')
                  .fontSize(13)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.seal)
              }
              .padding({ top: 4, bottom: 4 })
              .onClick(() => {
                this.confirmDeleteWorkId = work.id;
              })
            }
          }
          .width('100%')
          .padding(18)
          .borderRadius(HDS_CARD_RADIUS_VP)
          .backgroundColor(this.palette.raised)
          .border({ width: 0.5, color: this.palette.borderRule })
          .alignItems(HorizontalAlign.Start)
        }
      }
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 12,
        bottom: 40
      })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('100%')
    .height('100%')
  }

  @Builder
  WorkSheetContent() {
    Column() {
      if (this.store.sheetMode === 'colophon') {
        if (this.colophonStore !== undefined) {
          Scroll() {
            ColophonScrollView({
              store: this.colophonStore,
              isCalligraphyMode: this.isCalligraphyMode,
              isDark: this.isDark,
              isSignedIn: this.isSignedIn,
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
          }
          .edgeEffect(EdgeEffect.Spring)
          .width('100%')
          .height('100%')
        } else {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.ellipsis_message'),
            headline: this.isCalligraphyMode ? '题 跋' : '评 论',
            body: '暂未连接题跋服务。',
            isDark: this.isDark
          })
        }
      } else if (this.store.detail !== undefined) {
        this.ArchiveContentBody(this.store.detail)
      } else if (this.store.publishedWork !== undefined) {
        this.PublishedWorkArchiveBody(this.store.publishedWork)
      } else {
        HdsEmptyStateView({
          symbol: $r('sys.symbol.doc_plaintext'),
          headline: '暂无档案内容',
          body: '该条目尚未补充公开释文或著录。',
          isDark: this.isDark
        })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  build() {
    if (this.isHalfFolded && this.store.detail !== undefined) {
      FolderStack({ upperItems: ['workStage'] }) {
        this.MediaStage()
        Column() {
          this.ArchiveContentBody(this.store.detail)
        }
        .width('100%')
        .height('100%')
        .backgroundColor(this.palette.paper)
      }
      .enableAnimation(!this.reduceMotion)
      .width('100%')
      .height('100%')
    } else {
      Stack({ alignContent: Alignment.Center }) {
        this.MediaStage()

        if (this.store.chromeVisible) {
          Column() {
            this.FloatingTopBar()
            Blank()
            this.BottomActionBar()
          }
          .width('100%')
          .height('100%')
          .hitTestBehavior(HitTestMode.Transparent)
        }
      }
      .width('100%')
      .height('100%')
      .backgroundColor(this.palette.mat)
      .bindSheet($$this.modalSheetPresented, this.WorkSheetContent(), {
        detents: [SheetSize.MEDIUM, SheetSize.LARGE],
        title: {
          title: this.store.sheetMode === 'colophon'
            ? (this.isCalligraphyMode ? '题跋' : '评论')
            : (this.store.detail?.title ?? this.store.publishedWork?.title ?? '释文与档案')
        },
        backgroundColor: this.palette.paper,
        dragBar: true,
        onDisappear: () => {
          if (!this.modalSheetPresented) {
            this.store.closeSheet();
          }
        }
      })
    }
  }
}
