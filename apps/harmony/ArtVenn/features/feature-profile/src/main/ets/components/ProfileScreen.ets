import { curves } from '@kit.ArkUI';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  HdsSegmentOption,
  HdsStretchingTabStrip,
  formatProvinceStageBadge,
  formatQuietFeedDate,
  resolveHarmonyPalette,
  resolveSmoothSpringCurve
} from '@artvenn/design-system';
import {
  AuthorProfile,
  AuthorRelationshipItem,
  DiscoverItem,
  PublishedWorkItem
} from '@artvenn/core-model';
import { ProfileShelfTab, ProfileStore } from '../state/ProfileStore';

/**
 * Pure HarmonyOS 6 HDS Two-Screen Profile fused with iOS v0.3 core ArtVenn interaction design:
 * - Both Own `我` tab and Visitor profile default to Page 0 (Full-Screen Cover Photo, `stageIndex = 0`)
 *   with Page 1 (Artwork Shelves) pre-mounted (`cachedCount(1)`) for zero-stutter entry.
 * - Page 0: Full-bleed cover photo + top/bottom legibility shades (NO frosted card, NO giant centered name) +
 *   lower-left `16vp`-aligned compact identity group (`72vp` Avatar, `22fp` Name, `ArtVennWoodenPlaque`,
 *   `@handle · IP 属地`, 2-line tappable Bio -> `关于某某` sheet, monospaced `关注/粉丝`, `编辑主页` menu
 *   or `私信` + seal-red `关注`, and bottom `⌃` chevron cue).
 * - Page 1: Cross-faded top profile bar (`24vp` Avatar + `Name ▾` menu + `消息` badge + `设置` + `+`) +
 *   `HdsStretchingTabStrip` (`作品 · 收藏 · 喜欢`) + **2-Column `3:4` Full-Bleed `WorkTile` Artwork Grid**
 *   (4-column on wide `>= 720vp`, plus `草稿箱` tile on own `作品` shelf — NEVER tiny 54vp list rows!).
 * - True 120fps Native Two-Stage Vertical Swipe: vertical `Swiper` (`cachedCount(1)`,
 *   `onContentDidScroll` 30% cover parallax + subtle dim veil, interpolating spring) paired with
 *   inner shelf `Scroll.nestedScroll(SELF_FIRST)` so swiping up from CoverPage or pulling down from
 *   shelf top tracks the finger 1:1 with zero frame-1 hitch or gesture fighting.
 */
interface ProfileGridSlot {
  readonly kind: 'draft' | 'work' | 'discover';
  readonly key: string;
  readonly work?: PublishedWorkItem;
  readonly item?: DiscoverItem;
}

@ComponentV2
export struct ProfileScreen {
  @Param @Require store: ProfileStore;
  @Param isDark: boolean = false;
  @Param highContrast: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param viewportWidthVp: number = 390;
  @Param unreadMessageCount: number = 0;
  @Param draftCount: number = 0;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenSettings: () => void = () => {};
  @Param onOpenMessages: (() => void) | undefined = undefined;
  @Param onOpenComposer: (() => void) | undefined = undefined;
  @Param onOpenArticleEditor: (() => void) | undefined = undefined;
  @Param onOpenAccountSwitcher: (() => void) | undefined = undefined;
  @Param onOpenDirectMessageToAuthor: ((author: AuthorProfile) => void) | undefined = undefined;
  @Param onOpenAvatarEditor: () => void = () => {};
  @Param onOpenCoverEditor: () => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onBack: (() => void) | undefined = undefined;
  @Param onDarkCoverBackdropChange: ((overDark: boolean) => void) | undefined = undefined;

  @Local private modalSheetPresented: boolean = false;
  @Local private aboutSheetOpen: boolean = false;
  @Local private stageIndex: number = 0;
  @Local private coverParallaxOffsetY: number = 0;
  @Local private coverDimOpacity: number = 0;
  @Local private shelfSwipeProgress: number = 0;
  @Local private shelfSwiping: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private coverFullscreenExpanded: boolean = false;
  private lastReportedProfileId: string = '';
  private lastReportedDarkCover: boolean = false;
  private readonly stageSwiperController: SwiperController = new SwiperController();
  private readonly shelfSwiperController: SwiperController = new SwiperController();
  private readonly worksScroller: Scroller = new Scroller();
  private readonly favoritesScroller: Scroller = new Scroller();
  private readonly likesScroller: Scroller = new Scroller();

  @Computed
  get activeProfileSheetKind(): string {
    if (this.aboutSheetOpen) {
      return 'about';
    }
    if (this.store.editSheetOpen) {
      return 'edit';
    }
    if (this.store.relationshipMode !== 'none') {
      return 'rel_' + this.store.relationshipMode;
    }
    return '';
  }

  @Monitor('activeProfileSheetKind')
  onActiveProfileSheetKindChanged(): void {
    this.modalSheetPresented = this.activeProfileSheetKind.length > 0;
  }

  @Monitor('store.profile')
  onStoreProfileChanged(): void {
    const nextId = this.store.profile?.id ?? '';
    if (nextId.length > 0 && nextId !== this.lastReportedProfileId) {
      // Switching to another author profile cleanly resets onto Page 0 (CoverPage).
      this.stageIndex = 0;
      this.coverParallaxOffsetY = 0;
      this.coverDimOpacity = 0;
      this.shelfSwipeProgress = this.shelfIndexForTab(this.store.activeShelf);
      this.shelfSwiping = false;
      this.aboutSheetOpen = false;
      this.coverFullscreenExpanded = false;
      if (!this.useTwoLeafSpread) {
        try {
          this.stageSwiperController.changeIndex(0, false);
        } catch {
          // Safe if vertical Swiper is not mounted yet
        }
      }
    }
    this.notifyBackdropForStage(this.stageIndex, true);
  }

  private authorInitial(name: string): string {
    const chars = Array.from(name.trim());
    return chars.length > 0 ? chars[0] : '书';
  }

  @Monitor('useTwoLeafSpread')
  onTwoLeafSpreadChanged(): void {
    if (!this.useTwoLeafSpread && this.coverFullscreenExpanded) {
      this.coverFullscreenExpanded = false;
    }
    this.notifyBackdropForStage(this.stageIndex, true);
  }

  private notifyBackdropForStage(targetStageIndex: number, force: boolean = false): void {
    const profile = this.store.profile;
    if (profile !== undefined) {
      this.lastReportedProfileId = profile.id;
    }
    if (this.onDarkCoverBackdropChange === undefined) {
      return;
    }
    const darkCover = profile !== undefined &&
      (!this.useTwoLeafSpread || this.coverFullscreenExpanded) &&
      targetStageIndex === 0 &&
      this.hasDarkCoverBackdrop(profile);
    if (force || darkCover !== this.lastReportedDarkCover) {
      this.lastReportedDarkCover = darkCover;
      this.onDarkCoverBackdropChange(darkCover);
    }
  }

  aboutToAppear(): void {
    // Both Own `我` tab and Visitor profile open directly on Page 0 (Full-Screen Cover Photo)!
    this.stageIndex = 0;
    this.coverParallaxOffsetY = 0;
    this.coverDimOpacity = 0;
    this.shelfSwipeProgress = this.shelfIndexForTab(this.store.activeShelf);
    this.modalSheetPresented = this.activeProfileSheetKind.length > 0;
    this.notifyBackdropForStage(0, true);
  }

  aboutToDisappear(): void {
    if (this.onDarkCoverBackdropChange !== undefined) {
      const activeId = this.store.profile?.id ?? '';
      // Avoid clearing an active parent author_profile's cover state if a nested profile pops after store switch.
      if (activeId.length === 0 || this.lastReportedProfileId.length === 0 || activeId === this.lastReportedProfileId) {
        this.lastReportedDarkCover = false;
        this.onDarkCoverBackdropChange(false);
      }
    }
  }

