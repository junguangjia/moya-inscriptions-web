import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  HdsSegmentOption,
  HdsStretchingTabStrip,
  formatProvinceStageBadge,
  resolveHarmonyPalette,
  resolveSmoothSpringCurve
} from '@artvenn/design-system';
import {
  CalligraphySubCategory,
  CatalogActiveFilters,
  CatalogMediaItem,
  CatalogSearchItem,
  CatalogSummaryItem,
  EMPTY_ACTIVE_FILTERS,
  FilterDimensionBucket,
  MAX_ACTIVE_FILTER_SELECTIONS,
  countActiveFilterSelections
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

const CATALOG_TABS: ReadonlyArray<HdsSegmentOption> = [
  { id: 'inscription', label: '碑刻', symbol: $r('sys.symbol.doc_plaintext') },
  { id: 'calligraphy', label: '书帖', symbol: $r('sys.symbol.paintbrush') }
];

/**
 * Pure HarmonyOS 6 HDS Stele-Wall (`碑墙`) Catalog surface (HM05 / ArtVenn v0.3):
 * - Lookahead-5 justified `WallPlan` standing 100% uncropped steles, rubbings, and handscrolls
 *   side-by-side directly on `Color.paper` (`12vp` rounded artwork, top-right `ProvinceBadge`,
 *   quiet Song caption below — zero boxed card frames).
 * - Leading `HdsStretchingTabStrip` (`碑刻 · 书帖`) synced 1:1 with a native 2-page horizontal
 *   `Swiper` so users swipe smoothly between `碑刻` and `书帖` with stretching 3vp vermilion mark.
 * - Clean One-Page Word-Cell Filter (`字格筛选`: `10vp` `ChoiceWord` cells on `Color.paper`,
 *   `Color.grouped` unselected -> solid `Color.seal` selected, conditional `重置`).
 * - Clean title-bar Search with automatic keyboard focus, recent search chips, `64×72vp`
 *   uncropped thumbnails, and zero debug badges.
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

  @Local private recentQueries: string[] = ['石门颂', '兰亭序', '颜真卿', '瘗鹤铭'];
  @Local private measuredWidthVp: number = 0;
  @Local private catalogSwipeProgress: number = 0;
  @Local private catalogSwiping: boolean = false;
  @Local private draftFilters: CatalogActiveFilters = EMPTY_ACTIVE_FILTERS;

  private readonly catalogSwiperController: SwiperController = new SwiperController();
  private readonly inscriptionSteleScroller: Scroller = new Scroller();
  private readonly calligraphySteleScroller: Scroller = new Scroller();
  private readonly inscriptionGridScroller: Scroller = new Scroller();
  private readonly calligraphyGridScroller: Scroller = new Scroller();
  private readonly searchInputId: string = 'catalog_search_input';
  private searchFocusTimer: number = -1;
  private restoredScrollOnce: boolean = false;

  aboutToAppear(): void {
    this.catalogSwipeProgress = this.tabIndexForMode(this.store.activeTab);
  }

  aboutToDisappear(): void {
    if (this.searchFocusTimer >= 0) {
      clearTimeout(this.searchFocusTimer);
      this.searchFocusTimer = -1;
    }
  }

  private steleRowKey(tab: CatalogTabMode, row: SteleWallRow): string {
    const ids: string[] = [];
    for (let i = 0; i < row.cells.length; i++) {
      ids.push(row.cells[i].item.id);
    }
    return `sw_row_${tab}_${row.rowIndex}_${ids.join(',')}`;
  }

  @Monitor('store.activeTab')
  onActiveTabChanged(): void {
    const idx = this.tabIndexForMode(this.store.activeTab);
    this.catalogSwiping = false;
    if (Math.abs(this.catalogSwipeProgress - idx) > 0.01) {
      this.catalogSwipeProgress = idx;
      if (!this.store.searchOpen) {
        this.catalogSwiperController.changeIndex(idx, !this.reduceMotion);
      }
    }
  }

  @Monitor('store.searchOpen')
  onSearchOpenChanged(): void {
    if (this.store.searchOpen) {
      this.catalogSwiping = false;
      this.catalogSwipeProgress = this.tabIndexForMode(this.store.activeTab);
    }
  }

  @Monitor('store.filterSheetOpen')
  onFilterSheetOpenChanged(): void {
    if (this.store.filterSheetOpen) {
      this.draftFilters = {
        dynasty: this.store.activeFilters.dynasty.slice(),
        script: this.store.activeFilters.script.slice(),
        originalRegion: this.store.activeFilters.originalRegion.slice(),
        calligrapher: this.store.activeFilters.calligrapher.slice(),
        textAuthor: this.store.activeFilters.textAuthor.slice()
      };
    }
  }

  private tabIndexForMode(tab: CatalogTabMode): number {
    return tab === 'calligraphy' ? 1 : 0;
  }

  private steleScrollerFor(tab: CatalogTabMode): Scroller {
    return tab === 'calligraphy' ? this.calligraphySteleScroller : this.inscriptionSteleScroller;
  }

  private gridScrollerFor(tab: CatalogTabMode): Scroller {
    return tab === 'calligraphy' ? this.calligraphyGridScroller : this.inscriptionGridScroller;
  }

  private focusSearchInput(): void {
    try {
      this.getUIContext().getFocusController().requestFocus(this.searchInputId);
    } catch {
      // Safe fallback in headless unit-test hosts
    }
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get effectiveWidthVp(): number {
    return this.measuredWidthVp > 180 ? this.measuredWidthVp : this.viewportWidthVp;
  }

  @Computed
  get gridColumnCount(): number {
    return ART_VENN_ADAPTIVE.resolveGridColumns(this.effectiveWidthVp, 2, 3, 4);
  }

  @Computed
  get gridColumnIndices(): number[] {
    const cols = this.gridColumnCount;
    if (cols === 4) {
      return [0, 1, 2, 3];
    }
    if (cols === 3) {
      return [0, 1, 2];
    }
    return [0, 1];
  }

  private effectiveLeftPadVp(): number {
    const leftCutout = ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp;
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, leftCutout);
  }

  private effectiveRightPadVp(): number {
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp);
  }

  private availableContentWidthVp(): number {
    if (this.measuredWidthVp > 180) {
      return Math.max(220, this.measuredWidthVp - this.effectiveLeftPadVp() - this.effectiveRightPadVp());
    }
    return Math.max(220, this.viewportWidthVp - ART_VENN_ADAPTIVE.sideMarginVp * 2);
  }

  @Computed
  get twoColumnTileWidthVp(): number {
    const cols = this.gridColumnCount;
    const avail = Math.max(240, this.availableContentWidthVp() - 12 * (cols - 1));
    return Math.max(116, Math.floor(avail / cols));
  }

  private steleRowsFor(tab: CatalogTabMode): SteleWallRow[] {
    const contentWidth = Math.max(220, Math.floor(this.availableContentWidthVp()));
    const targetRowH = this.effectiveWidthVp >= 820 ? 252 : (this.effectiveWidthVp >= 560 ? 236 : 240);
    return computeSteleWallRows(this.store.itemsForTab(tab), contentWidth, 12, targetRowH);
  }

  private twoColumnMediaHeightVp(item: CatalogSummaryItem): number {
    const colW = this.twoColumnTileWidthVp;
    if (item.representativeMedia !== undefined && item.representativeMedia.width > 0 && item.representativeMedia.height > 0) {
      const h = colW * (item.representativeMedia.height / item.representativeMedia.width);
      return Math.round(Math.max(116, Math.min(272, h)));
    }
    return Math.round(colW * 1.22);
  }

  private splitGridColumnItems(tab: CatalogTabMode, targetCol: number): CatalogSummaryItem[] {
    const list = this.store.itemsForTab(tab);
    const cols = this.gridColumnCount;
    const heights: number[] = [];
    const buckets: CatalogSummaryItem[][] = [];
    for (let c = 0; c < cols; c++) {
      heights.push(0);
      buckets.push([]);
    }
    for (let i = 0; i < list.length; i++) {
      const it = list[i];
      const estH = this.twoColumnMediaHeightVp(it) + 52;
      let shortest = 0;
      for (let c = 1; c < cols; c++) {
        if (heights[c] < heights[shortest]) {
          shortest = c;
        }
      }
      buckets[shortest].push(it);
      heights[shortest] += estH + 18;
    }
    return targetCol >= 0 && targetCol < buckets.length ? buckets[targetCol] : [];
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

  private recordRecentQuery(raw: string): void {
    const q = raw.trim();
    if (q.length === 0) {
      return;
    }
    const next: string[] = [q];
    for (let i = 0; i < this.recentQueries.length; i++) {
      if (this.recentQueries[i] !== q && next.length < 5) {
        next.push(this.recentQueries[i]);
      }
    }
    this.recentQueries = next;
  }

  private itemMetaCaption(item: CatalogSummaryItem): string {
    const parts: string[] = [];
    if (item.periodLabel !== undefined && item.periodLabel.length > 0) {
      parts.push(item.periodLabel);
    }
    if (item.contributors.length > 0 && item.contributors[0].name.length > 0) {
      parts.push(item.contributors[0].name);
    }
    if (item.scriptStyle !== undefined && item.scriptStyle.length > 0) {
      parts.push(item.scriptStyle);
    }
    return parts.join(' · ');
  }

  private isFilterSelected(dim: CatalogFilterDimension, value: string): boolean {
    const f = this.draftFilters;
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
  ProvinceBadgeOverlay(province: string | undefined) {
    if (formatProvinceStageBadge(province).length > 0) {
      Text(formatProvinceStageBadge(province))
        .fontSize(11)
        .fontWeight(FontWeight.Medium)
        .fontColor('#F4F0E6')
        .padding({ left: 7, right: 7, top: 3, bottom: 3 })
        .borderRadius(8)
        .backgroundColor('#7A1B1A17')
        .margin({ top: 8, right: 8 })
    }
  }

  @Builder
  TitleSlipFallback(item: CatalogSummaryItem, widthVp: number, heightVp: number) {
    if (item.representativeMedia === undefined && !this.qaShowcaseEnabled) {
      // Traditional vertical TitleSlip on warm mat paper when a record has zero images
      Stack({ alignContent: Alignment.TopEnd }) {
        Column() {
          Text(item.title)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .lineHeight(22)
            .fontColor(this.palette.ink)
            .width(26)
            .maxLines(6)
        }
        .padding({ top: 14, right: 14, bottom: 14, left: 10 })
        .backgroundColor(this.palette.raised)
        .border({ width: 0.6, color: this.palette.borderRule })
        .margin({ top: 14, right: 16 })
      }
      .width(widthVp)
      .height(heightVp)
      .backgroundColor(this.palette.mat)
    } else {
      ArtVennArtworkPlate({
        itemId: item.id,
        mediaId: item.representativeMedia?.id ?? '',
        title: item.title,
        subtitle: item.periodLabel ?? '',
        isDark: this.isDark,
        allowQaShowcase: this.qaShowcaseEnabled
      })
        .width(widthVp)
        .height(heightVp)
    }
  }

  @Builder
  SearchCapsuleBar() {
    Row({ space: 10 }) {
      Row({ space: 8 }) {
        SymbolGlyph($r('sys.symbol.magnifyingglass'))
          .fontSize(16)
          .fontColor([this.palette.inkThird])
        TextInput({ placeholder: '标题、别名、正文', text: this.store.searchInput })
          .id(this.searchInputId)
          .fontSize(15)
          .fontColor(this.palette.ink)
          .placeholderColor(this.palette.inkThird)
          .caretColor(this.palette.seal)
          .backgroundColor(Color.Transparent)
          .layoutWeight(1)
          .height(38)
          .focusable(true)
          .defaultFocus(true)
          .enableKeyboardOnFocus(true)
          .enterKeyType(EnterKeyType.Search)
          .onAppear(() => {
            this.focusSearchInput();
            if (this.searchFocusTimer >= 0) {
              clearTimeout(this.searchFocusTimer);
            }
            this.searchFocusTimer = setTimeout(() => {
              this.searchFocusTimer = -1;
              if (this.store.searchOpen) {
                this.focusSearchInput();
              }
            }, 80);
          })
          .onChange((val: string) => {
            this.store.updateSearchInput(val);
          })
          .onSubmit(() => {
            this.recordRecentQuery(this.store.searchInput);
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
      .borderRadius(HARMONY_RADII.inputFieldVp)
      .backgroundColor(this.palette.grouped)

      Text('取消')
        .fontSize(15)
        .fontColor(this.palette.ink)
        .constraintSize({ minHeight: 44 })
        .padding({ left: 6, right: 6, top: 10, bottom: 10 })
        .onClick(() => {
          this.store.closeSearch();
        })
    }
    .width('100%')
    .padding({
      left: this.effectiveLeftPadVp(),
      right: this.effectiveRightPadVp(),
      bottom: 8
    })
  }

  @Builder
  CalligraphySubBar() {
    Row({ space: 8 }) {
      this.SubChip('all', '全部')
      this.SubChip('ink', '墨迹')
      this.SubChip('rubbing', '拓本')
    }
    .width('100%')
    .padding({
      left: this.effectiveLeftPadVp(),
      right: this.effectiveRightPadVp(),
      bottom: 10
    })
  }

  @Builder
  SubChip(sub: CalligraphySubCategory, label: string) {
    Text(label)
      .fontSize(13)
      .fontWeight(this.store.calligraphySub === sub ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(this.store.calligraphySub === sub ? this.palette.onSeal : this.palette.ink)
      .constraintSize({ minHeight: 38 })
      .padding({ left: 14, right: 14, top: 8, bottom: 8 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.calligraphySub === sub ? this.palette.seal : this.palette.grouped)
      .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.store.selectCalligraphySub(sub);
      })
  }

  @Builder
  ChoiceWordCell(label: string, selected: boolean, muted: boolean, onTap: () => void) {
    Text(label)
      .fontSize(14)
      .fontWeight(selected ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(selected ? this.palette.onSeal : (muted ? this.palette.inkThird : this.palette.ink))
      .constraintSize({ minHeight: 44 })
      .padding({ left: 14, right: 14, top: 10, bottom: 10 })
      .margin({ right: 8, bottom: 8 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(selected ? this.palette.seal : this.palette.grouped)
      .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.96 })
      .onClick(onTap)
  }

  private toggleDraftFilterValue(dim: CatalogFilterDimension, value: string): void {
    const nextDynasty = this.draftFilters.dynasty.slice();
    const nextScript = this.draftFilters.script.slice();
    const nextRegion = this.draftFilters.originalRegion.slice();
    const nextCalligrapher = this.draftFilters.calligrapher.slice();
    const nextTextAuthor = this.draftFilters.textAuthor.slice();
    const target = dim === 'dynasty'
      ? nextDynasty
      : dim === 'script'
        ? nextScript
        : dim === 'originalRegion'
          ? nextRegion
          : dim === 'calligrapher'
            ? nextCalligrapher
            : nextTextAuthor;
    const idx = target.indexOf(value);
    if (idx >= 0) {
      target.splice(idx, 1);
    } else if (countActiveFilterSelections(this.draftFilters) < MAX_ACTIVE_FILTER_SELECTIONS) {
      target.push(value);
    }
    this.draftFilters = {
      dynasty: nextDynasty,
      script: nextScript,
      originalRegion: nextRegion,
      calligrapher: nextCalligrapher,
      textAuthor: nextTextAuthor
    };
  }

  @Builder
  FilterDimensionSection(title: string, dim: CatalogFilterDimension, bucket: FilterDimensionBucket) {
    if (bucket.values.length > 0 || bucket.unknownCount > 0 || bucket.unsuppliedCount > 0) {
      Column({ space: 10 }) {
        Text(title)
          .fontSize(13)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.inkSecond)
          .width('100%')

        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach(bucket.values.slice(), (val: string) => {
            this.ChoiceWordCell(
              val,
              this.isFilterSelected(dim, val),
              false,
              () => {
                ArtVennHaptics.trigger('selection_tick');
                this.toggleDraftFilterValue(dim, val);
              }
            )
          }, (val: string) => `${dim}:${val}`)

          if (bucket.unknownCount > 0) {
            this.ChoiceWordCell(
              '未知',
              this.isFilterSelected(dim, '@unknown'),
              true,
              () => {
                ArtVennHaptics.trigger('selection_tick');
                this.toggleDraftFilterValue(dim, '@unknown');
              }
            )
          }
          if (bucket.unsuppliedCount > 0) {
            this.ChoiceWordCell(
              '未提供',
              this.isFilterSelected(dim, '@unsupplied'),
              true,
              () => {
                ArtVennHaptics.trigger('selection_tick');
                this.toggleDraftFilterValue(dim, '@unsupplied');
              }
            )
          }
        }
        .width('100%')
      }
      .width('100%')
    }
  }

  @Builder
  WordCellFilterSheet() {
    Column() {
      // Sheet top action bar: ✕ · 字格筛选 · 确定
      Row() {
        Row() {
          SymbolGlyph($r('sys.symbol.xmark'))
            .fontSize(17)
            .fontColor([this.palette.ink])
        }
        .width(38)
        .height(38)
        .borderRadius(19)
        .backgroundColor(this.palette.grouped)
        .justifyContent(FlexAlign.Center)
        .onClick(() => {
          this.store.filterSheetOpen = false;
        })

        Text('筛选')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(18)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
          .textAlign(TextAlign.Center)

        Button('确定')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .fontSize(14)
          .fontWeight(FontWeight.Medium)
          .height(36)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.applyCommittedFilters(this.draftFilters);
            this.store.filterSheetOpen = false;
            this.store.loadCatalog(true);
            if (this.store.displayMode === 'stele_wall') {
              this.steleScrollerFor(this.store.activeTab).scrollToIndex(0, false);
            } else {
              this.gridScrollerFor(this.store.activeTab).scrollEdge(Edge.Top);
            }
          })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 12, bottom: 10 })

      Scroll() {
        Column({ space: 18 }) {
          if (this.store.filterOptions !== undefined) {
            this.FilterDimensionSection('朝代', 'dynasty', this.store.filterOptions.dynasty)
            this.FilterDimensionSection('书体', 'script', this.store.filterOptions.script)
            if (this.store.activeTab !== 'calligraphy') {
              this.FilterDimensionSection('原刻地区', 'originalRegion', this.store.filterOptions.originalRegion)
            }
            this.FilterDimensionSection('书者', 'calligrapher', this.store.filterOptions.calligrapher)
            this.FilterDimensionSection('撰者', 'textAuthor', this.store.filterOptions.textAuthor)

            // Conditional 重置 row ONLY when draft filters are non-empty
            if (countActiveFilterSelections(this.draftFilters) > 0) {
              Row() {
                Text(`重置已选（${countActiveFilterSelections(this.draftFilters)} 项）`)
                  .fontSize(15)
                  .fontColor(this.palette.seal)
                  .width('100%')
                  .textAlign(TextAlign.Center)
              }
              .width('100%')
              .height(46)
              .borderRadius(HARMONY_RADII.filterCellVp)
              .backgroundColor(this.palette.grouped)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.draftFilters = EMPTY_ACTIVE_FILTERS;
              })
            }
          } else if (this.store.filterOptionsError.length > 0) {
            HdsEmptyStateView({
              symbol: $r('sys.symbol.exclamationmark_circle'),
              headline: '筛选项加载失败',
              body: this.store.filterOptionsError,
              primaryActionLabel: '重试',
              isDark: this.isDark,
              onPrimaryAction: () => {
                this.store.loadFilterOptions();
              }
            })
          } else {
            Column({ space: 10 }) {
              LoadingProgress().width(24).height(24).color(this.palette.seal)
              Text('正在读取筛选项…').fontSize(13).fontColor(this.palette.inkThird)
            }
            .width('100%')
            .padding(32)
          }
        }
        .padding({
          left: ART_VENN_ADAPTIVE.sideMarginVp,
          right: ART_VENN_ADAPTIVE.sideMarginVp,
          top: 6,
          bottom: Math.max(32, ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24)
        })
      }
      .edgeEffect(EdgeEffect.Spring)
      .layoutWeight(1)
      .width('100%')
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
      } else if (this.store.searchError.length > 0 && this.store.submittedQuery.length > 0) {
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
      } else if (this.store.submittedQuery.length === 0 && this.store.searchResults.length === 0) {
        // Recent search chips (`最近搜索`)
        Column({ space: 12 }) {
          if (this.store.searchError.length > 0) {
            Text(this.store.searchError)
              .fontSize(13)
              .fontColor(this.palette.seal)
              .width('100%')
          }
          if (this.recentQueries.length > 0) {
            Row() {
              Text('最近搜索')
                .fontSize(13)
                .fontColor(this.palette.inkThird)
                .layoutWeight(1)
              Text('清空')
                .fontSize(13)
                .fontColor(this.palette.inkThird)
                .onClick(() => {
                  this.recentQueries = [];
                })
            }
            .width('100%')

            Flex({ wrap: FlexWrap.Wrap }) {
              ForEach(this.recentQueries.slice(), (q: string) => {
                Text(q)
                  .fontSize(14)
                  .fontColor(this.palette.ink)
                  .padding({ left: 14, right: 14, top: 8, bottom: 8 })
                  .margin({ right: 8, bottom: 8 })
                  .borderRadius(HARMONY_RADII.filterCellVp)
                  .backgroundColor(this.palette.grouped)
                  .onClick(() => {
                    ArtVennHaptics.trigger('selection_tick');
                    this.store.updateSearchInput(q);
                    this.store.submitSearch();
                  })
              }, (q: string) => `rq_${q}`)
            }
            .width('100%')
          }
        }
        .width('100%')
        .padding({ left: this.effectiveLeftPadVp(), right: this.effectiveRightPadVp(), top: 12 })
        .layoutWeight(1)
      } else if (this.store.submittedQuery.length > 0 && this.store.searchResults.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.magnifyingglass'),
            headline: `未找到与「${this.store.submittedQuery}」相关的资料`,
            body: '试试搜索朝代、书体、书家或碑文名句。',
            isDark: this.isDark
          })
        }
        .padding(20)
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        Column({ space: 8 }) {
          Text(`找到 ${this.store.searchResults.length} 条资料`)
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .width('100%')
            .padding({ left: this.effectiveLeftPadVp(), right: this.effectiveRightPadVp(), top: 4 })

          List({ space: 14 }) {
            ForEach(this.store.searchResults, (hit: CatalogSearchItem) => {
              ListItem() {
                Row({ space: 14 }) {
                  // Uncropped 64×72vp WholeWork thumbnail with 8vp radius
                  Stack() {
                    if (this.resolveThumb(hit.summary.representativeMedia, 180).length > 0) {
                      Image(this.resolveThumb(hit.summary.representativeMedia, 180))
                        .width(64)
                        .height(72)
                        .objectFit(ImageFit.Contain)
                        .backgroundColor(hit.summary.representativeMedia?.placeholderColor ?? this.palette.mat)
                    } else {
                      this.TitleSlipFallback(hit.summary, 64, 72)
                    }
                  }
                  .width(64)
                  .height(72)
                  .borderRadius(8)
                  .clip(true)

                  // Clean literary title + metadata + Song excerpt (ZERO machine match-kind badges!)
                  Column({ space: 5 }) {
                    Text(hit.summary.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(18)
                      .fontColor(this.palette.ink)
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                      .width('100%')

                    if (hit.summary.periodLabel !== undefined || hit.summary.province !== undefined || hit.summary.scriptStyle !== undefined) {
                      Text(
                        [
                          hit.summary.periodLabel ?? '',
                          hit.summary.scriptStyle ?? '',
                          hit.summary.province ?? ''
                        ].filter((s: string) => s.length > 0).join(' · ')
                      )
                        .fontSize(13)
                        .fontColor(this.palette.inkSecond)
                        .maxLines(1)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                    }
                    if (hit.summary.excerpt !== undefined && hit.summary.excerpt.length > 0) {
                      Text(hit.summary.excerpt)
                        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                        .fontSize(15)
                        .lineHeight(22)
                        .fontColor(this.palette.inkSecond)
                        .maxLines(2)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                    }
                  }
                  .alignItems(HorizontalAlign.Start)
                  .layoutWeight(1)
                }
                .width('100%')
                .padding({ top: 4, bottom: 10 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                .onClick(() => {
                  this.onOpenCatalog(hit.summary.id, hit.summary.title);
                })
              }
            }, (hit: CatalogSearchItem) => `sr_${hit.summary.id}`)

            ListItem() {
              Row().width('100%').height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
            }
          }
          .padding({
            left: this.effectiveLeftPadVp(),
            right: this.effectiveRightPadVp()
          })
          .lanes(this.effectiveWidthVp >= 560 ? 2 : 1, 16)
          .edgeEffect(EdgeEffect.Spring)
          .width('100%')
          .layoutWeight(1)
        }
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .layoutWeight(1)
  }

  @Builder
  SteleWallTile(cell: SteleWallCell) {
    Column({ space: 7 }) {
      // Uncropped artwork directly on Color.paper with 12vp continuous corner radius + ProvinceBadge
      Stack({ alignContent: Alignment.TopEnd }) {
        if (this.resolveThumb(cell.item.representativeMedia, Math.round(cell.widthVp * 2)).length > 0) {
          Image(this.resolveThumb(cell.item.representativeMedia, Math.round(cell.widthVp * 2)))
            .width(cell.widthVp)
            .height(cell.heightVp)
            .objectFit(ImageFit.Contain)
            .backgroundColor(cell.item.representativeMedia?.placeholderColor ?? this.palette.mat)
        } else {
          this.TitleSlipFallback(cell.item, cell.widthVp, cell.heightVp)
        }
        this.ProvinceBadgeOverlay(cell.item.province)
      }
      .width(cell.widthVp)
      .height(cell.heightVp)
      .borderRadius(12)
      .clip(true)

      Column({ space: 2 }) {
        Text(cell.item.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width(cell.widthVp)

        if (this.itemMetaCaption(cell.item).length > 0) {
          Text(this.itemMetaCaption(cell.item))
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width(cell.widthVp)
        }
      }
      .alignItems(HorizontalAlign.Start)
    }
    .alignItems(HorizontalAlign.Start)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenCatalog(cell.item.id, cell.item.title);
    })
  }

  @Builder
  TwoColumnItemCard(item: CatalogSummaryItem) {
    Column({ space: 7 }) {
      Stack({ alignContent: Alignment.TopEnd }) {
        if (this.resolveThumb(item.representativeMedia, 480).length > 0) {
          Image(this.resolveThumb(item.representativeMedia, 480))
            .width('100%')
            .height('100%')
            .objectFit(ImageFit.Contain)
            .backgroundColor(item.representativeMedia?.placeholderColor ?? this.palette.mat)
        } else {
          this.TitleSlipFallback(item, this.twoColumnTileWidthVp, this.twoColumnMediaHeightVp(item))
        }
        this.ProvinceBadgeOverlay(item.province)
      }
      .width('100%')
      .height(this.twoColumnMediaHeightVp(item))
      .borderRadius(12)
      .clip(true)

      Column({ space: 2 }) {
        Text(item.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')

        if (this.itemMetaCaption(item).length > 0) {
          Text(this.itemMetaCaption(item))
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .width('100%')
        }
      }
      .width('100%')
    }
    .width('100%')
    .alignItems(HorizontalAlign.Start)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenCatalog(item.id, item.title);
    })
  }

  @Builder
  TwoColumnGrid(tab: CatalogTabMode) {
    Scroll(this.gridScrollerFor(tab)) {
      Column({ space: 0 }) {
        if (tab === 'calligraphy') {
          Column() {
            this.CalligraphySubBar()
          }
          .padding({ top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 })
        }

        Row({ space: 12 }) {
          ForEach(
            this.gridColumnIndices,
            (colIdx: number) => {
              Column({ space: 18 }) {
                ForEach(this.splitGridColumnItems(tab, colIdx), (item: CatalogSummaryItem) => {
                  this.TwoColumnItemCard(item)
                }, (item: CatalogSummaryItem) => `tc_${colIdx}_${tab}_${item.id}`)
              }
              .layoutWeight(1)
              .clip(true)
            },
            (colIdx: number) => `cat_grid_col_${tab}_${this.gridColumnCount}_${colIdx}`
          )
        }
        .width('100%')
        .padding({
          left: this.effectiveLeftPadVp(),
          right: this.effectiveRightPadVp(),
          top: tab === 'calligraphy' ? 2 : (ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4)
        })
        .alignItems(VerticalAlign.Top)

        Row()
          .width('100%')
          .height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
      }
      .width('100%')
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .align(Alignment.Top)
    .width('100%')
    .height('100%')
    .onReachEnd(() => {
      this.store.loadTab(tab, false);
    })
  }

  @Builder
  CatalogTabPage(tab: CatalogTabMode) {
    if (this.store.isLoadingTab(tab) && this.store.itemsForTab(tab).length === 0) {
      Column({ space: 10 }) {
        LoadingProgress().width(28).height(28).color(this.palette.seal)
        Text(tab === 'calligraphy' ? '正在整列书帖…' : '正在整列碑刻…')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(14)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
    } else if (this.store.errorForTab(tab).length > 0 && this.store.itemsForTab(tab).length === 0) {
      Column() {
        HdsEmptyStateView({
          symbol: $r('sys.symbol.exclamationmark_circle'),
          headline: '碑帖目录暂不可用',
          body: this.store.errorForTab(tab),
          primaryActionLabel: '重试',
          secondaryActionLabel: this.onEnableQaShowcase !== undefined ? '载入全量模拟内容' : '',
          isDark: this.isDark,
          onPrimaryAction: () => {
            this.store.loadTab(tab, true);
          },
          onSecondaryAction: () => {
            if (this.onEnableQaShowcase !== undefined) {
              this.onEnableQaShowcase();
            }
          }
        })
      }
      .padding({ left: 20, right: 20, top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 6, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
    } else if (this.store.itemsForTab(tab).length === 0) {
      Column() {
        if (tab === 'calligraphy') {
          Column() {
            this.CalligraphySubBar()
          }
          .padding({ top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 })
          .width('100%')
        }
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.book'),
            headline: tab === 'calligraphy' && this.store.calligraphySub === 'ink'
              ? '暂无墨迹书帖'
              : (tab === 'calligraphy' && this.store.calligraphySub === 'rubbing'
                ? '暂无拓本书帖'
                : (tab === 'calligraphy' ? '暂无符合条件的书帖' : '暂无符合条件的碑刻')),
            body: '可放宽筛选条件或左右滑动切换碑刻与书帖。',
            primaryActionLabel: this.store.activeFilterCount() > 0 ? '重置筛选' : (tab === 'calligraphy' && this.store.calligraphySub !== 'all' ? '查看全部书帖' : ''),
            isDark: this.isDark,
            onPrimaryAction: () => {
              if (this.store.activeFilterCount() > 0) {
                this.store.clearFilters();
                this.store.loadCatalog(true);
              } else if (tab === 'calligraphy' && this.store.calligraphySub !== 'all') {
                this.store.selectCalligraphySub('all');
              }
            }
          })
        }
        .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      }
      .width('100%')
      .height('100%')
    } else if (this.store.displayMode === 'two_column') {
      this.TwoColumnGrid(tab)
    } else {
      List({ space: 20, scroller: this.steleScrollerFor(tab) }) {
        if (tab === 'calligraphy') {
          ListItem() {
            Column() {
              this.CalligraphySubBar()
            }
            .padding({ top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 })
          }
        }

        ForEach(this.steleRowsFor(tab), (row: SteleWallRow, rowIdx: number) => {
          ListItem() {
            Row({ space: 12 }) {
              ForEach(row.cells.slice(), (cell: SteleWallCell) => {
                this.SteleWallTile(cell)
              }, (cell: SteleWallCell) => `sw_${tab}_${cell.item.id}`)
            }
            .width('100%')
            .padding({
              left: this.effectiveLeftPadVp(),
              right: this.effectiveRightPadVp(),
              top: (tab === 'inscription' && rowIdx === 0) ? (ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4) : 0
            })
            .alignItems(VerticalAlign.Bottom)
          }
        }, (row: SteleWallRow) => this.steleRowKey(tab, row))

        ListItem() {
          Row().width('100%').height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
        }
      }
      .cachedCount(3)
      .edgeEffect(EdgeEffect.Spring)
      .scrollBar(BarState.Off)
      .width('100%')
      .height('100%')
      .onAppear(() => {
        if (
          tab === 'inscription' &&
          !this.restoredScrollOnce &&
          this.initialScrollIndex > 0 &&
          this.initialScrollIndex < this.steleRowsFor(tab).length
        ) {
          this.restoredScrollOnce = true;
          this.steleScrollerFor(tab).scrollToIndex(this.initialScrollIndex, false);
        }
      })
      .onScrollIndex((first: number) => {
        if (tab === this.store.activeTab) {
          this.onScrollIndexChanged(first);
        }
      })
      .onReachEnd(() => {
        this.store.loadTab(tab, false);
      })
    }
  }

  @Builder
  SingleCatalogTopBar() {
    Column({ space: 0 }) {
      Column({ space: 4 }) {
        if (this.store.searchOpen) {
          this.SearchCapsuleBar()
        } else {
          Row({ space: 6 }) {
            HdsStretchingTabStrip({
              options: CATALOG_TABS,
              selectedId: this.store.activeTab,
              progress: this.catalogSwipeProgress,
              isDragging: this.catalogSwiping,
              rightToLeft: false,
              isDark: this.isDark,
              reduceMotion: this.reduceMotion,
              itemWidthVp: this.effectiveWidthVp < 360 ? 62 : 70,
              onSelect: (id: string, logicalIdx: number) => {
                this.catalogSwiping = false;
                this.catalogSwipeProgress = logicalIdx;
                this.store.selectTab(id as CatalogTabMode);
                this.catalogSwiperController.changeIndex(logicalIdx, !this.reduceMotion);
              }
            })

            Blank()

            Stack({ alignContent: Alignment.TopEnd }) {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.slider_horizontal_2'),
                label: '筛选',
                isDark: this.isDark,
                highContrast: this.highContrast,
                active: this.store.activeFilterCount() > 0,
                buttonSizeVp: 36,
                iconSizeFp: 17,
                onTap: () => {
                  this.store.filterSheetOpen = true;
                  this.store.loadFilterOptions();
                }
              })
              if (this.store.activeFilterCount() > 0) {
                Row()
                  .width(8)
                  .height(8)
                  .borderRadius(4)
                  .backgroundColor(this.palette.seal)
                  .margin({ top: 2, right: 2 })
              }
            }

            HdsCircularIconButton({
              symbol: $r('sys.symbol.magnifyingglass'),
              label: '搜索碑帖',
              isDark: this.isDark,
              highContrast: this.highContrast,
              buttonSizeVp: 36,
              iconSizeFp: 17,
              onTap: () => {
                this.store.searchOpen = true;
              }
            })

            HdsCircularIconButton({
              symbol: this.store.displayMode === 'stele_wall'
                ? $r('sys.symbol.square_grid_2x2')
                : $r('sys.symbol.rectangle_split_3x1'),
              label: this.store.displayMode === 'stele_wall'
                ? (this.gridColumnCount > 2 ? '多列模式' : '双列模式')
                : '碑墙模式',
              isDark: this.isDark,
              highContrast: this.highContrast,
              buttonSizeVp: 36,
              iconSizeFp: 17,
              onTap: () => {
                this.store.toggleDisplayMode();
              }
            })
          }
          .width('100%')
          .padding({
            left: Math.max(ART_VENN_ADAPTIVE.sideMarginVp - 4, ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp),
            right: this.effectiveRightPadVp()
          })
        }
      }
      .width('100%')
      .padding({ top: ART_VENN_WINDOW_INSETS.topBarPadVp, bottom: 2 })
      .backgroundColor(this.highContrast ? this.palette.paper : (this.isDark ? '#F024231F' : '#F2F4F0E6'))

      Row()
        .width('100%')
        .height(8)
        .linearGradient({
          angle: 180,
          colors: [
            [this.isDark ? '#8824231F' : '#88F4F0E6', 0.0],
            [this.isDark ? '#0024231F' : '#00F4F0E6', 1.0]
          ]
        })
        .hitTestBehavior(HitTestMode.None)
    }
    .width('100%')
  }

  build() {
    Stack({ alignContent: Alignment.TopStart }) {
      Column() {
        if (this.store.searchOpen) {
          Column() {
            this.SearchResultsPane()
          }
          .width('100%')
          .layoutWeight(1)
          .padding({ top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 6 })
        } else {
          // 2-page horizontal Swiper across `碑刻` (Page 0) <-> `书帖` (Page 1) driving stretching TabMark 1:1
          Swiper(this.catalogSwiperController) {
            this.CatalogTabPage('inscription')
            this.CatalogTabPage('calligraphy')
          }
          .index(this.tabIndexForMode(this.store.activeTab))
          .loop(false)
          .indicator(false)
          .cachedCount(1)
          .effectMode(EdgeEffect.Spring)
          .curve(resolveSmoothSpringCurve(this.reduceMotion))
          .duration(this.reduceMotion ? 0 : 260)
          .onGestureSwipe((index: number, extraInfo: SwiperAnimationEvent) => {
            const w = Math.max(240, this.effectiveWidthVp);
            this.catalogSwiping = true;
            this.catalogSwipeProgress = Math.max(0, Math.min(1, index - extraInfo.currentOffset / w));
          })
          .onAnimationStart((_index: number, targetIndex: number) => {
            this.catalogSwiping = false;
            this.catalogSwipeProgress = targetIndex;
          })
          .onAnimationEnd((idx: number) => {
            this.catalogSwiping = false;
            this.catalogSwipeProgress = idx;
          })
          .onChange((idx: number) => {
            ArtVennHaptics.trigger('selection_tick');
            this.catalogSwiping = false;
            this.catalogSwipeProgress = idx;
            this.store.selectTab(idx === 1 ? 'calligraphy' : 'inscription');
          })
          .width('100%')
          .layoutWeight(1)
        }
      }
      .width('100%')
      .height('100%')
      .backgroundColor(this.palette.paper)
      .onAreaChange((_oldArea: Area, newArea: Area) => {
        const w = Number(newArea.width);
        if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
          this.measuredWidthVp = w;
        }
      })

      this.SingleCatalogTopBar()
    }
    .width('100%')
    .height('100%')
    .bindSheet($$this.store.filterSheetOpen, this.WordCellFilterSheet(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      preferType: ART_VENN_ADAPTIVE.sheetPreferType,
      enableHoverMode: true,
      hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
      showClose: false,
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        this.store.filterSheetOpen = false;
      }
    })
  }
}
