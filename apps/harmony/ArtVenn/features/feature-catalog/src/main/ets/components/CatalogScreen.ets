import { SymbolGlyphModifier } from '@kit.ArkUI';
import {
  HdsNavigation,
  HdsNavigationTitleMode
} from '@kit.UIDesignKit';
import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HDS_CARD_RADIUS_VP,
  HDS_FLOATING_TAB_CLEARANCE_VP,
  HDS_HEADER_CLEARANCE_VP,
  HDS_INNER_RADIUS_VP,
  HarmonyPalette,
  HdsEmptyStateView,
  HdsSegmentControl,
  HdsSegmentOption,
  buildHdsTitleBarStyle,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  CalligraphySubCategory,
  CatalogMediaItem,
  CatalogSearchItem,
  CatalogSummaryItem,
  FilterDimensionBucket,
  formatSearchMatchBadge
} from '@artvenn/core-model';
import { pickRenditionForSlot } from '@artvenn/core-media';
import {
  SteleWallCell,
  SteleWallRow,
  computeSteleWallRows
} from '../layout/SteleWallLayout';
import {
  CatalogBrowseStore,
  CatalogFilterDimension,
  CatalogTabMode
} from '../state/CatalogBrowseStore';

const CATALOG_SEGMENTS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'all', label: '全部' },
  { id: 'inscription', label: '碑刻' },
  { id: 'calligraphy', label: '书帖' }
];

/**
 * Pure HarmonyOS 6 HDS Stele-Wall Catalog surface (HM05):
 * - Official `HdsNavigation` with `HdsNavigationTitleMode.FREE`,
 *   `ScrollEffectType.IMMERSIVE_GRADIENT_BLUR`, `bindToScrollable`, and circular
 *   `SymbolGlyphModifier` actions (Search, Word-Cell Filter with active badge,
 *   Stele-Wall / Two-Column toggle).
 * - Native `HdsSegmentControl` for `全部 · 碑刻 · 书帖`, whole uncropped artworks
 *   with `ArtVennArtworkPlate` fallback, `EdgeEffect.Spring`, and `HdsTabs`
 *   floating clearance.
 */
@ComponentV2
export struct CatalogScreen {
  @Param @Require store: CatalogBrowseStore;
  @Param @Require backendOrigin: string;
  @Param allowLoopbackHttp: boolean = true;
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param viewportWidthVp: number = 390;
  @Param initialScrollIndex: number = 0;
  @Param onScrollIndexChanged: (index: number) => void = () => {};
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  private readonly tabNavStack: NavPathStack = new NavPathStack();
  private readonly steleScroller: Scroller = new Scroller();
  private readonly gridScroller: Scroller = new Scroller();
  private restoredScrollOnce: boolean = false;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get steleRows(): SteleWallRow[] {
    const contentWidth = Math.max(240, this.viewportWidthVp - HARMONY_SPACING.sideMarginVp * 2);
    return computeSteleWallRows(this.store.items, contentWidth, 12, 196);
  }

  private resolveThumb(media: CatalogMediaItem | undefined, widthPx: number): string {
    if (media === undefined || media.src.length === 0) {
      return '';
    }
    const picked = pickRenditionForSlot(
      media,
      widthPx,
      'grid_card',
      false,
      this.backendOrigin,
      this.allowLoopbackHttp
    );
    return picked !== null ? picked.resolvedUrl : '';
  }

  private isFilterSelected(dim: CatalogFilterDimension, value: string): boolean {
    const f = this.store.activeFilters;
    if (dim === 'dynasty') {
      return f.dynasty.indexOf(value) >= 0;
    }
    if (dim === 'script') {
      return f.script.indexOf(value) >= 0;
    }
    if (dim === 'originalRegion') {
      return f.originalRegion.indexOf(value) >= 0;
    }
    if (dim === 'calligrapher') {
      return f.calligrapher.indexOf(value) >= 0;
    }
    return f.textAuthor.indexOf(value) >= 0;
  }

