import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennArtworkPlate,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HarmonyPalette,
  HdsCircularIconButton,
  formatChineseCount,
  formatQuietFeedDate,
  formatVerticalChineseDate,
  resolveHarmonyPalette,
  resolveHdsSpringCurve
} from '@artvenn/design-system';
import {
  CommentImage,
  CommentImageInput,
  DiscussionComment,
  DiscussionReply,
  MentionCandidate,
  countCodePoints,
  TEXT_LIMITS
} from '@artvenn/core-model';
import {
  VerticalBlockCanvas
} from '@artvenn/vertical-text';
import { ColophonStore } from '../state/ColophonStore';

let nextColophonInputInstanceId: number = 0;

/**
 * Dual-mode Colophon & Comments surface fused with iOS v0.3 Layout A 「界栏」 & HarmonyOS 6 HDS:
 * - Calligraphy mode (`ColophonRoll`):
 *   - Plain `Color.paper` ground (NO top/bottom frame lines, NO per-column grid rules).
 *   - Physical reversed horizontal `Scroll` anchored at `Edge.End` (rightmost start),
 *     unrolling right-to-left:
 *     `[Rightmost Head: "题跋" 34fp + "N则"]` -> `[Root Colophon: 28vp Avatar crowning Col 0 +
 *      15fp vertical author name + 22fp/42vp vertical body -> Photo Columns -> 40vp 落款列
 *      (Heart/Flag top, vertical WoodenPlaque + vertical Chinese date bottom)]` ->
 *     `[1vp upright 界栏 hairline]` -> `[Replies dropped 44vp (2 chars) lower at 16fp/30vp
 *      with 22vp Avatar + author + explicit seal-red "回复某某："]` -> `38vp` pure whitespace
 *     between root threads -> `[Leftmost: "写题跋" column]`.
 *   - Side-by-side vertical `InscribeDesk` (`写题跋` / `回复`): live vertical writing paper
 *     on the left with horizontal `20x2.4vp` seal-red caret, separated by a `1vp` upright
 *     `界栏` hairline from the quoted vertical colophon (or expandable artwork peek strip) on the right.
 * - Normal mode: horizontal `评论` list with `36vp` avatar, `ArtVennWoodenPlaque`, continuous
 *   `1vp` vertical reply hairline at `x = 18vp` under root avatar center, and `WordsBar`.
 */
@ComponentV2
export struct ColophonScrollView {
  @Param @Require store: ColophonStore;
  @Param isCalligraphyMode: boolean = true;
  @Param isDark: boolean = false;
  @Param isSignedIn: boolean = false;
  @Param reduceMotion: boolean = false;
  @Param qaShowcaseEnabled: boolean = false;
  @Param artworkItemId: string = '';
  @Param artworkMediaId: string = '';
  @Param artworkPreviewSrc: string = '';
  @Param fullHeightRoll: boolean = false;
  @Param customColumnHeightVp: number = 0;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onRequestSignIn: () => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onReportComment: (commentId: string) => void = () => {};

  @Local private artworkPeekExpanded: boolean = false;
  @Local private horizontalFallbackInput: boolean = false;
  @Local private caretBlinkOn: boolean = true;
  @Local private imeCompactMode: boolean = false;

  private readonly rollScroller: Scroller = new Scroller();
  private readonly writePaperScroller: Scroller = new Scroller();
  private blinkTimerId: number = -1;
  private focusTimerA: number = -1;
  private focusTimerB: number = -1;
  private focusTimerC: number = -1;
  private rollAnchorTimer: number = -1;
  private inputHasFocus: boolean = false;
  private lastAnchoredTargetId: string = '';
  private lastAnchoredRootCount: number = -1;
  private lastAnchoredHeadId: string = '';
  private wasRollLoading: boolean = false;
  private readonly inputSeq: number = ++nextColophonInputInstanceId;
  private readonly hiddenInputId: string = `colophon_v_ime_${this.inputSeq}`;
  private readonly fallbackInputId: string = `colophon_h_ime_${this.inputSeq}`;
  private readonly normalInputId: string = `colophon_n_ime_${this.inputSeq}`;

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  aboutToAppear(): void {
    this.startCaretBlink();
    this.wasRollLoading = this.store.loading;
    this.lastAnchoredTargetId = this.store.targetId;
    this.lastAnchoredRootCount = this.store.comments.length;
    this.lastAnchoredHeadId = this.store.comments.length > 0 ? this.store.comments[0].id : '';
    if (this.store.composerOpen) {
      this.requestComposerKeyboardFocus();
    }
  }

  aboutToDisappear(): void {
    if (this.blinkTimerId >= 0) {
      clearInterval(this.blinkTimerId);
      this.blinkTimerId = -1;
    }
    this.clearFocusTimers();
    this.clearRollAnchorTimer();
  }

  private clearRollAnchorTimer(): void {
    if (this.rollAnchorTimer >= 0) {
      clearTimeout(this.rollAnchorTimer);
      this.rollAnchorTimer = -1;
    }
  }

  private scheduleRollEndAnchor(delayMs: number = 36): void {
    this.clearRollAnchorTimer();
    this.rollAnchorTimer = setTimeout(() => {
      this.rollAnchorTimer = -1;
      if (this.isCalligraphyMode) {
        this.rollScroller.scrollEdge(Edge.End);
      }
    }, delayMs);
  }

  private clearFocusTimers(): void {
    if (this.focusTimerA >= 0) {
      clearTimeout(this.focusTimerA);
      this.focusTimerA = -1;
    }
    if (this.focusTimerB >= 0) {
      clearTimeout(this.focusTimerB);
      this.focusTimerB = -1;
    }
    if (this.focusTimerC >= 0) {
      clearTimeout(this.focusTimerC);
      this.focusTimerC = -1;
    }
  }

  private activeComposerInputId(): string {
    if (!this.isCalligraphyMode) {
      return this.normalInputId;
    }
    return this.horizontalFallbackInput ? this.fallbackInputId : this.hiddenInputId;
  }

