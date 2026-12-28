import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsCircularIconButton,
  HdsEmptyStateView,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  DiscussionComment,
  PublishedWorkItem,
  ThreadSummary,
  isQaSyntheticId
} from '@artvenn/core-model';
import { PROPOSE_THREAD_CANONICAL_NOTICE, ThreadsStore } from '../state/ThreadsStore';

/**
 * Pure HarmonyOS 6 HDS `近闻 › 话题` Q&A Surfaces (Section G.4 / ArtVenn v0.3):
 * - 100% honest live/Release data: top-answer previews, like counts, like mutations,
 *   and nested reply previews all read from real `ThreadsStore` API responses
 *   (zero fabricated authors, zero fake engagement counts, zero fictional replies).
 * - Renders real `post.coverSrc` images (`resolveMediaUrl`), falling back to
 *   `ArtVennArtworkPlate` strictly when `qaShowcaseEnabled && isQaSyntheticId(post.id)`
 *   and the work actually carries media (never drawing plates on text-only notes).
 */
@ComponentV2
export struct ThreadsScreen {
  @Param @Require store: ThreadsStore;
  @Param isDark: boolean = false;
  @Param isSignedIn: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onRequestSignIn: () => void = () => {};
  @Param onOpenWork: (workId: string, titleHint: string) => void = () => {};
  @Param onOpenWorkColophon: ((workId: string, titleHint: string) => void) | undefined = undefined;
  @Param onParticipateThread: (thread: ThreadSummary) => void = () => {};
  @Param onReportThread: (threadId: string) => void = () => {};
  @Param onEnableQaShowcase: (() => void) | undefined = undefined;

  @Local private questionExpanded: boolean = false;
  @Local private answerSortLatest: boolean = false;
  @Local private measuredWidthVp: number = 0;
  @Local private userOpenedThread: boolean = false;
  private proposeFocusTimer: number = -1;

  @Computed
  get useSplitQa(): boolean {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.contentWidthVp;
    return !ART_VENN_ADAPTIVE.isHoverMode && w >= 560;
  }

