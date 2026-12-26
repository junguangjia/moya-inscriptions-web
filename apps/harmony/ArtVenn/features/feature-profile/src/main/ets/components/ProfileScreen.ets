import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HDS_FLOATING_TAB_CLEARANCE_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  HdsSegmentControl,
  HdsSegmentOption,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  AuthorProfile,
  AuthorRelationshipItem,
  DiscoverItem,
  PublishedWorkItem
} from '@artvenn/core-model';
import { ProfileShelfTab, ProfileStore } from '../state/ProfileStore';

/**
 * Pure HarmonyOS 6 HDS Two-Screen Profile:
 * - Page 0: Full-bleed cover ground with ONE compact identity group at lower-left
 *   (NO frosted card, NO oversized name) and native circular `SymbolGlyph` actions.
 * - Page 1: Shelves (`作品 · 收藏 · 喜欢`) using `HdsSegmentControl`, 20 vp rounded
 *   HarmonyOS shelf cards, `HdsEmptyStateView`, and `EdgeEffect.Spring`.
 */
@ComponentV2
export struct ProfileScreen {
  @Param @Require store: ProfileStore;
  @Param isDark: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onOpenSettings: () => void = () => {};
  @Param onOpenAvatarEditor: () => void = () => {};
  @Param onOpenCoverEditor: () => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onOpenCatalog: (catalogId: string, titleHint: string) => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onBack: (() => void) | undefined = undefined;

  @Local private modalSheetPresented: boolean = false;
  private readonly pageSwiper: SwiperController = new SwiperController();

  @Computed
  get activeProfileSheetKind(): string {
    if (this.store.editSheetOpen) {
      return 'edit';
    }
    if (this.store.relationshipMode !== 'none') {
      return this.store.relationshipMode;
    }
    return '';
  }

  @Monitor('activeProfileSheetKind')
  onActiveProfileSheetKindChanged(): void {
    this.modalSheetPresented = this.activeProfileSheetKind.length > 0;
  }