  private shelfIndexForTab(tab: ProfileShelfTab): number {
    if (tab === 'favorites') {
      return 1;
    }
    if (tab === 'likes') {
      return 2;
    }
    return 0;
  }

  private shelfTabForIndex(idx: number): ProfileShelfTab {
    if (idx === 1) {
      return 'favorites';
    }
    if (idx === 2) {
      return 'likes';
    }
    return 'works';
  }

  private scrollerForShelf(tab: ProfileShelfTab): Scroller {
    if (tab === 'favorites') {
      return this.favoritesScroller;
    }
    if (tab === 'likes') {
      return this.likesScroller;
    }
    return this.worksScroller;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get effectiveWidthVp(): number {
    return this.measuredWidthVp > 180 ? this.measuredWidthVp : this.viewportWidthVp;
  }

  /** Left cutout avoidance: `Index.ets` already offsets own `Me` tab past `effectiveRailWidthVp` when left rail is active. */
  @Computed
  get effectiveLeftEdgeVp(): number {
    if (this.onBack === undefined && ART_VENN_ADAPTIVE.useVerticalTabRail) {
      return 0;
    }
    return ART_VENN_WINDOW_INSETS.leftVp;
  }

  /** Unfolded foldable / tablet Two-Leaf Studio Spread (`左封右架`) keeping cover & shelves simultaneously visible. */
  @Computed
  get useTwoLeafSpread(): boolean {
    const hover = ART_VENN_ADAPTIVE.isHoverMode;
    return !hover && this.effectiveWidthVp >= 560;
  }

  @Computed
  get leftCoverLeafWidthVp(): number {
    if (!this.useTwoLeafSpread) {
      return this.effectiveWidthVp;
    }
    return Math.round(Math.max(248, Math.min(340, this.effectiveWidthVp * 0.42)));
  }

  @Computed
  get activeShelfPaneWidthVp(): number {
    if (this.useTwoLeafSpread && !this.coverFullscreenExpanded) {
      return Math.max(260, this.effectiveWidthVp - this.leftCoverLeafWidthVp - 1);
    }
    return this.effectiveWidthVp;
  }

  @Computed
  get shelfColumnCount(): number {
    const paneW = this.activeShelfPaneWidthVp;
    if (paneW >= 780) {
      return 4;
    }
    if (paneW >= 500) {
      return 3;
    }
    return 2;
  }

  @Computed
  get shelfColumnIndices(): number[] {
    const cols = this.shelfColumnCount;
    if (cols === 4) {
      return [0, 1, 2, 3];
    }
    if (cols === 3) {
      return [0, 1, 2];
    }
    return [0, 1];
  }

  @Computed
  get tileMediaHeightVp(): number {
    const cols = this.shelfColumnCount;
    const availW = Math.max(220, this.activeShelfPaneWidthVp - HARMONY_SPACING.sideMarginVp * 2 - 12 * (cols - 1));
    const colW = Math.max(106, availW / cols);
    return Math.round((colW * 4) / 3);
  }

  private shelfSlotsForColumn(profile: AuthorProfile, shelfTab: ProfileShelfTab, colIdx: number): ProfileGridSlot[] {
    const cols = this.shelfColumnCount;
    const all: ProfileGridSlot[] = [];
    if (shelfTab === 'works') {
      if (profile.isOwner && this.draftCount > 0) {
        all.push({ kind: 'draft', key: 'draft_box_slot' });
      }
      for (let i = 0; i < this.store.works.length; i++) {
        const w = this.store.works[i];
        all.push({
          kind: 'work',
          key: `pw_tile_${w.id}_${w.visibility}`,
          work: w
        });
      }
    } else {
      const src = shelfTab === 'favorites' ? this.store.favorites : this.store.likes;
      for (let i = 0; i < src.length; i++) {
        const it = src[i];
        all.push({
          kind: 'discover',
          key: `ps_tile_${shelfTab}_${it.target.id}_${i}`,
          item: it
        });
      }
    }
    const bucket: ProfileGridSlot[] = [];
    for (let i = 0; i < all.length; i++) {
      if (i % cols === colIdx) {
        bucket.push(all[i]);
      }
    }
    return bucket;
  }

  private snapToStage(target: number): void {
    const targetIndex = target >= 0.5 ? 1 : 0;
    if (this.stageIndex !== targetIndex) {
      ArtVennHaptics.trigger('selection_tick');
    }
    this.stageIndex = targetIndex;
    if (targetIndex === 0) {
      this.coverParallaxOffsetY = 0;
      this.coverDimOpacity = 0;
    }
    this.notifyBackdropForStage(targetIndex);
    if (!this.useTwoLeafSpread) {
      try {
        this.stageSwiperController.changeIndex(targetIndex, !this.reduceMotion);
      } catch {
        // Safe when vertical Swiper is not mounted
      }
    }
  }

  private coverImageUrl(profile: AuthorProfile): string {
    if (profile.background === undefined) {
      return '';
    }
    return this.resolveMediaUrl(profile.background.src);
  }

  private hasDarkCoverBackdrop(profile: AuthorProfile): boolean {
    if (this.coverImageUrl(profile).length > 0) {
      return true;
    }
    return this.qaShowcaseEnabled && profile.background !== undefined && profile.background.id.startsWith('qa-m-');
  }

  private avatarImageUrl(profile: AuthorProfile): string {
    if (profile.avatar === undefined) {
      return '';
    }
    return this.resolveMediaUrl(profile.avatar.src);
  }

  private shelfTabs(): ReadonlyArray<HdsSegmentOption> {
    // Clean literary labels without raw counts per ArtVenn v0.3 §C.3 (`作品 · 收藏 · 喜欢`)
    return [
      {
        id: 'works',
        label: '作品',
        symbol: $r('sys.symbol.paintbrush_pointed')
      },
      {
        id: 'favorites',
        label: '收藏',
        symbol: $r('sys.symbol.star')
      },
      {
        id: 'likes',
        label: '喜欢',
        symbol: $r('sys.symbol.heart')
      }
    ];
  }

  @Builder
  AvatarCircleView(profile: AuthorProfile, sizeVp: number, fontFp: number, tappableEdit: boolean) {
    if (this.avatarImageUrl(profile).length > 0) {
      Image(this.avatarImageUrl(profile))
        .width(sizeVp)
        .height(sizeVp)
        .borderRadius(sizeVp / 2)
        .objectFit(ImageFit.Cover)
        .onClick(() => {
          if (tappableEdit && profile.isOwner) {
            this.onOpenAvatarEditor();
          } else if (tappableEdit) {
            this.aboutSheetOpen = true;
          }
        })
    } else if (this.qaShowcaseEnabled && profile.avatar !== undefined && profile.avatar.id.startsWith('qa-m-')) {
      Stack() {
        ArtVennArtworkPlate({
          allowQaShowcase: true,
          itemId: 'qa-synthetic-work-avatar',
          mediaId: profile.avatar.id,
          title: profile.displayName,
          isDark: this.isDark
        })
      }
      .width(sizeVp)
      .height(sizeVp)
      .borderRadius(sizeVp / 2)
      .clip(true)
      .border({ width: 1.2, color: this.palette.seal })
      .onClick(() => {
        if (tappableEdit && profile.isOwner) {
          this.onOpenAvatarEditor();
        } else if (tappableEdit) {
          this.aboutSheetOpen = true;
        }
      })
    } else {
      Column() {
        Text(this.authorInitial(profile.displayName))
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(fontFp)
          .fontColor(this.palette.ink)
      }
      .width(sizeVp)
      .height(sizeVp)
      .borderRadius(sizeVp / 2)
      .justifyContent(FlexAlign.Center)
      .backgroundColor(this.palette.raised)
      .border({ width: 0.8, color: this.palette.borderRule })
      .onClick(() => {
        if (tappableEdit && profile.isOwner) {
          this.onOpenAvatarEditor();
        } else if (tappableEdit) {
          this.aboutSheetOpen = true;
        }
      })
    }
  }

  @Builder
  CoverPage(profile: AuthorProfile, inTwoLeafSplit: boolean = false) {
    Stack({ alignContent: Alignment.BottomStart }) {
      // Full-viewport cover photo or museum calligraphy plate
      if (this.coverImageUrl(profile).length > 0) {
        Image(this.coverImageUrl(profile))
          .width('100%')
          .height('100%')
          .objectFit(ImageFit.Cover)
          .onClick(() => {
            if (inTwoLeafSplit) {
              ArtVennHaptics.trigger('selection_tick');
              this.coverFullscreenExpanded = true;
              this.notifyBackdropForStage(0, true);
            } else if (this.useTwoLeafSpread && this.coverFullscreenExpanded) {
              ArtVennHaptics.trigger('selection_tick');
              this.coverFullscreenExpanded = false;
              this.notifyBackdropForStage(0, true);
            } else {
              this.snapToStage(1.0);
            }
          })
      } else if (this.hasDarkCoverBackdrop(profile) && profile.background !== undefined) {
        ArtVennArtworkPlate({
          itemId: profile.id,
          mediaId: profile.background.id,
          title: profile.studioName ?? profile.displayName,
          subtitle: '',
          isDark: this.isDark,
          allowQaShowcase: this.qaShowcaseEnabled
        })
          .width('100%')
          .height('100%')
          .onClick(() => {
            if (inTwoLeafSplit) {
              ArtVennHaptics.trigger('selection_tick');
              this.coverFullscreenExpanded = true;
              this.notifyBackdropForStage(0, true);
            } else if (this.useTwoLeafSpread && this.coverFullscreenExpanded) {
              ArtVennHaptics.trigger('selection_tick');
              this.coverFullscreenExpanded = false;
              this.notifyBackdropForStage(0, true);
            } else {
              this.snapToStage(1.0);
            }
          })
      } else {
        Column()
          .width('100%')
          .height('100%')
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [[this.palette.mat, 0.0], [this.palette.paper, 1.0]]
          })
          .onClick(() => {
            if (this.useTwoLeafSpread && this.coverFullscreenExpanded) {
              ArtVennHaptics.trigger('selection_tick');
              this.coverFullscreenExpanded = false;
              this.notifyBackdropForStage(0, true);
            } else if (!inTwoLeafSplit) {
              this.snapToStage(1.0);
            }
          })
      }

      // Top & bottom legibility shades (`PhotoShade`: NO frosted glass card, NO oversized centered name!)
      if (this.hasDarkCoverBackdrop(profile)) {
        Column()
          .width('100%')
          .height(116)
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [['#941A1917', 0.0], ['#001A1917', 1.0]]
          })
          .position({ x: 0, y: 0 })
          .hitTestBehavior(HitTestMode.None)

