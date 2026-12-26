import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  HdsCircularIconButton,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import { DirectMessageItem } from '@artvenn/core-model';
import { DirectMessagesStore, describeSendRefusal } from '../state/DirectMessagesStore';

/**
 * Pure HarmonyOS 6 HDS 1:1 Direct Chat screen on Xuan paper:
 * - `HdsCircularIconButton` back, `SymbolGlyph` dismiss quote, `EdgeEffect.Spring`.
 * - Enforces request gate (`canSend`, `sendRefusal`), quote replies, and pull-left timestamp reveal.
 */
@ComponentV2
export struct DirectChatScreen {
  @Param @Require store: DirectMessagesStore;
  @Param currentAccountId: string = '';
  @Param isDark: boolean = false;
  @Param onBack: () => void = () => {};

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  private shortTime(iso: string): string {
    return iso.length >= 16 ? iso.slice(11, 16) : iso;
  }

  build() {
    Column() {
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

        Column({ space: 1 }) {
          Text(this.store.activeConversation?.participant.displayName ?? '新私信')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(18)
            .fontColor(this.palette.ink)
          if (this.store.activeConversation?.participant.studioName !== undefined) {
            Text(this.store.activeConversation.participant.studioName)
              .fontSize(11)
              .fontColor(this.palette.inkThird)
          }
        }
        .alignItems(HorizontalAlign.Start)
        .layoutWeight(1)

        if (this.store.activeConversation !== undefined) {
          Text(this.store.activeConversation.muted ? '取消免打扰' : '免打扰')
            .fontSize(12)
            .fontColor(this.palette.inkSecond)
            .onClick(() => {
              if (this.store.activeConversation !== undefined) {
                this.store.toggleMute(this.store.activeConversation.id, this.store.activeConversation.muted);
              }
            })
          Text(this.store.activeConversation.hidden ? '取消隐藏' : '隐藏')
            .fontSize(12)
            .fontColor(this.palette.inkThird)
            .onClick(() => {
              if (this.store.activeConversation !== undefined) {
                this.store.toggleHide(this.store.activeConversation.id, this.store.activeConversation.hidden);
              }
            })
        }
      }
      .width('100%')
      .padding({ left: 12, right: HARMONY_SPACING.sideMarginVp, top: 8, bottom: 8 })
      .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

      if (this.store.errorMessage.length > 0) {
        Text(this.store.errorMessage)
          .fontSize(12)
          .fontColor(this.palette.seal)
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 6 })
          .width('100%')
      }

      List({ space: 10 }) {
        ForEach(this.store.messages.slice(), (msg: DirectMessageItem) => {
          ListItem() {
            Row({ space: 8 }) {
              if (msg.senderId === this.currentAccountId) {
                Blank()
              }
              Column({ space: 4 }) {
                Text(msg.removed ? '（消息已撤回或移除）' : (msg.text ?? ''))
                  .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                  .fontSize(15)
                  .lineHeight(22)
                  .fontColor(msg.senderId === this.currentAccountId ? this.palette.onSeal : this.palette.ink)
                  .padding({ left: 14, right: 14, top: 10, bottom: 10 })
                  .backgroundColor(msg.senderId === this.currentAccountId ? this.palette.seal : this.palette.raised)
                  .borderRadius(HARMONY_RADII.replyBannerVp)
                  .onClick(() => {
                    if (!msg.removed) {
                      this.store.setQuotedMessage(msg);
                    }
                  })
              }
              .constraintSize({ maxWidth: '76%' })

              if (this.store.timestampsRevealed) {
                Text(this.shortTime(msg.createdAt))
                  .fontSize(10)
                  .fontColor(this.palette.inkThird)
              }
              if (msg.senderId !== this.currentAccountId) {
                Blank()
              }
            }
            .width('100%')
          }
        }, (msg: DirectMessageItem) => `${msg.id}_${this.store.timestampsRevealed ? 't' : 'h'}`)
      }
      .edgeEffect(EdgeEffect.Spring)
      .width('100%')
      .layoutWeight(1)
      .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 12, bottom: 12 })
      .gesture(
        PanGesture({ direction: PanDirection.Horizontal })
          .onActionUpdate((e: GestureEvent) => {
            if (e.offsetX < -24) {
              this.store.setTimestampsRevealed(true);
            } else if (e.offsetX > 16) {
              this.store.setTimestampsRevealed(false);
            }
          })
      )

      if (this.store.activeConversation !== undefined && !this.store.activeConversation.canSend) {
        Text(describeSendRefusal(this.store.activeConversation.sendRefusal))
          .fontSize(13)
          .fontColor(this.palette.inkThird)
          .textAlign(TextAlign.Center)
          .width('100%')
          .padding(16)
          .backgroundColor(this.palette.grouped)
      } else {
        Column({ space: 6 }) {
          if (this.store.quotedMessage !== undefined) {
            Row({ space: 8 }) {
              Text(`引用：${(this.store.quotedMessage.text ?? '').slice(0, 32)}`)
                .fontSize(12)
                .fontColor(this.palette.sealSmallText)
                .layoutWeight(1)
              SymbolGlyph($r('sys.symbol.xmark'))
                .fontSize(13)
                .fontColor([this.palette.inkThird])
                .onClick(() => {
                  this.store.setQuotedMessage(undefined);
                })
            }
            .width('100%')
            .padding({ left: 12, right: 12, top: 7, bottom: 7 })
            .backgroundColor(this.palette.grouped)
            .borderRadius(HARMONY_RADII.filterCellVp)
          }

          Row({ space: 10 }) {
            TextInput({ placeholder: '写私信（左滑查看时间，点击气泡引用）', text: this.store.composerText })
              .height(44)
              .layoutWeight(1)
              .borderRadius(HARMONY_RADII.inputFieldVp)
              .backgroundColor(this.palette.slot)
              .fontColor(this.palette.ink)
              .padding({ left: 16, right: 16 })
              .onChange((v: string) => {
                this.store.composerText = v;
              })

            Button(this.store.sending ? '发送中' : '发送')
              .type(ButtonType.Capsule)
              .backgroundColor(this.palette.seal)
              .fontColor(this.palette.onSeal)
              .height(42)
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
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 8, bottom: 16 })
        .border({ width: { top: 0.5 }, color: this.palette.borderRule })
      }
    }
    .width('100%')
    .height('100%')
    .backgroundColor(this.palette.paper)
  }
}