  aboutToAppear(): void {
    this.modalSheetPresented = this.activeProfileSheetKind.length > 0;
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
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

  private shelfSegments(profile: AuthorProfile): ReadonlyArray<HdsSegmentOption> {
    return [
      { id: 'works', label: `作品 ${profile.totals.works}` },
      {
        id: 'favorites',
        label: profile.totals.favorites !== undefined ? `收藏 ${profile.totals.favorites}` : '收藏'
      },
      {
        id: 'likes',
        label: profile.totals.likes !== undefined ? `喜欢 ${profile.totals.likes}` : '喜欢'
      }
    ];
  }

  @Builder
  CoverPage(profile: AuthorProfile) {
    Stack({ alignContent: Alignment.BottomStart }) {
      if (this.coverImageUrl(profile).length > 0) {
        Image(this.coverImageUrl(profile))
          .width('100%')
          .height('100%')
          .objectFit(ImageFit.Cover)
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
      } else {
        Column()
          .width('100%')
          .height('100%')
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [[this.palette.mat, 0.0], [this.palette.paper, 1.0]]
          })
      }

      if (this.hasDarkCoverBackdrop(profile)) {
        Column()
          .width('100%')
          .height('54%')
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [['#00000000', 0.0], ['#CC1B1A17', 1.0]]
          })
      }

      // Top corner HDS circular icon actions
      Row({ space: 10 }) {
        if (this.onBack !== undefined) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.chevron_left'),
            label: '返回',
            isDark: this.isDark,
            onTap: () => {
              if (this.onBack !== undefined) {
                this.onBack();
              }
            }
          })
        }
        Blank()
        if (profile.isOwner) {
          HdsCircularIconButton({
            symbol: $r('sys.symbol.picture'),
            label: '更换封面',
            isDark: this.isDark,
            onTap: () => {
              this.onOpenCoverEditor();
            }
          })
          HdsCircularIconButton({
            symbol: $r('sys.symbol.gearshape'),
            label: '设置',
            isDark: this.isDark,
            onTap: () => {
              this.onOpenSettings();
            }
          })
        }
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 48 })
      .position({ x: 0, y: 0 })

      // ONE compact identity group at lower-left (HD2: zero frosted card, no oversized name)
      Column({ space: 10 }) {
        Row({ space: 12 }) {
          if (this.avatarImageUrl(profile).length > 0) {
            Image(this.avatarImageUrl(profile))
              .width(56)
              .height(56)
              .borderRadius(28)
              .objectFit(ImageFit.Cover)
              .onClick(() => {
                if (profile.isOwner) {
                  this.onOpenAvatarEditor();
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
            .width(56)
            .height(56)
            .borderRadius(28)
            .clip(true)
            .border({ width: 1.2, color: this.palette.seal })
            .onClick(() => {
              if (profile.isOwner) {
                this.onOpenAvatarEditor();
              }
            })
          } else {
            Column() {
              Text(profile.displayName.slice(0, 1))
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(22)
                .fontColor(this.palette.ink)
            }
            .width(56)
            .height(56)
            .borderRadius(28)
            .justifyContent(FlexAlign.Center)
            .backgroundColor(this.palette.raised)
            .border({ width: 0.7, color: this.palette.borderRule })
            .onClick(() => {
              if (profile.isOwner) {
                this.onOpenAvatarEditor();
              }
            })
          }

          Column({ space: 3 }) {
            Row({ space: 8 }) {
              Text(profile.displayName)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(20)
                .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.ink)
              if (profile.studioName !== undefined && profile.studioName.length > 0) {
                Text(profile.studioName)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(11)
                  .fontColor(this.palette.seal)
                  .padding({ left: 6, right: 6, top: 2, bottom: 2 })
                  .borderRadius(HARMONY_RADII.sealStampVp)
                  .backgroundColor(this.palette.paper)
                  .border({ width: 0.6, color: this.palette.seal })
              }
            }
            Text(
              `@${profile.handle}${profile.ipLocation !== undefined && profile.ipLocation.length > 0 ? ' · ' + profile.ipLocation : ''}`
            )
              .fontSize(12)
              .fontColor(this.hasDarkCoverBackdrop(profile) ? '#DED7CA' : this.palette.inkThird)
          }
          .alignItems(HorizontalAlign.Start)
        }

        if (profile.bio.length > 0) {
          Text(profile.bio)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(14)
            .lineHeight(22)
            .fontColor(this.hasDarkCoverBackdrop(profile) ? '#EAE4D8' : this.palette.inkSecond)
            .maxLines(3)
        }

        Row({ space: 14 }) {
          Text(`作品 ${profile.totals.works}`)
            .fontSize(12)
            .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.inkSecond)
          Text(`关注 ${profile.totals.following ?? '仅自己可见'}`)
            .fontSize(12)
            .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.inkSecond)
            .onClick(() => {
              this.store.openRelationshipList('following');
            })
          Text(`粉丝 ${profile.totals.followers ?? '仅自己可见'}`)
            .fontSize(12)
            .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.inkSecond)
            .onClick(() => {
              this.store.openRelationshipList('followers');
            })
        }

        Row({ space: 10 }) {
          if (profile.isOwner) {
            Button('编辑资料')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.raised)
              .fontColor(this.palette.ink)
              .fontSize(13)
              .height(38)
              .onClick(() => {
                this.store.editSheetOpen = true;
              })

            Button('更换头像')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.raised)
              .fontColor(this.palette.inkSecond)
              .fontSize(13)
              .height(38)
              .onClick(() => {
                this.onOpenAvatarEditor();
              })
          } else {
            Button(profile.following ? '已关注' : '关注')
              .type(ButtonType.Capsule)
              .backgroundColor(profile.following ? this.palette.slot : this.palette.seal)
              .fontColor(profile.following ? this.palette.ink : this.palette.onSeal)
              .fontSize(13)
              .height(38)
              .onClick(() => {
                ArtVennHaptics.trigger('toggle_on');
                this.store.toggleFollow();
              })

            Button('屏蔽')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.inkThird)
              .fontSize(12)
              .height(38)
              .onClick(() => {
                this.store.setBlockState(profile.id, true);
              })
          }

          Blank()

          Row({ space: 4 }) {
            Text('书架')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.inkSecond)
            SymbolGlyph($r('sys.symbol.chevron_down'))
              .fontSize(12)
              .fontColor([this.hasDarkCoverBackdrop(profile) ? '#F4F0E6' : this.palette.inkSecond])
          }
          .padding({ left: 10, right: 10, top: 8, bottom: 8 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.hasDarkCoverBackdrop(profile) ? '#441B1A17' : this.palette.slot)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.pageSwiper.changeIndex(1, true);
          })
        }
        .width('100%')

        if (this.store.errorMessage.length > 0) {
          Text(this.store.errorMessage)
            .fontSize(12)
            .fontColor(this.palette.seal)
            .width('100%')
        } else if (this.store.statusMessage.length > 0) {
          Text(this.store.statusMessage)
            .fontSize(12)
            .fontColor(this.coverImageUrl(profile).length > 0 ? '#F4F0E6' : this.palette.inkSecond)
            .width('100%')
        }
      }
      .width('100%')
      .alignItems(HorizontalAlign.Start)
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        bottom: this.onBack !== undefined ? 30 : HDS_FLOATING_TAB_CLEARANCE_VP
      })
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  ShelvesPage(profile: AuthorProfile) {
    Column() {
      Row({ space: 10 }) {
        Column() {
          HdsSegmentControl({
            options: this.shelfSegments(profile),
            selectedId: this.store.activeShelf,
            isDark: this.isDark,
            onSelect: (id: string) => {
              this.store.selectShelf(id as ProfileShelfTab);
            }
          })
        }
        .layoutWeight(1)

        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_up'),
          label: '返回封面',
          isDark: this.isDark,
          onTap: () => {
            this.pageSwiper.changeIndex(0, true);
          }
        })
      }
      .width('100%')
      .padding({
        left: HARMONY_SPACING.sideMarginVp,
        right: HARMONY_SPACING.sideMarginVp,
        top: 48,
        bottom: 12
      })

      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage)
          .fontSize(12)
          .fontColor(this.palette.seal)
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 8 })
      } else if (this.store.statusMessage.length > 0) {
        Text(this.store.statusMessage)
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 8 })
      }

      if (this.store.shelfLoading) {
        Column() {
          LoadingProgress().width(24).height(24).color(this.palette.seal)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.shelfNotice.length > 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.info_circle'),
            headline: this.store.shelfNotice,
            isDark: this.isDark
          })
        }
        .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.activeShelf === 'works') {
        if (this.store.works.length === 0) {
          Column() {
            HdsEmptyStateView({
              symbol: $r('sys.symbol.paintbrush_pointed'),
              headline: '暂无公开作品',
              body: '发布的书法与碑帖临习将陈列于此。',
              isDark: this.isDark
            })
          }
          .padding({ left: 20, right: 20, bottom: HDS_FLOATING_TAB_CLEARANCE_VP })
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else {
          List({ space: 12 }) {
            ForEach(this.store.works, (work: PublishedWorkItem) => {
              ListItem() {
                Row({ space: 12 }) {
                  if (work.coverSrc !== undefined && this.resolveMediaUrl(work.coverSrc).length > 0) {
                    Image(this.resolveMediaUrl(work.coverSrc))
                      .width(58)
                      .height(58)
                      .borderRadius(12)
                      .objectFit(ImageFit.Cover)
                      .backgroundColor(this.palette.mat)
                  } else if (this.qaShowcaseEnabled && work.id.startsWith('qa-synthetic-')) {
                    Column() {
                      ArtVennArtworkPlate({
                        itemId: work.id,
                        mediaId: work.coverMediaId ?? '',
                        title: work.title,
                        subtitle: '',
                        isDark: this.isDark,
                        allowQaShowcase: this.qaShowcaseEnabled
                      })
                    }
                    .width(58)
                    .height(58)
                    .borderRadius(12)
                    .clip(true)
                  }
                  Column({ space: 6 }) {
                    Text(work.title.length > 0 ? work.title : '无题作品')
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(18)
                      .fontColor(this.palette.ink)
                    if (work.text.length > 0) {
                      Text(work.text)
                        .fontSize(14)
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
                .padding(16)
                .borderRadius(HDS_CARD_RADIUS_VP)
                .backgroundColor(this.palette.raised)
                .border({ width: 0.5, color: this.palette.borderRule })
                .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                .onClick(() => {
                  this.onOpenWork(work.id, work.title);
                })
              }
            }, (work: PublishedWorkItem) => `pw_${work.id}`)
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
        }
      } else {
        List({ space: 12 }) {
          ForEach(
            this.store.activeShelf === 'favorites' ? this.store.favorites : this.store.likes,
            (item: DiscoverItem, idx: number) => {
              ListItem() {
                Row({ space: 12 }) {
                  if (item.media !== undefined && this.resolveMediaUrl(item.media.src).length > 0) {
                    Image(this.resolveMediaUrl(item.media.src))
                      .width(54)
                      .height(54)
                      .borderRadius(10)
                      .objectFit(ImageFit.Cover)
                      .backgroundColor(this.palette.mat)
                  } else if (this.qaShowcaseEnabled && item.target.id.startsWith('qa-synthetic-')) {
                    Column() {
                      ArtVennArtworkPlate({
                        itemId: item.target.id,
                        mediaId: item.media?.id ?? '',
                        title: item.title,
                        subtitle: '',
                        isDark: this.isDark,
                        allowQaShowcase: this.qaShowcaseEnabled
                      })
                    }
                    .width(54)
                    .height(54)
                    .borderRadius(10)
                    .clip(true)
                  }
                  Column({ space: 4 }) {
                    Text(item.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(17)
                      .fontColor(this.palette.ink)
                    if (item.periodLabel !== undefined) {
                      Text(item.periodLabel).fontSize(12).fontColor(this.palette.inkThird)
                    }
                  }
                  .alignItems(HorizontalAlign.Start)
                  .layoutWeight(1)

                  Row({ space: 2 }) {
                    Text('展阅').fontSize(12).fontWeight(FontWeight.Medium).fontColor(this.palette.seal)
                    SymbolGlyph($r('sys.symbol.chevron_right'))
                      .fontSize(12)
                      .fontColor([this.palette.seal])
                  }
                }
                .width('100%')
                .padding(16)
                .borderRadius(HDS_CARD_RADIUS_VP)
                .backgroundColor(this.palette.raised)
                .border({ width: 0.5, color: this.palette.borderRule })
                .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                .onClick(() => {
                  if (item.target.type === 'catalog') {
                    this.onOpenCatalog(item.target.id, item.title);
                  } else {
                    this.onOpenWork(item.target.id, item.title);
                  }
                })
              }
            },
            (item: DiscoverItem, idx: number) => `ps_${this.store.activeShelf}_${item.target.id}_${idx}`
          )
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
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  EditProfileSheet() {
    Scroll() {
      Column({ space: 16 }) {
        TextInput({ placeholder: '昵称', text: this.store.editDisplayName })
          .height(44)
          .borderRadius(HARMONY_RADII.inputFieldVp)
          .backgroundColor(this.palette.slot)
          .onChange((v: string) => {
            this.store.editDisplayName = v;
          })

        Row({ space: 10 }) {
          TextInput({ placeholder: '斋号主体（1-5字）', text: this.store.editStudioBase })
            .height(44)
            .layoutWeight(2)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .onChange((v: string) => {
              this.store.editStudioBase = v;
            })
          TextInput({ placeholder: '后缀（如 斋/阁）', text: this.store.editStudioSuffix })
            .height(44)
            .layoutWeight(1)
            .borderRadius(HARMONY_RADII.inputFieldVp)
            .backgroundColor(this.palette.slot)
            .onChange((v: string) => {
              this.store.editStudioSuffix = v;
            })
        }
        .width('100%')

        TextArea({ placeholder: '简介', text: this.store.editBio })
          .height(100)
          .borderRadius(HARMONY_RADII.filterCellVp)
          .backgroundColor(this.palette.slot)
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
          .onClick(async () => {
            await this.store.saveOwnProfileEdits();
          })
      }
      .padding({ left: 16, right: 16, top: 10, bottom: 32 })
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
              Row() {
                Column({ space: 2 }) {
                  Text(rel.displayName)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(16)
                    .fontColor(this.palette.ink)
                  Text(`@${rel.handle}${rel.studioName !== undefined ? ' · ' + rel.studioName : ''}`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                }
                .alignItems(HorizontalAlign.Start)
                .layoutWeight(1)
                .onClick(() => {
                  this.store.relationshipMode = 'none';
                  this.onOpenAuthor(rel.id);
                })

                if (this.store.relationshipMode === 'blocks') {
                  Text('解除屏蔽')
                    .fontSize(12)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(this.palette.seal)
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
              .border({ width: 0.5, color: this.palette.borderRule })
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
    if (this.store.editSheetOpen) {
      this.EditProfileSheet()
    } else if (this.store.relationshipMode !== 'none') {
      this.RelationshipsSheet()
    }
  }

  private activeProfileSheetTitle(): string {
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
        Swiper(this.pageSwiper) {
          this.CoverPage(this.store.profile)
          this.ShelvesPage(this.store.profile)
        }
        .vertical(true)
        .loop(false)
        .indicator(false)
        .width('100%')
        .height('100%')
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
    .bindSheet($$this.modalSheetPresented, this.ActiveProfileSheetBuilder(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      title: { title: this.activeProfileSheetTitle() },
      backgroundColor: this.palette.paper,
      dragBar: true,
      onDisappear: () => {
        if (!this.modalSheetPresented) {
          if (this.store.editSheetOpen) {
            this.store.editSheetOpen = false;
          } else {
            this.store.relationshipMode = 'none';
          }
        }
      }
    })
  }
}