  private requestComposerKeyboardFocus(): void {
    this.clearFocusTimers();
    const targetId = this.activeComposerInputId();
    const tryFocus = (): void => {
      if (this.inputHasFocus) {
        return;
      }
      try {
        this.getUIContext().getFocusController().requestFocus(targetId);
      } catch {
        // Safe fallback in headless unit-test hosts
      }
    };
    tryFocus();
    this.focusTimerA = setTimeout(() => {
      this.focusTimerA = -1;
      if (this.store.composerOpen && !this.inputHasFocus) {
        tryFocus();
      }
    }, 60);
    this.focusTimerB = setTimeout(() => {
      this.focusTimerB = -1;
      if (this.store.composerOpen && !this.inputHasFocus) {
        tryFocus();
      }
    }, 180);
    this.focusTimerC = setTimeout(() => {
      this.focusTimerC = -1;
      if (this.store.composerOpen && !this.inputHasFocus) {
        tryFocus();
      }
    }, 360);
  }

  @Monitor('store.composerOpen', 'store.replyingToRootId', 'store.replyingToCommentId', 'horizontalFallbackInput')
  onComposerFocusTriggerChanged(): void {
    if (this.store.composerOpen) {
      this.inputHasFocus = false;
      this.requestComposerKeyboardFocus();
    } else {
      this.inputHasFocus = false;
      this.clearFocusTimers();
    }
  }

  @Monitor('store.comments', 'store.loading', 'store.targetId', 'isCalligraphyMode', 'customColumnHeightVp')
  onRollCommentsUpdated(): void {
    if (this.store.loading) {
      this.wasRollLoading = true;
      return;
    }
    const headId = this.store.comments.length > 0 ? this.store.comments[0].id : '';
    const shouldAnchor =
      this.store.targetId !== this.lastAnchoredTargetId ||
      this.wasRollLoading ||
      this.store.comments.length !== this.lastAnchoredRootCount ||
      headId !== this.lastAnchoredHeadId;
    this.wasRollLoading = false;
    this.lastAnchoredTargetId = this.store.targetId;
    this.lastAnchoredRootCount = this.store.comments.length;
    this.lastAnchoredHeadId = headId;
    // Preserve reading position on in-place Like toggles or reply expansions; only re-anchor on target switch, fresh load, or new root post.
    if (this.isCalligraphyMode && shouldAnchor) {
      this.scheduleRollEndAnchor(36);
    }
  }

  private startCaretBlink(): void {
    if (this.blinkTimerId >= 0) {
      return;
    }
    this.blinkTimerId = setInterval(() => {
      if (this.store.composerOpen) {
        this.caretBlinkOn = !this.caretBlinkOn;
      }
    }, 530);
  }

  @Computed
  get reversedRootComments(): DiscussionComment[] {
    // Physical LTR order reversed so rightmost entry is comments[0] (newest first reading RTL).
    const copy = this.store.comments.slice();
    copy.reverse();
    return copy;
  }

  private reversedRepliesOf(comment: DiscussionComment): DiscussionReply[] {
    // Inside an RTL thread, Reply 0 stands closest to the root colophon (rightmost of replies),
    // and later replies unroll leftward.
    const copy = comment.replies.slice();
    copy.reverse();
    return copy;
  }

  private quotedContextText(): string {
    if (this.store.replyingToRootId.length === 0) {
      return '';
    }
    for (let i = 0; i < this.store.comments.length; i++) {
      const root = this.store.comments[i];
      if (root.id === this.store.replyingToRootId) {
        if (this.store.replyingToCommentId.length > 0) {
          for (let r = 0; r < root.replies.length; r++) {
            if (root.replies[r].id === this.store.replyingToCommentId) {
              return root.replies[r].text;
            }
          }
        }
        return root.text;
      }
    }
    return '';
  }

  private rollColumnHeight(): number {
    if (this.customColumnHeightVp >= 240) {
      return Math.round(this.customColumnHeightVp);
    }
    return this.fullHeightRoll ? 430 : 356;
  }

  private inscribePaperHeightVp(): number {
    const compactViewport = this.imeCompactMode || ART_VENN_ADAPTIVE.windowHeightVp < 640;
    if (this.horizontalFallbackInput) {
      return compactViewport ? 144 : 188;
    }
    return compactViewport ? 196 : 244;
  }

  private verticalDateChars(iso: string): string[] {
    const formatted = formatVerticalChineseDate(iso);
    const chars: string[] = [];
    for (let i = 0; i < formatted.length; i++) {
      chars.push(formatted.charAt(i));
    }
    return chars;
  }

