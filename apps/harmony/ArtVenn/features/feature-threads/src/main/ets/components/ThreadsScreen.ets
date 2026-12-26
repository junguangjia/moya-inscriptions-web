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
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { PublishedWorkItem, ThreadSummary } from '@artvenn/core-model';
import { PROPOSE_THREAD_CANONICAL_NOTICE, ThreadsStore } from '../state/ThreadsStore';

/**
 * Pure HarmonyOS 6 HDS `近闻 › 话题` heat-ranked Threads list, thread detail with
 * `参与话题`, and user-proposed Thread sheet.
 */
@ComponentV2
export struct ThreadsScreen {
  @Param @Require store: ThreadsStore;
  @Param isDark: boolean = false;
  @Param isSignedIn: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param onRequestSignIn: () => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onParticipateThread: (thread: ThreadSummary) => void = () => {};
  @Param onReportThread: (threadId: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Builder
  ProposeThreadSheetContent() {
    Column({ space: 16 }) {
      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
      }

      TextInput({ placeholder: '话题标题（单行，简洁明确）', text: this.store.proposeTitleInput })
        .height(46)
        .borderRadius(HARMONY_RADII.inputFieldVp)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .padding({ left: 16, right: 16 })
        .onChange((v: string) => {
          this.store.proposeTitleInput = v;
        })

      TextArea({ placeholder: '话题说明（选填，补充背景与范围）', text: this.store.proposeDescriptionInput })
        .height(110)
        .borderRadius(HARMONY_RADII.replyBannerVp)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .onChange((v: string) => {
          this.store.proposeDescriptionInput = v;
        })

      Text(PROPOSE_THREAD_CANONICAL_NOTICE)
        .fontSize(12)
        .lineHeight(18)
        .fontColor(this.palette.inkThird)
        .width('100%')

      Button(this.store.proposing ? '正在发布…' : '提出话题')
        .type(ButtonType.Capsule)
        .backgroundColor(this.palette.seal)
        .fontColor(this.palette.onSeal)
        .width('100%')
        .height(46)
        .enabled(!this.store.proposing)
        .onClick(async () => {
          const ok = await this.store.submitProposedThread();
          if (ok) {
            ArtVennHaptics.trigger('success');
          }
        })
    }
    .width('100%')
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 8, bottom: 28 })
    .backgroundColor(this.palette.paper)
  }

  build() {
    Column() {
      if (this.store.selectedThread !== undefined) {
        Column({ space: 12 }) {
          Row({ space: 10 }) {
            HdsCircularIconButton({
              symbol: $r('sys.symbol.chevron_left'),
              label: '返回话题',
              isDark: this.isDark,
              onTap: () => {
                this.store.closeThreadDetail();
              }
            })
            Text('话题详情')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(15)
              .fontColor(this.palette.inkSecond)
              .layoutWeight(1)
            HdsCircularIconButton({
              symbol: $r('sys.symbol.flag'),
              label: '举报话题',
              isDark: this.isDark,
              onTap: () => {
                if (this.store.selectedThread !== undefined) {
                  this.onReportThread(this.store.selectedThread.id);
                }
              }
            })
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 4 })

          Scroll() {
            Column({ space: 14 }) {
              Column({ space: 12 }) {
                Text(this.store.selectedThread.title)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(24)
                  .fontColor(this.palette.ink)
                  .width('100%')

                if (this.store.selectedThread.description.length > 0) {
                  Text(this.store.selectedThread.description)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(16)
                    .lineHeight(26)
                    .fontColor(this.palette.inkSecond)
                    .width('100%')
                }

                Row({ space: 12 }) {
                  Text(`${this.store.selectedThread.postCount} 篇作品 · 热度 ${Math.round(this.store.selectedThread.heat)}`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                    .layoutWeight(1)
                  if (this.store.selectedThread.status === 'open') {
                    Button('参与话题')
                      .type(ButtonType.Capsule)
                      .backgroundColor(this.palette.seal)
                      .fontColor(this.palette.onSeal)
                      .fontSize(13)
                      .height(38)
                      .onClick(() => {
                        if (!this.isSignedIn) {
                          this.onRequestSignIn();
                          return;
                        }
                        if (this.store.selectedThread !== undefined) {
                          this.onParticipateThread(this.store.selectedThread);
                        }
                      })
                  }
                }
                .width('100%')
              }
              .width('100%')
              .padding(18)
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(this.palette.raised)
              .border({ width: 0.5, color: this.palette.borderRule })

              if (this.store.detailLoading) {
                LoadingProgress().width(24).height(24).color(this.palette.seal)
              } else if (this.store.threadPosts.length === 0) {
                HdsEmptyStateView({
                  symbol: $r('sys.symbol.ellipsis_message'),
                  headline: '该话题下尚无公开作品',
                  body: '点击上方「参与话题」发布你的第一篇临习或心得。',
                  isDark: this.isDark
                })
              } else {
                ForEach(this.store.threadPosts.slice(), (post: PublishedWorkItem) => {
                  Column({ space: 8 }) {
                    if (this.qaShowcaseEnabled && post.id.startsWith('qa-synthetic-')) {
                      Column() {
                        ArtVennArtworkPlate({
                          itemId: post.id,
                          mediaId: post.coverMediaId ?? '',
                          title: post.title,
                          subtitle: post.authorName,
                          isDark: this.isDark,
                          allowQaShowcase: this.qaShowcaseEnabled
                        })
                      }
                      .width('100%')
                      .height(152)
                      .borderRadius(12)
                      .clip(true)
                    }
                    Text(post.title.length > 0 ? post.title : '无题')
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(19)
                      .fontColor(this.palette.ink)
                      .width('100%')
                    Text(`${post.authorName}${post.authorStudioName !== undefined ? ' · ' + post.authorStudioName : ''}`)
                      .fontSize(12)
                      .fontColor(this.palette.inkThird)
                      .width('100%')
                    if (post.text.length > 0) {
                      Text(post.text)
                        .fontSize(14)
                        .maxLines(3)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                        .fontColor(this.palette.inkSecond)
                        .width('100%')
                    }
                  }
                  .width('100%')
                  .padding(16)
                  .borderRadius(HDS_CARD_RADIUS_VP)
                  .backgroundColor(this.palette.raised)
                  .border({ width: 0.5, color: this.palette.borderRule })
                  .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                  .onClick(() => {
                    this.onOpenWork(post.id, post.title);
                  })
                }, (post: PublishedWorkItem) => post.id)
              }
            }
            .padding({
              left: HARMONY_SPACING.sideMarginVp,
              right: HARMONY_SPACING.sideMarginVp,
              bottom: HDS_FLOATING_TAB_CLEARANCE_VP
            })
          }
          .edgeEffect(EdgeEffect.Spring)
          .scrollBar(BarState.Off)
          .layoutWeight(1)
        }
        .width('100%')
        .height('100%')
      } else {
        Row() {
          Text('热度话题')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Row({ space: 5 }) {
            SymbolGlyph($r('sys.symbol.plus'))
              .fontSize(13)
              .fontColor([this.palette.onSeal])
            Text('提出话题')
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.onSeal)
          }
          .height(34)
          .padding({ left: 12, right: 14 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.seal)
          .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.95 })
          .onClick(() => {
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            this.store.errorMessage = '';
            this.store.proposeSheetOpen = true;
          })
        }
        .width('100%')
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 4, bottom: 10 })

        if (this.store.statusMessage.length > 0) {
          Text(this.store.statusMessage)
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 6 })
            .width('100%')
        }

        if (this.store.loading && this.store.threads.length === 0) {
          Column() {
            LoadingProgress().width(26).height(26).color(this.palette.seal)
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else if (this.store.threads.length === 0) {
          Column() {
            HdsEmptyStateView({
              symbol: $r('sys.symbol.ellipsis_message'),
              headline: this.store.errorMessage.length > 0 ? '话题暂不可用' : '暂无公开话题',
              body: this.store.errorMessage.length > 0 ? this.store.errorMessage : '可点击右上角「提出话题」发起讨论。',
              primaryActionLabel: this.store.errorMessage.length > 0 ? '重试' : '',
              secondaryActionLabel: this.store.errorMessage.length > 0 && this.onEnableQaShowcase !== undefined ? '载入全量模拟内容' : '',
              isDark: this.isDark,
              onPrimaryAction: () => {
                this.store.loadThreads(true);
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
        } else {
          List({ space: 12 }) {
            ForEach(this.store.threads.slice(), (thread: ThreadSummary) => {
              ListItem() {
                Column({ space: 6 }) {
                  Row({ space: 8 }) {
                    if (thread.unread === true) {
                      Row().width(6).height(6).borderRadius(3).backgroundColor(this.palette.seal)
                    }
                    Text(thread.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(19)
                      .fontColor(this.palette.ink)
                      .layoutWeight(1)
                    if (thread.status === 'closed') {
                      Text('已结题')
                        .fontSize(11)
                        .fontColor(this.palette.inkThird)
                        .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                        .borderRadius(HARMONY_RADII.capsuleVp)
                        .backgroundColor(this.palette.slot)
                    } else {
                      SymbolGlyph($r('sys.symbol.chevron_right'))
                        .fontSize(14)
                        .fontColor([this.palette.inkThird])
                    }
                  }
                  .width('100%')

                  if (thread.description.length > 0) {
                    Text(thread.description)
                      .fontSize(14)
                      .maxLines(2)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                      .fontColor(this.palette.inkSecond)
                      .width('100%')
                  }

                  Text(`${thread.postCount} 篇作品 · 热度 ${Math.round(thread.heat)}`)
                    .fontSize(12)
                    .fontColor(this.palette.inkThird)
                    .width('100%')
                }
                .width('100%')
                .padding(16)
                .borderRadius(HDS_CARD_RADIUS_VP)
                .backgroundColor(this.palette.raised)
                .border({ width: 0.5, color: this.palette.borderRule })
                .shadow(this.isDark ? undefined : ShadowStyle.OUTER_DEFAULT_XS)
                .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.openThread(thread.id, this.isSignedIn);
                })
              }
            }, (thread: ThreadSummary) => `${thread.id}_${thread.unread === true ? 'u' : 'r'}`)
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
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
    .bindSheet($$this.store.proposeSheetOpen, this.ProposeThreadSheetContent(), {
      height: SheetSize.MEDIUM,
      dragBar: true,
      showClose: true,
      title: { title: '提出话题' },
      backgroundColor: this.palette.paper
    })
  }
}
