import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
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
 * Pure Two-Screen Profile (HD2 / HM08):
 * - Page 0: Full-screen cover photo with ONE compact identity group at lower-left
 *   (NO frosted card, NO oversized display name).
 * - Page 1: Shelves (`作品 · 收藏 · 喜欢`) with 3 vp seal-red indicator.
 *   Pulling down from the top of a shelf brings the whole page back to Page 0.
 */
@ComponentV2
export struct ProfileScreen {
  @Param @Require store: ProfileStore;
  @Param isDark: boolean = false;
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

  private avatarImageUrl(profile: AuthorProfile): string {
    if (profile.avatar === undefined) {
      return '';
    }
    return this.resolveMediaUrl(profile.avatar.src);
  }

  @Builder
  ShelfTabPill(tab: ProfileShelfTab, label: string, count: number | undefined) {
    Column({ space: 5 }) {
      Text(count !== undefined ? `${label} ${count}` : label)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(17)
        .fontColor(this.store.activeShelf === tab ? this.palette.seal : this.palette.inkSecond)
      Row()
        .width(this.store.activeShelf === tab ? 22 : 0)
        .height(HARMONY_SPACING.tabIndicatorWidthVp)
        .borderRadius(2)
        .backgroundColor(this.palette.seal)
        .animation({ duration: 250, curve: Curve.FastOutSlowIn })
    }
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.store.selectShelf(tab);
    })
  }

  @Builder
  CoverPage(profile: AuthorProfile) {
    Stack({ alignContent: Alignment.BottomStart }) {
      // Full-bleed cover ground (zero frosted card overlays!)
      if (this.coverImageUrl(profile).length > 0) {
        Image(this.coverImageUrl(profile))
          .width('100%')
          .height('100%')
          .objectFit(ImageFit.Cover)
      } else {
        Column()
          .width('100%')
          .height('100%')
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: this.isDark
              ? [[this.palette.mat, 0.0], [this.palette.paper, 1.0]]
              : [[this.palette.mat, 0.0], [this.palette.paper, 1.0]]
          })
      }

      // Subtle bottom ink-veil gradient ONLY for text legibility when cover exists
      if (this.coverImageUrl(profile).length > 0) {
        Column()
          .width('100%')
          .height('46%')
          .linearGradient({
            direction: GradientDirection.Bottom,
            colors: [['#00000000', 0.0], ['#B31B1A17', 1.0]]
          })
      }

      // Top corner quiet action pills
      Row() {
        if (this.onBack !== undefined) {
          Text('←')
            .fontSize(20)
            .fontColor(this.coverImageUrl(profile).length > 0 ? '#F4F0E6' : this.palette.ink)
            .width(44)
            .height(44)
            .textAlign(TextAlign.Center)
            .onClick(() => {
              if (this.onBack !== undefined) {
                this.onBack();
              }
            })
        }
        Blank()
        if (profile.isOwner) {
          Row({ space: 10 }) {
            Text('封面')
              .fontSize(13)
              .fontColor(this.palette.ink)
              .padding({ left: 12, right: 12, top: 7, bottom: 7 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.palette.raised)
              .opacity(0.9)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onOpenCoverEditor();
              })

            Text('设置')
              .fontSize(13)
              .fontColor(this.palette.ink)
              .padding({ left: 12, right: 12, top: 7, bottom: 7 })
              .borderRadius(HARMONY_RADII.capsuleVp)
              .backgroundColor(this.palette.raised)
              .opacity(0.9)
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.onOpenSettings();
              })
          }
        }
      }
      .width('100%')
      .padding({ left: 16, right: 16, top: 14 })
      .position({ x: 0, y: 0 })

      // ONE compact identity group at lower-left (HD2: no frosted card, no oversized name)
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
                .fontColor(this.coverImageUrl(profile).length > 0 ? '#F4F0E6' : this.palette.ink)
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
              .fontColor(this.coverImageUrl(profile).length > 0 ? '#DED7CA' : this.palette.inkThird)
          }
          .alignItems(HorizontalAlign.Start)
        }

        if (profile.bio.length > 0) {
          Text(profile.bio)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(14)
            .lineHeight(22)
            .fontColor(this.coverImageUrl(profile).length > 0 ? '#EAE4D8' : this.palette.inkSecond)
            .maxLines(3)
        }

        // Compact relationship metrics & single primary action
        Row({ space: 14 }) {
          Text(`作品 ${profile.totals.works}`)
            .fontSize(12)
            .fontColor(this.coverImageUrl(profile).length > 0 ? '#F4F0E6' : this.palette.inkSecond)
          Text(`关注 ${profile.totals.following ?? '仅自己可见'}`)
            .fontSize(12)
            .fontColor(this.coverImageUrl(profile).length > 0 ? '#F4F0E6' : this.palette.inkSecond)
            .onClick(() => {
              this.store.openRelationshipList('following');
            })
          Text(`粉丝 ${profile.totals.followers ?? '仅自己可见'}`)
            .fontSize(12)
            .fontColor(this.coverImageUrl(profile).length > 0 ? '#F4F0E6' : this.palette.inkSecond)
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
              .height(36)
              .onClick(() => {
                this.store.editSheetOpen = true;
              })

            Button('更换头像')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.raised)
              .fontColor(this.palette.inkSecond)
              .fontSize(13)
              .height(36)
              .onClick(() => {
                this.onOpenAvatarEditor();
              })
          } else {
            Button(profile.following ? '已关注' : '关注')
              .type(ButtonType.Capsule)
              .backgroundColor(profile.following ? this.palette.slot : this.palette.seal)
              .fontColor(profile.following ? this.palette.ink : this.palette.onSeal)
              .fontSize(13)
              .height(36)
              .onClick(() => {
                ArtVennHaptics.trigger('toggle_on');
                this.store.toggleFollow();
              })

            Button('屏蔽')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.inkThird)
              .fontSize(12)
              .height(36)
              .onClick(() => {
                this.store.setBlockState(profile.id, true);
              })
          }

          Blank()

          Text('书架 ↓')
            .fontSize(12)
            .fontColor(this.coverImageUrl(profile).length > 0 ? '#DED7CA' : this.palette.inkThird)
            .padding({ left: 8, right: 8, top: 8, bottom: 8 })
            .onClick(() => {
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
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 26 })
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  ShelvesPage(profile: AuthorProfile) {
    Column() {
      Row() {
        Row({ space: 20 }) {
          this.ShelfTabPill('works', '作品', profile.totals.works)
          this.ShelfTabPill('favorites', '收藏', profile.totals.favorites)
          this.ShelfTabPill('likes', '喜欢', profile.totals.likes)
        }
        .layoutWeight(1)

        Text('封面 ↑')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .padding({ left: 8, right: 4, top: 6, bottom: 6 })
          .onClick(() => {
            this.pageSwiper.changeIndex(0, true);
          })
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 14, bottom: 12 })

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
          Text(this.store.shelfNotice).fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.activeShelf === 'works') {
        if (this.store.works.length === 0) {
          Column() {
            Text('暂无公开作品').fontFamily(ArtVennFontRegistry.resolveFamily('editorial')).fontSize(16).fontColor(this.palette.inkThird)
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else {
          List({ space: 18 }) {
            ForEach(this.store.works, (work: PublishedWorkItem) => {
              ListItem() {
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
                .width('100%')
                .alignItems(HorizontalAlign.Start)
                .padding({ top: 10, bottom: 10 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                .onClick(() => {
                  this.onOpenWork(work.id, work.title);
                })
              }
            }, (work: PublishedWorkItem) => `pw_${work.id}`)
          }
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 32 })
          .width('100%')
          .layoutWeight(1)
        }
      } else {
        List({ space: 16 }) {
          ForEach(
            this.store.activeShelf === 'favorites' ? this.store.favorites : this.store.likes,
            (item: DiscoverItem, idx: number) => {
              ListItem() {
                Row() {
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
                  Text('展阅 →').fontSize(12).fontColor(this.palette.seal)
                }
                .width('100%')
                .padding({ top: 10, bottom: 10 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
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
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 32 })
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
          .height(44)
          .onClick(async () => {
            await this.store.saveOwnProfileEdits();
          })
      }
      .padding({ left: 16, right: 16, top: 10, bottom: 32 })
    }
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
          Text('暂无记录').fontSize(14).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 12 }) {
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
                    .fontColor(this.palette.seal)
                    .onClick(() => {
                      this.store.setBlockState(rel.id, false);
                    })
                }
              }
              .width('100%')
              .padding({ top: 10, bottom: 10 })
              .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            }
          }, (rel: AuthorRelationshipItem) => `rel_${rel.id}`)
        }
        .padding({ left: 16, right: 16, bottom: 32 })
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
        // Vertical 2-page Swiper: Page 0 full-screen cover, Page 1 shelves (pulling down returns to photo!)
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
        Column({ space: 12 }) {
          Text(this.store.errorMessage.length > 0 ? this.store.errorMessage : '无法载入主页')
            .fontSize(14)
            .fontColor(this.palette.inkSecond)
          Button('重试')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .height(38)
            .onClick(() => {
              this.store.openAuthor(this.store.targetAuthorId);
            })
        }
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