  @Builder
  SideColophonSignoffColumn(
    commentId: string,
    authorId: string,
    studioName: string | undefined,
    createdAt: string,
    liked: boolean,
    likeCount: number,
    heightVp: number,
    isReply: boolean
  ) {
    Column() {
      // Top of dedicated 40vp 落款列: 喜欢 (with vertical monospaced count) & 举报 / 删除
      if (!isReply) {
        Column({ space: 10 }) {
          Column({ space: 2 }) {
            SymbolGlyph(liked ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart'))
              .fontSize(16)
              .fontColor([liked ? this.palette.seal : this.palette.inkThird])
            if (likeCount > 0) {
              Text(`${likeCount}`)
                .fontSize(10)
                .fontColor(liked ? this.palette.seal : this.palette.inkThird)
            }
          }
          .width(38)
          .height(38)
          .justifyContent(FlexAlign.Center)
          .alignItems(HorizontalAlign.Center)
          .onClick(() => {
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            ArtVennHaptics.trigger('toggle_on');
            this.store.toggleLikeComment(commentId);
          })

          if (this.store.currentAccountId.length > 0 && authorId === this.store.currentAccountId) {
            Column() {
              SymbolGlyph($r('sys.symbol.trash'))
                .fontSize(14)
                .fontColor([this.palette.seal])
            }
            .width(36)
            .height(36)
            .justifyContent(FlexAlign.Center)
            .alignItems(HorizontalAlign.Center)
            .onClick(() => {
              this.store.requestDeleteBranch(commentId);
            })
          } else {
            Column() {
              SymbolGlyph($r('sys.symbol.flag'))
                .fontSize(14)
                .fontColor([this.palette.inkThird])
            }
            .width(36)
            .height(36)
            .justifyContent(FlexAlign.Center)
            .alignItems(HorizontalAlign.Center)
            .onClick(() => {
              if (!this.isSignedIn) {
                this.onRequestSignIn();
                return;
              }
              this.onReportComment(commentId);
            })
          }
        }
        .alignItems(HorizontalAlign.Center)
      }

      Blank()

      // Bottom of 落款列 (shared bottom baseline across entire roll): Wooden 斋号 plaque + vertical Chinese date
      Column({ space: 6 }) {
        if (studioName !== undefined && studioName.length > 0) {
          ArtVennWoodenPlaque({
            studioName: studioName,
            isDark: this.isDark,
            vertical: true,
            fontSizeFp: isReply ? 10 : 11
          })
        }
        Column({ space: 1 }) {
          ForEach(this.verticalDateChars(createdAt), (ch: string, idx: number) => {
            Text(ch)
              .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
              .fontSize(isReply ? 10.5 : 11.5)
              .lineHeight(isReply ? 12.5 : 13.5)
              .fontColor(this.palette.inkThird)
          }, (ch: string, idx: number) => `vd_${commentId}_${idx}_${ch}`)
        }
        .alignItems(HorizontalAlign.Center)
      }
      .alignItems(HorizontalAlign.Center)
    }
    .width(isReply ? 34 : 40)
    .height(heightVp)
    .padding({ top: 4, bottom: 4 })
    .alignItems(HorizontalAlign.Center)
  }

  @Builder
  ReplyVerticalUnit(rootComment: DiscussionComment, reply: DiscussionReply) {
    // Dropped 44vp (2 characters of 22fp) lower than root colophon!
    Row({ space: 6 }) {
      // Reply 落款列 stands to the left of reply text columns
      this.SideColophonSignoffColumn(
        reply.id,
        reply.author.id,
        undefined,
        reply.createdAt,
        false,
        0,
        this.rollColumnHeight() - 44,
        true
      )

      // Reply vertical columns crowned with 22vp circular avatar at Column 0 top
      Stack({ alignContent: Alignment.TopEnd }) {
        VerticalBlockCanvas({
          text: reply.deleted ? '（此条回复已删去）' : reply.text,
          authorPrefix: reply.author.displayName,
          sealPrefix: `回复${(reply.replyTo !== undefined ? reply.replyTo.displayName : rootComment.author.displayName)}：`,
          fontSizeFp: 16,
          columnWidthVp: 30,
          columnHeightVp: this.rollColumnHeight() - 44,
          glyphStepVp: 19,
          firstColumnTopInsetVp: 30,
          isDark: this.isDark
        })
          .onClick(() => {
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            ArtVennHaptics.trigger('selection_tick');
            this.store.beginInscribe(rootComment.id, reply.id, reply.author.displayName);
          })

        // 22vp circular Avatar centered over rightmost column of reply
        Column() {
          Text(reply.author.displayName.slice(0, 1))
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(11)
            .fontColor(this.palette.ink)
        }
        .width(22)
        .height(22)
        .borderRadius(11)
        .justifyContent(FlexAlign.Center)
        .backgroundColor(this.palette.slot)
        .border({ width: 0.5, color: this.palette.borderRule })
        .margin({ right: 4, top: 2 })
        .onClick(() => {
          this.onOpenAuthor(reply.author.id);
        })
      }
    }
    .margin({ top: 44 })
    .height(this.rollColumnHeight() - 44)
  }

  @Builder
  RootThreadVerticalGroup(comment: DiscussionComment) {
    // Physical LTR order inside one RTL thread:
    // [Left: Replies] | [1vp 界栏 Hairline] | [40vp 落款列] | [Photo Columns] | [Right: Crowned Root Columns]
    Row({ space: 0 }) {
      if (comment.replies.length > 0) {
        Row({ space: 14 }) {
          ForEach(this.reversedRepliesOf(comment), (reply: DiscussionReply) => {
            this.ReplyVerticalUnit(comment, reply)
          }, (reply: DiscussionReply) => `vr_${reply.id}`)
        }

        // Single 1vp upright 「界栏」 hairline standing ONLY between root colophon and its replies!
        Column()
          .width(1)
          .height(this.rollColumnHeight() - 44)
          .margin({ top: 44, left: 10, right: 10 })
          .backgroundColor(this.palette.borderStrong)
          .opacity(0.5)
      }

      // Dedicated 40vp 落款列 immediately to the left of photos/text
      this.SideColophonSignoffColumn(
        comment.id,
        comment.author.id,
        comment.author.studioName,
        comment.createdAt,
        comment.liked,
        comment.likeCount,
        this.rollColumnHeight(),
        false
      )

      // Uncropped photo columns immediately left of text columns (`PhotoColumns`)
      if (comment.images.length > 0) {
        Row({ space: 10 }) {
          ForEach(comment.images.slice(), (img: CommentImage) => {
            if (this.resolveMediaUrl(img.thumbSrc ?? img.src).length > 0) {
              Image(this.resolveMediaUrl(img.thumbSrc ?? img.src))
                .width(88)
                .height(this.rollColumnHeight() - 16)
                .objectFit(ImageFit.Contain)
                .borderRadius(8)
                .backgroundColor(this.palette.mat)
            } else if (this.qaShowcaseEnabled) {
              Column() {
                ArtVennArtworkPlate({
                  allowQaShowcase: true,
                  itemId: 'qa-synthetic-work-shimen-copy',
                  mediaId: img.id,
                  title: '题跋附图',
                  isDark: this.isDark
                })
              }
              .width(88)
              .height(this.rollColumnHeight() - 16)
              .borderRadius(8)
              .clip(true)
            }
          }, (img: CommentImage) => `ci_${img.id}`)
        }
        .margin({ left: 6, right: 14 })
      }

      // Root Colophon Vertical Columns crowned with 28vp circular Avatar at Column 0 top
      Stack({ alignContent: Alignment.TopEnd }) {
        VerticalBlockCanvas({
          text: comment.deleted ? '（此条题跋已删去）' : comment.text,
          authorPrefix: comment.author.displayName,
          fontSizeFp: 22,
          columnWidthVp: 42,
          columnHeightVp: this.rollColumnHeight(),
          glyphStepVp: 25,
          firstColumnTopInsetVp: 38,
          isDark: this.isDark
        })
          .onClick(() => {
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            ArtVennHaptics.trigger('selection_tick');
            // Reply to a root comment passes empty replyToId (`''`) so Backend omits `replyTo`.
            this.store.beginInscribe(comment.id, '', comment.author.displayName);
          })

        // 28vp circular Avatar centered over Column 0 (`42vp` wide -> right margin `7vp`)
        Column() {
          Text(comment.author.displayName.slice(0, 1))
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(13)
            .fontColor(this.palette.ink)
        }
        .width(28)
        .height(28)
        .borderRadius(14)
        .justifyContent(FlexAlign.Center)
        .backgroundColor(this.palette.slot)
        .border({ width: 0.6, color: this.palette.borderRule })
        .margin({ right: 7, top: 2 })
        .onClick(() => {
          this.onOpenAuthor(comment.author.id);
        })
      }
    }
    .height(this.rollColumnHeight())
    .padding({ left: 6, right: 6 })
    .borderRadius(12)
    .backgroundColor(
      this.store.highlightedCommentId === comment.id ? this.palette.sealWash : Color.Transparent
    )
    // Pure 38vp whitespace (`pause`) between root threads — NO divider rule between root threads!
    .margin({ left: 38 })
  }

  @Builder
  SideBySideVerticalInscribeDesk() {
    Column({ space: 8 }) {
      // Top bar: ✕ | 写题跋 / 回复某某 | 落款 (never hard-disabled per Owner Rule #5!)
      Row({ space: 8 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.xmark'),
          label: '取消题写',
          isDark: this.isDark,
          buttonSizeVp: 36,
          iconSizeFp: 16,
          onTap: () => {
            this.artworkPeekExpanded = false;
            this.imeCompactMode = false;
            this.store.cancelComposer();
          }
        })

        Text(
          this.store.replyingToAuthorName.length > 0
            ? `回复 ${this.store.replyingToAuthorName}`
            : '写题跋'
        )
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(18)
          .fontColor(this.palette.ink)
          .maxLines(1)
          .textOverflow({ overflow: TextOverflow.Ellipsis })
          .layoutWeight(1)

        Text(this.horizontalFallbackInput ? '纯竖卷' : '横写预览')
          .fontSize(12)
          .fontColor(this.palette.inkSecond)
          .maxLines(1)
          .constraintSize({ minHeight: 36 })
          .padding({ left: 10, right: 10, top: 8, bottom: 8 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.grouped)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.horizontalFallbackInput = !this.horizontalFallbackInput;
          })

        Button(this.store.submitting ? '落款中…' : '落款')
          .type(ButtonType.Capsule)
          .backgroundColor(
            (this.store.composerText.trim().length > 0 || this.store.attachedImages.length > 0) ? this.palette.seal : this.palette.grouped
          )
          .fontColor(
            (this.store.composerText.trim().length > 0 || this.store.attachedImages.length > 0) ? this.palette.onSeal : this.palette.inkThird
          )
          .height(36)
          .fontSize(13)
          .enabled(!this.store.submitting)
          .onClick(async () => {
            if (this.store.submitting) {
              return;
            }
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            if (this.store.composerText.trim().length === 0 && this.store.attachedImages.length === 0) {
              this.store.errorMessage = '请先于宣纸上题写文字或附带图片后再落款。';
              return;
            }
            const ok = await this.store.submitComposer();
            if (ok) {
              this.artworkPeekExpanded = false;
              this.imeCompactMode = false;
              ArtVennHaptics.trigger('rigid_send_or_stamp');
              this.scheduleRollEndAnchor(32);
            }
          })
      }
      .width('100%')

      // Side-by-Side Xuan-Paper Writing Surface:
      // Left = Expanding Live Vertical Writing Paper; Middle = 1vp 界栏 Hairline; Right = Quoted Colophon or Artwork Peek!
      Stack() {
        // Underlying live IME capture input when in direct vertical paper mode
        if (!this.horizontalFallbackInput) {
          TextArea({ text: this.store.composerText })
            .id(this.hiddenInputId)
            .width('100%')
            .height(this.inscribePaperHeightVp())
            .opacity(0.01)
            .focusable(true)
            .defaultFocus(true)
            .enableKeyboardOnFocus(true)
            .caretColor(Color.Transparent)
            .fontColor(Color.Transparent)
            .backgroundColor(Color.Transparent)
            .onAppear(() => {
              this.requestComposerKeyboardFocus();
            })
            .onFocus(() => {
              this.inputHasFocus = true;
              this.imeCompactMode = true;
            })
            .onBlur(() => {
              this.inputHasFocus = false;
              this.imeCompactMode = false;
            })
            .onChange((v: string) => {
              this.store.composerText = v;
              this.caretBlinkOn = true;
              const atIdx = v.lastIndexOf('@');
              if (atIdx >= 0 && atIdx < v.length - 1) {
                const tail = v.slice(atIdx + 1);
                if (!tail.includes(' ') && !tail.includes('\n')) {
                  this.store.searchMentions(tail);
                } else {
                  this.store.mentionCandidates = [];
                }
              } else {
                this.store.mentionCandidates = [];
              }
              this.writePaperScroller.scrollEdge(Edge.Start);
            })
        }

        Row({ space: 0 }) {
          // LEFT: Expanding vertical writing paper with horizontal seal-red pill caret
          Scroll(this.writePaperScroller) {
            Row({ space: 14 }) {
              if (this.store.attachedImages.length > 0) {
                Row({ space: 8 }) {
                  ForEach(this.store.attachedImages.slice(), (_img: CommentImageInput, idx: number) => {
                    Stack({ alignContent: Alignment.TopEnd }) {
                      ArtVennArtworkPlate({
                        allowQaShowcase: this.qaShowcaseEnabled,
                        itemId: 'qa-synthetic-work-shimen-copy',
                        mediaId: `qa-m-col-att-${idx + 1}`,
                        title: `附图 ${idx + 1}`,
                        isDark: this.isDark
                      })
                        .width(72)
                        .height(Math.max(124, this.inscribePaperHeightVp() - 20))
                      Column() {
                        SymbolGlyph($r('sys.symbol.xmark'))
                          .fontSize(10)
                          .fontColor(['#FFFFFF'])
                      }
                      .width(20)
                      .height(20)
                      .borderRadius(10)
                      .justifyContent(FlexAlign.Center)
                      .backgroundColor('#AA1B1A17')
                      .margin(4)
                      .onClick(() => {
                        this.store.removeAttachedImage(idx);
                      })
                    }
                    .width(72)
                    .height(Math.max(124, this.inscribePaperHeightVp() - 20))
                    .borderRadius(8)
                    .clip(true)
                  }, (_img: CommentImageInput, idx: number) => `att_p_${idx}`)
                }
              }

              VerticalBlockCanvas({
                text: this.store.composerText,
                placeholderText: this.store.replyingToAuthorName.length > 0 ? '在此回复' : '在此题跋',
                fontSizeFp: 20,
                columnWidthVp: 38,
                columnHeightVp: Math.max(132, this.inscribePaperHeightVp() - 8),
                glyphStepVp: 23,
                firstColumnTopInsetVp: 10,
                minColumns: 3,
                showCaret: true,
                caretVisible: this.caretBlinkOn,
                isDark: this.isDark
              })
            }
            .justifyContent(FlexAlign.End)
            .constraintSize({ minWidth: '100%' })
            .padding({ left: 8, right: 10 })
          }
          .scrollable(ScrollDirection.Horizontal)
          .scrollBar(BarState.Off)
          .layoutWeight(1)
          .height(this.inscribePaperHeightVp())
          .opacity(this.artworkPeekExpanded ? 0.25 : 1.0)
          .animation({ duration: this.reduceMotion ? 0 : 280, curve: resolveHdsSpringCurve(this.reduceMotion) })
          .onClick(() => {
            if (this.artworkPeekExpanded) {
              this.artworkPeekExpanded = false;
            }
            if (!this.horizontalFallbackInput) {
              this.inputHasFocus = false;
              this.requestComposerKeyboardFocus();
            }
          })

          // 1vp Upright 「界栏」 Hairline separating writing paper from target reference
          Column()
            .width(1)
            .height(Math.max(124, this.inscribePaperHeightVp() - 16))
            .backgroundColor(this.palette.borderStrong)
            .opacity(0.55)
            .margin({ left: 6, right: 10 })

          // RIGHT: Context Reference (Quoted vertical colophon when replying, or expandable Artwork Peek!)
          if (this.store.replyingToRootId.length > 0 && !this.artworkPeekExpanded) {
            Stack({ alignContent: Alignment.TopEnd }) {
              VerticalBlockCanvas({
                text: this.quotedContextText(),
                authorPrefix: this.store.replyingToAuthorName,
                fontSizeFp: 15,
                columnWidthVp: 28,
                columnHeightVp: Math.max(124, this.inscribePaperHeightVp() - 16),
                glyphStepVp: 18,
                firstColumnTopInsetVp: 28,
                maxColumns: 3,
                isDark: this.isDark
              })
              Column() {
                Text(this.store.replyingToAuthorName.slice(0, 1))
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(10)
                  .fontColor(this.palette.ink)
              }
              .width(20)
              .height(20)
              .borderRadius(10)
              .justifyContent(FlexAlign.Center)
              .backgroundColor(this.palette.slot)
              .margin({ right: 4, top: 2 })
            }
            .height(Math.max(128, this.inscribePaperHeightVp() - 12))
          } else {
            // Artwork vertical peek strip (`64vp` collapsed <-> adaptive expanded with 0.35s spring)
            Stack({ alignContent: Alignment.BottomEnd }) {
              if (this.artworkPreviewSrc.length > 0) {
                Image(this.artworkPreviewSrc)
                  .width('100%')
                  .height('100%')
                  .objectFit(this.artworkPeekExpanded ? ImageFit.Contain : ImageFit.Cover)
                  .backgroundColor(this.palette.mat)
              } else {
                ArtVennArtworkPlate({
                  allowQaShowcase: this.qaShowcaseEnabled,
                  itemId: this.artworkItemId.length > 0 ? this.artworkItemId : this.store.targetId,
                  mediaId: this.artworkMediaId,
                  title: this.store.workTitle,
                  isDark: this.isDark
                })
                  .width('100%')
                  .height('100%')
              }
            }
            .width(
              this.artworkPeekExpanded
                ? Math.min(208, Math.max(140, Math.round(ART_VENN_ADAPTIVE.contentWidthVp * 0.54)))
                : 64
            )
            .height(Math.max(128, this.inscribePaperHeightVp() - 12))
            .borderRadius(10)
            .clip(true)
            .animation({ duration: this.reduceMotion ? 0 : 300, curve: resolveHdsSpringCurve(this.reduceMotion) })
            .onClick(() => {
              ArtVennHaptics.trigger('selection_tick');
              this.artworkPeekExpanded = !this.artworkPeekExpanded;
            })
          }
        }
        .width('100%')
        .alignItems(VerticalAlign.Center)
      }
      .width('100%')
      .padding({ left: 8, right: 8, top: 6, bottom: 6 })
      .borderRadius(14)
      .backgroundColor(this.palette.paper)
      .border({ width: 0.6, color: this.palette.borderRule })

      if (this.horizontalFallbackInput) {
        TextArea({
          placeholder: '横写输入，上方宣纸实时竖排预览（支持 @书友）…',
          text: this.store.composerText
        })
          .id(this.fallbackInputId)
          .height(64)
          .borderRadius(14)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .caretColor(this.palette.seal)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .focusable(true)
          .defaultFocus(true)
          .enableKeyboardOnFocus(true)
          .onAppear(() => {
            this.requestComposerKeyboardFocus();
          })
          .onFocus(() => {
            this.inputHasFocus = true;
            this.imeCompactMode = true;
          })
          .onBlur(() => {
            this.inputHasFocus = false;
            this.imeCompactMode = false;
          })
          .onChange((v: string) => {
            this.store.composerText = v;
            const atIdx = v.lastIndexOf('@');
            if (atIdx >= 0 && atIdx < v.length - 1) {
              const tail = v.slice(atIdx + 1);
              if (!tail.includes(' ') && !tail.includes('\n')) {
                this.store.searchMentions(tail);
              } else {
                this.store.mentionCandidates = [];
              }
            } else {
              this.store.mentionCandidates = [];
            }
            this.writePaperScroller.scrollEdge(Edge.Start);
          })
      }

      if (this.store.mentionCandidates.length > 0) {
        Scroll() {
          Row({ space: 8 }) {
            ForEach(this.store.mentionCandidates.slice(), (cand: MentionCandidate) => {
              Text(`@${cand.displayName}`)
                .fontSize(12)
                .fontColor(this.palette.seal)
                .padding({ left: 10, right: 10, top: 5, bottom: 5 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.palette.sealWash)
                .onClick(() => {
                  this.store.insertMention(cand);
                })
            }, (cand: MentionCandidate) => cand.id)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      }

      // 48vp Above-Keyboard Action Bar: [加图] [@] Spacer [LimitLabel at 850+] [看作品 / 继续写]
      Row({ space: 8 }) {
        if (this.qaShowcaseEnabled) {
          Row({ space: 4 }) {
            SymbolGlyph($r('sys.symbol.picture'))
              .fontSize(15)
              .fontColor([this.palette.inkSecond])
            Text(this.store.attachedImages.length > 0 ? `附图 ${this.store.attachedImages.length}/6` : '加图')
              .fontSize(12)
              .fontColor(this.palette.inkSecond)
              .maxLines(1)
          }
          .constraintSize({ minHeight: 38 })
          .padding({ left: 10, right: 10, top: 7, bottom: 7 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.palette.grouped)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            const nextId = `qa-m-col-img-${this.store.attachedImages.length + 1}`;
            if (this.store.composerText.trim().length === 0) {
              this.store.composerText = '观此善拓，';
            }
            this.store.attachInlineImage(nextId, this.store.composerText.trim().length);
          })
        }

        Row({ space: 3 }) {
          Text('@')
            .fontSize(14)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.inkSecond)
          Text('提及')
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .maxLines(1)
        }
        .constraintSize({ minHeight: 38 })
        .padding({ left: 10, right: 10, top: 7, bottom: 7 })
        .borderRadius(HARMONY_RADII.capsuleVp)
        .backgroundColor(this.palette.grouped)
        .onClick(() => {
          ArtVennHaptics.trigger('selection_tick');
          if (!this.store.composerText.endsWith('@')) {
            this.store.composerText = `${this.store.composerText}@`;
          }
          this.store.mentionQuery = '';
        })

        Blank()

        if (this.store.composerText.length >= 850) {
          Text(`${this.store.composerText.length} / ${TEXT_LIMITS.commentMaxUtf16Units}`)
            .fontSize(11)
            .fontColor(this.palette.seal)
            .maxLines(1)
        }

        Text(this.artworkPeekExpanded ? '继续写' : '看作品')
          .fontSize(12)
          .fontWeight(FontWeight.Medium)
          .fontColor(this.artworkPeekExpanded ? this.palette.seal : this.palette.inkSecond)
          .maxLines(1)
          .constraintSize({ minHeight: 38 })
          .padding({ left: 12, right: 12, top: 7, bottom: 7 })
          .borderRadius(HARMONY_RADII.capsuleVp)
          .backgroundColor(this.artworkPeekExpanded ? this.palette.sealWash : this.palette.grouped)
          .onClick(() => {
            ArtVennHaptics.trigger('selection_tick');
            this.artworkPeekExpanded = !this.artworkPeekExpanded;
          })
      }
      .width('100%')
      .constraintSize({ minHeight: 48 })
    }
    .width('100%')
    .padding(10)
    .borderRadius(18)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
  }

