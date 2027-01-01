import {
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  ArtVennWoodenPlaque,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  HdsCircularIconButton,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { DirectMessageItem } from '@artvenn/core-model';
import { DirectMessagesStore, describeSendRefusal } from '../state/DirectMessagesStore';

interface ParsedQuoteMessage {
  readonly quoteSnippet: string;
  readonly bodyText: string;
}

/**
 * Pure HarmonyOS 6 HDS 1:1 Direct Chat screen on Xuan paper (Section G.5 / ArtVenn v0.3):
 * - Top bar: `HdsCircularIconButton` back, participant name + `ArtVennWoodenPlaque`, `免打扰`/`隐藏`.
 * - Asymmetric `UnevenRoundedRectangle` bubble geometry (`20vp` corners with `6vp` tail corner:
 *   bottom-right `6vp` for sent `Color.seal`, bottom-left `6vp` for received `Color.raised`).
 * - Standalone `QuoteBox` (`Color.grouped`, `12vp` radius, `3vp` vertical `Color.seal` bar) above
 *   quoted replies; tapping `QuoteBox` scrolls back to the original message and flashes a `700ms` wash!
 * - Exact Pull-Left Timestamp Reveal (`TimeReveal` `0..64vp` + `0.2×` rubber-band):
 *   sent bubbles shift left by `-revealX`, received bubbles stay anchored at `x = 0`,
 *   timestamps slide in from `64 - revealX` and spring back to `0` on release!
 */
@ComponentV2
export struct DirectChatScreen {
  @Param @Require store: DirectMessagesStore;
  @Param currentAccountId: string = '';
  @Param isDark: boolean = false;
  @Param onBack: () => void = () => {};

  @Local private revealX: number = 0;
  @Local private isPullingTime: boolean = false;
  @Local private flashedMessageId: string = '';
  private readonly chatListScroller: Scroller = new Scroller();
  private readonly chatInputId: string = 'direct_chat_composer_input';
  private flashTimerId: number | undefined = undefined;
  private lastTailMessageId: string = '';

  aboutToAppear(): void {
    this.scrollToLatestIfNeeded(false);
  }

  aboutToDisappear(): void {
    if (this.flashTimerId !== undefined) {
      clearTimeout(this.flashTimerId);
      this.flashTimerId = undefined;
    }
  }

  @Monitor('store.activeConversation', 'store.messages.length')
  onThreadOrMessagesChanged(): void {
    this.scrollToLatestIfNeeded(true);
  }

  private scrollToLatestIfNeeded(animated: boolean): void {
    const count = this.store.messages.length;
    if (count === 0) {
      this.lastTailMessageId = '';
      return;
    }
    const tailId = this.store.messages[count - 1].id;
    if (tailId !== this.lastTailMessageId) {
      this.lastTailMessageId = tailId;
      const offset = this.store.nextBefore !== undefined ? 1 : 0;
      try {
        this.chatListScroller.scrollToIndex(count - 1 + offset, animated);
      } catch {
        // Safe when list has not laid out yet
      }
    }
  }

  private focusChatInput(): void {
    try {
      this.getUIContext().getFocusController().requestFocus(this.chatInputId);
    } catch {
      // Safe fallback in headless unit-test hosts
    }
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private shortTime(iso: string): string {
    return iso.length >= 16 ? iso.slice(11, 16) : iso;
  }

  private parseQuotedBody(raw: string | undefined): ParsedQuoteMessage {
    const text = raw ?? '';
    if (text.startsWith('「')) {
      const closeIdx = text.indexOf('」\n');
      if (closeIdx > 1) {
        return {
          quoteSnippet: text.slice(1, closeIdx),
          bodyText: text.slice(closeIdx + 2)
        };
      }
    }
    return {
      quoteSnippet: '',
      bodyText: text
    };
  }

  private scrollToQuotedOriginal(quoteSnippet: string): void {
    if (quoteSnippet.length === 0) {
      return;
    }
    for (let i = 0; i < this.store.messages.length; i++) {
      const candidate = this.store.messages[i];
      const parsed = this.parseQuotedBody(candidate.text);
      if (!candidate.removed && parsed.bodyText.indexOf(quoteSnippet) >= 0) {
        ArtVennHaptics.trigger('selection_tick');
        const offset = this.store.nextBefore !== undefined ? 1 : 0;
        this.chatListScroller.scrollToIndex(i + offset, true);
        this.flashedMessageId = candidate.id;
        if (this.flashTimerId !== undefined) {
          clearTimeout(this.flashTimerId);
        }
        this.flashTimerId = setTimeout(() => {
          this.flashTimerId = undefined;
          if (this.flashedMessageId === candidate.id) {
            this.flashedMessageId = '';
          }
        }, 700);
        return;
      }
    }
  }

  private isSameSenderAsNext(index: number): boolean {
    if (index + 1 >= this.store.messages.length) {
      return false;
    }
    return this.store.messages[index].senderId === this.store.messages[index + 1].senderId;
  }

  build() {
    Column() {
      // Top Navigation Bar: Back + Participant Name & Wooden Plaque + Mute/Hide
      Row({ space: 10 }) {
        HdsCircularIconButton({
          symbol: $r('sys.symbol.chevron_left'),
          label: '返回会话列表',
          isDark: this.isDark,
          onTap: () => {
            this.store.closeConversation();
            this.onBack();
          }
        })

        Row({ space: 8 }) {
          Text(this.store.activeConversation?.participant.displayName ?? '新私信')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
            .flexShrink(1)
            .maxLines(1)
            .textOverflow({ overflow: TextOverflow.Ellipsis })
          if (
            this.store.activeConversation?.participant.studioName !== undefined &&
            this.store.activeConversation.participant.studioName.length > 0
          ) {
            ArtVennWoodenPlaque({
              studioName: this.store.activeConversation.participant.studioName
            })
          }
        }
        .layoutWeight(1)

        if (this.store.activeConversation !== undefined) {
          Text(this.store.activeConversation.muted ? '已静音' : '免打扰')
            .fontSize(12)
            .fontColor(this.store.activeConversation.muted ? this.palette.seal : this.palette.inkSecond)
            .maxLines(1)
            .padding({ left: 10, right: 10, top: 8, bottom: 8 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.grouped)
            .onClick(() => {
              if (this.store.activeConversation !== undefined) {
                ArtVennHaptics.trigger('selection_tick');
                this.store.toggleMute(this.store.activeConversation.id, this.store.activeConversation.muted);
              }
            })
          Text(this.store.activeConversation.hidden ? '已隐藏' : '隐藏')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .maxLines(1)
            .padding({ left: 8, right: 4, top: 8, bottom: 8 })
            .onClick(() => {
              if (this.store.activeConversation !== undefined) {
                this.store.toggleHide(this.store.activeConversation.id, this.store.activeConversation.hidden);
              }
            })
        }
      }
      .width('100%')
      .padding({ left: 12, right: HARMONY_SPACING.sideMarginVp, top: 6, bottom: 6 })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage)
          .fontSize(12)
          .fontColor(this.palette.seal)
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 6 })
          .width('100%')
      }

      // Chat Messages List with Asymmetric Pull-Left Timestamp Reveal (`TimeShift`)
      if (this.store.loadingThread && this.store.messages.length === 0) {
        Column({ space: 8 }) {
          LoadingProgress().width(28).height(28).color(this.palette.seal)
          Text('正在载入私信记录…').fontSize(13).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
      List({ scroller: this.chatListScroller }) {
        if (this.store.nextBefore !== undefined) {
          ListItem() {
            Row() {
              Text(this.store.loadingOlder ? '正在加载更早消息…' : '加载更早消息')
                .fontSize(12)
                .fontColor(this.store.loadingOlder ? this.palette.inkThird : this.palette.seal)
                .padding({ left: 14, right: 14, top: 8, bottom: 8 })
                .borderRadius(HARMONY_RADII.capsuleVp)
                .backgroundColor(this.palette.grouped)
                .onClick(() => {
                  if (!this.store.loadingOlder) {
                    this.store.loadOlderMessages();
                  }
                })
            }
            .width('100%')
            .justifyContent(FlexAlign.Center)
            .padding({ bottom: 12 })
          }
        }
        ForEach(this.store.messages.slice(), (msg: DirectMessageItem, idx: number) => {
          ListItem() {
            Stack({ alignContent: Alignment.End }) {
              // Main Bubble Row: sent shifts left by `-revealX`, received stays at `x = 0`!
              Row() {
                if (msg.senderId === this.currentAccountId) {
                  Blank()
                }

                Column({ space: 5 }) {
                  // Standalone QuoteBox rendered above bubble when replying to a message
                  if (!msg.removed && this.parseQuotedBody(msg.text).quoteSnippet.length > 0) {
                    Row({ space: 8 }) {
                      Column()
                        .width(3)
                        .height(28)
                        .borderRadius(1.5)
                        .backgroundColor(this.palette.seal)
                        .opacity(0.68)
                      Text(this.parseQuotedBody(msg.text).quoteSnippet)
                        .fontSize(12)
                        .lineHeight(17)
                        .fontColor(this.palette.inkSecond)
                        .maxLines(2)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                        .constraintSize({ maxWidth: 220 })
                    }
                    .padding({ left: 10, right: 12, top: 7, bottom: 7 })
                    .borderRadius(12)
                    .backgroundColor(this.palette.grouped)
                    .onClick(() => {
                      this.scrollToQuotedOriginal(this.parseQuotedBody(msg.text).quoteSnippet);
                    })
                  }

                  // UnevenRoundedRectangle Bubble (`20vp` corners + `6vp` tail on bottom-trailing or bottom-leading)
                  Text(msg.removed ? '（消息已撤回）' : this.parseQuotedBody(msg.text).bodyText)
                    .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                    .fontSize(15)
                    .lineHeight(22)
                    .fontColor(
                      msg.removed
                        ? this.palette.inkThird
                        : (msg.senderId === this.currentAccountId ? this.palette.onSeal : this.palette.ink)
                    )
                    .padding({ left: 14, right: 14, top: 10, bottom: 10 })
                    .backgroundColor(
                      this.flashedMessageId === msg.id
                        ? this.palette.sealWash
                        : (msg.senderId === this.currentAccountId ? this.palette.seal : this.palette.raised)
                    )
                    .shadow(
                      msg.senderId !== this.currentAccountId && !this.isDark
                        ? ShadowStyle.OUTER_DEFAULT_XS
                        : undefined
                    )
                    .border({
                      width: this.flashedMessageId === msg.id ? 0.8 : 0,
                      color: this.palette.seal
                    })
                    .borderRadius(
                      msg.senderId === this.currentAccountId
                        ? { topLeft: 20, topRight: 20, bottomLeft: 20, bottomRight: 6 }
                        : { topLeft: 20, topRight: 20, bottomLeft: 6, bottomRight: 20 }
                    )
                    .onClick(() => {
                      if (!msg.removed) {
                        ArtVennHaptics.trigger('selection_tick');
                        this.store.setQuotedMessage(msg);
                        this.focusChatInput();
                      }
                    })
                }
                .alignItems(msg.senderId === this.currentAccountId ? HorizontalAlign.End : HorizontalAlign.Start)
                .constraintSize({ maxWidth: '78%' })
                .translate({
                  x: msg.senderId === this.currentAccountId ? -this.revealX : 0,
                  y: 0
                })
                .animation(
                  this.isPullingTime
                    ? { duration: 0 }
                    : { duration: 240, curve: Curve.FastOutSlowIn }
                )

                if (msg.senderId !== this.currentAccountId) {
                  Blank()
                }
              }
              .width('100%')

              // Sliding Monospaced Timestamp (`offset(x: 64 - revealX)`)
              Text(this.shortTime(msg.createdAt))
                .fontSize(11)
                .fontColor(this.palette.inkThird)
                .width(60)
                .maxLines(1)
                .textAlign(TextAlign.End)
                .opacity(this.revealX > 4 ? Math.min(1, this.revealX / 28) : (this.store.timestampsRevealed ? 1 : 0))
                .translate({
                  x: this.store.timestampsRevealed && this.revealX === 0 ? 0 : (64 - this.revealX),
                  y: 0
                })
                .animation(
                  this.isPullingTime
                    ? { duration: 0 }
                    : { duration: 240, curve: Curve.FastOutSlowIn }
                )
                .hitTestBehavior(HitTestMode.None)
            }
            .width('100%')
            .padding({ bottom: this.isSameSenderAsNext(idx) ? 4 : 12 })
          }
        }, (msg: DirectMessageItem) => `${msg.id}_${this.flashedMessageId === msg.id ? 'flash' : 'norm'}`)
      }
      .edgeEffect(EdgeEffect.Spring)
      .scrollBar(BarState.Off)
      .width('100%')
      .layoutWeight(1)
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 14, bottom: 10 })
      .gesture(
        PanGesture({ direction: PanDirection.Horizontal, distance: 8 })
          .onActionStart(() => {
            this.isPullingTime = true;
          })
          .onActionUpdate((e: GestureEvent) => {
            if (e.offsetX < 0) {
              const pull = -e.offsetX;
              this.revealX = pull <= 64 ? pull : Math.round(64 + (pull - 64) * 0.2);
              this.store.setTimestampsRevealed(this.revealX > 18);
            } else {
              this.revealX = 0;
              this.store.setTimestampsRevealed(false);
            }
          })
          .onActionEnd(() => {
            this.isPullingTime = false;
            this.revealX = 0;
            this.store.setTimestampsRevealed(false);
          })
          .onActionCancel(() => {
            this.isPullingTime = false;
            this.revealX = 0;
            this.store.setTimestampsRevealed(false);
          })
      )
      }

      if (this.store.activeConversation !== undefined && !this.store.activeConversation.canSend) {
        Text(describeSendRefusal(this.store.activeConversation.sendRefusal))
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .textAlign(TextAlign.Center)
          .width('100%')
          .padding({
            left: 16,
            right: 16,
            top: 16,
            bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 10
          })
          .backgroundColor(this.palette.grouped)
      } else {
        Column({ space: 8 }) {
          // AnsweredBanner above 44vp composer bar
          if (this.store.quotedMessage !== undefined) {
            Row({ space: 10 }) {
              Column()
                .width(3)
                .height(26)
                .borderRadius(1.5)
                .backgroundColor(this.palette.seal)
              Column({ space: 2 }) {
                Text('回复消息')
                  .fontSize(11)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.seal)
                Text(this.parseQuotedBody(this.store.quotedMessage.text).bodyText)
                  .fontSize(12)
                  .fontColor(this.palette.inkSecond)
                  .maxLines(1)
                  .textOverflow({ overflow: TextOverflow.Ellipsis })
              }
              .alignItems(HorizontalAlign.Start)
              .layoutWeight(1)

              SymbolGlyph($r('sys.symbol.xmark'))
                .fontSize(14)
                .fontColor([this.palette.inkThird])
                .onClick(() => {
                  this.store.setQuotedMessage(undefined);
                })
            }
            .width('100%')
            .padding({ left: 12, right: 12, top: 8, bottom: 8 })
            .backgroundColor(this.palette.grouped)
            .borderRadius(14)
          }

          Row({ space: 10 }) {
            TextInput({ placeholder: '写私信（左滑露时间，点气泡可引用回复）', text: this.store.composerText })
              .id(this.chatInputId)
              .height(44)
              .layoutWeight(1)
              .borderRadius(HARMONY_RADII.inputFieldVp)
              .backgroundColor(this.palette.grouped)
              .fontColor(this.palette.ink)
              .placeholderColor(this.palette.inkThird)
              .caretColor(this.palette.seal)
              .padding({ left: 16, right: 16 })
              .focusable(true)
              .enableKeyboardOnFocus(true)
              .enterKeyType(EnterKeyType.Send)
              .onChange((v: string) => {
                this.store.composerText = v;
              })
              .onSubmit(async () => {
                if (this.store.sending) {
                  return;
                }
                const ok = await this.store.sendMessage();
                if (ok) {
                  ArtVennHaptics.trigger('rigid_send_or_stamp');
                }
              })

            Button(this.store.sending ? '…' : '发送')
              .type(ButtonType.Capsule)
              .backgroundColor(this.store.composerText.trim().length > 0 ? this.palette.seal : this.palette.grouped)
              .fontColor(this.store.composerText.trim().length > 0 ? this.palette.onSeal : this.palette.inkThird)
              .height(44)
              .enabled(!this.store.sending)
              .onClick(async () => {
                const ok = await this.store.sendMessage();
                if (ok) {
                  ArtVennHaptics.trigger('rigid_send_or_stamp');
                }
              })
          }
          .width('100%')
        }
        .width('100%')
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          top: 8,
          bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 10
        })
        .border({ width: { top: 0.5 }, color: this.palette.borderRule })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
