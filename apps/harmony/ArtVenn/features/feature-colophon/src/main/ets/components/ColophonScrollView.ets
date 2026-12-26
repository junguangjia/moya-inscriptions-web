import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  CommentImage,
  DiscussionComment,
  DiscussionReply,
  MentionCandidate
} from '@artvenn/core-model';
import {
  DEFAULT_COLOPHON_REPLY_VERTICAL_CONFIG,
  DEFAULT_COLOPHON_VERTICAL_CONFIG,
  VerticalTextView
} from '@artvenn/vertical-text';
import { ColophonStore } from '../state/ColophonStore';

/**
 * Dual-mode Colophon & Comments surface (HD2, H3 `behavior-feed-colophons`):
 * - Calligraphy mode: **Layout A 「界栏」** — horizontal right-to-left Xuan paper
 *   scroll with large right-hand title, author face & name leading 22 fp / 42 vp
 *   vertical columns, dedicated side column (`喜欢`/`举报` top, wooden `斋号`
 *   plaque + date bottom), replies indented 2 chars lower at 16 fp / 30 vp behind
 *   a hairline, and in-place vertical writing beside the parent entry.
 * - Normal mode: restrained horizontal `评论` list with hairlines and inline
 *   `@` mention + image attachment composer.
 */
@ComponentV2
export struct ColophonScrollView {
  @Param @Require store: ColophonStore;
  @Param isCalligraphyMode: boolean = true;
  @Param isDark: boolean = false;
  @Param isSignedIn: boolean = false;
  @Param resolveMediaUrl: (rawSrc: string) => string = (s: string) => s;
  @Param onRequestSignIn: () => void = () => {};
  @Param onOpenAuthor: (authorId: string) => void = () => {};
  @Param onReportComment: (commentId: string) => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private shortDate(iso: string): string {
    return iso.length >= 10 ? iso.slice(0, 10) : iso;
  }

