import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennIcon,
  GENERATED_ARTVENN_ICONS,
  HARMONY_RADII,
  HARMONY_SPACING,
  HARMONY_TYPOGRAPHY,
  HarmonyPalette,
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

/**
 * Stele-Wall Catalog surface (HD2 & HM05):
 * - Search sits directly in the title bar position.
 * - Inline top tabs (`全部 · 碑刻 · 书帖`) with 3 vp seal-red indicator.
 * - Whole, uncropped artworks in Stele-Wall rows (or 2-col grid) on `mat`.
 * - Single-page Word-Cell filter sheet (`10 vp` rounded word cells).
 */
@ComponentV2
export struct CatalogScreen {
  @Param @Require store: CatalogBrowseStore;
  @Param @Require backendOrigin: string;
  @Param allowLoopbackHttp: boolean = true;
  @Param isDark: boolean = false;
  @Param viewportWidthVp: number = 390;
  @Param initialScrollIndex: number = 0;
  @Param onScrollIndexChanged: (index: number) => void = () => {};
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};

  private readonly steleScroller: Scroller = new Scroller();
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
  TitleSearchBar() {
    Row({ space: 10 }) {
      // Search sits directly in the title position (HD2).
      Row({ space: 8 }) {
        ArtVennIcon({
          parts: GENERATED_ARTVENN_ICONS.search,
          color: this.palette.inkThird,
          sizeVp: 16
        })
        if (this.store.searchOpen) {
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
        } else {
          Text('检索碑帖、书家与释文')
            .fontFamily(ArtVennFontRegistry.resolveFamily('interface'))
            .fontSize(14)
            .fontColor(this.palette.inkThird)
            .layoutWeight(1)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
        }
      }
      .height(40)
      .layoutWeight(1)
      .padding({ left: 14, right: 12 })
      .borderRadius(HARMONY_RADII.inputFieldVp)
      .backgroundColor(this.palette.slot)
      .onClick(() => {
        if (!this.store.searchOpen) {
          this.store.searchOpen = true;
        }
      })

      if (this.store.searchOpen) {
        Text('取消')
          .fontSize(14)
          .fontColor(this.palette.inkSecond)
          .padding({ left: 6, right: 4, top: 8, bottom: 8 })
          .onClick(() => {
            this.store.closeSearch();
          })
      } else {
        Row({ space: 4 }) {
          Text('筛选')
            .fontSize(13)
            .fontColor(this.store.activeFilterCount() > 0 ? this.palette.seal : this.palette.inkSecond)
          if (this.store.activeFilterCount() > 0) {
            Text(`${this.store.activeFilterCount()}`)
              .fontSize(11)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.onSeal)
              .padding({ left: 5, right: 5, top: 1, bottom: 1 })
              .borderRadius(999)
              .backgroundColor(this.palette.seal)
          }
        }
        .height(40)
        .padding({ left: 12, right: 12 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.store.activeFilterCount() > 0 ? this.palette.sealWash : this.palette.slot)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.filterSheetOpen = true;
          this.store.loadFilterOptions();
        })
      }
    }
    .width('100%')
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      top: 10,
      bottom: 8
    })
  }

  @Builder
  InlineTabsBar() {
    Row() {
      Row({ space: 22 }) {
        this.TabPill('all', '全部')
        this.TabPill('inscription', '碑刻')
        this.TabPill('calligraphy', '书帖')
      }
      .layoutWeight(1)

      Text(this.store.displayMode === 'stele_wall' ? '双列' : '碑林')
        .fontSize(12)
        .fontColor(this.palette.inkThird)
        .padding({ left: 8, right: 8, top: 4, bottom: 4 })
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.store.toggleDisplayMode();
        })
    }
    .width('100%')
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      bottom: 10
    })
  }

  @Builder
  TabPill(tab: CatalogTabMode, label: string) {
    Column({ space: 5 }) {
      Text(label)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(18)
        .fontColor(this.store.activeTab === tab ? this.palette.seal : this.palette.inkSecond)
      // 3 vp signature seal-red indicator (HD2)
      Row()
        .width(this.store.activeTab === tab ? 22 : 0)
        .height(HARMONY_SPACING.tabIndicatorWidthVp)
        .borderRadius(2)
        .backgroundColor(this.palette.seal)
        .animation({ duration: 250, curve: Curve.FastOutSlowIn })
    }
    .alignItems(HorizontalAlign.Center)
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.store.selectTab(tab);
    })
  }

  @Builder
  CalligraphySubBar() {
    Row({ space: 10 }) {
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
      .fontColor(this.store.calligraphySub === sub ? this.palette.seal : this.palette.inkThird)
      .padding({ left: 10, right: 10, top: 5, bottom: 5 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.store.calligraphySub === sub ? this.palette.sealWash : this.palette.grouped)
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
            .fontColor(this.isFilterSelected(dim, val) ? this.palette.seal : this.palette.inkSecond)
            .padding({ left: 12, right: 12, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(this.isFilterSelected(dim, val) ? this.palette.sealWash : this.palette.grouped)
            .border({
              width: 0.7,
              color: this.isFilterSelected(dim, val) ? this.palette.seal : this.palette.borderRule
            })
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleFilterValue(dim, val);
            })
        }, (val: string) => `${dim}:${val}`)

        if (bucket.unknownCount > 0) {
          Text('未知')
            .fontSize(13)
            .fontColor(this.isFilterSelected(dim, '@unknown') ? this.palette.seal : this.palette.inkThird)
            .padding({ left: 12, right: 12, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(this.isFilterSelected(dim, '@unknown') ? this.palette.sealWash : this.palette.slot)
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleFilterValue(dim, '@unknown');
            })
        }
        if (bucket.unsuppliedCount > 0) {
          Text('未提供')
            .fontSize(13)
            .fontColor(this.isFilterSelected(dim, '@unsupplied') ? this.palette.seal : this.palette.inkThird)
            .padding({ left: 12, right: 12, top: 7, bottom: 7 })
            .margin({ right: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.filterCellVp)
            .backgroundColor(this.isFilterSelected(dim, '@unsupplied') ? this.palette.sealWash : this.palette.slot)
            .onClick(() => {
              ArtVennHaptics.trigger('toggle_on');
              this.store.toggleFilterValue(dim, '@unsupplied');
            })
        }
      }
      .width('100%')
    }
    .width('100%')
  }

  @Builder
  WordCellFilterSheet() {
    Column() {
      Scroll() {
        Column({ space: 20 }) {
          if (this.store.filterOptions !== undefined) {
            this.FilterDimensionSection('朝代', 'dynasty', this.store.filterOptions.dynasty)
            this.FilterDimensionSection('书体', 'script', this.store.filterOptions.script)
            if (this.store.activeTab !== 'calligraphy') {
              this.FilterDimensionSection('地域', 'originalRegion', this.store.filterOptions.originalRegion)
            }
            this.FilterDimensionSection('书家', 'calligrapher', this.store.filterOptions.calligrapher)
            this.FilterDimensionSection('撰文', 'textAuthor', this.store.filterOptions.textAuthor)
          } else {
            Text('正在读取筛选项…')
              .fontSize(14)
              .fontColor(this.palette.inkThird)
              .padding(24)
          }
        }
        .padding({ left: 16, right: 16, bottom: 20 })
      }
      .layoutWeight(1)
      .width('100%')

      Row({ space: 12 }) {
        Button('重置')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.slot)
          .fontColor(this.palette.ink)
          .layoutWeight(1)
          .height(42)
          .onClick(() => {
            this.store.clearFilters();
          })

        Button('应用筛选')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .layoutWeight(2)
          .height(42)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.store.filterSheetOpen = false;
            this.store.loadCatalog(true);
          })
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 10, bottom: 20 })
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
        Column({ space: 12 }) {
          Text(this.store.searchError).fontSize(14).fontColor(this.palette.inkSecond)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(38)
            .onClick(() => {
              this.store.submitSearch();
            })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.submittedQuery.length > 0 && this.store.searchResults.length === 0) {
        Column({ space: 8 }) {
          Text(`未找到与「${this.store.submittedQuery}」相关的碑帖`)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .fontColor(this.palette.inkSecond)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 16 }) {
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
                      .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                      .borderRadius(HARMONY_RADII.sealStampVp)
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
              }
              .width('100%')
              .padding({ top: 10, bottom: 10 })
              .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
              .onClick(() => {
                this.onOpenCatalog(hit.summary.id, hit.summary.title);
              })
            }
          }, (hit: CatalogSearchItem) => `sr_${hit.summary.id}`)
        }
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 32 })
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
      if (this.resolveThumb(cell.item.representativeMedia, Math.round(cell.widthVp * 2)).length > 0) {
        Image(this.resolveThumb(cell.item.representativeMedia, Math.round(cell.widthVp * 2)))
          .width(cell.widthVp)
          .height(cell.heightVp)
          .objectFit(ImageFit.Contain)
          .backgroundColor(cell.item.representativeMedia?.placeholderColor ?? this.palette.mat)
      } else {
        Column({ space: 4 }) {
          Text(cell.item.title)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .textAlign(TextAlign.Center)
            .padding(8)
        }
        .width(cell.widthVp)
        .height(cell.heightVp)
        .justifyContent(FlexAlign.Center)
        .backgroundColor(cell.item.representativeMedia?.placeholderColor ?? this.palette.mat)
      }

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
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenCatalog(cell.item.id, cell.item.title);
    })
  }

  @Builder
  TwoColumnGrid() {
    WaterFlow() {
      ForEach(this.store.items, (item: CatalogSummaryItem) => {
        FlowItem() {
          Column({ space: 6 }) {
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
              Column() {
                Text(item.title)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(13)
                  .fontColor(this.palette.inkThird)
                  .textAlign(TextAlign.Center)
                  .padding(10)
              }
              .width('100%')
              .height(170)
              .justifyContent(FlexAlign.Center)
              .backgroundColor(item.representativeMedia?.placeholderColor ?? this.palette.mat)
            }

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
          .alignItems(HorizontalAlign.Start)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.onOpenCatalog(item.id, item.title);
          })
        }
      }, (item: CatalogSummaryItem) => `tc_${item.id}`)
    }
    .columnsTemplate('1fr 1fr')
    .columnsGap(12)
    .rowsGap(18)
    .padding({
      left: HARMONY_SPACING.sideMarginVp,
      right: HARMONY_SPACING.sideMarginVp,
      bottom: 36
    })
    .width('100%')
    .layoutWeight(1)
    .onReachEnd(() => {
      this.store.loadCatalog(false);
    })
  }

  build() {
    Column() {
      this.TitleSearchBar()

      if (this.store.searchOpen) {
        this.SearchResultsPane()
      } else {
        this.InlineTabsBar()

        if (this.store.activeTab === 'calligraphy') {
          this.CalligraphySubBar()
        }

        if (this.store.loading && this.store.items.length === 0) {
          Column({ space: 10 }) {
            LoadingProgress().width(26).height(26).color(this.palette.seal)
            Text('正在整列碑帖…')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(14)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else if (this.store.errorMessage.length > 0 && this.store.items.length === 0) {
          Column({ space: 12 }) {
            Text(this.store.errorMessage).fontSize(14).fontColor(this.palette.inkSecond)
            Button('重试')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .height(40)
              .onClick(() => {
                this.store.loadCatalog(true);
              })
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else if (this.store.items.length === 0) {
          Column({ space: 8 }) {
            Text(
              this.store.activeTab === 'calligraphy' && this.store.calligraphySub === 'ink'
                ? '暂无墨迹书帖'
                : this.store.activeTab === 'calligraphy' && this.store.calligraphySub === 'rubbing'
                  ? '暂无拓本书帖'
                  : '暂无符合条件的碑帖'
            )
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(17)
              .fontColor(this.palette.inkSecond)
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else if (this.store.displayMode === 'two_column') {
          this.TwoColumnGrid()
        } else {
          List({ space: 22, scroller: this.steleScroller }) {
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
            bottom: 36
          })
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
    }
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