  @Builder
  SearchCapsuleBar() {
    Row({ space: 10 }) {
      Row({ space: 8 }) {
        SymbolGlyph($r('sys.symbol.magnifyingglass'))
          .fontSize(16)
          .fontColor([this.palette.inkThird])
        TextInput({ placeholder: '检索碑刻、书帖、书家或释文', text: this.store.searchInput })
          .fontSize(14)
          .fontColor(this.palette.ink)
          .placeholderColor(this.palette.inkThird)
          .backgroundColor(Color.Transparent)
          .layoutWeight(1)
          .height(36)
          .enterKeyType(EnterKeyType.Search)
          .onChange((val: string) => {
            this.store.updateSearchInput(val);
          })
          .onSubmit(() => {
            this.store.submitSearch();
          })
        if (this.store.searchInput.length > 0) {
          SymbolGlyph($r('sys.symbol.xmark_circle_fill'))
            .fontSize(16)
            .fontColor([this.palette.inkThird])
            .onClick(() => {
              this.store.updateSearchInput('');
            })
        }
      }
      .height(40)
      .layoutWeight(1)
      .padding({ left: 14, right: 12 })
      .borderRadius(20)
      .backgroundColor(this.palette.raised)

      Text('取消')
        .fontSize(14)
        .fontWeight(FontWeight.Medium)
        .fontColor(this.palette.seal)
        .padding({ left: 4, right: 4, top: 8, bottom: 8 })
        .onClick(() => {
          this.store.closeSearch();
        })
    }
    .width('100%')
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      bottom: 8
    })
  }

  @Builder
  CalligraphySubBar() {
    Row({ space: 8 }) {
      this.SubChip('all', '全部书帖')
      this.SubChip('ink', '墨迹')
      this.SubChip('rubbing', '拓本')
    }
    .width('100%')
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      bottom: 10
    })
  }

  @Builder
  SubChip(sub: CalligraphySubCategory, label: string) {
    Text(label)
      .fontSize(12)
      .fontWeight(this.store.calligraphySub === sub ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(this.store.calligraphySub === sub ? this.palette.onSeal : this.palette.inkSecond)
      .padding({ left: 12, right: 12, top: 6, bottom: 6 })
      .borderRadius(14)
      .backgroundColor(this.store.calligraphySub === sub ? this.palette.seal : this.palette.raised)
      .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.selectCalligraphySub(sub);
      })
  }

  @Builder
  FilterDimensionSection(title: string, dim: CatalogFilterDimension, bucket: FilterDimensionBucket) {
    Column({ space: 10 }) {
      Text(title)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(16)
        .fontColor(this.palette.ink)
        .width('100%')

      Flex({ wrap: FlexWrap.Wrap }) {
        ForEach(bucket.values.slice(), (val: string) => {
          Text(val)
            .fontSize(13)
            .fontColor(this.isFilterSelected(dim, val) ? this.palette.onSeal : this.palette.inkSecond)
            .padding({ left: 13, right: 13, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(16)
            .backgroundColor(this.isFilterSelected(dim, val) ? this.palette.seal : this.palette.slot)
            .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleFilterValue(dim, val);
            })
        }, (val: string) => `${dim}:${val}`)

        if (bucket.unknownCount > 0) {
          Text('未知')
            .fontSize(13)
            .fontColor(this.isFilterSelected(dim, '@unknown') ? this.palette.onSeal : this.palette.inkThird)
            .padding({ left: 13, right: 13, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(16)
            .backgroundColor(this.isFilterSelected(dim, '@unknown') ? this.palette.seal : this.palette.slot)
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleFilterValue(dim, '@unknown');
            })
        }
        if (bucket.unsuppliedCount > 0) {
          Text('未提供')
            .fontSize(13)
            .fontColor(this.isFilterSelected(dim, '@unsupplied') ? this.palette.onSeal : this.palette.inkThird)
            .padding({ left: 13, right: 13, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(16)
            .backgroundColor(this.isFilterSelected(dim, '@unsupplied') ? this.palette.seal : this.palette.slot)
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleFilterValue(dim, '@unsupplied');
            })
        }
      }
      .width('100%')
    }
    .width('100%')
    .padding(16)
    .borderRadius(HDS_CARD_RADIUS_VP)
    .backgroundColor(this.palette.raised)
  }

  @Builder
  WordCellFilterSheet() {
    Column() {
      Scroll() {
        Column({ space: 12 }) {
          if (this.store.filterOptions !== undefined) {
            this.FilterDimensionSection('朝代', 'dynasty', this.store.filterOptions.dynasty)
            this.FilterDimensionSection('书体', 'script', this.store.filterOptions.script)
            if (this.store.activeTab !== 'calligraphy') {
              this.FilterDimensionSection('地域', 'originalRegion', this.store.filterOptions.originalRegion)
            }
            this.FilterDimensionSection('书家', 'calligrapher', this.store.filterOptions.calligrapher)
            this.FilterDimensionSection('撰文', 'textAuthor', this.store.filterOptions.textAuthor)
          } else {
            Column({ space: 10 }) {
              LoadingProgress().width(24).height(24).color(this.palette.seal)
              Text('正在读取筛选项…').fontSize(13).fontColor(this.palette.inkThird)
            }
            .width('100%')
            .padding(32)
          }
        }
        .padding({ left: 16, right: 16, top: 6, bottom: 20 })
      }
      .edgeEffect(EdgeEffect.Spring)
      .layoutWeight(1)
      .width('100%')

      Row({ space: 12 }) {
        Button('重置')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
          .height(44)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
          .onClick(() => {
            this.store.clearFilters();
          })

        Button('应用筛选')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .layoutWeight(2)
          .height(44)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.filterSheetOpen = false;
            this.store.loadCatalog(true);
          })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 10, bottom: 24 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  SearchResultsPane() {
    Column() {
      if (this.store.searching) {
        Column({ space: 10 }) {
          LoadingProgress().width(24).height(24).color(this.palette.seal)
          Text('正在检索…').fontSize(13).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.searchError.length > 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.exclamationmark_circle'),
            headline: '检索暂不可用',
            body: this.store.searchError,
            primaryActionLabel: '重试',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.submitSearch();
            }
          })
        }
        .padding(20)
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.submittedQuery.length > 0 && this.store.searchResults.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.magnifyingglass'),
            headline: `未找到与「${this.store.submittedQuery}」相关的碑帖`,
            body: '试试搜索朝代、书体、书家或碑文名句。',
            isDark: this.isDark
          })
        }
        .padding(20)
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 10 }) {
          ForEach(this.store.searchResults, (hit: CatalogSearchItem) => {
            ListItem() {
              Row({ space: 12 }) {
                Column({ space: 4 }) {
                  Row({ space: 8 }) {
                    Text(hit.summary.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(17)
                      .fontColor(this.palette.ink)
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                      .layoutWeight(1)
                    Text(formatSearchMatchBadge(hit.matchKind))
                      .fontSize(11)
                      .fontColor(this.palette.seal)
                      .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                      .borderRadius(8)
                      .backgroundColor(this.palette.sealWash)
                  }
                  .width('100%')

                  if (hit.summary.periodLabel !== undefined || hit.summary.province !== undefined) {
                    Text([hit.summary.periodLabel ?? '', hit.summary.province ?? ''].filter((s: string) => s.length > 0).join(' · '))
                      .fontSize(12)
                      .fontColor(this.palette.inkThird)
                  }
                  if (hit.summary.excerpt !== undefined && hit.summary.excerpt.length > 0) {
                    Text(hit.summary.excerpt)
                      .fontSize(13)
                      .fontColor(this.palette.inkSecond)
                      .maxLines(2)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                  }
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1)

                SymbolGlyph($r('sys.symbol.chevron_right'))
                  .fontSize(14)
                  .fontColor([this.palette.inkThird])
              }
              .width('100%')
              .padding(14)
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(this.palette.raised)
              .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
              .onClick(() => {
                this.onOpenCatalog(hit.summary.id, hit.summary.title);
              })
            }
          }, (hit: CatalogSearchItem) => `sr_${hit.summary.id}`)
        }
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          bottom: HDS_FLOATING_TAB_CLEARANCE_VP
        })
        .edgeEffect(EdgeEffect.Spring)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .layoutWeight(1)
  }

  @Builder
  SteleWallTile(cell: SteleWallCell) {
    Column({ space: 6 }) {
      Stack() {
        if (this.resolveThumb(cell.item.representativeMedia, Math.round(cell.widthVp * 2)).length > 0) {
          Image(this.resolveThumb(cell.item.representativeMedia, Math.round(cell.widthVp * 2)))
            .width(cell.widthVp)
            .height(cell.heightVp)
            .objectFit(ImageFit.Contain)
            .backgroundColor(cell.item.representativeMedia?.placeholderColor ?? this.palette.mat)
        } else {
          ArtVennArtworkPlate({
            itemId: cell.item.id,
            mediaId: cell.item.representativeMedia?.id ?? '',
            title: cell.item.title,
            subtitle: cell.item.periodLabel ?? '',
            isDark: this.isDark,
            allowQaShowcase: this.qaShowcaseEnabled
          })
            .width(cell.widthVp)
            .height(cell.heightVp)
        }
      }
      .width(cell.widthVp)
      .height(cell.heightVp)
      .borderRadius(HDS_INNER_RADIUS_VP)
      .clip(true)
      .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)

      Text(cell.item.title)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(HARMONY_TYPOGRAPHY.cardTitleFp)
        .fontColor(this.palette.ink)
        .maxLines(1)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .width(cell.widthVp)

      if (cell.item.periodLabel !== undefined) {
        Text(cell.item.periodLabel)
          .fontSize(11)
          .fontColor(this.palette.inkThird)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width(cell.widthVp)
      }
    }
    .alignItems(HorizontalAlign.Start)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenCatalog(cell.item.id, cell.item.title);
    })
  }

  @Builder
  TwoColumnGrid() {
    WaterFlow({ scroller: this.gridScroller }) {
      ForEach(this.store.items, (item: CatalogSummaryItem) => {
        FlowItem() {
          Column({ space: 6 }) {
            Stack() {
              if (this.resolveThumb(item.representativeMedia, 480).length > 0) {
                Image(this.resolveThumb(item.representativeMedia, 480))
                  .width('100%')
                  .height(
                    item.representativeMedia !== undefined && item.representativeMedia.width > 0 && item.representativeMedia.height > 0
                      ? Math.round(
                        Math.max(120, Math.min(260, 170 * (item.representativeMedia.height / item.representativeMedia.width)))
                      )
                      : 180
                  )
                  .objectFit(ImageFit.Contain)
                  .backgroundColor(item.representativeMedia?.placeholderColor ?? this.palette.mat)
              } else {
                ArtVennArtworkPlate({
                  itemId: item.id,
                  mediaId: item.representativeMedia?.id ?? '',
                  title: item.title,
                  subtitle: item.periodLabel ?? '',
                  isDark: this.isDark,
                  allowQaShowcase: this.qaShowcaseEnabled
                })
                  .width('100%')
                  .height(176)
              }
            }
            .width('100%')
            .borderRadius(HDS_INNER_RADIUS_VP)
            .clip(true)

            Column({ space: 3 }) {
              Text(item.title)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(HARMONY_TYPOGRAPHY.cardTitleFp)
                .fontColor(this.palette.ink)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')

              if (item.periodLabel !== undefined) {
                Text(item.periodLabel)
                  .fontSize(11)
                  .fontColor(this.palette.inkThird)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .width('100%')
              }
            }
            .width('100%')
            .padding({ left: 4, right: 4, bottom: 4 })
          }
          .width('100%')
          .padding(8)
          .borderRadius(18)
          .backgroundColor(this.palette.raised)
          .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
          .alignItems(HorizontalAlign.Start)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenCatalog(item.id, item.title);
          })
        }
      }, (item: CatalogSummaryItem) => `tc_${item.id}`)
    }
    .columnsTemplate('1fr 1fr')
    .columnsGap(12)
    .rowsGap(12)
    .edgeEffect(EdgeEffect.Spring)
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      bottom: HDS_FLOATING_TAB_CLEARANCE_VP
    })
    .width('100%')
    .layoutWeight(1)
    .onReachEnd(() => {
      this.store.loadCatalog(false);
    })
  }

  build() {
    HdsNavigation(this.tabNavStack) {
      Column() {
        Column() {
          if (this.store.searchOpen) {
            this.SearchCapsuleBar()
          } else {
            Column({ space: 10 }) {
              HdsSegmentControl({
                options: CATALOG_SEGMENTS,
                selectedId: this.store.activeTab,
                isDark: this.isDark,
                reduceMotion: this.reduceMotion,
                onSelect: (id: string) => {
                  this.store.selectTab(id as CatalogTabMode);
                }
              })
            }
            .width('100%')
            .padding({
              left: HARMONY_SPACING.sideMarginVp,
              right: HARMONY_SPACING.sideMarginVp,
              bottom: 10
            })

            if (this.store.activeTab === 'calligraphy') {
              this.CalligraphySubBar()
            }
          }
        }
        .width('100%')
        .padding({ top: HDS_HEADER_CLEARANCE_VP })

        if (this.store.searchOpen) {
          this.SearchResultsPane()
        } else if (this.store.loading && this.store.items.length === 0) {
          Column({ space: 10 }) {
            LoadingProgress().width(28).height(28).color(this.palette.seal)
            Text('正在整列碑帖…')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(14)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else if (this.store.errorMessage.length > 0 && this.store.items.length === 0) {
          Column() {
            HdsEmptyStateView({
              symbol: $r('sys.symbol.exclamationmark_circle'),
              headline: '碑帖目录暂不可用',
              body: this.store.errorMessage,
              primaryActionLabel: '重试',
              secondaryActionLabel: this.onEnableQaShowcase !== undefined ? '载入全量模拟内容' : '',
              isDark: this.isDark,
              onPrimaryAction: () => {
                this.store.loadCatalog(true);
              },
              onSecondaryAction: () => {
                if (this.onEnableQaShowcase !== undefined) {
                  this.onEnableQaShowcase();
                }
              }
            })
          }
          .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else if (this.store.items.length === 0) {
          Column() {
            HdsEmptyStateView({
              symbol: $r('sys.symbol.book'),
              headline: this.store.activeTab === 'calligraphy' && this.store.calligraphySub === 'ink'
                ? '暂无墨迹书帖'
                : (this.store.activeTab === 'calligraphy' && this.store.calligraphySub === 'rubbing'
                  ? '暂无拓本书帖'
                  : '暂无符合条件的碑帖'),
              body: '可放宽字格筛选条件或切换门类查看。',
              primaryActionLabel: this.store.activeFilterCount() > 0 ? '清除筛选' : '',
              isDark: this.isDark,
              onPrimaryAction: () => {
                this.store.clearFilters();
                this.store.loadCatalog(true);
              }
            })
          }
          .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else if (this.store.displayMode === 'two_column') {
          this.TwoColumnGrid()
        } else {
          List({ space: 20, scroller: this.steleScroller }) {
            ForEach(this.steleRows, (row: SteleWallRow) => {
              ListItem() {
                Row({ space: 12 }) {
                  ForEach(row.cells.slice(), (cell: SteleWallCell) => {
                    this.SteleWallTile(cell)
                  }, (cell: SteleWallCell) => `sw_${cell.item.id}`)
                }
                .width('100%')
                .alignItems(VerticalAlign.Bottom)
              }
            }, (row: SteleWallRow) => `sw_row_${row.rowIndex}_${row.cells.length}`)
          }
          .padding({
            left: HARMONY_SPACING.sideMarginVp,
            right: HARMONY_SPACING.sideMarginVp,
            bottom: HDS_FLOATING_TAB_CLEARANCE_VP
          })
          .edgeEffect(EdgeEffect.Spring)
          .scrollBar(BarState.Off)
          .width('100%')
          .layoutWeight(1)
          .onAppear(() => {
            if (!this.restoredScrollOnce && this.initialScrollIndex > 0 && this.initialScrollIndex < this.steleRows.length) {
              this.restoredScrollOnce = true;
              this.steleScroller.scrollToIndex(this.initialScrollIndex, false);
            }
          })
          .onScrollIndex((first: number) => {
            this.onScrollIndexChanged(first);
          })
          .onReachEnd(() => {
            this.store.loadCatalog(false);
          })
        }
      }
      .width('100%')
      .height('100%')
    }
    .mode(NavigationMode.Stack)
    .titleMode(HdsNavigationTitleMode.FREE)
    .bindToScrollable([this.steleScroller, this.gridScroller])
    .titleBar({
      style: buildHdsTitleBarStyle(this.palette, this.isDark, this.highContrast),
      content: {
        title: {
          mainTitle: '碑帖',
          subTitle: this.store.activeFilterCount() > 0 ? `已选 ${this.store.activeFilterCount()} 项筛选` : undefined
        },
        menu: {
          value: [
            {
              content: {
                label: '搜索碑帖',
                icon: new SymbolGlyphModifier($r('sys.symbol.magnifyingglass')).fontColor([this.palette.ink]),
                action: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.searchOpen = !this.store.searchOpen;
                }
              }
            },
            {
              content: {
                label: '字格筛选',
                icon: new SymbolGlyphModifier($r('sys.symbol.slider_horizontal_2'))
                  .fontColor([this.store.activeFilterCount() > 0 ? this.palette.seal : this.palette.ink]),
                action: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.filterSheetOpen = true;
                  this.store.loadFilterOptions();
                }
              },
              badge: this.store.activeFilterCount() > 0 ? { count: this.store.activeFilterCount() } : undefined
            },
            {
              content: {
                label: this.store.displayMode === 'stele_wall' ? '双列模式' : '碑墙模式',
                icon: new SymbolGlyphModifier(
                  this.store.displayMode === 'stele_wall'
                    ? $r('sys.symbol.square_grid_2x2')
                    : $r('sys.symbol.rectangle_split_3x1')
                ).fontColor([this.palette.ink]),
                action: () => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.toggleDisplayMode();
                }
              }
            }
          ]
        }
      }
    })
    .width('100%')
    .height('100%')
    .bindSheet($$this.store.filterSheetOpen, this.WordCellFilterSheet(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: '字格筛选', subtitle: `已选 ${this.store.activeFilterCount()} / 25` },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.store.filterSheetOpen = false;
      }
    })
  }
}