        Column()
          .width('100%')
          .height('52%')
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [['#001A1917', 0.0], ['#6E1A1917', 0.42], ['#D61A1917', 1.0]]
          })
          .hitTestBehavior(HitTestMode.None)
      }

      // Top corner actions over cover
      Row({ space: 10 }) {
        if (this.onBack !== undefined) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.chevron_left'),
            label: '返回',
            isDark: this.isDark,
            highContrast: this.highContrast,
            onDarkMedia: this.hasDarkCoverBackdrop(profile),
            onTap: () => {
              if (this.onBack !== undefined) {
                this.onBack();
              }
            }
          })
        }
        Blank()
        if (inTwoLeafSplit) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.arrow_up_left_and_arrow_down_right'),
            label: '全屏欣赏封面',
            isDark: this.isDark,
            highContrast: this.highContrast,
            onDarkMedia: this.hasDarkCoverBackdrop(profile),
            onTap: () => {
              ArtVennHaptics.trigger('selection_tick');
              this.coverFullscreenExpanded = true;
              this.notifyBackdropForStage(0, true);
            }
          })
          if (!profile.isOwner) {
            Row() {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.ellipsis_circle'),
                label: '更多操作',
                isDark: this.isDark,
                highContrast: this.highContrast,
                onDarkMedia: this.hasDarkCoverBackdrop(profile),
                onTap: () => {}
              })
            }
            .bindMenu([
              {
                value: '关于此作者',
                action: () => {
                  this.aboutSheetOpen = true;
                }
              },
              {
                value: '屏蔽此账户',
                action: () => {
                  this.store.setBlockState(profile.id, true);
                }
              }
            ])
          }
        } else if (this.useTwoLeafSpread && this.coverFullscreenExpanded) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.arrow_down_right_and_arrow_up_left'),
            label: '返回双页主页',
            isDark: this.isDark,
            highContrast: this.highContrast,
            onDarkMedia: this.hasDarkCoverBackdrop(profile),
            onTap: () => {
              ArtVennHaptics.trigger('selection_tick');
              this.coverFullscreenExpanded = false;
              this.notifyBackdropForStage(0, true);
            }
          })
          if (!profile.isOwner) {
            Row() {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.ellipsis_circle'),
                label: '更多操作',
                isDark: this.isDark,
                highContrast: this.highContrast,
                onDarkMedia: this.hasDarkCoverBackdrop(profile),
                onTap: () => {}
              })
            }
            .bindMenu([
              {
                value: '关于此作者',
                action: () => {
                  this.aboutSheetOpen = true;
                }
              },
              {
                value: '屏蔽此账户',
                action: () => {
                  this.store.setBlockState(profile.id, true);
                }
              }
            ])
          }
        } else if (profile.isOwner) {
          if (this.onOpenMessages !== undefined) {
            Stack({ alignContent: Alignment.TopEnd }) {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.bell'),
                label: '消息中心',
                isDark: this.isDark,
                highContrast: this.highContrast,
                onDarkMedia: this.hasDarkCoverBackdrop(profile),
                onTap: () => {
                  if (this.onOpenMessages !== undefined) {
                    this.onOpenMessages();
                  }
                }
              })
              if (this.unreadMessageCount > 0) {
                Row()
                  .width(9)
                  .height(9)
                  .borderRadius(4.5)
                  .backgroundColor(this.palette.seal)
                  .margin({ top: 3, right: 3 })
              }
            }
          }
          HdsCircularIconButton({
            symbol: $r('sys.symbol.gearshape'),
            label: '设置',
            isDark: this.isDark,
            highContrast: this.highContrast,
            onDarkMedia: this.hasDarkCoverBackdrop(profile),
            onTap: () => {
              this.onOpenSettings();
            }
          })
        } else {
          Row() {
            HdsCircularIconButton({
              symbol: $r('sys.symbol.ellipsis_circle'),
              label: '更多操作',
              isDark: this.isDark,
              highContrast: this.highContrast,
              onDarkMedia: this.hasDarkCoverBackdrop(profile),
              onTap: () => {}
            })
          }
          .bindMenu([
            {
              value: '关于此作者',
              action: () => {
                this.aboutSheetOpen = true;
              }
            },
            {
              value: '屏蔽此账户',
              action: () => {
                this.store.setBlockState(profile.id, true);
              }
            }
          ])
        }
      }
      .width('100%')
      .padding({
        left: Math.max(16, this.effectiveLeftEdgeVp),
        right: inTwoLeafSplit ? 16 : Math.max(16, ART_VENN_WINDOW_INSETS.rightVp),
        top: ART_VENN_WINDOW_INSETS.topBarPadVp + 2
      })
      .position({ x: 0, y: 0 })

      // Lower-Left Compact Identity Group (`PersonGroup`: single 16vp left axis, 72vp Avatar + WoodenPlaque)
      Column({ space: 12 }) {
        Column({ space: 10 }) {
          Row({ space: inTwoLeafSplit ? 10 : 14 }) {
            this.AvatarCircleView(profile, inTwoLeafSplit ? 56 : 72, inTwoLeafSplit ? 22 : 26, true)

            Column({ space: 5 }) {
              Row({ space: 6 }) {
                Text(profile.displayName)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(inTwoLeafSplit ? 20 : 22)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.ink)
                  .flexShrink(1)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })

                if (profile.studioName !== undefined && profile.studioName.length > 0) {
                  ArtVennWoodenPlaque({
                    studioName: profile.studioName,
                    isDark: this.isDark,
                    vertical: false,
                    fontSizeFp: 11
                  })
                }
              }
              .width('100%')

              Text(
                `@${profile.handle}${profile.ipLocation !== undefined && profile.ipLocation.length > 0 ? ' · IP 属地：' + profile.ipLocation : ''}`
              )
                .fontSize(inTwoLeafSplit ? 11.5 : 12)
                .fontColor(this.hasDarkCoverBackdrop(profile) ? '#D3CCC0' : this.palette.inkThird)
                .maxLines(1)
                .textOverflow({ overflow: TextOverflow.Ellipsis })
                .width('100%')
            }
            .layoutWeight(1)
            .alignItems(HorizontalAlign.Start)
          }
          .width('100%')

          if (profile.bio.length > 0) {
            Text(profile.bio)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(14.5)
              .lineHeight(22)
              .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.inkSecond)
              .maxLines(2)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
          }
        }
        .alignItems(HorizontalAlign.Start)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          this.aboutSheetOpen = true;
        })

        // Counts & Actions Row (wraps cleanly inside narrow 248vp two-leaf split or large fontSizeScale)
        Flex({
          wrap: FlexWrap.Wrap,
          justifyContent: FlexAlign.SpaceBetween,
          alignItems: ItemAlign.Center
        }) {
          Row({ space: inTwoLeafSplit ? 14 : 18 }) {
            Row({ space: 4 }) {
              Text(`${profile.totals.following ?? '—'}`)
                .fontSize(16)
                .fontWeight(FontWeight.Bold)
                .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.ink)
              Text('关注')
                .fontSize(12)
                .fontColor(this.hasDarkCoverBackdrop(profile) ? '#D3CCC0' : this.palette.inkThird)
            }
            .padding({ top: 6, bottom: 6 })
            .onClick(() => {
              this.store.openRelationshipList('following');
            })

            Row({ space: 4 }) {
              Text(`${profile.totals.followers ?? '—'}`)
                .fontSize(16)
                .fontWeight(FontWeight.Bold)
                .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.ink)
              Text('粉丝')
                .fontSize(12)
                .fontColor(this.hasDarkCoverBackdrop(profile) ? '#D3CCC0' : this.palette.inkThird)
            }
            .padding({ top: 6, bottom: 6 })
            .onClick(() => {
              this.store.openRelationshipList('followers');
            })
          }
          .margin({ right: 8, top: 2, bottom: 2 })

          if (profile.isOwner) {
            Button('编辑主页')
              .type(ButtonType.Capsule)
              .height(inTwoLeafSplit ? 36 : 40)
              .fontSize(13)
              .backgroundColor(this.hasDarkCoverBackdrop(profile) ? '#591A1917' : this.palette.raised)
              .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.ink)
              .border({
                width: 0.7,
                color: this.hasDarkCoverBackdrop(profile) ? '#66F4F0E6' : this.palette.borderRule
              })
              .margin({ top: 2, bottom: 2 })
              .bindMenu([
                {
                  value: '编辑资料（昵称 / 斋号 / 简介）',
                  action: () => {
                    this.store.openEditSheet();
                  }
                },
                {
                  value: '更换头像',
                  action: () => {
                    this.onOpenAvatarEditor();
                  }
                },
                {
                  value: '更换主页照片',
                  action: () => {
                    this.onOpenCoverEditor();
                  }
                }
              ])
          } else {
            Row({ space: inTwoLeafSplit ? 6 : 8 }) {
              if (this.onOpenDirectMessageToAuthor !== undefined) {
                Button('私信')
                  .type(ButtonType.Capsule)
                  .height(inTwoLeafSplit ? 36 : 40)
                  .fontSize(13)
                  .padding({ left: inTwoLeafSplit ? 12 : 16, right: inTwoLeafSplit ? 12 : 16 })
                  .backgroundColor(this.hasDarkCoverBackdrop(profile) ? '#591A1917' : this.palette.raised)
                  .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.ink)
                  .border({
                    width: 0.7,
                    color: this.hasDarkCoverBackdrop(profile) ? '#66F4F0E6' : this.palette.borderRule
                  })
                  .onClick(() => {
                    if (this.onOpenDirectMessageToAuthor !== undefined) {
                      this.onOpenDirectMessageToAuthor(profile);
                    }
                  })
              }

              Button(profile.following ? '已关注' : '关注')
                .type(ButtonType.Capsule)
                .height(inTwoLeafSplit ? 36 : 40)
                .fontSize(13)
                .padding({ left: inTwoLeafSplit ? 12 : 16, right: inTwoLeafSplit ? 12 : 16 })
                .backgroundColor(
                  profile.following
                    ? (this.hasDarkCoverBackdrop(profile) ? '#591A1917' : this.palette.slot)
                    : this.palette.seal
                )
                .fontColor(
                  profile.following
                    ? (this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.ink)
                    : this.palette.onSeal
                )
                .onClick(() => {
                  ArtVennHaptics.trigger('toggle_on');
                  this.store.toggleFollow();
                })
            }
            .margin({ top: 2, bottom: 2 })
          }
        }
        .width('100%')

        if (this.store.errorMessage.length > 0 || this.store.statusMessage.length > 0) {
          Text(this.store.errorMessage.length > 0 ? this.store.errorMessage : this.store.statusMessage)
            .fontSize(12)
            .fontColor(
              this.store.errorMessage.length > 0
                ? (this.hasDarkCoverBackdrop(profile) ? '#FFD6CC' : this.palette.seal)
                : (this.hasDarkCoverBackdrop(profile) ? '#E7E1D6' : this.palette.inkSecond)
            )
            .padding({ left: 10, right: 10, top: 6, bottom: 6 })
            .borderRadius(10)
            .backgroundColor(this.hasDarkCoverBackdrop(profile) ? '#731A1917' : this.palette.raised)
            .maxLines(2)
        }

        // Bottom `⌃` upward cue ONLY on compact single-pane CoverPage (shelves are already visible in two-leaf spread!)
        if (!inTwoLeafSplit && !(this.useTwoLeafSpread && this.coverFullscreenExpanded)) {
          Row() {
            SymbolGlyph($r('sys.symbol.chevron_up'))
              .fontSize(20)
              .fontColor([this.hasDarkCoverBackdrop(profile) ? '#BFF4F0E6' : this.palette.inkThird])
          }
          .width('100%')
          .height(34)
          .justifyContent(FlexAlign.Center)
          .onClick(() => {
            this.snapToStage(1.0);
          })
        }
      }
      .width('100%')
      .constraintSize({ maxWidth: 520 })
      .alignItems(HorizontalAlign.Start)
      .padding({
        left: Math.max(HARMONY_SPACING.sideMarginVp, this.effectiveLeftEdgeVp),
        right: inTwoLeafSplit ? HARMONY_SPACING.sideMarginVp : Math.max(HARMONY_SPACING.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
        bottom: (inTwoLeafSplit || this.onBack !== undefined)
          ? ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 14
          : ART_VENN_WINDOW_INSETS.floatingTabClearanceVp - 4
      })
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  PublishedWorkTileCard(work: PublishedWorkItem) {
    // 3:4 Full-Bleed `ShelfCard` (`Corner.tile = 16vp`, `Color.raised`, light-mode warm shadow)
    Column({ space: 0 }) {
      Stack({ alignContent: Alignment.TopEnd }) {
        if (work.coverSrc !== undefined && this.resolveMediaUrl(work.coverSrc).length > 0) {
          Image(this.resolveMediaUrl(work.coverSrc))
            .width('100%')
            .height('100%')
            .objectFit(ImageFit.Cover)
            .backgroundColor(this.palette.slot)
        } else {
          ArtVennArtworkPlate({
            itemId: work.id,
            mediaId: work.coverMediaId ?? '',
            title: work.title.length > 0 ? work.title : '无题作品',
            subtitle: work.text.slice(0, 14),
            isDark: this.isDark,
            allowQaShowcase: this.qaShowcaseEnabled
          })
            .width('100%')
            .height('100%')
        }

        if (work.visibility === 'self') {
          Row({ space: 3 }) {
            SymbolGlyph($r('sys.symbol.lock_fill'))
              .fontSize(10)
              .fontColor(['#F4F0E6'])
            Text('私密')
              .fontSize(10)
              .fontColor('#F4F0E6')
          }
          .padding({ left: 7, right: 7, top: 3, bottom: 3 })
          .borderRadius(10)
          .backgroundColor('#A81A1917')
          .margin({ top: 8, right: 8 })
        }
      }
      .width('100%')
      .height(this.tileMediaHeightVp)
      .clip(true)

      Column({ space: 4 }) {
        Text(work.title.length > 0 ? work.title : '无题作品')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')

        Text(formatQuietFeedDate(work.firstPublishedAt ?? ''))
          .fontSize(11.5)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .width('100%')
      }
      .width('100%')
      .padding({ left: 12, right: 12, top: 9, bottom: 12 })
    }
    .width('100%')
    .borderRadius(16)
    .clip(true)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
    .renderGroup(true)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.onOpenWork(work.id, work.title);
    })
  }

  @Builder
  DiscoverItemTileCard(item: DiscoverItem) {
    // 3:4 Full-Bleed `ShelfCard` for `收藏` and `喜欢` shelves
    Column({ space: 0 }) {
      Stack({ alignContent: Alignment.TopEnd }) {
        if (item.media !== undefined && this.resolveMediaUrl(item.media.src).length > 0) {
          Image(this.resolveMediaUrl(item.media.src))
            .width('100%')
            .height('100%')
            .objectFit(ImageFit.Cover)
            .backgroundColor(this.palette.slot)
        } else {
          ArtVennArtworkPlate({
            itemId: item.target.id,
            mediaId: item.media?.id ?? '',
            title: item.title,
            subtitle: item.periodLabel ?? '',
            isDark: this.isDark,
            allowQaShowcase: this.qaShowcaseEnabled
          })
            .width('100%')
            .height('100%')
        }

        if (item.target.type === 'catalog' && formatProvinceStageBadge(item.province).length > 0) {
          Text(formatProvinceStageBadge(item.province))
            .fontSize(10.5)
            .fontWeight(FontWeight.Medium)
            .fontColor('#F4F0E6')
            .padding({ left: 8, right: 8, top: 3, bottom: 3 })
            .borderRadius(10)
            .backgroundColor('#A81A1917')
            .margin({ top: 8, right: 8 })
        }
      }
      .width('100%')
      .height(this.tileMediaHeightVp)
      .clip(true)

      Column({ space: 4 }) {
        Text(item.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')

        Text(
          item.target.type === 'work'
            ? (item.contributors.length > 0 ? item.contributors[0].name : '书友')
            : ([item.periodLabel ?? '', item.scriptStyle ?? ''].filter((s: string) => s.length > 0).join(' · '))
        )
          .fontSize(11.5)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
      }
      .width('100%')
      .padding({ left: 12, right: 12, top: 9, bottom: 12 })
    }
    .width('100%')
    .borderRadius(16)
    .clip(true)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
    .renderGroup(true)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      if (item.target.type === 'catalog') {
        this.onOpenCatalog(item.target.id, item.title);
      } else {
        this.onOpenWork(item.target.id, item.title);
      }
    })
  }

  @Builder
  DraftBoxTileCard() {
    Column({ space: 0 }) {
      Column({ space: 10 }) {
        SymbolGlyph($r('sys.symbol.doc_text'))
          .fontSize(30)
          .fontColor([this.palette.seal])
        Text('草稿箱')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(19)
          .fontColor(this.palette.ink)
        Text(`${this.draftCount} 件待续草稿`)
          .fontSize(12)
          .fontColor(this.palette.inkThird)
      }
      .width('100%')
      .height(this.tileMediaHeightVp)
      .justifyContent(FlexAlign.Center)
      .alignItems(HorizontalAlign.Center)
      .backgroundColor(this.palette.grouped)

      Column({ space: 4 }) {
        Text('本地与云端草稿')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
          .maxLines(1)
        Text('轻点继续创作')
          .fontSize(11.5)
          .fontColor(this.palette.seal)
      }
      .width('100%')
      .padding({ left: 12, right: 12, top: 9, bottom: 12 })
    }
    .width('100%')
    .borderRadius(16)
    .clip(true)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
    .renderGroup(true)
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.97 })
    .onClick(() => {
      if (this.onOpenComposer !== undefined) {
        ArtVennHaptics.trigger('selection_tick');
        this.onOpenComposer();
      }
    })
  }

  @Builder
  ShelvesTopBarAndTabs(profile: AuthorProfile) {
    Column({ space: 6 }) {
      // Cross-faded Profile Header (`24vp` Avatar + `Name ▾` menu + `消息` + `设置` + prominent seal-red `+`)
      // Zero fake modal-sheet gray grabber bar!
      Row({ space: 8 }) {
        if (this.onBack !== undefined && !(this.useTwoLeafSpread && !this.coverFullscreenExpanded)) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.chevron_left'),
            label: '返回',
            isDark: this.isDark,
            highContrast: this.highContrast,
            buttonSizeVp: 36,
            iconSizeFp: 18,
            onTap: () => {
              if (this.onBack !== undefined) {
                this.onBack();
              }
            }
          })
        }

        Row() {
          Row({ space: 6 }) {
            this.AvatarCircleView(profile, 24, 12, false)
            Text(profile.displayName)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(19)
              .fontColor(this.palette.ink)
              .textShadow(ArtVennFontRegistry.computeHairlineShadow(19, this.palette.ink))
              .flexShrink(1)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
            SymbolGlyph($r('sys.symbol.chevron_down'))
              .fontSize(12)
              .fontColor([this.palette.inkSecond])
          }
          .constraintSize({ maxWidth: '100%', minHeight: 44 })
          .padding({ left: 4, right: 10, top: 6, bottom: 6 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .bindMenu(
            profile.isOwner
              ? [
                  {
                    value: '查看主页封面照片',
                    action: () => {
                      if (this.useTwoLeafSpread) {
                        ArtVennHaptics.trigger('selection_tick');
                        this.coverFullscreenExpanded = true;
                        this.notifyBackdropForStage(0, true);
                      } else {
                        this.snapToStage(0.0);
                      }
                    }
                  },
                  {
                    value: '切换账户 / 账户与安全',
                    action: () => {
                      if (this.onOpenAccountSwitcher !== undefined) {
                        this.onOpenAccountSwitcher();
                      } else {
                        this.onOpenSettings();
                      }
                    }
                  },
                  {
                    value: '编辑个人资料',
                    action: () => {
                      this.store.openEditSheet();
                    }
                  },
                  {
                    value: '更换头像',
                    action: () => {
                      this.onOpenAvatarEditor();
                    }
                  },
                  {
                    value: '更换主页照片',
                    action: () => {
                      this.onOpenCoverEditor();
                    }
                  }
                ]
              : [
                  {
                    value: '查看主页封面照片',
                    action: () => {
                      if (this.useTwoLeafSpread) {
                        ArtVennHaptics.trigger('selection_tick');
                        this.coverFullscreenExpanded = true;
                        this.notifyBackdropForStage(0, true);
                      } else {
                        this.snapToStage(0.0);
                      }
                    }
                  },
                  {
                    value: '关于此作者',
                    action: () => {
                      this.aboutSheetOpen = true;
                    }
                  },
                  {
                    value: '屏蔽此账户',
                    action: () => {
                      this.store.setBlockState(profile.id, true);
                    }
                  }
                ]
          )
        }
        .layoutWeight(1)
        .justifyContent(FlexAlign.Start)

        if (profile.isOwner) {
          if (this.onOpenMessages !== undefined) {
            Stack({ alignContent: Alignment.TopEnd }) {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.bell'),
                label: '消息中心',
                isDark: this.isDark,
                highContrast: this.highContrast,
                buttonSizeVp: 36,
                iconSizeFp: 17,
                onTap: () => {
                  if (this.onOpenMessages !== undefined) {
                    this.onOpenMessages();
                  }
                }
              })
              if (this.unreadMessageCount > 0) {
                Row()
                  .width(8)
                  .height(8)
                  .borderRadius(4)
                  .backgroundColor(this.palette.seal)
                  .margin({ top: 2, right: 2 })
              }
            }
          }

          HdsCircularIconButton({
            symbol: $r('sys.symbol.gearshape'),
            label: '设置',
            isDark: this.isDark,
            highContrast: this.highContrast,
            buttonSizeVp: 36,
            iconSizeFp: 17,
            onTap: () => {
              this.onOpenSettings();
            }
          })

          if (this.onOpenComposer !== undefined) {
            Row() {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.plus'),
                label: '发布创作',
                isDark: this.isDark,
                highContrast: this.highContrast,
                prominent: true,
                buttonSizeVp: 36,
                iconSizeFp: 17,
                onTap: () => {}
              })
            }
            .bindMenu([
              {
                value: '发布书法 / 碑拓作品',
                action: () => {
                  if (this.onOpenComposer !== undefined) {
                    this.onOpenComposer();
                  }
                }
              },
              {
                value: '撰写专题 / 研究长文',
                action: () => {
                  if (this.onOpenArticleEditor !== undefined) {
                    this.onOpenArticleEditor();
                  }
                }
              }
            ])
          }
        }
      }
      .width('100%')
      .padding({
        left: this.useTwoLeafSpread && !this.coverFullscreenExpanded
          ? HARMONY_SPACING.sideMarginVp
          : Math.max(HARMONY_SPACING.sideMarginVp, this.effectiveLeftEdgeVp),
        right: Math.max(HARMONY_SPACING.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp)
      })

      // Stretching seal-red inline shelf tabs (`作品 · 收藏 · 喜欢`) bound 1:1 to horizontal Swiper
      Row() {
        HdsStretchingTabStrip({
          options: this.shelfTabs(),
          selectedId: this.store.activeShelf,
          progress: this.shelfSwipeProgress,
          isDragging: this.shelfSwiping,
          isDark: this.isDark,
          reduceMotion: this.reduceMotion,
          itemWidthVp: 74,
          onSelect: (id: string, logicalIdx: number) => {
            this.shelfSwiping = false;
            this.shelfSwipeProgress = logicalIdx;
            this.store.selectShelf(id as ProfileShelfTab);
            this.shelfSwiperController.changeIndex(logicalIdx, !this.reduceMotion);
          }
        })
      }
      .width('100%')
      .padding({
        left: (this.useTwoLeafSpread && !this.coverFullscreenExpanded
          ? HARMONY_SPACING.sideMarginVp
          : Math.max(HARMONY_SPACING.sideMarginVp, this.effectiveLeftEdgeVp)) - 6,
        right: Math.max(HARMONY_SPACING.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp)
      })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
    }
    .width('100%')
    .padding({ top: ART_VENN_WINDOW_INSETS.topBarPadVp })
    .backgroundColor(this.palette.paper)
  }

  @Builder
  SingleShelfPageContent(profile: AuthorProfile, shelfTab: ProfileShelfTab) {
    if (this.store.shelfLoading && this.store.activeShelf === shelfTab) {
      Column() {
        LoadingProgress().width(24).height(24).color(this.palette.seal)
      }
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
    } else if (this.store.shelfNotice.length > 0 && this.store.activeShelf === shelfTab) {
      Column() {
        HdsEmptyStateView({
          symbol: $r('sys.symbol.lock'),
          headline: this.store.shelfNotice,
          isDark: this.isDark
        })
      }
      .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
    } else if (
      shelfTab === 'works' &&
      this.store.works.length === 0 &&
      !(profile.isOwner && this.draftCount > 0)
    ) {
      Column() {
        HdsEmptyStateView({
          symbol: $r('sys.symbol.paintbrush_pointed'),
          headline: '暂无公开作品',
          body: '发布的书法与碑帖临习将以 3:4 画册陈列于此。下拉可查看主页封面。',
          isDark: this.isDark
        })
      }
      .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
    } else if (
      shelfTab !== 'works' &&
      (shelfTab === 'favorites' ? this.store.favorites : this.store.likes).length === 0
    ) {
      Column() {
        HdsEmptyStateView({
          symbol: shelfTab === 'favorites' ? $r('sys.symbol.star') : $r('sys.symbol.heart'),
          headline: shelfTab === 'favorites' ? '暂无收藏作品' : '暂无喜欢作品',
          body: '浏览碑帖或书友佳作时点按星标与红心即可收入书架。下拉可查看主页封面。',
          isDark: this.isDark
        })
      }
      .padding({ left: 20, right: 20, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
      .width('100%')
      .height('100%')
      .justifyContent(FlexAlign.Center)
    } else {
      Scroll(this.scrollerForShelf(shelfTab)) {
        Column({ space: 0 }) {
          Row({ space: 12 }) {
            ForEach(
              this.shelfColumnIndices,
              (colIdx: number) => {
                Column({ space: 12 }) {
                  ForEach(
                    this.shelfSlotsForColumn(profile, shelfTab, colIdx),
                    (slot: ProfileGridSlot) => {
                      if (slot.kind === 'draft') {
                        this.DraftBoxTileCard()
                      } else if (slot.kind === 'work' && slot.work !== undefined) {
                        this.PublishedWorkTileCard(slot.work)
                      } else if (slot.item !== undefined) {
                        this.DiscoverItemTileCard(slot.item)
                      }
                    },
                    (slot: ProfileGridSlot) => slot.key
                  )
                }
                .layoutWeight(1)
                .clip(true)
              },
              (colIdx: number) => `shelf_col_${shelfTab}_${this.shelfColumnCount}_${colIdx}`
            )
          }
          .width('100%')
          .padding({
            left: this.useTwoLeafSpread && !this.coverFullscreenExpanded
              ? HARMONY_SPACING.sideMarginVp
              : Math.max(HARMONY_SPACING.sideMarginVp, this.effectiveLeftEdgeVp),
            right: Math.max(HARMONY_SPACING.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp),
            top: 12
          })
          .alignItems(VerticalAlign.Top)

          Row()
            .width('100%')
            .height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
        }
        .width('100%')
      }
      .edgeEffect(EdgeEffect.None)
      .scrollBar(BarState.Off)
      .align(Alignment.Top)
      .width('100%')
      .height('100%')
      .nestedScroll({
        scrollForward: NestedScrollMode.SELF_FIRST,
        scrollBackward: NestedScrollMode.SELF_FIRST
      })
    }
  }

  @Builder
  ShelvesPage(profile: AuthorProfile) {
    Column() {
      this.ShelvesTopBarAndTabs(profile)

      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage)
          .fontSize(12)
          .fontColor(this.palette.seal)
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 6 })
      } else if (this.store.statusMessage.length > 0) {
        Text(this.store.statusMessage)
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 6 })
      }

      // 3-page horizontal Swiper across `作品 · 收藏 · 喜欢` driving stretching 3vp vermilion TabMark
      Swiper(this.shelfSwiperController) {
        this.SingleShelfPageContent(profile, 'works')
        this.SingleShelfPageContent(profile, 'favorites')
        this.SingleShelfPageContent(profile, 'likes')
      }
      .index(this.shelfIndexForTab(this.store.activeShelf))
      .loop(false)
      .indicator(false)
      .cachedCount(1)
      .effectMode(EdgeEffect.Spring)
      .curve(resolveSmoothSpringCurve(this.reduceMotion))
      .duration(this.reduceMotion ? 0 : 260)
      .onGestureSwipe((index: number, extraInfo: SwiperAnimationEvent) => {
        const w = Math.max(240, this.activeShelfPaneWidthVp);
        this.shelfSwiping = true;
        this.shelfSwipeProgress = Math.max(0, Math.min(2, index - extraInfo.currentOffset / w));
      })
      .onAnimationStart((_index: number, targetIndex: number) => {
        this.shelfSwiping = false;
        this.shelfSwipeProgress = targetIndex;
      })
      .onAnimationEnd((idx: number) => {
        this.shelfSwiping = false;
        this.shelfSwipeProgress = idx;
      })
      .onChange((idx: number) => {
        ArtVennHaptics.trigger('selection_tick');
        this.shelfSwiping = false;
        this.shelfSwipeProgress = idx;
        this.store.selectShelf(this.shelfTabForIndex(idx));
      })
      .width('100%')
      .layoutWeight(1)
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  AboutAuthorSheet(profile: AuthorProfile) {
    Scroll() {
      Column({ space: 18 }) {
        Column({ space: 10 }) {
          this.AvatarCircleView(profile, 96, 34, false)
          Row({ space: 8 }) {
            Text(profile.displayName)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(22)
              .fontColor(this.palette.ink)
            if (profile.studioName !== undefined && profile.studioName.length > 0) {
              ArtVennWoodenPlaque({
                studioName: profile.studioName,
                isDark: this.isDark,
                vertical: false,
                fontSizeFp: 11.5
              })
            }
          }
          Text(
            `@${profile.handle}${profile.ipLocation !== undefined && profile.ipLocation.length > 0 ? ' · IP 属地：' + profile.ipLocation : ''}`
          )
            .fontSize(13)
            .fontColor(this.palette.inkThird)
        }
        .width('100%')
        .alignItems(HorizontalAlign.Center)
        .padding({ top: 10 })

        Column({ space: 8 }) {
          Text('书斋简介')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .width('100%')
          Text(profile.bio.length > 0 ? profile.bio : '这位书友尚未留下简介。')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(16)
            .lineHeight(26)
            .fontColor(this.palette.ink)
            .copyOption(CopyOptions.LocalDevice)
            .width('100%')
        }
        .width('100%')
        .padding(16)
        .borderRadius(HDS_CARD_RADIUS_VP)
        .backgroundColor(this.palette.grouped)
      }
      .padding({ left: 16, right: 16, top: 8, bottom: 32 })
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  EditProfileSheet() {
    Scroll() {
      Column({ space: 16 }) {
        // Live SignaturePreview (`60vp` Avatar + Nickname + WoodenPlaque) updating as you type!
        if (this.store.profile !== undefined) {
          Row({ space: 12 }) {
            this.AvatarCircleView(this.store.profile, 56, 20, false)
            Column({ space: 4 }) {
              Row({ space: 8 }) {
                Text(this.store.editDisplayName.trim().length > 0 ? this.store.editDisplayName.trim() : this.store.profile.displayName)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(19)
                  .fontColor(this.palette.ink)
                  .flexShrink(1)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                if (this.store.editStudioBase.trim().length > 0) {
                  ArtVennWoodenPlaque({
                    studioName: `${this.store.editStudioBase.trim()}${this.store.editStudioSuffix.trim()}`,
                    isDark: this.isDark,
                    vertical: false,
                    fontSizeFp: 11
                  })
                }
              }
              Text('落款名章实时预览')
                .fontSize(11)
                .fontColor(this.palette.inkThird)
            }
            .alignItems(HorizontalAlign.Start)
          }
          .width('100%')
          .padding(14)
          .borderRadius(18)
          .backgroundColor(this.palette.grouped)
        }

        TextInput({ placeholder: '昵称', text: this.store.editDisplayName })
          .height(46)
          .borderRadius(16)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .placeholderColor(this.palette.inkThird)
          .caretColor(this.palette.seal)
          .onChange((v: string) => {
            this.store.editDisplayName = v;
          })

        Row({ space: 10 }) {
          TextInput({ placeholder: '斋号主体（1-5字）', text: this.store.editStudioBase })
            .height(46)
            .layoutWeight(2)
            .borderRadius(16)
            .backgroundColor(this.palette.grouped)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .onChange((v: string) => {
              this.store.editStudioBase = v;
            })
          TextInput({ placeholder: '称谓（斋/阁/堂/轩）', text: this.store.editStudioSuffix })
            .height(46)
            .layoutWeight(1)
            .borderRadius(16)
            .backgroundColor(this.palette.grouped)
            .fontColor(this.palette.ink)
            .placeholderColor(this.palette.inkThird)
            .caretColor(this.palette.seal)
            .onChange((v: string) => {
              this.store.editStudioSuffix = v;
            })
        }
        .width('100%')

        TextArea({ placeholder: '简介', text: this.store.editBio })
          .height(104)
          .borderRadius(16)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .placeholderColor(this.palette.inkThird)
          .caretColor(this.palette.seal)
          .onChange((v: string) => {
            this.store.editBio = v;
          })

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        }

        Button(this.store.savingProfile ? '正在保存…' : '保存资料')
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .width('100%')
          .height(46)
          .enabled(!this.store.savingProfile)
          .onClick(async () => {
            await this.store.saveOwnProfileEdits();
          })
      }
      .padding({ left: 16, right: 16, top: 10, bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24 })
    }
    .edgeEffect(EdgeEffect.Spring)
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  RelationshipsSheet() {
    Column() {
      if (this.store.relationshipLoading) {
        Column() {
          LoadingProgress().width(24).height(24).color(this.palette.seal)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.relationshipError.length > 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.lock'),
            headline: this.store.relationshipError,
            isDark: this.isDark
          })
        }
        .padding(24)
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.relationshipItems.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.person'),
            headline: '暂无记录',
            isDark: this.isDark
          })
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 10 }) {
          ForEach(this.store.relationshipItems, (rel: AuthorRelationshipItem) => {
            ListItem() {
              Row({ space: 10 }) {
                Column() {
                  Text(this.authorInitial(rel.displayName))
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(15)
                    .fontColor(this.palette.ink)
                }
                .width(40)
                .height(40)
                .borderRadius(20)
                .justifyContent(FlexAlign.Center)
                .backgroundColor(this.palette.slot)

                Column({ space: 3 }) {
                  Row({ space: 6 }) {
                    Text(rel.displayName)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(16)
                      .fontColor(this.palette.ink)
                      .flexShrink(1)
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    if (rel.studioName !== undefined && rel.studioName.length > 0) {
                      ArtVennWoodenPlaque({
                        studioName: rel.studioName,
                        isDark: this.isDark,
                        vertical: false,
                        fontSizeFp: 10
                      })
                    }
                  }
                  Text(`@${rel.handle}`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1)

                if (this.store.relationshipMode === 'blocks') {
                  Text('解除屏蔽')
                    .fontSize(12)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(this.palette.seal)
                    .padding({ left: 8, top: 6, bottom: 6 })
                    .onClick(() => {
                      this.store.setBlockState(rel.id, false);
                    })
                } else {
                  SymbolGlyph($r('sys.symbol.chevron_right'))
                    .fontSize(14)
                    .fontColor([this.palette.inkThird])
                }
              }
              .width('100%')
              .padding(14)
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(this.palette.raised)
              .onClick(() => {
                if (this.store.relationshipMode !== 'blocks') {
                  this.store.relationshipMode = 'none';
                  this.onOpenAuthor(rel.id);
                }
              })
            }
          }, (rel: AuthorRelationshipItem) => `rel_${rel.id}`)
        }
        .padding({ left: 16, right: 16, top: 8, bottom: 32 })
        .edgeEffect(EdgeEffect.Spring)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  ActiveProfileSheetBuilder() {
    if (this.aboutSheetOpen && this.store.profile !== undefined) {
      this.AboutAuthorSheet(this.store.profile)
    } else if (this.store.editSheetOpen) {
      this.EditProfileSheet()
    } else if (this.store.relationshipMode !== 'none') {
      this.RelationshipsSheet()
    }
  }

  private activeProfileSheetTitle(): string {
    if (this.aboutSheetOpen && this.store.profile !== undefined) {
      return `关于 ${this.store.profile.displayName}`;
    }
    if (this.store.editSheetOpen) {
      return '编辑资料';
    }
    if (this.store.relationshipMode === 'followers') {
      return '粉丝';
    }
    if (this.store.relationshipMode === 'following') {
      return '关注';
    }
    if (this.store.relationshipMode === 'blocks') {
      return '已屏蔽账户';
    }
    return '';
  }

  build() {
    Column() {
      if (this.store.loading && this.store.profile === undefined) {
        Column() {
          LoadingProgress().width(26).height(26).color(this.palette.seal)
        }
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
      } else if (this.store.profile !== undefined) {
        if (this.useTwoLeafSpread && !this.coverFullscreenExpanded) {
          // Unfolded Foldable / Tablet Two-Leaf Studio Spread (`左封右架`):
          // Left leaf showcases the full-height cover portrait & identity; Right leaf presents live artwork shelves!
          Row({ space: 0 }) {
            Column() {
              this.CoverPage(this.store.profile, true)
            }
            .width(this.leftCoverLeafWidthVp)
            .height('100%')
            .clip(true)

            Column()
              .width(0.6)
              .height('100%')
              .backgroundColor(this.palette.borderRule)

            Column() {
              this.ShelvesPage(this.store.profile)
            }
            .layoutWeight(1)
            .height('100%')
          }
          .width('100%')
          .height('100%')
        } else if (this.useTwoLeafSpread && this.coverFullscreenExpanded) {
          this.CoverPage(this.store.profile, false)
        } else {
          // Compact Folded Phone: Native 120fps Vertical Swiper (`Page 0`: Full-Screen CoverPage <-> `Page 1`: ShelvesPage)
          Swiper(this.stageSwiperController) {
            Stack({ alignContent: Alignment.TopStart }) {
              // Rasterize static CoverPage alone into a cached GPU layer; keep animated dim veil as sibling so swipe stays zero-reraster 120fps
              Column() {
                this.CoverPage(this.store.profile, false)
              }
              .width('100%')
              .height('100%')
              .renderGroup(true)

              // Keep dim veil permanently mounted (opacity 0 at rest) to eliminate Frame-1 node-mount stutter!
              Column()
                .width('100%')
                .height('100%')
                .backgroundColor('#000000')
                .opacity(this.coverDimOpacity)
                .hitTestBehavior(HitTestMode.None)
            }
            .width('100%')
            .height('100%')
            .zIndex(0)
            .translate({ y: this.coverParallaxOffsetY })

            Column() {
              this.ShelvesPage(this.store.profile)
            }
            .width('100%')
            .height('100%')
            .zIndex(1)
            .border({ width: { top: 0.6 }, color: this.palette.borderRule })
          }
          .vertical(true)
          .index(this.stageIndex)
          .loop(false)
          .indicator(false)
          .cachedCount(1)
          .effectMode(EdgeEffect.Spring)
          .duration(this.reduceMotion ? 0 : 280)
          .curve(this.reduceMotion ? Curve.Linear : curves.interpolatingSpring(0, 1, 280, 30))
          .onContentDidScroll((_selectedIndex: number, index: number, position: number, mainAxisLength: number) => {
            if (index === 0 && mainAxisLength > 0) {
              // Cancel 70% of Swiper's upward translation on Page 0 so CoverPage glides smoothly at 30% parallax behind ShelvesPage!
              const clamped = Math.max(-1, Math.min(0, position));
              this.coverParallaxOffsetY = -clamped * mainAxisLength * 0.70;
              this.coverDimOpacity = -clamped * 0.24;
            }
          })
          .onAnimationStart((_index: number, targetIndex: number) => {
            if (this.stageIndex !== targetIndex) {
              ArtVennHaptics.trigger('selection_tick');
            }
            this.stageIndex = targetIndex;
            this.notifyBackdropForStage(targetIndex);
          })
          .onAnimationEnd((idx: number) => {
            if (idx === 0) {
              this.coverParallaxOffsetY = 0;
              this.coverDimOpacity = 0;
            }
          })
          .onChange((idx: number) => {
            if (this.stageIndex !== idx) {
              ArtVennHaptics.trigger('selection_tick');
              this.stageIndex = idx;
            }
            if (idx === 0) {
              this.coverParallaxOffsetY = 0;
              this.coverDimOpacity = 0;
            }
            this.notifyBackdropForStage(idx);
          })
          .width('100%')
          .height('100%')
        }
      } else {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.person_crop_circle_fill_1'),
            headline: this.store.errorMessage.length > 0 ? this.store.errorMessage : '无法载入主页',
            primaryActionLabel: '重试',
            isDark: this.isDark,
            onPrimaryAction: () => {
              this.store.openAuthor(this.store.targetAuthorId);
            }
          })
        }
        .padding(24)
        .width('100%')
        .height('100%')
        .justifyContent(FlexAlign.Center)
      }
    }
    .width('100%')
    .height('100%')
    .onAreaChange((_oldArea: Area, newArea: Area) => {
      const w = Number(newArea.width);
      if (Number.isFinite(w) && w > 180 && Math.abs(w - this.measuredWidthVp) >= 1) {
        this.measuredWidthVp = w;
        if (!this.useTwoLeafSpread && this.coverFullscreenExpanded) {
          this.coverFullscreenExpanded = false;
        }
        this.notifyBackdropForStage(this.stageIndex, true);
      }
    })
    .bindSheet($$this.modalSheetPresented, this.ActiveProfileSheetBuilder(), {
      preferType: ART_VENN_ADAPTIVE.sheetPreferType,
      enableHoverMode: true,
      hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: this.activeProfileSheetTitle() },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        if (!this.modalSheetPresented) {
          if (this.aboutSheetOpen) {
            this.aboutSheetOpen = false;
          } else if (this.store.editSheetOpen) {
            this.store.closeEditSheet();
          } else {
            this.store.relationshipMode = 'none';
          }
        }
      }
    })
  }
}