  @Builder
  SideMetaColumn(
    commentId: string,
    authorId: string,
    studioName: string | undefined,
    createdAt: string,
    liked: boolean,
    likeCount: number
  ) {
    Column() {
      // Top of side column: 喜欢 & 举报 (& 删除 if own) using native SymbolGlyph
      Column({ space: 10 }) {
        Column({ space: 2 }) {
          SymbolGlyph(liked ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart'))
            .fontSize(14)
            .fontColor([liked ? this.palette.seal : this.palette.inkThird])
          Text(`${likeCount}`)
            .fontSize(10)
            .fontColor(liked ? this.palette.seal : this.palette.inkThird)
        }
        .alignItems(HorizontalAlign.Center)
        .onClick(() => {
          if (!this.isSignedIn) {
            this.onRequestSignIn();
            return;
          }
          ArtVennHaptics.trigger('toggle_on');
          this.store.toggleLikeComment(commentId);
        })

        SymbolGlyph($r('sys.symbol.flag'))
          .fontSize(13)
          .fontColor([this.palette.inkThird])
          .onClick(() => {
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            this.onReportComment(commentId);
          })

        if (this.store.currentAccountId.length > 0 && authorId === this.store.currentAccountId) {
          SymbolGlyph($r('sys.symbol.trash'))
            .fontSize(13)
            .fontColor([this.palette.seal])
            .onClick(() => {
              this.store.requestDeleteBranch(commentId);
            })
        }
      }

      Blank()

      // Bottom of side column: wooden 斋号 plaque & date
      Column({ space: 8 }) {
        if (studioName !== undefined && studioName.length > 0) {
          Text(studioName.split('').join('\n'))
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(11)
            .lineHeight(13)
            .fontColor(this.palette.inkSecond)
            .padding({ left: 3, right: 3, top: 5, bottom: 5 })
            .backgroundColor(this.palette.grouped)
            .border({ width: 0.7, color: this.palette.borderStrong })
            .borderRadius(HARMONY_RADII.sealStampVp)
        }
        Text(this.shortDate(createdAt))
          .fontSize(9)
          .fontColor(this.palette.inkThird)
      }
      .alignItems(HorizontalAlign.Center)
    }
    .width(34)
    .height('100%')
    .padding({ top: 6, bottom: 6 })
    .border({ width: { left: 0.5 }, color: this.palette.borderRule })
  }

  @Builder
  VerticalColophonEntry(comment: DiscussionComment) {
    Row({ space: 12 }) {
      // Right-hand side column inside the RTL entry: author lead + 22 fp vertical body + images
      Column({ space: 10 }) {
        Row({ space: 6 }) {
          Row()
            .width(22)
            .height(22)
            .borderRadius(11)
            .backgroundColor(this.palette.slot)
          Text(comment.author.displayName)
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(14)
            .fontColor(this.palette.ink)
            .onClick(() => {
              this.onOpenAuthor(comment.author.id);
            })
          Text('答')
            .fontSize(11)
            .fontColor(this.palette.seal)
            .padding({ left: 6, right: 6, top: 2, bottom: 2 })
            .onClick(() => {
              if (!this.isSignedIn) {
                this.onRequestSignIn();
                return;
              }
              // Reply to a root comment MUST pass empty replyToId (`''`) so Backend omits `replyTo`.
              this.store.beginInscribe(comment.id, '', comment.author.displayName);
            })
        }

        VerticalTextView({
          text: comment.deleted ? '（此条题跋已删去）' : comment.text,
          config: DEFAULT_COLOPHON_VERTICAL_CONFIG,
          isDark: this.isDark
        })

        if (comment.images.length > 0) {
          Row({ space: 6 }) {
            ForEach(comment.images.slice(), (img: CommentImage) => {
              Image(this.resolveMediaUrl(img.thumbSrc ?? img.src))
                .width(56)
                .height(56)
                .objectFit(ImageFit.Cover)
                .border({ width: 0.5, color: this.palette.borderRule })
            }, (img: CommentImage) => img.id)
          }
        }
      }
      .alignItems(HorizontalAlign.Start)

      // Dedicated side column (top: like/flag, bottom: 斋号 wooden plaque & date)
      this.SideMetaColumn(
        comment.id,
        comment.author.id,
        comment.author.studioName,
        comment.createdAt,
        comment.liked,
        comment.likeCount
      )

      // Replies sit 2 characters lower, smaller (16 fp / 30 vp), behind a hairline
      if (comment.replies.length > 0) {
        ForEach(comment.replies.slice(), (reply: DiscussionReply) => {
          Row({ space: 8 }) {
            Column({ space: 6 }) {
              Row({ space: 6 }) {
                Text(
                  reply.replyTo !== undefined
                    ? `${reply.author.displayName} 回复 ${reply.replyTo.displayName}：`
                    : reply.author.displayName
                )
                  .fontSize(12)
                  .fontColor(reply.replyTo !== undefined ? this.palette.sealSmallText : this.palette.inkSecond)
                  .onClick(() => {
                    this.onOpenAuthor(reply.author.id);
                  })
                Text('答')
                  .fontSize(10)
                  .fontColor(this.palette.seal)
                  .onClick(() => {
                    if (!this.isSignedIn) {
                      this.onRequestSignIn();
                      return;
                    }
                    // Sibling reply passes `reply.id` as `replyTo`.
                    this.store.beginInscribe(comment.id, reply.id, reply.author.displayName);
                  })
              }

              VerticalTextView({
                text: reply.deleted ? '（已删去）' : reply.text,
                config: DEFAULT_COLOPHON_REPLY_VERTICAL_CONFIG,
                isDark: this.isDark
              })
            }
            .padding({ top: 28, right: 10 })
            .border({ width: { right: 0.5 }, color: this.palette.borderRule })
          }
          .height('100%')
        }, (reply: DiscussionReply) => reply.id)
      }
    }
    .height(380)
    .padding({ left: 16, right: 16, top: 12, bottom: 12 })
    .backgroundColor(
      this.store.highlightedCommentId === comment.id ? this.palette.sealWash : Color.Transparent
    )
    .border({ width: { left: 0.6 }, color: this.palette.borderRule })
  }

  @Builder
  InPlaceComposerStrip() {
    Column({ space: 10 }) {
      if (this.store.replyingToAuthorName.length > 0) {
        Row() {
          Text(`回复 ${this.store.replyingToAuthorName}：`)
            .fontSize(12)
            .fontColor(this.palette.sealSmallText)
            .layoutWeight(1)
          Text('取消')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .onClick(() => {
              this.store.cancelComposer();
            })
        }
        .width('100%')
      }

      TextArea({
        placeholder: this.isCalligraphyMode ? '于纸上落款题跋（可输入 @ 寻访书友）…' : '写下评论…',
        text: this.store.composerText
      })
        .height(84)
        .borderRadius(HARMONY_RADII.replyBannerVp)
        .backgroundColor(this.palette.slot)
        .fontColor(this.palette.ink)
        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
        .onChange((v: string) => {
          this.store.composerText = v;
          const atIdx = v.lastIndexOf('@');
          if (atIdx >= 0 && atIdx < v.length - 1) {
            const tail = v.slice(atIdx + 1);
            if (!tail.includes(' ') && !tail.includes('\n')) {
              this.store.searchMentions(tail);
            }
          }
        })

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

      Row({ space: 10 }) {
        Text(this.store.attachedImages.length > 0 ? `已附图 ${this.store.attachedImages.length}/6` : '仅文字落款')
          .fontSize(12)
          .fontColor(this.palette.inkThird)
          .layoutWeight(1)

        Button(this.store.submitting ? '落款中…' : (this.isCalligraphyMode ? '落款' : '发送'))
          .type(ButtonType.Capsule)
          .backgroundColor(this.palette.seal)
          .fontColor(this.palette.onSeal)
          .height(36)
          .enabled(!this.store.submitting)
          .onClick(async () => {
            if (!this.isSignedIn) {
              this.onRequestSignIn();
              return;
            }
            const ok = await this.store.submitComposer();
            if (ok) {
              ArtVennHaptics.trigger('rigid_send_or_stamp');
            }
          })
      }
      .width('100%')
    }
    .width('100%')
    .padding(12)
    .backgroundColor(this.palette.raised)
    .border({ width: 0.6, color: this.palette.borderRule })
    .borderRadius(HARMONY_RADII.replyBannerVp)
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

      // Header row
      Row() {
        Text(this.isCalligraphyMode ? `题跋（${this.store.visibleTotal}）` : `评论（${this.store.visibleTotal}）`)
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(20)
          .fontColor(this.palette.ink)
          .layoutWeight(1)

        Button(this.isCalligraphyMode ? '题写一则' : '写评论')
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
            this.store.beginInscribe();
          })
      }
      .width('100%')