  private effectiveLeftPadVp(): number {
    const leftCutout = ART_VENN_ADAPTIVE.useVerticalTabRail ? 0 : ART_VENN_WINDOW_INSETS.leftVp;
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, leftCutout);
  }

  private effectiveRightPadVp(): number {
    return Math.max(ART_VENN_ADAPTIVE.sideMarginVp, ART_VENN_WINDOW_INSETS.rightVp);
  }

  private ensureSplitThreadSelected(): void {
    if (this.useSplitQa && this.store.selectedThread === undefined && this.store.threads.length > 0) {
      this.userOpenedThread = false;
      this.store.openThread(this.store.threads[0].id, this.isSignedIn, false);
    }
  }

  @Monitor('store.threads.length')
  onThreadsCountChanged(): void {
    this.ensureSplitThreadSelected();
  }

  @Monitor('useSplitQa')
  onSplitQaChanged(): void {
    if (this.useSplitQa) {
      this.ensureSplitThreadSelected();
    } else if (!this.userOpenedThread && this.store.selectedThread !== undefined) {
      this.store.closeThreadDetail();
    }
  }

  aboutToAppear(): void {
    this.ensureSplitThreadSelected();
  }

  aboutToDisappear(): void {
    if (this.proposeFocusTimer >= 0) {
      clearTimeout(this.proposeFocusTimer);
      this.proposeFocusTimer = -1;
    }
  }

  private focusProposeTitleInput(): void {
    try {
      this.getUIContext().getFocusController().requestFocus('propose_thread_title_input');
    } catch {
      // Safe fallback in headless unit-test hosts
    }
  }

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

  private authorInitial(name: string): string {
    const chars = Array.from(name.trim());
    return chars.length > 0 ? chars[0] : '书';
  }

  private focusedAnswerPosition(): number {
    if (this.store.focusedAnswerWorkId.length > 0) {
      const list = this.sortedThreadPosts;
      for (let i = 0; i < list.length; i++) {
        if (list[i].id === this.store.focusedAnswerWorkId) {
          return i;
        }
      }
      return -1;
    }
    if (this.store.focusedAnswerIndex >= 0 && this.store.focusedAnswerIndex < this.sortedThreadPosts.length) {
      return this.store.focusedAnswerIndex;
    }
    return -1;
  }

  private clearFocusedAnswer(): void {
    this.store.focusedAnswerWorkId = '';
    this.store.focusedAnswerIndex = -1;
  }

  private resolvedWorkCoverUrl(work: PublishedWorkItem): string {
    if (work.coverSrc !== undefined && work.coverSrc.length > 0) {
      return this.resolveMediaUrl(work.coverSrc);
    }
    if (work.media.length > 0 && work.media[0].src.length > 0) {
      return this.resolveMediaUrl(work.media[0].src);
    }
    return '';
  }

  private canShowQaPlateForWork(work: PublishedWorkItem): boolean {
    if (!this.qaShowcaseEnabled || !isQaSyntheticId(work.id)) {
      return false;
    }
    return work.media.length > 0 || (work.coverMediaId !== undefined && work.coverMediaId.length > 0);
  }

  private openWorkComments(work: PublishedWorkItem): void {
    if (this.onOpenWorkColophon !== undefined) {
      this.onOpenWorkColophon(work.id, work.title);
    } else {
      this.onOpenWork(work.id, work.title);
    }
  }

  @Builder
  WorkVisualPreview(work: PublishedWorkItem, heightVp: number, radiusVp: number) {
    if (this.resolvedWorkCoverUrl(work).length > 0) {
      Image(this.resolvedWorkCoverUrl(work))
        .width('100%')
        .height(heightVp)
        .objectFit(ImageFit.Contain)
        .backgroundColor(this.palette.mat)
        .borderRadius(radiusVp)
        .onClick(() => {
          this.onOpenWork(work.id, work.title);
        })
    } else if (this.canShowQaPlateForWork(work)) {
      ArtVennArtworkPlate({
        itemId: work.id,
        mediaId: work.coverMediaId ?? (work.media.length > 0 ? work.media[0].id : ''),
        title: work.title.length > 0 ? work.title : work.authorName,
        subtitle: work.authorName,
        isDark: this.isDark,
        allowQaShowcase: this.qaShowcaseEnabled
      })
        .width('100%')
        .height(heightVp)
        .borderRadius(radiusVp)
        .clip(true)
        .onClick(() => {
          this.onOpenWork(work.id, work.title);
        })
    }
  }

  @Builder
  ProposeThreadSheetContent() {
    Scroll() {
      Column({ space: 16 }) {
        if (this.store.proposeErrorMessage.length > 0) {
          Text(this.store.proposeErrorMessage).fontSize(13).fontColor(this.palette.seal).width('100%')
        }

        TextInput({ placeholder: '问题标题（以问句或议题收束，简洁明确）', text: this.store.proposeTitleInput })
          .id('propose_thread_title_input')
          .height(48)
          .borderRadius(HARMONY_RADII.filterCellVp)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .caretColor(this.palette.seal)
          .padding({ left: 16, right: 16 })
          .focusable(true)
          .defaultFocus(true)
          .enableKeyboardOnFocus(true)
          .onAppear(() => {
            this.focusProposeTitleInput();
            if (this.proposeFocusTimer >= 0) {
              clearTimeout(this.proposeFocusTimer);
            }
            this.proposeFocusTimer = setTimeout(() => {
              this.proposeFocusTimer = -1;
              if (this.store.proposeSheetOpen) {
                this.focusProposeTitleInput();
              }
            }, 120);
          })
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
      .padding({
        left: ART_VENN_ADAPTIVE.sideMarginVp,
        right: ART_VENN_ADAPTIVE.sideMarginVp,
        top: 8,
        bottom: Math.max(28, ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 24)
      })
    }
    .edgeEffect(EdgeEffect.Spring)
    .scrollBar(BarState.Off)
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }

  @Builder
  FocusedAnswerReaderView(answer: PublishedWorkItem, currentPos: number, inSplitPane: boolean) {
    Column() {
      // Tappable 16fp Song question back-header
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_left'),
          label: '返回问题',
          isDark: this.isDark,
          onTap: () => {
            this.clearFocusedAnswer();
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
            this.clearFocusedAnswer();
          })
      }
      .width('100%')
      .padding({
        left: this.effectiveLeftPadVp(),
        right: this.effectiveRightPadVp(),
        top: inSplitPane ? (ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4) : ART_VENN_WINDOW_INSETS.topBarPadVp,
        bottom: 6
      })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

      Scroll() {
        Column({ space: 16 }) {
          // 44vp Author Header + Wooden Plaque
          Row({ space: 12 }) {
            Row() {
              Text(this.authorInitial(answer.authorName))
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
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
                  .flexShrink(1)
                if (answer.authorStudioName !== undefined && answer.authorStudioName.length > 0) {
                  ArtVennWoodenPlaque({ studioName: answer.authorStudioName })
                }
              }
              .width('100%')
              if (answer.title.length > 0) {
                Text(answer.title)
                  .fontSize(13)
                  .fontColor(this.palette.inkThird)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
              }
            }
            .alignItems(HorizontalAlign.Start)
            .layoutWeight(1)

            Text('打开作品页 ›')
              .fontSize(13)
              .fontColor(this.palette.seal)
              .constraintSize({ minHeight: 40 })
              .padding({ left: 4, top: 8, bottom: 8 })
              .onClick(() => {
                this.onOpenWork(answer.id, answer.title);
              })
          }
          .width('100%')

          this.WorkVisualPreview(answer, 240, 16)

          Text(answer.text.length > 0 ? answer.text : answer.title)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .lineHeight(30)
            .fontColor(this.palette.ink)
            .copyOption(CopyOptions.LocalDevice)
            .width('100%')

          // Next Answer Card at foot
          if (currentPos >= 0 && currentPos + 1 < this.sortedThreadPosts.length) {
            Row({ space: 8 }) {
              Text(`下一个回答：${this.sortedThreadPosts[currentPos + 1].authorName}`)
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
              const nextWork = this.sortedThreadPosts[currentPos + 1];
              if (nextWork !== undefined) {
                this.store.focusedAnswerWorkId = nextWork.id;
                this.store.focusedAnswerIndex = currentPos + 1;
              }
            })
          }
        }
        .padding({
          left: this.effectiveLeftPadVp(),
          right: this.effectiveRightPadVp(),
          top: 14,
          bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp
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
          Text(this.authorInitial(post.authorName))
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
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .flexShrink(1)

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
          if (post.text.length > 90) {
            Text('全文')
              .fontSize(14)
              .fontColor(this.palette.seal)
          }
        }
        .alignItems(HorizontalAlign.Start)
        .width('100%')
      }

      // Real uncropped work cover photo (or QA plate strictly for synthetic QA media works)
      this.WorkVisualPreview(post, 188, 12)

      // Action Row: Real [喜欢] + Real [题跋/回复 N] + [作品页 ›]
      Row({ space: 18 }) {
        Row({ space: 5 }) {
          SymbolGlyph(this.store.isWorkLiked(post.id) ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart'))
            .fontSize(16)
            .fontColor([this.store.isWorkLiked(post.id) ? this.palette.seal : this.palette.inkSecond])
          Text(
            this.store.workLikeCountFor(post.id) > 0
              ? `${this.store.workLikeCountFor(post.id)}`
              : '喜欢'
          )
            .fontSize(13)
            .fontColor(this.store.isWorkLiked(post.id) ? this.palette.seal : this.palette.inkSecond)
        }
        .constraintSize({ minHeight: 40 })
        .onClick(async () => {
          if (!this.isSignedIn) {
            this.onRequestSignIn();
            return;
          }
          ArtVennHaptics.trigger('toggle_on');
          await this.store.toggleWorkLike(post.id, this.isSignedIn);
        })

        Row({ space: 5 }) {
          SymbolGlyph($r('sys.symbol.ellipsis_message'))
            .fontSize(16)
            .fontColor([this.palette.inkSecond])
          Text(
            this.store.workCommentTotalFor(post.id) > 0
              ? `${this.store.workCommentTotalFor(post.id)}`
              : '题跋'
          )
            .fontSize(13)
            .fontColor(this.palette.inkSecond)
        }
        .constraintSize({ minHeight: 40 })
        .onClick(() => {
          this.openWorkComments(post);
        })

        Blank()

        Text('打开作品页 ›')
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .constraintSize({ minHeight: 40 })
          .padding({ top: 10, bottom: 10 })
          .onClick(() => {
            this.onOpenWork(post.id, post.title);
          })
      }
      .width('100%')

      // Nested 12vp-radius preview box ONLY when real discussion comments exist on this work!
      if (this.store.workCommentsFor(post.id).length > 0) {
        Column({ space: 6 }) {
          ForEach(this.store.workCommentsFor(post.id).slice(), (c: DiscussionComment) => {
            Text(`${c.author.displayName}：${c.text}`)
              .fontSize(13)
              .lineHeight(19)
              .fontColor(this.palette.inkSecond)
              .maxLines(1)
              .textOverflow({ overflow: TextOverflow.Ellipsis })
              .width('100%')
          }, (c: DiscussionComment) => `ans_cmt_${c.id}`)

          if (this.store.workCommentTotalFor(post.id) > 0) {
            Text(`全部 ${this.store.workCommentTotalFor(post.id)} 则题跋 ›`)
              .fontSize(12)
              .fontColor(this.palette.seal)
          }
        }
        .width('100%')
        .padding(12)
        .borderRadius(12)
        .backgroundColor(this.palette.grouped)
        .alignItems(HorizontalAlign.Start)
        .onClick(() => {
          this.openWorkComments(post);
        })
      }
    }
    .width('100%')
    .padding(16)
    .borderRadius(HDS_CARD_RADIUS_VP)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
    .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
    .onAppear(() => {
      this.store.ensureWorkPreviewLoaded(post.id, this.isSignedIn);
    })
    .onClick(() => {
      ArtVennHaptics.trigger('selection_tick');
      this.store.focusedAnswerWorkId = post.id;
      this.store.focusedAnswerIndex = index;
    })
  }

  @Builder
  QuestionCardTopAnswerPreview(thread: ThreadSummary) {
    if (this.store.topAnswerFor(thread.id) !== undefined) {
      Row({ space: 12 }) {
        Column({ space: 6 }) {
          Row({ space: 6 }) {
            Row() {
              Text(this.authorInitial(this.store.topAnswerFor(thread.id)!.authorName))
                .fontSize(10)
                .fontColor(this.palette.ink)
            }
            .width(20)
            .height(20)
            .borderRadius(10)
            .backgroundColor(this.palette.slot)
            .justifyContent(FlexAlign.Center)

            Text(this.store.topAnswerFor(thread.id)!.authorName)
              .fontSize(12)
              .fontWeight(FontWeight.Medium)
              .fontColor(this.palette.inkSecond)

            if (
              this.store.topAnswerFor(thread.id)!.authorStudioName !== undefined &&
              this.store.topAnswerFor(thread.id)!.authorStudioName!.length > 0
            ) {
              ArtVennWoodenPlaque({
                studioName: this.store.topAnswerFor(thread.id)!.authorStudioName!,
                fontSizeFp: 10
              })
            }
          }

          Text(
            this.store.topAnswerFor(thread.id)!.text.length > 0
              ? this.store.topAnswerFor(thread.id)!.text
              : this.store.topAnswerFor(thread.id)!.title
          )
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

        if (this.resolvedWorkCoverUrl(this.store.topAnswerFor(thread.id)!).length > 0) {
          Image(this.resolvedWorkCoverUrl(this.store.topAnswerFor(thread.id)!))
            .width(72)
            .height(72)
            .borderRadius(10)
            .objectFit(ImageFit.Cover)
            .backgroundColor(this.palette.mat)
        } else if (this.canShowQaPlateForWork(this.store.topAnswerFor(thread.id)!)) {
          ArtVennArtworkPlate({
            itemId: this.store.topAnswerFor(thread.id)!.id,
            mediaId: this.store.topAnswerFor(thread.id)!.coverMediaId ?? '',
            title: this.store.topAnswerFor(thread.id)!.title,
            subtitle: '',
            isDark: this.isDark,
            allowQaShowcase: this.qaShowcaseEnabled
          })
            .width(72)
            .height(72)
            .borderRadius(10)
            .clip(true)
        }
      }
      .width('100%')
    } else if (thread.description.length > 0) {
      Text(thread.description)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .fontSize(15)
        .lineHeight(22)
        .maxLines(3)
        .textOverflow({ overflow: TextOverflow.Ellipsis })
        .fontColor(this.palette.inkSecond)
        .width('100%')
    }
  }

  @Builder
  ThreadsListPane(inSplitPane: boolean) {
    Column() {
      if (this.store.errorMessage.length > 0 && this.store.threads.length > 0) {
        Row({ space: 8 }) {
          Text(this.store.errorMessage)
            .fontSize(12)
            .fontColor(this.palette.seal)
            .layoutWeight(1)
          Text('重试')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .padding({ left: 8, top: 4, bottom: 4 })
            .onClick(() => {
              this.store.loadThreads(true);
            })
        }
        .padding({
          left: this.effectiveLeftPadVp(),
          right: this.effectiveRightPadVp(),
          top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4,
          bottom: 6
        })
        .width('100%')
      } else if (this.store.statusMessage.length > 0) {
        Text(this.store.statusMessage)
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .padding({
            left: this.effectiveLeftPadVp(),
            right: this.effectiveRightPadVp(),
            top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4,
            bottom: 6
          })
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
            body: this.store.errorMessage.length > 0 ? this.store.errorMessage : '可点击右上角「+」发起讨论。',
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
        .padding({ left: 20, right: 20, top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4, bottom: ART_VENN_WINDOW_INSETS.floatingTabClearanceVp })
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 14 }) {
          ForEach(this.store.threads.slice(), (thread: ThreadSummary, idx: number) => {
            ListItem() {
              Column({ space: 10 }) {
                Row({ space: 8 }) {
                  if (thread.unread === true) {
                    Row().width(7).height(7).borderRadius(3.5).backgroundColor(this.palette.seal)
                  }
                  Text(thread.title)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(inSplitPane ? 18 : 20)
                    .lineHeight(inSplitPane ? 25 : 27)
                    .fontColor(this.palette.ink)
                    .textShadow(ArtVennFontRegistry.computeHairlineShadow(20, this.palette.ink))
                    .maxLines(3)
                    .textOverflow({ overflow: TextOverflow.Ellipsis })
                    .layoutWeight(1)
                }
                .width('100%')

                this.QuestionCardTopAnswerPreview(thread)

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
              .margin({ top: idx === 0 && this.store.statusMessage.length === 0 && this.store.errorMessage.length === 0 ? ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4 : 0 })
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(
                inSplitPane && this.store.selectedThread?.id === thread.id
                  ? this.palette.selected
                  : this.palette.raised
              )
              .border(
                inSplitPane && this.store.selectedThread?.id === thread.id
                  ? { width: 1, color: this.palette.seal }
                  : { width: 0.6, color: this.palette.borderRule }
              )
              .clickEffect({ level: ClickEffectLevel.LIGHT, scale: 0.98 })
              .onAppear(() => {
                this.store.ensureThreadTopAnswerLoaded(thread);
              })
              .onClick(() => {
                ArtVennHaptics.trigger('selection_tick');
                this.questionExpanded = false;
                this.userOpenedThread = true;
                this.store.openThread(thread.id, this.isSignedIn, true);
              })
            }
          }, (thread: ThreadSummary) => `${thread.id}_${thread.postCount}_${Math.round(thread.heat)}_${thread.status}_${thread.unread === true ? 'u' : 'r'}_${inSplitPane && this.store.selectedThread?.id === thread.id ? 's' : 'n'}`)

          if (this.store.page < this.store.totalPages) {
            ListItem() {
              Row() {
                Button(this.store.loading ? '载入中…' : '加载更多话题')
                  .type(ButtonType.Capsule)
                  .backgroundColor(this.palette.grouped)
                  .fontColor(this.palette.ink)
                  .height(40)
                  .enabled(!this.store.loading)
                  .onClick(() => {
                    this.store.loadThreads(false);
                  })
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 4, bottom: 8 })
            }
          }

          ListItem() {
            Row().width('100%').height(ART_VENN_WINDOW_INSETS.floatingTabClearanceVp)
          }
        }
        .padding({
          left: this.effectiveLeftPadVp(),
          right: this.effectiveRightPadVp()
        })
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .height('100%')
  }

  @Builder
  SelectedThreadDetailPane(inSplitPane: boolean) {
    if (this.store.selectedThread !== undefined) {
      if (this.focusedAnswerPosition() >= 0) {
        this.FocusedAnswerReaderView(this.sortedThreadPosts[this.focusedAnswerPosition()], this.focusedAnswerPosition(), inSplitPane)
      } else {
        // TopicScreen: Unfoldable Question Header + Sort Bar + AnswerCards + Bottom `写回答`
        Column() {
          Row({ space: 10 }) {
            if (!inSplitPane) {
              HdsCircularIconButton({
                symbol: $r('sys.symbol.chevron_left'),
                label: '返回话题列表',
                isDark: this.isDark,
                onTap: () => {
                  this.questionExpanded = false;
                  this.userOpenedThread = false;
                  this.store.closeThreadDetail();
                }
              })
            }
            Text('话题问答')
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
          .padding({
            left: this.effectiveLeftPadVp(),
            right: this.effectiveRightPadVp(),
            top: inSplitPane ? (ART_VENN_WINDOW_INSETS.topBarContentOffsetVp + 4) : ART_VENN_WINDOW_INSETS.topBarPadVp,
            bottom: 6
          })

          Scroll() {
            Column({ space: 14 }) {
              // Unfoldable Question Header directly on paper
              Column({ space: 10 }) {
                Text(this.store.selectedThread.title)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(inSplitPane ? 22 : 26)
                  .lineHeight(inSplitPane ? 30 : 34)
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
              left: this.effectiveLeftPadVp(),
              right: this.effectiveRightPadVp(),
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
              left: this.effectiveLeftPadVp(),
              right: this.effectiveRightPadVp(),
              top: 10,
              bottom: inSplitPane
                ? (ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 12)
                : (ART_VENN_WINDOW_INSETS.floatingTabClearanceVp + 4)
            })
            .backgroundColor(this.palette.paper)
            .border({ width: { top: 0.5 }, color: this.palette.borderRule })
          }
        }
        .width('100%')
        .height('100%')
      }
    }
  }

  build() {
    Column() {
      if (this.useSplitQa) {
        // Unfolded Foldable / Tablet Master-Detail Q&A Split (`左问右答`)
        Row({ space: 0 }) {
          Column() {
            this.ThreadsListPane(true)
          }
          .layoutWeight(44)
          .height('100%')

          Column()
            .width(0.6)
            .height('100%')
            .backgroundColor(this.palette.borderRule)

          Column() {
            if (this.store.selectedThread !== undefined) {
              this.SelectedThreadDetailPane(true)
            } else {
              Column() {
                HdsEmptyStateView({
                  symbol: $r('sys.symbol.ellipsis_message'),
                  headline: '择题展读',
                  body: '轻点左侧任一书学话题，右侧即刻展开全文回答与题跋讨论。',
                  isDark: this.isDark
                })
              }
              .padding({ left: 24, right: 24, top: ART_VENN_WINDOW_INSETS.topBarContentOffsetVp })
              .width('100%')
              .height('100%')
              .justifyContent(FlexAlign.Center)
            }
          }
          .layoutWeight(56)
          .height('100%')
        }
        .width('100%')
        .height('100%')
      } else if (this.store.selectedThread !== undefined) {
        this.SelectedThreadDetailPane(false)
      } else {
        this.ThreadsListPane(false)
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
    .bindSheet($$this.store.proposeSheetOpen, this.ProposeThreadSheetContent(), {
      detents: [SheetSize.MEDIUM, SheetSize.LARGE],
      preferType: ART_VENN_ADAPTIVE.sheetPreferType,
      enableHoverMode: true,
      hoverModeArea: HoverModeAreaType.BOTTOM_SCREEN,
      dragBar: true,
      showClose: true,
      title: { title: '提出话题' },
      backgroundColor: this.palette.paper,
      onDisappear: () => {
        this.store.proposeSheetOpen = false;
        this.store.proposeErrorMessage = '';
      }
    })
  }
}
