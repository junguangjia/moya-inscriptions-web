import {
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HarmonyPalette,
  resolveHarmonyPalette
} from '@artvenn/design-system';
import {
  DirectConversation,
  DiscussionTargetType,
  NotificationFilter,
  NotificationItem
} from '@artvenn/core-model';
import { DirectMessagesStore } from '../state/DirectMessagesStore';
import { FAVORITES_NO_NOTIFICATION_COPY, InboxStore } from '../state/InboxStore';
import { DirectChatScreen } from './DirectChatScreen';

export type MessagesTopMode = 'notifications' | 'direct';

/**
 * Restrained Message Center on Xuan paper (H3 `behavior-message-center`):
 * - Notifications with 4 category filters (`全部`, `评论和@`, `赞和收藏` with
 *   canonical `收藏不产生通知`, `@我`) + one-tap observed mark-read.
 * - 1:1 Direct Message conversation list & chat thread.
 */
@ComponentV2
export struct MessagesHubScreen {
  @Param @Require inboxStore: InboxStore;
  @Param @Require dmStore: DirectMessagesStore;
  @Param currentAccountId: string = '';
  @Param isDark: boolean = false;
  @Param onOpenNotificationTarget: (type: DiscussionTargetType, id: string, commentId?: string) => void = () => {};
  @Param onOpenReportingInbox: () => void = () => {};

