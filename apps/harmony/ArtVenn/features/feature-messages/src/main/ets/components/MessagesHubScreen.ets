import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  ArtVennFontRegistry,
  ArtVennHaptics,
  HARMONY_RADII,
  HARMONY_SPACING,
  HDS_CARD_RADIUS_VP,
  HarmonyPalette,
  HdsEmptyStateView,
  HdsSegmentControl,
  HdsSegmentOption,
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
 * Pure HarmonyOS 6 HDS Message Center (`HdsSegmentControl`, 20 vp rounded notification
 * & conversation cards, `HdsEmptyStateView`, `EdgeEffect.Spring`).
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
  @Local private measuredWidthVp: number = 0;

  private syncDirectModeIfActive(): void {
    if (this.dmStore.activeConversation !== undefined || this.dmStore.pendingRecipientId.length > 0) {
      this.topMode = 'direct';
    }
  }

  aboutToAppear(): void {
    this.syncDirectModeIfActive();
  }

  @Monitor('dmStore.activeConversation', 'dmStore.pendingRecipientId')
  onDirectTargetChanged(): void {
    this.syncDirectModeIfActive();
  }

  @Computed
  get palette(): HarmonyPalette {
    return resolveHarmonyPalette(this.isDark);
  }

  @Computed
  get useSplitDirectChat(): boolean {
    const w = this.measuredWidthVp > 180 ? this.measuredWidthVp : ART_VENN_ADAPTIVE.contentWidthVp;
    return !ART_VENN_ADAPTIVE.isHoverMode && w >= 560;
  }

  private topSegments(): ReadonlyArray<HdsSegmentOption> {
    return [
      {
        id: 'notifications',
        label: this.inboxStore.unread.total > 0 ? `通知 (${this.inboxStore.unread.total})` : '通知'
      },
      {
        id: 'direct',
        label: this.dmStore.unreadConversations > 0 ? `私信 (${this.dmStore.unreadConversations})` : '私信'
      }
    ];
  }

  @Builder
  FilterChip(filter: NotificationFilter, label: string, count: number) {
    Text(count > 0 ? `${label} (${count})` : label)
      .fontSize(12)
      .fontWeight(this.inboxStore.activeFilter === filter ? FontWeight.Medium : FontWeight.Normal)
      .fontColor(this.inboxStore.activeFilter === filter ? this.palette.seal : this.palette.inkSecond)
      .padding({ left: 12, right: 12, top: 8, bottom: 8 })
      .borderRadius(HARMONY_RADII.capsuleVp)
      .backgroundColor(this.inboxStore.activeFilter === filter ? this.palette.sealWash : this.palette.raised)
      .border({
        width: 0.6,
        color: this.inboxStore.activeFilter === filter ? this.palette.seal : this.palette.borderRule
      })
      .onClick(() => {
        ArtVennHaptics.trigger('selection_tick');
        this.inboxStore.selectFilter(filter);
      })
  }

  @Builder
  ConversationsListBody() {
    Column() {
      if (this.dmStore.errorMessage.length > 0) {
        Row({ space: 8 }) {
          Text(this.dmStore.errorMessage)
            .fontSize(12)
            .fontColor(this.palette.seal)
            .layoutWeight(1)
          Text('重试')
            .fontSize(12)
            .fontWeight(FontWeight.Medium)
            .fontColor(this.palette.seal)
            .padding({ left: 8, top: 4, bottom: 4 })
            .onClick(() => {
              this.dmStore.loadConversations(true);
            })
        }
        .width('100%')
        .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 8 })
      }

      if (this.dmStore.loadingList && this.dmStore.conversations.length === 0) {
        Column({ space: 8 }) {
          LoadingProgress().width(28).height(28).color(this.palette.seal)
          Text('正在载入私信列表…').fontSize(13).fontColor(this.palette.inkThird)
        }
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else if (this.dmStore.conversations.length === 0) {
        Column() {
          HdsEmptyStateView({
            symbol: $r('sys.symbol.envelope'),
            headline: '暂无私信会话',
            body: '从书友主页发起私信后，会话会展示在这里。',
            isDark: this.isDark
          })
        }
        .padding(24)
        .width('100%')
        .layoutWeight(1)
        .justifyContent(FlexAlign.Center)
      } else {
        List({ space: 10 }) {
          ForEach(this.dmStore.conversations.slice(), (conv: DirectConversation) => {
            ListItem() {
              Row({ space: 12 }) {
                Column({ space: 4 }) {
                  Row({ space: 6 }) {
                    Text(conv.participant.displayName)
                      .fontFamily(ArtVennFontRegistry.resolveFamily('editorial'))
                      .fontSize(16)
                      .fontColor(this.palette.ink)
                      .flexShrink(1)
                      .maxLines(1)
                      .textOverflow({ overflow: TextOverflow.Ellipsis })
                    if (conv.state === 'requested') {
                      Text('消息请求').fontSize(11).fontColor(this.palette.seal).maxLines(1)
                    }
                    if (conv.muted) {
                      Text('免打扰').fontSize(11).fontColor(this.palette.inkThird).maxLines(1)
                    }
                  }
                  .width('100%')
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
                } else {
                  SymbolGlyph($r('sys.symbol.chevron_right'))
                    .fontSize(14)
                    .fontColor([this.palette.inkThird])
                }
              }
              .width('100%')
              .padding(14)
              .borderRadius(HDS_CARD_RADIUS_VP)
              .backgroundColor(
                this.useSplitDirectChat && this.dmStore.activeConversation?.id === conv.id
                  ? this.palette.selected
                  : this.palette.raised
              )
              .border({
                width: this.useSplitDirectChat && this.dmStore.activeConversation?.id === conv.id ? 1 : 0.5,
                color: this.useSplitDirectChat && this.dmStore.activeConversation?.id === conv.id
                  ? this.palette.seal
                  : this.palette.borderRule
              })
              .onClick(() => {
                this.dmStore.openConversation(conv.id);
              })
            }
          }, (conv: DirectConversation) => `${conv.id}_${conv.lastMessage?.sequence ?? 0}_${conv.state}_${conv.unreadCount}_${conv.muted ? 'm' : 'n'}_${this.dmStore.activeConversation?.id === conv.id ? 'sel' : 'u'}`)

          if (this.dmStore.nextCursor !== undefined) {
            ListItem() {
              Row() {
                Text(this.dmStore.loadingList ? '正在加载更多…' : '加载更多会话')
                  .fontSize(12)
                  .fontColor(this.dmStore.loadingList ? this.palette.inkThird : this.palette.seal)
                  .padding({ left: 16, right: 16, top: 10, bottom: 10 })
                  .borderRadius(HARMONY_RADII.capsuleVp)
                  .backgroundColor(this.palette.grouped)
                  .onClick(() => {
                    if (!this.dmStore.loadingList) {
                      this.dmStore.loadConversations(false);
                    }
                  })
              }
              .width('100%')
              .justifyContent(FlexAlign.Center)
              .padding({ top: 6, bottom: 6 })
            }
          }
        }
        .padding({
          left: HARMONY_SPACING.sideMarginVp,
          right: HARMONY_SPACING.sideMarginVp,
          bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 20
        })
        .edgeEffect(EdgeEffect.Spring)
        .scrollBar(BarState.Off)
        .width('100%')
        .layoutWeight(1)
      }
    }
    .width('100%')
    .layoutWeight(1)
  }

  build() {
    Column() {
      if (!this.useSplitDirectChat && (this.dmStore.activeConversation !== undefined || this.dmStore.pendingRecipientId.length > 0)) {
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
          Row({ space: 10 }) {
            Column() {
              HdsSegmentControl({
                options: this.topSegments(),
                selectedId: this.topMode,
                isDark: this.isDark,
                onSelect: (id: string) => {
                  if (id === 'direct') {
                    this.topMode = 'direct';
                    this.dmStore.loadConversations(true);
                  } else {
                    this.topMode = 'notifications';
                    this.inboxStore.loadNotifications(true);
                  }
                }
              })
            }
            .layoutWeight(1)

            Row({ space: 4 }) {
              SymbolGlyph($r('sys.symbol.person_shield_1'))
                .fontSize(14)
                .fontColor([this.palette.inkSecond])
              Text('系统通知')
                .fontSize(12)
                .fontColor(this.palette.inkSecond)
                .maxLines(1)
            }
            .height(40)
            .padding({ left: 12, right: 12 })
            .borderRadius(HARMONY_RADII.capsuleVp)
            .backgroundColor(this.palette.slot)
            .onClick(() => {
              this.onOpenReportingInbox();
            })
          }
          .width('100%')
          .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, top: 8, bottom: 10 })

          if (this.topMode === 'notifications') {
            Scroll() {
              Row({ space: 8 }) {
                this.FilterChip('all', '全部', this.inboxStore.unread.total)
                this.FilterChip('comments', '评论和@', this.inboxStore.unread.comments)
                this.FilterChip('likes', '赞和收藏', this.inboxStore.unread.likes)
                this.FilterChip('mentions', '@我', this.inboxStore.unread.mentions)
              }
              .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp })
            }
            .scrollable(ScrollDirection.Horizontal)
            .scrollBar(BarState.Off)
            .width('100%')
            .padding({ bottom: 8 })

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
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.seal)
                  .padding({ left: 8, top: 6, bottom: 6 })
                  .onClick(() => {
                    this.inboxStore.markObservedRead();
                  })
              }
            }
            .width('100%')
            .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 6 })

            if (this.inboxStore.errorMessage.length > 0) {
              Row({ space: 8 }) {
                Text(this.inboxStore.errorMessage)
                  .fontSize(12)
                  .fontColor(this.palette.seal)
                  .layoutWeight(1)
                Text('重试')
                  .fontSize(12)
                  .fontWeight(FontWeight.Medium)
                  .fontColor(this.palette.seal)
                  .padding({ left: 8, top: 4, bottom: 4 })
                  .onClick(() => {
                    this.inboxStore.loadNotifications(true);
                  })
              }
              .width('100%')
              .padding({ left: HARMONY_SPACING.sideMarginVp, right: HARMONY_SPACING.sideMarginVp, bottom: 8 })
            }

            if (this.inboxStore.loading && this.inboxStore.items.length === 0) {
              Column({ space: 8 }) {
                LoadingProgress().width(28).height(28).color(this.palette.seal)
                Text('正在载入通知…').fontSize(13).fontColor(this.palette.inkThird)
              }
              .width('100%')
              .layoutWeight(1)
              .justifyContent(FlexAlign.Center)
            } else if (this.inboxStore.items.length === 0) {
              Column() {
                HdsEmptyStateView({
                  symbol: $r('sys.symbol.bell'),
                  headline: '暂无消息通知',
                  body: '收到题跋、回复或点赞后会在此呈现。',
                  isDark: this.isDark
                })
              }
              .padding(24)
              .width('100%')
              .layoutWeight(1)
              .justifyContent(FlexAlign.Center)
            } else {
              List({ space: 10 }) {
                ForEach(this.inboxStore.items.slice(), (item: NotificationItem) => {
                  ListItem() {
                    Column({ space: 6 }) {
                      Row({ space: 6 }) {
                        if (item.unread) {
                          Row().width(6).height(6).borderRadius(3).backgroundColor(this.palette.seal)
                        }
                        Text(item.actors.length > 0 ? item.actors[0].displayName : '书友')
                          .fontSize(14)
                          .fontWeight(FontWeight.Medium)
                          .fontColor(this.palette.ink)
                          .flexShrink(1)
                          .maxLines(1)
                          .textOverflow({ overflow: TextOverflow.Ellipsis })
                        Text(
                          item.reason === 'like'
                            ? '赞了你'
                            : item.reason === 'mention'
                              ? '提到了你'
                              : '题跋 / 回复了你'
                        )
                          .fontSize(12)
                          .fontColor(this.palette.inkThird)
                          .maxLines(1)
                        Blank()
                        Text(item.createdAt.slice(0, 10)).fontSize(11).fontColor(this.palette.inkThird).maxLines(1)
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
                    .padding(14)
                    .borderRadius(HDS_CARD_RADIUS_VP)
                    .backgroundColor(this.palette.raised)
                    .border({ width: 0.5, color: this.palette.borderRule })
                    .onClick(() => {
                      if (item.available && item.target !== undefined) {
                        this.onOpenNotificationTarget(item.target.type, item.target.id, item.commentId);
                      }
                    })
                  }
                }, (item: NotificationItem) => `${item.id}_${item.unread ? 'u' : 'r'}`)

                if (this.inboxStore.nextCursor !== undefined) {
                  ListItem() {
                    Row() {
                      Text(this.inboxStore.loading ? '正在加载更多…' : '加载更多通知')
                        .fontSize(12)
                        .fontColor(this.inboxStore.loading ? this.palette.inkThird : this.palette.seal)
                        .padding({ left: 16, right: 16, top: 10, bottom: 10 })
                        .borderRadius(HARMONY_RADII.capsuleVp)
                        .backgroundColor(this.palette.grouped)
                        .onClick(() => {
                          if (!this.inboxStore.loading) {
                            this.inboxStore.loadNotifications(false);
                          }
                        })
                    }
                    .width('100%')
                    .justifyContent(FlexAlign.Center)
                    .padding({ top: 6, bottom: 6 })
                  }
                }
              }
              .padding({
                left: HARMONY_SPACING.sideMarginVp,
                right: HARMONY_SPACING.sideMarginVp,
                bottom: ART_VENN_WINDOW_INSETS.standaloneBottomPadVp + 20
              })
              .edgeEffect(EdgeEffect.Spring)
              .scrollBar(BarState.Off)
              .width('100%')
              .layoutWeight(1)
            }
          } else if (this.useSplitDirectChat) {
            // Unfolded Foldable / Tablet Split Direct Chat (`左列右聊`)
            Row({ space: 0 }) {
              Column() {
                this.ConversationsListBody()
              }
              .layoutWeight(40)
              .height('100%')

              Column()
                .width(0.6)
                .height('100%')
                .backgroundColor(this.palette.borderRule)

              Column() {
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
                    HdsEmptyStateView({
                      symbol: $r('sys.symbol.envelope'),
                      headline: '选择左侧书友会话',
                      body: '展开屏支持左列右聊，随时切换私信对话。',
                      isDark: this.isDark
                    })
                  }
                  .padding(24)
                  .width('100%')
                  .height('100%')
                  .justifyContent(FlexAlign.Center)
                }
              }
              .layoutWeight(60)
              .height('100%')
            }
            .width('100%')
            .layoutWeight(1)
          } else {
            this.ConversationsListBody()
          }
        }
        .width('100%')
        .height('100%')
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
  }
}