  @Builder
  HorizontalWordsBar() {
    Column({ space: 8 }) {
      if (this.store.replyingToAuthorName.length > 0) {
        Row() {
          Text(`回复 ${this.store.replyingToAuthorName}：`)
            .fontSize(12)
            .fontColor(this.palette.sealSmallText)
            .layoutWeight(1)
          SymbolGlyph($r('sys.symbol.xmark'))
            .fontSize(13)
            .fontColor([this.palette.inkThird])
            .onClick(() => {
              this.store.cancelComposer();
            })
        }
        .width('100%')
        .padding({ left: 12, right: 12, top: 6, bottom: 6 })
        .borderRadius(12)
        .backgroundColor(this.palette.grouped)
      }

      if (this.store.mentionCandidates.length > 0) {
        Scroll() {
          Row({ space: 8 }) {
            ForEach(this.store.mentionCandidates.slice(), (cand: MentionCandidate) => {
              Text(`@${cand.displayName}`)
                .fontSize(12)
                .fontColor(this.palette.seal)
                .padding({ left: 10, right: 10, top: 5, bottom: 5 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.palette.sealWash)
                .onClick(() => {
                  this.store.insertMention(cand);
                })
            }, (cand: MentionCandidate) => cand.id)
          }
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      }

      Row({ space: 8 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.at'),
          label: '提及书友',
          isDark: this.isDark,
          buttonSizeVp: 40,
          iconSizeFp: 18,
          onTap: () => {
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            this.store.composerOpen = true;
            if (!this.store.composerText.endsWith('@')) {
              this.store.composerText = `${this.store.composerText}@`;
            }
            this.store.mentionQuery = '';
          }
        })

        TextInput({
          placeholder: this.store.replyingToAuthorName.length > 0
            ? `回复 ${this.store.replyingToAuthorName}…`
            : '写下评论…',
          text: this.store.composerText
        })
          .id(this.normalInputId)
          .height(42)
          .layoutWeight(1)
          .borderRadius(21)
          .backgroundColor(this.palette.grouped)
          .fontColor(this.palette.ink)
          .caretColor(this.palette.seal)
          .padding({ left: 16, right: 16 })
          .focusable(true)
          .enableKeyboardOnFocus(true)
          .onFocus(() => {
            this.inputHasFocus = true;
          })
          .onBlur(() => {
            this.inputHasFocus = false;
          })
          .onChange((v: string) => {
            if (v.length > 0) {
              this.store.composerOpen = true;
            }
            this.store.composerText = v;
            const atIdx = v.lastIndexOf('@');
            if (atIdx >= 0 && atIdx < v.length - 1) {
              const tail = v.slice(atIdx + 1);
              if (!tail.includes(' ') && !tail.includes('\n')) {
                this.store.searchMentions(tail);
              } else {
                this.store.mentionCandidates = [];
              }
            } else {
              this.store.mentionCandidates = [];
            }
          })

        HdsCircularIconButton({
          symbol: $r('sys.symbol.arrow_up'),
          label: '发送评论',
          isDark: this.isDark,
          prominent: true,
          buttonSizeVp: 40,
          iconSizeFp: 18,
          onTap: async () => {
            if (this.store.submitting) {
              return;
            }
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            const ok = await this.store.submitComposer();
            if (ok) {
              ArtVennHaptics.trigger('rigid_send_or_stamp');
            }
          }
        })
      }
      .width('100%')
    }
    .width('100%')
    .padding({ top: 6 })
  }

  build() {
    Column({ space: 12 }) {
      // Delete branch confirmation bar (requires explicit confirmation per OpenAPI)
      if (this.store.pendingDeleteCommentId.length > 0) {
        Row({ space: 10 }) {
          Text('确认删除此条题跋及其全部回复？删除后无法恢复。')
            .fontSize(12)
            .fontColor(this.palette.seal)
            .layoutWeight(1)
          Text('取消')
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .onClick(() => {
              this.store.cancelDeleteBranch();
            })
          Button('确认删除')
            .type(ButtonType.Capsule)
            .backgroundColor(this.palette.seal)
            .fontColor(this.palette.onSeal)
            .fontSize(12)
            .height(30)
            .onClick(async () => {
              await this.store.confirmDeleteBranch();
            })
        }
        .width('100%')
        .padding(10)
        .backgroundColor(this.palette.sealWash)
        .borderRadius(HARMONY_RADII.filterCellVp)
      }

      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage).fontSize(12).fontColor(this.palette.seal).width('100%')
      } else if (this.store.statusMessage.length > 0) {
        Text(this.store.statusMessage).fontSize(12).fontColor(this.palette.inkSecond).width('100%')
      }

      if (this.isCalligraphyMode && this.store.composerOpen) {
        this.SideBySideVerticalInscribeDesk()
      }

      if (this.store.loading && this.store.comments.length === 0) {
        Column() {
          LoadingProgress().width(24).height(24).color(this.palette.seal)
        }
        .width('100%')
        .height(160)
        .justifyContent(FlexAlign.Center)
      } else if (this.isCalligraphyMode) {
        // Layout A 「界栏」 Physical Right-to-Left Horizontal Roll on plain Color.paper
        Scroll(this.rollScroller) {
          Row({ space: 0 }) {
            // Leftmost end of roll: vertical seal-red "写题跋" column button
            Column({ space: 6 }) {
              SymbolGlyph($r('sys.symbol.paintbrush_pointed'))
                .fontSize(16)
                .fontColor([this.palette.seal])
              Text('写\n题\n跋')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(17)
                .lineHeight(22)
                .fontColor(this.palette.seal)
            }
            .width(44)
            .height(this.rollColumnHeight())
            .justifyContent(FlexAlign.Center)
            .alignItems(HorizontalAlign.Center)
            .margin({ right: 24 })
            .onClick(() => {
              if (!this.isSignedIn) {
                this.onRequestSignIn();
                return;
              }
              ArtVennHaptics.trigger('selection_tick');
              this.store.beginInscribe();
            })

            if (this.store.comments.length === 0) {
              Column() {
                Text('此\n卷\n尚\n无\n题\n跋')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(18)
                  .lineHeight(24)
                  .fontColor(this.palette.inkThird)
              }
              .width(48)
              .height(this.rollColumnHeight())
              .justifyContent(FlexAlign.Start)
              .padding({ top: 24 })
              .margin({ right: 24 })
            } else {
              ForEach(this.reversedRootComments, (comment: DiscussionComment) => {
                this.RootThreadVerticalGroup(comment)
              }, (comment: DiscussionComment) => `${comment.id}_${comment.liked ? '1' : '0'}_${comment.likeCount}_${comment.replies.length}`)
            }

            // Rightmost Head Block: "六则" (14.5fp, 27vp pitch) | "题跋" (34fp, 44vp pitch)
            Row({ space: 4 }) {
              Column() {
                Text(
                  `${formatChineseCount(Math.max(this.store.visibleTotal, this.store.comments.length))}则`
                    .split('')
                    .join('\n')
                )
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(14.5)
                  .lineHeight(19)
                  .fontColor(this.palette.inkSecond)
              }
              .width(27)
              .height(this.rollColumnHeight())
              .justifyContent(FlexAlign.Start)
              .padding({ top: 18 })

              Column() {
                Text('题\n跋')
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(34)
                  .lineHeight(42)
                  .fontColor(this.palette.ink)
              }
              .width(44)
              .height(this.rollColumnHeight())
              .justifyContent(FlexAlign.Start)
              .padding({ top: 10 })
            }
            .margin({ left: 18 })
          }
          .justifyContent(FlexAlign.End)
          .constraintSize({ minWidth: '100%' })
          .padding({ top: 8, bottom: 8 })
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .edgeEffect(EdgeEffect.Spring)
        .nestedScroll({
          scrollForward: NestedScrollMode.SELF_FIRST,
          scrollBackward: NestedScrollMode.SELF_FIRST
        })
        .width('100%')
        .onAppear(() => {
          this.scheduleRollEndAnchor(24);
        })
      } else {
        // Normal mode horizontal `评论` list (`36vp` avatar, WoodenPlaque, continuous 1vp vertical reply hairline at x=18vp)
        Row() {
          Text(`评论 ${Math.max(this.store.visibleTotal, this.store.comments.length)}`)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(20)
            .fontColor(this.palette.ink)
            .layoutWeight(1)
        }
        .width('100%')

        if (this.store.comments.length === 0) {
          Text('暂无评论，欢迎留下见解。')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(15)
            .fontColor(this.palette.inkThird)
            .padding({ top: 28, bottom: 28 })
        } else {
          Column({ space: 0 }) {
            ForEach(this.store.comments.slice(), (comment: DiscussionComment) => {
              Column({ space: 8 }) {
                Row({ space: 10 }) {
                  Column() {
                    Text(Array.from(comment.author.displayName)[0] ?? '艺')
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(15)
                      .fontColor(this.palette.ink)
                  }
                  .width(36)
                  .height(36)
                  .borderRadius(18)
                  .justifyContent(FlexAlign.Center)
                  .backgroundColor(this.palette.slot)
                  .onClick(() => {
                    this.onOpenAuthor(comment.author.id);
                  })

                  Column({ space: 2 }) {
                    Row({ space: 6 }) {
                      Text(comment.author.displayName)
                        .fontSize(14)
                        .fontWeight(FontWeight.Medium)
                        .fontColor(this.palette.ink)
                        .maxLines(1)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                        .flexShrink(1)
                        .onClick(() => {
                          this.onOpenAuthor(comment.author.id);
                        })
                      if (comment.author.studioName !== undefined && comment.author.studioName.length > 0) {
                        ArtVennWoodenPlaque({
                          studioName: comment.author.studioName,
                          isDark: this.isDark,
                          vertical: false,
                          fontSizeFp: 10.5
                        })
                      }
                    }
                    Text(formatQuietFeedDate(comment.createdAt))
                      .fontSize(11)
                      .fontColor(this.palette.inkThird)
                  }
                  .alignItems(HorizontalAlign.Start)
                  .layoutWeight(1)

                  Row({ space: 12 }) {
                    Row({ space: 3 }) {
                      SymbolGlyph(comment.liked ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart'))
                        .fontSize(14)
                        .fontColor([comment.liked ? this.palette.seal : this.palette.inkThird])
                      if (comment.likeCount > 0) {
                        Text(`${comment.likeCount}`)
                          .fontSize(11)
                          .fontColor(comment.liked ? this.palette.seal : this.palette.inkThird)
                      }
                    }
                    .onClick(() => {
                      if (!this.isSignedIn) {
                        this.onRequestSignIn();
                        return;
                      }
                      this.store.toggleLikeComment(comment.id);
                    })

                    if (this.store.currentAccountId.length > 0 && comment.author.id === this.store.currentAccountId) {
                      SymbolGlyph($r('sys.symbol.trash'))
                        .fontSize(14)
                        .fontColor([this.palette.seal])
                        .onClick(() => {
                          this.store.requestDeleteBranch(comment.id);
                        })
                    } else {
                      SymbolGlyph($r('sys.symbol.flag'))
                        .fontSize(14)
                        .fontColor([this.palette.inkThird])
                        .onClick(() => {
                          if (!this.isSignedIn) {
                            this.onRequestSignIn();
                            return;
                          }
                          this.onReportComment(comment.id);
                        })
                    }
                  }
                }
                .width('100%')

                Text(comment.deleted ? '（此条评论已删除）' : comment.text)
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(16)
                  .lineHeight(24)
                  .fontColor(this.palette.ink)
                  .width('100%')
                  .padding({ left: 46 })
                  .onClick(() => {
                    if (!this.isSignedIn) {
                      this.onRequestSignIn();
                      return;
                    }
                    this.store.beginInscribe(comment.id, '', comment.author.displayName);
                  })

                if (comment.replies.length > 0) {
                  // Nested replies indented 46vp behind a continuous 1vp vertical hairline at x = 18vp (under 36vp avatar center)
                  Row({ space: 0 }) {
                    Column()
                      .width(1)
                      .backgroundColor(this.palette.borderRule)
                      .margin({ left: 18, right: 27 })
                      .height('100%')

                    Column({ space: 10 }) {
                      ForEach(comment.replies.slice(), (reply: DiscussionReply) => {
                        Column({ space: 4 }) {
                          Row({ space: 6 }) {
                            Column() {
                              Text(Array.from(reply.author.displayName)[0] ?? '艺')
                                .fontSize(10)
                                .fontColor(this.palette.ink)
                            }
                            .width(22)
                            .height(22)
                            .borderRadius(11)
                            .justifyContent(FlexAlign.Center)
                            .backgroundColor(this.palette.slot)

                            Text(reply.author.displayName)
                              .fontSize(13)
                              .fontWeight(FontWeight.Medium)
                              .fontColor(this.palette.ink)
                              .onClick(() => {
                                this.onOpenAuthor(reply.author.id);
                              })
                            Blank()
                            Text('回复')
                              .fontSize(11)
                              .fontColor(this.palette.inkThird)
                              .onClick(() => {
                                if (!this.isSignedIn) {
                                  this.onRequestSignIn();
                                  return;
                                }
                                this.store.beginInscribe(comment.id, reply.id, reply.author.displayName);
                              })
                          }
                          .width('100%')

                          Text() {
                            Span(`回复 ${reply.replyTo !== undefined ? reply.replyTo.displayName : comment.author.displayName}：`)
                              .fontColor(this.palette.sealSmallText)
                            Span(reply.deleted ? '（已删除）' : reply.text)
                              .fontColor(this.palette.inkSecond)
                          }
                          .fontSize(14)
                          .lineHeight(21)
                          .width('100%')
                        }
                        .width('100%')
                      }, (reply: DiscussionReply) => `hr_${reply.id}_${reply.deleted ? '1' : '0'}_${reply.liked ? '1' : '0'}_${reply.likeCount}`)
                      if (comment.replyTotal > comment.replies.length) {
                        Text(`展开更多回复（已示 ${comment.replies.length} / ${comment.replyTotal}）`)
                          .fontSize(12)
                          .fontColor(this.palette.seal)
                          .padding({ top: 4, bottom: 4 })
                          .onClick(() => {
                            const nextReplyPage = Math.max(1, Math.floor(comment.replies.length / 20) + 1);
                            this.store.loadMoreReplies(comment.id, nextReplyPage);
                          })
                      }
                    }
                    .layoutWeight(1)
                  }
                  .width('100%')
                  .alignItems(VerticalAlign.Top)
                }
              }
              .width('100%')
              .padding({ top: 14, bottom: 14 })
              .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
              .backgroundColor(
                this.store.highlightedCommentId === comment.id ? this.palette.sealWash : Color.Transparent
              )
            }, (comment: DiscussionComment) => `hc_${comment.id}_${comment.deleted ? '1' : '0'}_${comment.liked ? '1' : '0'}_${comment.likeCount}_${comment.replies.length}`)

            if (this.store.page < this.store.totalPages) {
              Row() {
                Text(`加载第 ${this.store.page + 1} / ${this.store.totalPages} 页评论`)
                  .fontSize(13)
                  .fontColor(this.palette.seal)
                  .padding({ left: 16, right: 16, top: 8, bottom: 8 })
                  .borderRadius(HARMONY_RADII.capsuleVp)
                  .backgroundColor(this.palette.sealWash)
                  .onClick(() => {
                    this.store.loadPage(this.store.page + 1);
                  })
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 12, bottom: 6 })
            }
          }
          .width('100%')
        }

        this.HorizontalWordsBar()
      }
    }
    .width('100%')
    .padding({
      left: ART_VENN_ADAPTIVE.sideMarginVp,
      right: ART_VENN_ADAPTIVE.sideMarginVp,
      bottom: Math.max(28, ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 20)
    })
  }
}