  @Local topMode: MessagesTopMode = 'notifications';

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Builder
  FilterChip(filter: NotificationFilter, label: string, count: number) {
    Text(count > 0 ? `${label} (${count})` : label)
      .fontSize(12)
      .fontColor(this.inboxStore.activeFilter === filter ? this.palette.seal : this.palette.inkSecond)
      .padding({ left: 12, right: 12, top: 6, bottom: 6 })
      .borderRadius(HARMONY_RADII.filterCellVp)
      .backgroundColor(this.inboxStore.activeFilter === filter ? this.palette.sealWash : this.palette.grouped)
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.inboxStore.selectFilter(filter);
      })
  }

  build() {
    if (this.dmStore.activeConversation !== undefined || this.dmStore.pendingRecipientId.length > 0) {
      DirectChatScreen({
        store: this.dmStore,
        currentAccountId: this.currentAccountId,
        isDark: this.isDark,
        onBack: () => {
          this.dmStore.loadConversations(true);
        }
      })
    } else {
      Column() {
        // Top mode switch: 通知 · 私信 · 系统通知
        Row({ space: 18 }) {
          Text(this.inboxStore.unread.total > 0 ? `通知 (${this.inboxStore.unread.total})` : '通知')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(19)
            .fontColor(this.topMode === 'notifications' ? this.palette.seal : this.palette.inkSecond)
            .onClick(() => {
              this.topMode = 'notifications';
              this.inboxStore.loadNotifications(true);
            })

          Text(this.dmStore.unreadConversations > 0 ? `私信 (${this.dmStore.unreadConversations})` : '私信')
            .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
            .fontSize(19)
            .fontColor(this.topMode === 'direct' ? this.palette.seal : this.palette.inkSecond)
            .onClick(() => {
              this.topMode = 'direct';
              this.dmStore.loadConversations(true);
            })

          Blank()

          Text('系统通知')
            .fontSize(13)
            .fontColor(this.palette.inkThird)
            .onClick(() => {
              this.onOpenReportingInbox();
            })
        }
        .width('100%')
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: 10 })
        .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })

        if (this.topMode === 'notifications') {
          Row({ space: 8 }) {
            this.FilterChip('all', '全部', this.inboxStore.unread.total)
            this.FilterChip('comments', '评论和@', this.inboxStore.unread.comments)
            this.FilterChip('likes', '赞和收藏', this.inboxStore.unread.likes)
            this.FilterChip('mentions', '@我', this.inboxStore.unread.mentions)
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 10, bottom: 6 })

          Row() {
            if (this.inboxStore.activeFilter === 'likes') {
              Text(FAVORITES_NO_NOTIFICATION_COPY)
                .fontSize(11)
                .fontColor(this.palette.inkThird)
                .layoutWeight(1)
            } else {
              Blank()
            }
            if (this.inboxStore.latestObservation.length > 0 && this.inboxStore.unreadForActiveFilter() > 0) {
              Text(this.inboxStore.activeFilter === 'all' ? '全部标为已读' : '当前分类标为已读')
                .fontSize(12)
                .fontColor(this.palette.seal)
                .onClick(() => {
                  this.inboxStore.markObservedRead();
                })
            }
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 6 })

          if (this.inboxStore.items.length === 0) {
            Column() {
              Text('暂无消息通知').fontSize(14).fontColor(this.palette.inkThird)
            }
            .width('100%')
            .layoutWeight(1)
            .justifyContent(FlexAlign.Center)
          } else {
            List() {
              ForEach(this.inboxStore.items.slice(), (item: NotificationItem) => {
                ListItem() {
                  Column({ space: 4 }) {
                    Row({ space: 6 }) {
                      if (item.unread) {
                        Row().width(6).height(6).borderRadius(3).backgroundColor(this.palette.seal)
                      }
                      Text(item.actors.length > 0 ? item.actors[0].displayName : '书友')
                        .fontSize(14)
                        .fontColor(this.palette.ink)
                      Text(
                        item.reason === 'like'
                          ? '赞了你'
                          : item.reason === 'mention'
                            ? '提到了你'
                            : '题跋 / 回复了你'
                      )
                        .fontSize(12)
                        .fontColor(this.palette.inkThird)
                      Blank()
                      Text(item.createdAt.slice(0, 10)).fontSize(11).fontColor(this.palette.inkThird)
                    }
                    .width('100%')

                    if (item.text.length > 0) {
                      Text(item.text)
                        .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                        .fontSize(14)
                        .maxLines(2)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                        .fontColor(this.palette.inkSecond)
                        .width('100%')
                    }
                  }
                  .width('100%')
                  .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 12, bottom: 12 })
                  .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                  .onClick(() => {
                    if (item.available && item.target !== undefined) {
                      this.onOpenNotificationTarget(item.target.type, item.target.id, item.commentId);
                    }
                  })
                }
              }, (item: NotificationItem) => `${item.id}_${item.unread ? 'u' : 'r'}`)
            }
            .width('100%')
            .layoutWeight(1)
          }
        } else {
          // 1:1 Direct Conversations list
          if (this.dmStore.conversations.length === 0) {
            Column() {
              Text('暂无私信会话').fontSize(14).fontColor(this.palette.inkThird)
            }
            .width('100%')
            .layoutWeight(1)
            .justifyContent(FlexAlign.Center)
          } else {
            List() {
              ForEach(this.dmStore.conversations.slice(), (conv: DirectConversation) => {
                ListItem() {
                  Row({ space: 12 }) {
                    Column({ space: 4 }) {
                      Row({ space: 6 }) {
                        Text(conv.participant.displayName)
                          .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                          .fontSize(16)
                          .fontColor(this.palette.ink)
                        if (conv.state === 'requested') {
                          Text('消息请求').fontSize(11).fontColor(this.palette.seal)
                        }
                        if (conv.muted) {
                          Text('免打扰').fontSize(11).fontColor(this.palette.inkThird)
                        }
                      }
                      Text(conv.lastMessage?.text ?? '点击查看会话')
                        .fontSize(13)
                        .maxLines(1)
                        .textOverflow({ overflow: TextOverflow.Ellipsis })
                        .fontColor(this.palette.inkSecond)
                    }
                    .alignItems(HorizontalAlign.Start)
                    .layoutWeight(1)

                    if (conv.unreadCount > 0) {
                      Text(`${conv.unreadCount}`)
                        .fontSize(11)
                        .fontColor(this.palette.onSeal)
                        .padding({ left: 7, right: 7, top: 2, bottom: 2 })
                        .borderRadius(HARMONY_RADII.capsuleVp)
                        .backgroundColor(this.palette.seal)
                    }
                  }
                  .width('100%')
                  .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 14, bottom: 14 })
                  .border({ width: { bottom: 0.5 }, color: this.palette.borderRule })
                  .onClick(() => {
                    this.dmStore.openConversation(conv.id);
                  })
                }
              }, (conv: DirectConversation) => `${conv.id}_${conv.unreadCount}_${conv.muted ? 'm' : 'n'}`)
            }
            .width('100%')
            .layoutWeight(1)
          }
        }
      }
      .width('100%')
      .height('100%')
      .backgroundColor(this.palette.paper)
    }
  }
}
