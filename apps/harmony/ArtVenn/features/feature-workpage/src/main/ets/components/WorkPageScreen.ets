import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
  resolveGlassSurface,
  resolveHarmonyPalette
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

/**
 * 4-in-1 WorkPage (HD2 & HM06):
 * - Frameless square artwork on `mat` ground with pinch/double-tap zoom.
 * - Tap clears tools; swipe up raises `释文/档案` bindSheet.
 * - Centered `图 n / total ▾` jump menu via native `bindMenu`.
 * - Strict 5-action bottom bar: `喜欢 · 题跋 · 收藏 | 释文 | 分享`.
 * - Content V1 archive (with `传` badge, auto-deduped period, vertical/horizontal
 *   transcription toggle, zero upload button inside Catalog Detail).
 * - Foldable half-fold hover posture splits stage upper / archive lower via `FolderStack`.
 */
@ComponentV2
export struct WorkPageScreen {
  @Param @Require store: WorkPageStateStore;
  @Param colophonStore: ColophonStore | undefined = undefined;
  @Param isCalligraphyMode: boolean = true;
  @Param isSignedIn: boolean = false;
  @Param isDark: boolean = false;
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
  private pinchStartScale: number = 1.0;
  private panStartX: number = 0;
  private panStartY: number = 0;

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