      if (this.store.composerOpen) {
        this.InPlaceComposerStrip()
      }

      if (this.store.loading && this.store.comments.length === 0) {
        Column() {
          LoadingProgress().width(24).height(24).color(this.palette.seal)
        }
        .width('100%')
        .height(160)
        .justifyContent(FlexAlign.Center)
      } else if (this.store.comments.length === 0) {
        Text(this.isCalligraphyMode ? '此卷尚无题跋，可执笔落首跋。' : '暂无评论，欢迎留下见解。')
          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
          .fontSize(15)
          .fontColor(this.palette.inkThird)
          .padding({ top: 36, bottom: 36 })
      } else if (this.isCalligraphyMode) {
        // Layout A 「界栏」 right-to-left horizontal colophon scroll
        Scroll() {
          Row({ space: 0 }) {
            // Rightmost title leaf
            Column({ space: 12 }) {
              Text('题\n跋')
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(26)
                .lineHeight(32)
                .fontColor(this.palette.ink)
              if (this.store.workTitle.length > 0) {
                Text(this.store.workTitle.slice(0, 12).split('').join('\n'))
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(14)
                  .lineHeight(18)
                  .fontColor(this.palette.inkThird)
              }
            }
            .width(56)
            .height(380)
            .justifyContent(FlexAlign.Start)
            .padding({ top: 14 })
            .border({ width: { left: 1.0 }, color: this.palette.borderStrong })

            ForEach(this.store.comments.slice(), (comment: DiscussionComment) => {
              this.VerticalColophonEntry(comment)
            }, (comment: DiscussionComment) => `${comment.id}_${comment.likeCount}_${comment.replies.length}`)
          }
          .direction(Direction.Rtl)
        }
        .scrollable(ScrollDirection.Horizontal)
        .scrollBar(BarState.Off)
        .width('100%')
      } else {
        // Normal mode horizontal comments list
        Column({ space: 0 }) {
          ForEach(this.store.comments.slice(), (comment: DiscussionComment) => {
            Column({ space: 8 }) {
              Row({ space: 8 }) {
                Text(comment.author.displayName)
                  .fontSize(14)
                  .fontColor(this.palette.ink)
                  .onClick(() => {
                    this.onOpenAuthor(comment.author.id);
                  })
                if (comment.author.studioName !== undefined) {
                  Text(comment.author.studioName)
                    .fontSize(11)
                    .fontColor(this.palette.inkThird)
                }
                Blank()
                Text(this.shortDate(comment.createdAt)).fontSize(11).fontColor(this.palette.inkThird)
              }
              .width('100%')

              Text(comment.deleted ? '（此条评论已删除）' : comment.text)
                .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                .fontSize(16)
                .lineHeight(24)
                .fontColor(this.palette.ink)
                .width('100%')

              Row({ space: 16 }) {
                Row({ space: 4 }) {
                  SymbolGlyph(comment.liked ? $r('sys.symbol.heart_fill') : $r('sys.symbol.heart'))
                    .fontSize(13)
                    .fontColor([comment.liked ? this.palette.seal : this.palette.inkThird])
                  Text(`${comment.likeCount}`)
                    .fontSize(12)
                    .fontColor(comment.liked ? this.palette.seal : this.palette.inkThird)
                }
                .onClick(() => {
                  if (!this.isSignedIn) {
                    this.onRequestSignIn();
                    return;
                  }
                  this.store.toggleLikeComment(comment.id);
                })
                Text('回复')
                  .fontSize(12)
                  .fontColor(this.palette.inkSecond)
                  .onClick(() => {
                    if (!this.isSignedIn) {
                      this.onRequestSignIn();
                      return;
                    }
                    this.store.beginInscribe(comment.id, '', comment.author.displayName);
                  })
                Text('举报')
                  .fontSize(12)
                  .fontColor(this.palette.inkThird)
                  .onClick(() => {
                    if (!this.isSignedIn) {
                      this.onRequestSignIn();
                      return;
                    }
                    this.onReportComment(comment.id);
                  })
                if (this.store.currentAccountId.length > 0 && comment.author.id === this.store.currentAccountId) {
                  Text('删除')
                    .fontSize(12)
                    .fontColor(this.palette.seal)
                    .onClick(() => {
                      this.store.requestDeleteBranch(comment.id);
                    })
                }
              }
              .width('100%')

              if (comment.replies.length > 0) {
                Column({ space: 6 }) {
                  ForEach(comment.replies.slice(), (reply: DiscussionReply) => {
                    Row({ space: 8 }) {
                      Text(
                        reply.replyTo !== undefined
                          ? `${reply.author.displayName} 回复 ${reply.replyTo.displayName}：${reply.text}`
                          : `${reply.author.displayName}：${reply.text}`
                      )
                        .fontSize(14)
                        .lineHeight(20)
                        .fontColor(this.palette.inkSecond)
                        .layoutWeight(1)

                      Text('回复')
                        .fontSize(12)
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
                    .alignItems(VerticalAlign.Top)
                  }, (reply: DiscussionReply) => reply.id)
                }
                .width('100%')
                .padding({ left: 12, top: 6 })
                .border({ width: { left: 1.0 }, color: this.palette.borderRule })
              }
            }
            .width('100%')
            .padding({ top: 14, bottom: 14 })
            .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
            .backgroundColor(
              this.store.highlightedCommentId === comment.id ? this.palette.sealWash : Color.Transparent
            )
          }, (comment: DiscussionComment) => `${comment.id}_${comment.likeCount}_${comment.replies.length}`)
        }
        .width('100%')
      }
    }
    .width('100%')
    .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 28 })
  }
}
