import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { PublishedWorkItem, ThreadSummary } from '@artvenn/core-model';
import { PROPOSE_THREAD_CANONICAL_NOTICE, ThreadsStore } from '../state/ThreadsStore';

/**
 * `近闻 › 话题` heat-ranked Threads list, thread detail with `参与话题`,
 * and user-proposed Thread sheet (HM12 / H3).
 */
@ComponentV2
export struct ThreadsScreen {
  @Param @Require store: ThreadsStore;
  @Param isDark: boolean = false;
  @Param isSignedIn: boolean = false;
  @Param onRequestSignIn: () => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onParticipateThread: (thread: ThreadSummary) => void = () => {};
  @Param onReportThread: (threadId: string) => void = () => {};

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
        // Thread Detail View
        Column({ space: 12 }) {
          Row() {
            Text('← 返回话题')
              .fontSize(14)
              .fontColor(this.palette.inkSecond)
              .onClick(() => {
                this.store.closeThreadDetail();
              })
            Blank()
            Text('举报')
              .fontSize(12)
              .fontColor(this.palette.inkThird)
              .onClick(() => {
                if (this.store.selectedThread !== undefined) {
                  this.onReportThread(this.store.selectedThread.id);
                }
              })
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10 })

          Scroll() {
            Column({ space: 16 }) {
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
                    .height(36)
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
              .padding({ bottom: 8 })
              .border({ width: { bottom: 0.6 }, color: this.palette.borderRule })

              if (this.store.detailLoading) {
                LoadingProgress().width(24).height(24).color(this.palette.seal)
              } else if (this.store.threadPosts.length === 0) {
                Text('该话题下尚无公开作品。')
                  .fontSize(14)
                  .fontColor(this.palette.inkThird)
                  .padding({ top: 24 })
              } else {
                ForEach(this.store.threadPosts.slice(), (post: PublishedWorkItem) => {
                  Column({ space: 6 }) {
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
                  .padding({ top: 12, bottom: 12 })
                  .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                  .onClick(() => {
                    this.onOpenWork(post.id, post.title);
                  })
                }, (post: PublishedWorkItem) => post.id)
              }
            }
            .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 48 })
          }
          .layoutWeight(1)
        }
        .width('100%')
        .height('100%')
      } else {
        // Threads Heat List
        Row() {
          Text('热度话题')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(22)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Button('提出话题')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .fontSize(12)
            .height(34)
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
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: 8 })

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
          Column({ space: 10 }) {
            Text('暂无公开话题')
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(18)
              .fontColor(this.palette.inkSecond)
            Text('可点击右上角「提出话题」发起讨论。')
              .fontSize(13)
              .fontColor(this.palette.inkThird)
          }
          .width('100%')
          .layoutWeight(1)
          .justifyContent(FlexAlign.Center)
        } else {
          List() {
            ForEach(this.store.threads.slice(), (thread: ThreadSummary) => {
              ListItem() {
                Column({ space: 6 }) {
                  Row({ space: 8 }) {
                    if (thread.unread === true) {
                      Row().width(6).height(6).borderRadius(3).backgroundColor(this.palette.seal)
                    }
                    Text(thread.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(20)
                      .fontColor(this.palette.ink)
                      .layoutWeight(1)
                    if (thread.status === 'closed') {
                      Text('已结题').fontSize(11).fontColor(this.palette.inkThird)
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
                .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 14, bottom: 14 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.store.openThread(thread.id, this.isSignedIn);
                })
              }
            }, (thread: ThreadSummary) => `${thread.id}_${thread.unread === true ? 'u' : 'r'}`)
          }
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