  private currentSlideLabel(): string {
    const total = this.store.mediaList().length;
    if (total === 0) {
      return this.store.detail?.title ?? this.store.titleHint;
    }
    return `图 ${this.store.currentMediaIndex + 1} / ${total} ▾`;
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

  @Builder
  FloatingTopBar() {
    Row() {
      Text('←')
        .fontSize(20)
        .fontColor(this.palette.ink)
        .width(44)
        .height(44)
        .textAlign(TextAlign.Center)
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(resolveGlassSurface('regular', {
          isDark: this.isDark,
          highContrastEnabled: false,
          reducedTransparency: false,
          lowRamDevice: false,
          glassBlurAllowed: true
        }).backgroundColor)
        .opacity(0.92)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.onBack();
        })

      Row() {
        if (this.store.mediaList().length > 1) {
          Text(this.currentSlideLabel())
            .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.ink)
            .padding({ left: 14, right: 14, top: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.raised)
            .opacity(0.92)
            .bindMenu(this.jumpMenuItems())
        } else {
          Text(this.store.detail?.title ?? this.store.titleHint)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .fontColor(this.palette.ink)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .padding({ left: 12, right: 12, top: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.raised)
            .opacity(0.92)
        }
      }
      .layoutWeight(1)
      .justifyContent(FlexAlign.Center)

      Text('⋯')
        .fontSize(20)
        .fontColor(this.palette.ink)
        .width(44)
        .height(44)
        .textAlign(TextAlign.Center)
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.raised)
        .opacity(0.92)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.openSheet('archive');
        })
    }
    .width('100%')
    .padding({ left: 14, right: 14, top: 10, bottom: 8 })
  }

  @Builder
  BottomActionBar() {
    Column({ space: 6 }) {
      if (this.store.inlineNotice.length > 0) {
        Text(this.store.inlineNotice)
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 12, right: 12, top: 4, bottom: 4 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.raised)
      }

      // Strict HD2 bottom bar order: 喜欢 · 题跋 · 收藏 | 释文 | 分享
      Row() {
        Row({ space: 18 }) {
          Text(this.store.likeCount > 0 ? `喜欢 ${this.store.likeCount}` : '喜欢')
            .fontSize(14)
            .fontWeight(this.store.liked ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.liked ? this.palette.seal : this.palette.ink)
            .padding({ top: 10, bottom: 10 })
            .onClick(async () => {
              ArtVennHaptics.trigger('toggle_on');
              const ok = await this.store.toggleLike();
              if (!ok && this.store.inlineNotice === '登录后可以喜欢内容') {
                this.onRequireSignIn();
              }
            })

          Text(
            this.isCalligraphyMode
              ? (this.store.commentCount > 0 ? `题跋 ${this.store.commentCount}` : '题跋')
              : (this.store.commentCount > 0 ? `评论 ${this.store.commentCount}` : '评论')
          )
            .fontSize(14)
            .fontColor(this.palette.ink)
            .padding({ top: 10, bottom: 10 })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.onOpenColophonSheet();
              this.store.openSheet('colophon');
            })

          Text(this.store.favorited ? '已藏' : '收藏')
            .fontSize(14)
            .fontWeight(this.store.favorited ? FontWeight.Medium : FontWeight.Normal)
            .fontColor(this.store.favorited ? this.palette.seal : this.palette.ink)
            .padding({ top: 10, bottom: 10 })
            .onClick(async () => {
              ArtVennHaptics.trigger('toggle_on');
              await this.store.toggleFavorite();
            })
        }

        Divider().vertical(true).height(18).color(this.palette.borderRule).margin({ left: 14, right: 14 })

        Text('释文')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .fontColor(this.palette.seal)
          .padding({ left: 10, right: 10, top: 8, bottom: 8 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.sealWash)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.openSheet('archive');
          })

        Divider().vertical(true).height(18).color(this.palette.borderRule).margin({ left: 14, right: 14 })

        Text('分享')
          .fontSize(14)
          .fontColor(this.palette.ink)
          .padding({ top: 10, bottom: 10 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onShare(this.store.detail?.title ?? this.store.titleHint, this.store.catalogId);
          })
      }
      .padding({ left: 18, right: 18, top: 4, bottom: 4 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.6, color: this.palette.borderRule })
    }
    .padding({ bottom: 18 })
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
        Column({ space: 12 }) {
          Text(this.store.errorMessage).fontSize(14).fontColor(this.palette.inkSecond)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(40)
            .onClick(() => {
              if (this.store.targetType === 'work') {
                this.store.openWork(this.store.catalogId, this.store.titleHint);
              } else {
                this.store.openCatalog(this.store.catalogId, this.store.titleHint);
              }
            })
        }
        .padding(32)
      } else if (this.store.mediaList().length === 0) {
        Column({ space: 10 }) {
          Text(this.store.detail?.title ?? this.store.titleHint)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(HARMONY_TYPOGRAPHY.workTitleFp)
            .fontColor(this.palette.ink)
            .textAlign(TextAlign.Center)
          Text('此条目暂无公开图像，上滑或点击下方「释文」查看档案。')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .textAlign(TextAlign.Center)
        }
        .padding(32)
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

                  // Bounded 1024 px Deep-Zoom tile overlay strictly on active slide aligned 1:1 with ImageFit.Contain box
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
                .animation({ duration: 220, curve: Curve.FastOutSlowIn })
              } else {
                Column({ space: 10 }) {
                  Text(media.alt.length > 0 ? media.alt : (this.store.detail?.title ?? ''))
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(20)
                    .fontColor(this.palette.inkSecond)
                    .textAlign(TextAlign.Center)
                  Text(`${media.width} × ${media.height} · ${this.store.zoomScale.toFixed(1)}×`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                }
                .width('90%')
                .height('64%')
                .justifyContent(FlexAlign.Center)
                .backgroundColor(media.placeholderColor ?? this.palette.grouped)
                .scale({ x: this.store.zoomScale, y: this.store.zoomScale })
                .translate({ x: this.store.panOffsetX, y: this.store.panOffsetY })
              }

              // Deep-zoom tile status badge strictly on active slide
              if (
                mediaIdx === this.store.currentMediaIndex &&
                this.store.deepZoomActive &&
                this.store.visibleZoomTiles.length > 0
              ) {
                Text(`高清瓦片 · ${this.store.zoomScale.toFixed(1)}×`)
                  .fontSize(11)
                  .fontColor(this.palette.inkSecond)
                  .padding({ left: 8, right: 8, top: 4, bottom: 4 })
                  .borderRadius(HARMONY_RADII.capsuleVp)
                  .backgroundColor(this.palette.raised)
                  .opacity(0.88)
                  .position({ x: 16, y: 118 })
              }

              // Live Photo motion toggle pill when work exposes motionSrc (`behavior-live-photo-playback`)
              if (this.resolveLiveMotionUrl(media.id).length > 0) {
                Text(this.playingLiveMediaId === media.id ? '实况播放中 · 停' : '实况 · 播')
                  .fontSize(12)
                  .fontColor(this.playingLiveMediaId === media.id ? this.palette.onSeal : this.palette.ink)
                  .padding({ left: 10, right: 10, top: 5, bottom: 5 })
                  .borderRadius(HARMONY_RADII.capsuleVp)
                  .backgroundColor(this.playingLiveMediaId === media.id ? this.palette.seal : this.palette.raised)
                  .position({ x: 16, y: 76 })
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
        PanGesture({ direction: PanDirection.All, distance: 12 })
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
      Column({ space: 20 }) {
        // 1. 题要
        Column({ space: 6 }) {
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
              Text(`收录于时间轴 · ${this.store.contentTimelineEntry.title}`)
                .fontSize(12)
                .fontColor(this.palette.seal)
              Text('→').fontSize(12).fontColor(this.palette.seal)
            }
            .padding({ left: 10, right: 10, top: 5, bottom: 5 })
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
        }
        .width('100%')
        .alignItems(HorizontalAlign.Start)

        // 2. 基本资料 (with `传` badge and auto-deduped periodLabel)
        Column({ space: 8 }) {
          Text('基本资料')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(17)
            .fontColor(this.palette.ink)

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
        .alignItems(HorizontalAlign.Start)
        .padding({ bottom: 12 })
        .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

        // 3. 简介 (Constitution §5: description is primary 简介; fallback to summary when description absent)
        if (
          (detail.description !== undefined && detail.description.length > 0) ||
          (detail.summary !== undefined && detail.summary.length > 0)
        ) {
          Column({ space: 8 }) {
            Text('简介')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.palette.ink)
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
          .alignItems(HorizontalAlign.Start)
        }

        // 4. 释文 (vertical classical engine <-> horizontal switch)
        if (detail.transcription !== undefined && detail.transcription.length > 0) {
          Column({ space: 10 }) {
            Row() {
              Text('释文')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(17)
                .fontColor(this.palette.ink)
                .layoutWeight(1)
              Text(this.store.transcriptionMode === 'vertical' ? '切横排' : '切竖排')
                .fontSize(12)
                .fontColor(this.palette.seal)
                .padding({ left: 10, right: 10, top: 4, bottom: 4 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.palette.sealWash)
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.toggleTranscriptionOrientation();
                })
            }
            .width('100%')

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
          .alignItems(HorizontalAlign.Start)
        }

        // 5. 历史背景
        if (detail.historicalContext !== undefined && detail.historicalContext.length > 0) {
          Column({ space: 8 }) {
            Text('历史背景')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.palette.ink)
            Text(detail.historicalContext)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .lineHeight(26)
              .fontColor(this.palette.inkSecond)
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
        }

        // 6. 学术研究
        if (detail.scholarlyResearch !== undefined && detail.scholarlyResearch.length > 0) {
          Column({ space: 8 }) {
            Text('学术研究')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.palette.ink)
            Text(detail.scholarlyResearch)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .lineHeight(26)
              .fontColor(this.palette.inkSecond)
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
        }

        // 7. 资料来源 (5 scope badges)
        if (detail.sourceCitations.length > 0) {
          Column({ space: 10 }) {
            Text('资料来源')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.palette.ink)
            ForEach(detail.sourceCitations.slice(), (cite: CatalogSourceCitation, idx: number) => {
              Column({ space: 4 }) {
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
                  Text('查看来源链接 ↗')
                    .fontSize(12)
                    .fontColor(this.palette.seal)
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
                        .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                        .margin({ right: 6, bottom: 4 })
                        .borderRadius(4)
                        .backgroundColor(this.palette.slot)
                    }, (scope: CitationScope) => `${idx}_${scope}`)
                  }
                }
              }
              .width('100%')
              .alignItems(HorizontalAlign.Start)
            }, (cite: CatalogSourceCitation, idx: number) => `cite_${idx}_${cite.label}`)
          }
          .width('100%')
          .alignItems(HorizontalAlign.Start)
        }
      }
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 12,
        bottom: 36
      })
    }
    .width('100%')
    .height('100%')
    .scrollBar(BarState.Auto)
  }

  @Builder
  PublishedWorkArchiveBody(work: PublishedWorkItem) {
    Scroll() {
      Column({ space: 18 }) {
        Text(work.title.length > 0 ? work.title : '无题作品')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(HARMONY_TYPOGRAPHY.workTitleFp)
          .fontColor(this.palette.ink)
          .width('100%')

        if (this.store.contentTimelineEntry !== null) {
          Row({ space: 6 }) {
            Text(`收录于时间轴 · ${this.store.contentTimelineEntry.title}`)
              .fontSize(12)
              .fontColor(this.palette.seal)
            Text('→').fontSize(12).fontColor(this.palette.seal)
          }
          .padding({ left: 10, right: 10, top: 5, bottom: 5 })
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
          Text('查看主页 →')
            .fontSize(12)
            .fontColor(this.palette.seal)
        }
        .width('100%')
        .padding({ top: 6, bottom: 10 })
        .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
        .onClick(() => {
          this.store.closeSheet();
          this.onOpenAuthor(work.authorId);
        })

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

        // Authored work management (H4 `behavior-work-edit-and-visibility`, `behavior-work-delete`)
        if (work.canEdit) {
          Column({ space: 10 }) {
            Divider().color(this.palette.borderRule)
            Text('作者管理').fontSize(13).fontColor(this.palette.inkSecond).width('100%')
            Row({ space: 10 }) {
              Button('编辑作品')
                .type(ButtonType.Capsule)
                .backgroundColor(this.palette.slot)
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
                .backgroundColor(this.palette.slot)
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
                  .backgroundColor(this.palette.slot)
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
                .fontColor(this.palette.seal)
                .padding({ top: 4, bottom: 4 })
                .onClick(() => {
                  this.confirmDeleteWorkId = work.id;
                })
            }
          }
          .width('100%')
        }
      }
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 12, bottom: 36 })
    }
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
          .width('100%')
          .height('100%')
        } else {
          Column({ space: 12 }) {
            Text(this.isCalligraphyMode ? '题 跋' : '评 论')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(22)
              .fontColor(this.palette.ink)
            Text('暂未连接题跋服务。')
              .fontSize(14)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')
          .height('100%')
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
        }
      } else if (this.store.detail !== undefined) {
        this.ArchiveContentBody(this.store.detail)
      } else if (this.store.publishedWork !== undefined) {
        this.PublishedWorkArchiveBody(this.store.publishedWork)
      } else {
        Column() {
          Text('暂无档案内容').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  build() {
    if (this.isHalfFolded && this.store.detail !== undefined) {
      // Foldable half-fold hover posture: stage upper half, live archive lower half (HM02).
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
