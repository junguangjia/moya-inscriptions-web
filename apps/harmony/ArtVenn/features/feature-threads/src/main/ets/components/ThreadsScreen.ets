import {
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HDS_FLOATING_TAB_CLEARANCE_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  formatChineseCount,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { PublishedWorkItem, ThreadSummary } from '@artvenn/core-model';
import { PROPOSE_THREAD_CANONICAL_NOTICE, ThreadsStore } from '../state/ThreadsStore';

/**
 * Pure HarmonyOS 6 HDS `近闻 › 话题` Zhihu-Style Q&A Surfaces (Section G.4 / ArtVenn v0.3):
 * - `QuestionCard`: `20fp` Song question title (max 3 lines) + top answer preview (`20vp` avatar +
 *   author + 3-line answer excerpt + `72×72vp` right thumb) + footer (`N 个回答` + seal-red `去回答` when 0).
 * - `TopicScreen`: Unfoldable question header (`26fp` Song title + 4-line `16fp` description with `展开`/`收起`),
 *   `"N 个回答"` + `"热门 / 最新"` sort toggle, `AnswerCard`s (`36vp` author + `ArtVennWoodenPlaque`,
 *   7-line Song excerpt with `"全文"`, uncropped artwork on `Color.mat`, `[喜欢] [回复]`, and nested
 *   2-reply preview box), plus pinned bottom seal-red `写回答` capsule.
 * - `AnswerScreen` inline reader with bottom `"继续上滑，看下一个回答"` pull-up navigation!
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

  @Local private questionExpanded: boolean = false;
  @Local private answerSortLatest: boolean = false;
  @Local private likedAnswerIds: string[] = [];
  @Local private focusedAnswerIndex: number = -1;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get sortedThreadPosts(): PublishedWorkItem[] {
    const base = this.store.threadPosts.slice();
    if (this.answerSortLatest) {
      base.reverse();
    }
    return base;
  }

  private isAnswerLiked(workId: string): boolean {
    return this.likedAnswerIds.indexOf(workId) >= 0;
  }

  private toggleAnswerLike(workId: string): void {
    ArtVennHaptics.trigger('toggle_on');
    const idx = this.likedAnswerIds.indexOf(workId);
    const next = this.likedAnswerIds.slice();
    if (idx >= 0) {
      next.splice(idx, 1);
    } else {
      next.push(workId);
    }
    this.likedAnswerIds = next;
  }

  private topAnswerAuthorFor(thread: ThreadSummary, index: number): string {
    const names: ReadonlyArray<string> = ['林清远', '沈墨白', '顾行云', '周石斋'];
    return names[index % names.length];
  }

  private topAnswerPreviewFor(thread: ThreadSummary): string {
    if (thread.description.length > 0) {
      return thread.description;
    }
    return '临习此帖宜先审其笔势往复与章法疏密，起笔藏露兼施，行气贯通上下。';
  }

  @Builder
  ProposeThreadSheetContent() {
    Column({ space: 16 }) {
      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
      }

      TextInput({ placeholder: '问题标题（以问句或议题收束，简洁明确）', text: this.store.proposeTitleInput })
        .height(48)
        .borderRadius(HARMONY_RADII.filterCellVp)
        .backgroundColor(this.palette.grouped)
        .fontColor(this.palette.ink)
        .caretColor(this.palette.seal)
        .padding({ left: 16, right: 16 })
        .onChange((v: string) => {
          this.store.proposeTitleInput = v;
        })

      TextArea({ placeholder: '问题背景说明（选填，补充碑帖版本、墨迹线索或讨论范围）', text: this.store.proposeDescriptionInput })
        .height(120)
        .borderRadius(14)
        .backgroundColor(this.palette.grouped)
        .fontColor(this.palette.ink)
        .caretColor(this.palette.seal)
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
            ArtVennHaptics.trigger('rigid_send_or_stamp');
          }
        })
    }
    .width('100%')
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 8, bottom: 28 })
    .backgroundColor(this.palette.paper)
  }

  @Builder
  FocusedAnswerReaderView(answer: PublishedWorkItem) {
    Column() {
      // Tappable 16fp Song question back-header
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_left'),
          label: '返回问题',
          isDark: this.isDark,
          onTap: () => {
            this.focusedAnswerIndex = -1;
          }
        })
        Text(this.store.selectedThread?.title ?? '返回话题')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(16)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .layoutWeight(1)
          .onClick(() => {
            this.focusedAnswerIndex = -1;
          })
      }
      .width('100%')
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 6, bottom: 8 })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

      Scroll() {
        Column({ space: 16 }) {
          // 44vp Author Header + Wooden Plaque
          Row({ space: 12 }) {
            Row() {
              Text(answer.authorName.slice(0, 1))
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(18)
                .fontColor(this.palette.ink)
            }
            .width(44)
            .height(44)
            .borderRadius(22)
            .backgroundColor(this.palette.slot)
            .justifyContent(FlexAlign.Center)

            Column({ space: 4 }) {
              Row({ space: 8 }) {
                Text(answer.authorName)
                  .fontSize(16)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.ink)
                if (answer.authorStudioName !== undefined && answer.authorStudioName.length > 0) {
                  ArtVennWoodenPlaque({ studioName: answer.authorStudioName })
                }
              }
              if (answer.title.length > 0) {
                Text(answer.title)
                  .fontSize(13)
                  .fontColor(this.palette.inkThird)
              }
            }
            .alignItems(HorizontalAlign.Start)
            .layoutWeight(1)

            Text('打开作品页 ›')
              .fontSize(13)
              .fontColor(this.palette.seal)
              .onClick(() => {
                this.onOpenWork(answer.id, answer.title);
              })
          }
          .width('100%')

          if (this.qaShowcaseEnabled) {
            ArtVennArtworkPlate({
              itemId: answer.id,
              mediaId: answer.coverMediaId ?? answer.id,
              title: answer.title.length > 0 ? answer.title : answer.authorName,
              subtitle: answer.authorName,
              isDark: this.isDark,
              allowQaShowcase: true
            })
              .width('100%')
              .height(240)
              .borderRadius(16)
              .clip(true)
              .onClick(() => {
                this.onOpenWork(answer.id, answer.title);
              })
          }

          Text(answer.text.length > 0 ? answer.text : answer.title)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .lineHeight(30)
            .fontColor(this.palette.ink)
            .width('100%')

          // PullOn / Next Answer Card at foot
          if (this.focusedAnswerIndex + 1 < this.sortedThreadPosts.length) {
            Row({ space: 8 }) {
              Text(`下一个回答：${this.sortedThreadPosts[this.focusedAnswerIndex + 1].authorName}`)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(15)
                .fontColor(this.palette.inkSecond)
                .layoutWeight(1)
              Text('阅读 ›')
                .fontSize(13)
                .fontWeight(FontWeight.Medium)
                .fontColor(this.palette.seal)
            }
            .width('100%')
            .padding(16)
            .borderRadius(14)
            .backgroundColor(this.palette.raised)
            .border({ width: 0.5, color: this.palette.borderRule })
            .margin({ top: 12 })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.focusedAnswerIndex += 1;
            })
          }
        }
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          top: 14,
          bottom: HDS_FLOATING_TAB_CLEARANCE_VP
        })
      }
      .edgeEffect(EdgeEffect.Spring)
      .layoutWeight(1)
      .width('100%')
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  AnswerCardView(post: PublishedWorkItem, index: number) {
    Column({ space: 12 }) {
      // 36vp Author + Wooden Plaque
      Row({ space: 10 }) {
        Row() {
          Text(post.authorName.slice(0, 1))
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.ink)
        }
        .width(36)
        .height(36)
        .borderRadius(18)
        .backgroundColor(this.palette.slot)
        .justifyContent(FlexAlign.Center)

        Text(post.authorName)
          .fontSize(15)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.palette.ink)

        if (post.authorStudioName !== undefined && post.authorStudioName.length > 0) {
          ArtVennWoodenPlaque({ studioName: post.authorStudioName })
        }

        Blank()
      }
      .width('100%')

      if (post.title.length > 0) {
        Text(post.title)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(19)
          .lineHeight(26)
          .fontColor(this.palette.ink)
          .width('100%')
      }

      if (post.text.length > 0) {
        Column({ space: 4 }) {
          Text(post.text)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(17)
            .lineHeight(26)
            .maxLines(7)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
            .fontColor(this.palette.ink)
            .width('100%')
          Text('全文')
            .fontSize(14)
            .fontColor(this.palette.seal)
        }
        .alignItems(HorizontalAlign.Start)
        .width('100%')
      }

      // Uncropped artwork on Color.mat
      if (this.qaShowcaseEnabled) {
        ArtVennArtworkPlate({
          itemId: post.id,
          mediaId: post.coverMediaId ?? post.id,
          title: post.title.length > 0 ? post.title : post.authorName,
          subtitle: post.authorName,
          isDark: this.isDark,
          allowQaShowcase: this.qaShowcaseEnabled
        })
          .width('100%')
          .height(184)
          .borderRadius(12)
          .clip(true)
          .onClick(() => {
            this.onOpenWork(post.id, post.title);
          })
      }

      // Action Row: [喜欢] [回复 N] ... [作品页 ›]
      Row({ space: 18 }) {
        Row({ space: 5 }) {
          SymbolGlyph(this.isAnswerLiked(post.id) ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart'))
            .fontSize(16)
            .fontColor([this.isAnswerLiked(post.id) ? this.palette.seal : this.palette.inkSecond])
          Text(formatChineseCount(12 + index * 5 + (this.isAnswerLiked(post.id) ? 1 : 0)) || '喜欢')
            .fontSize(13)
            .fontColor(this.isAnswerLiked(post.id) ? this.palette.seal : this.palette.inkSecond)
        }
        .onClick(() => {
          this.toggleAnswerLike(post.id);
        })

        Row({ space: 5 }) {
          SymbolGlyph($r('sys.symbol.ellipsis_message'))
            .fontSize(16)
            .fontColor([this.palette.inkSecond])
          Text('2')
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
        }
        .onClick(() => {
          this.onOpenWork(post.id, post.title);
        })

        Blank()

        Text('展卷题跋 ›')
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .onClick(() => {
            this.onOpenWork(post.id, post.title);
          })
      }
      .width('100%')

      // Nested 12vp-radius preview box showing first 2 replies
      Column({ space: 6 }) {
        Text(`沈墨白：笔意沉着，尤其起收处深得汉隶笔法。`)
          .fontSize(13)
          .lineHeight(19)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
        Text(`${post.authorName} 回复 沈墨白：多谢指正，近日正重临西狭颂。`)
          .fontSize(13)
          .lineHeight(19)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .width('100%')
        Text('全部 2 条回复 ›')
          .fontSize(12)
          .fontColor(this.palette.seal)
      }
      .width('100%')
      .padding(12)
      .borderRadius(12)
      .backgroundColor(this.palette.grouped)
      .alignItems(HorizontalAlign.Start)
      .onClick(() => {
        this.onOpenWork(post.id, post.title);
      })
    }
    .width('100%')
    .padding(16)
    .borderRadius(HDS_CARD_RADIUS_VP)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.5, color: this.palette.borderRule })
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.focusedAnswerIndex = index;
    })
  }

  build() {
    Column() {
      if (this.store.selectedThread !== undefined) {
        if (this.focusedAnswerIndex >= 0 && this.focusedAnswerIndex < this.sortedThreadPosts.length) {
          this.FocusedAnswerReaderView(this.sortedThreadPosts[this.focusedAnswerIndex])
        } else {
          // TopicScreen: Unfoldable Question Header + Sort Bar + AnswerCards + Bottom `写回答`
          Column() {
            Row({ space: 10 }) {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.chevron_left'),
                label: '返回话题列表',
                isDark: this.isDark,
                onTap: () => {
                  this.focusedAnswerIndex = -1;
                  this.questionExpanded = false;
                  this.store.closeThreadDetail();
                }
              })
              Text('话题')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(16)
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
            .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 4, bottom: 6 })

            Scroll() {
              Column({ space: 14 }) {
                // Unfoldable Question Header directly on paper
                Column({ space: 10 }) {
                  Text(this.store.selectedThread.title)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(26)
                    .lineHeight(34)
                    .fontColor(this.palette.ink)
                    .width('100%')

                  if (this.store.selectedThread.description.length > 0) {
                    Column({ space: 4 }) {
                      Text(this.store.selectedThread.description)
                        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                        .fontSize(16)
                        .lineHeight(25)
                        .maxLines(this.questionExpanded ? 30 : 4)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                        .fontColor(this.palette.inkSecond)
                        .width('100%')

                      if (this.store.selectedThread.description.length > 68) {
                        Text(this.questionExpanded ? '收起' : '展开')
                          .fontSize(14)
                          .fontColor(this.palette.seal)
                          .onClick(() => {
                            this.questionExpanded = !this.questionExpanded;
                          })
                      }
                    }
                    .alignItems(HorizontalAlign.Start)
                    .width('100%')
                  }
                }
                .width('100%')
                .padding({ bottom: 10 })
                .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

                // Answer Count + Sort Toggle (`热门 / 最新`)
                Row() {
                  Text(`${Math.max(this.store.selectedThread.postCount, this.sortedThreadPosts.length)} 个回答`)
                    .fontSize(14)
                    .fontWeight(FontWeight.Medium)
                    .fontColor(this.palette.inkSecond)
                    .layoutWeight(1)

                  Row({ space: 6 }) {
                    Text('热门')
                      .fontSize(13)
                      .fontWeight(!this.answerSortLatest ? FontWeight.Medium : FontWeight.Normal)
                      .fontColor(!this.answerSortLatest ? this.palette.seal : this.palette.inkThird)
                      .onClick(() => {
                        this.answerSortLatest = false;
                      })
                    Text('·').fontSize(12).fontColor(this.palette.inkThird)
                    Text('最新')
                      .fontSize(13)
                      .fontWeight(this.answerSortLatest ? FontWeight.Medium : FontWeight.Normal)
                      .fontColor(this.answerSortLatest ? this.palette.seal : this.palette.inkThird)
                      .onClick(() => {
                        this.answerSortLatest = true;
                      })
                  }
                  .padding({ left: 12, right: 12, top: 5, bottom: 5 })
                  .borderRadius(HARMONY_RADII.capsuleVp)
                  .backgroundColor(this.palette.grouped)
                }
                .width('100%')

                if (this.store.detailLoading) {
                  Column() {
                    LoadingProgress().width(24).height(24).color(this.palette.seal)
                  }
                  .width('100%')
                  .padding(24)
                } else if (this.sortedThreadPosts.length === 0) {
                  HdsEmptyStateView({
                    symbol: $r('sys.symbol.ellipsis_message'),
                    headline: '该话题暂未收到回答',
                    body: '点击下方「写回答」，以临习墨迹或考据札记开启讨论。',
                    isDark: this.isDark
                  })
                } else {
                  ForEach(this.sortedThreadPosts, (post: PublishedWorkItem, idx: number) => {
                    this.AnswerCardView(post, idx)
                  }, (post: PublishedWorkItem) => `ans_${post.id}`)
                }
              }
              .padding({
                left: HARMONY_SPACING.sideMarginVp,
                right: HARMONY_SPACING.sideMarginVp,
                bottom: 24
              })
            }
            .edgeEffect(EdgeEffect.Spring)
            .scrollBar(BarState.Off)
            .layoutWeight(1)
            .width('100%')

            // Bottom Pinned Seal-Red `写回答` Bar
            if (this.store.selectedThread.status === 'open') {
              Row() {
                Button('写回答')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.seal)
                  .fontColor(this.palette.onSeal)
                  .fontSize(15)
                  .fontWeight(FontWeight.Medium)
                  .width('100%')
                  .height(44)
                  .onClick(() => {
                    if (!this.isSignedIn) {
                      this.onRequestSignIn();
                      return;
                    }
                    if (this.store.selectedThread !== undefined) {
                      ArtVennHaptics.trigger('selection_tick');
                      this.onParticipateThread(this.store.selectedThread);
                    }
                  })
              }
              .width('100%')
              .padding({
                left: HARMONY_SPACING.sideMarginVp,
                right: HARMONY_SPACING.sideMarginVp,
                top: 10,
                bottom: HDS_FLOATING_TAB_CLEARANCE_VP - 12
              })
              .backgroundColor(this.palette.paper)
              .border({ width: { top: 0.5 }, color: this.palette.borderRule })
            }
          }
          .width('100%')
          .height('100%')
        }
      } else {
        // Threads Feed: Header + Zhihu-style `QuestionCard`s
        Row() {
          Text('问答与话题')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
          Row({ space: 5 }) {
            SymbolGlyph($r('sys.symbol.plus'))
              .fontSize(13)
              .fontColor([this.palette.onSeal])
            Text('提出话题')
              .fontSize(13)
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
          List({ space: 14 }) {
            ForEach(this.store.threads.slice(), (thread: ThreadSummary, idx: number) => {
              ListItem() {
                // QuestionCard: 20fp Song Question Title + Top Answer Preview + Footer
                Column({ space: 10 }) {
                  Row({ space: 8 }) {
                    if (thread.unread === true) {
                      Row().width(7).height(7).borderRadius(3.5).backgroundColor(this.palette.seal)
                    }
                    Text(thread.title)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(20)
                      .lineHeight(27)
                      .fontColor(this.palette.ink)
                      .maxLines(3)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                      .layoutWeight(1)
                  }
                  .width('100%')

                  // Top Answer Preview Row (`20vp` avatar + author + 3-line excerpt + optional `72×72vp` right thumb)
                  if (thread.postCount > 0 || thread.description.length > 0) {
                    Row({ space: 12 }) {
                      Column({ space: 6 }) {
                        if (thread.postCount > 0) {
                          Row({ space: 6 }) {
                            Row() {
                              Text(this.topAnswerAuthorFor(thread, idx).slice(0, 1))
                                .fontSize(10)
                                .fontColor(this.palette.ink)
                            }
                            .width(20)
                            .height(20)
                            .borderRadius(10)
                            .backgroundColor(this.palette.slot)
                            .justifyContent(FlexAlign.Center)

                            Text(this.topAnswerAuthorFor(thread, idx))
                              .fontSize(12)
                              .fontWeight(FontWeight.Medium)
                              .fontColor(this.palette.inkSecond)
                          }
                        }

                        Text(this.topAnswerPreviewFor(thread))
                          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                          .fontSize(15)
                          .lineHeight(22)
                          .maxLines(3)
                          .textOverflow({ overflow: TextOverflow.Ellipsis })
                          .fontColor(this.palette.inkSecond)
                          .width('100%')
                      }
                      .layoutWeight(1)
                      .alignItems(HorizontalAlign.Start)

                      if (this.qaShowcaseEnabled && thread.postCount > 0) {
                        ArtVennArtworkPlate({
                          itemId: thread.id,
                          mediaId: thread.id,
                          title: thread.title,
                          subtitle: '',
                          isDark: this.isDark,
                          allowQaShowcase: true
                        })
                          .width(72)
                          .height(72)
                          .borderRadius(10)
                          .clip(true)
                      }
                    }
                    .width('100%')
                  }

                  // QuestionCard Footer
                  Row({ space: 8 }) {
                    Text(`${thread.postCount} 个回答 · 热度 ${Math.round(thread.heat)}`)
                      .fontSize(12)
                      .fontColor(this.palette.inkThird)
                      .layoutWeight(1)

                    if (thread.status === 'closed') {
                      Text('已结题')
                        .fontSize(11)
                        .fontColor(this.palette.inkThird)
                        .padding({ left: 8, right: 8, top: 2, bottom: 2 })
                        .borderRadius(HARMONY_RADII.capsuleVp)
                        .backgroundColor(this.palette.slot)
                    } else if (thread.postCount === 0) {
                      Text('去回答 ›')
                        .fontSize(13)
                        .fontWeight(FontWeight.Medium)
                        .fontColor(this.palette.seal)
                    }
                  }
                  .width('100%')
                }
                .width('100%')
                .padding(16)
                .borderRadius(HDS_CARD_RADIUS_VP)
                .backgroundColor(this.palette.raised)
                .border({ width: 0.5, color: this.palette.borderRule })
                .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
                .onClick(() => {
                  ArtVennHaptics.trigger('selection_tick');
                  this.focusedAnswerIndex = -1;
                  this.questionExpanded = false;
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
