import {
  NotificationFilter,
  NotificationItem,
  NotificationUnreadSummary
} from '@artvenn/core-model';
import { CommunityInteractionClient, HttpCancellationToken } from '@artvenn/core-network';

export const FAVORITES_NO_NOTIFICATION_COPY: string = '收藏不产生通知';

/**
 * 4-bucket Notification Inbox & Foreground SSE Stream controller (H3):
 * - Maps buckets (`评论和@`, `赞和收藏` with `收藏不产生通知`, `@我`, `全部`)
 *   to OpenAPI `readNotifications` filters (`comments`, `likes`, `mentions`, `all`).
 * - Marks observed notifications read via `POST /v1/community/notifications/read`.
 * - Runs foreground `GET /v1/community/notifications/stream` SSE refresh with
 *   clean cancellation and automatic polling fallback.
 */
@ObservedV2
export class InboxStore {
  @Trace activeFilter: NotificationFilter = 'all';
  @Trace items: NotificationItem[] = [];
  @Trace unread: NotificationUnreadSummary = { comments: 0, likes: 0, mentions: 0, total: 0 };
  @Trace nextCursor: string | undefined = undefined;
  @Trace latestObservation: string = '';
  @Trace loading: boolean = false;
  @Trace streamConnected: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  private activeStreamCancel: HttpCancellationToken | undefined = undefined;
  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  async selectFilter(filter: NotificationFilter): Promise<void> {
    this.activeFilter = filter;
    await this.loadNotifications(true);
  }

  async loadNotifications(reset: boolean = true): Promise<boolean> {
    this.loading = true;
    this.errorMessage = '';
    const cursor = reset ? undefined : this.nextCursor;
    const res = await this.client.readNotifications(this.activeFilter, 20, cursor);
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入消息通知。';
      return false;
    }
    this.unread = res.data.unread;
    this.nextCursor = res.data.nextCursor;
    this.latestObservation = res.data.observation;
    if (reset) {
      this.items = res.data.items.slice();
    } else {
      const merged = this.items.slice();
      for (let i = 0; i < res.data.items.length; i++) {
        merged.push(res.data.items[i]);
      }
      this.items = merged;
    }
    return true;
  }

  async markObservedRead(): Promise<number> {
    if (this.latestObservation.length === 0) {
      return 0;
    }
    const res = await this.client.markObservedNotificationsRead(this.latestObservation);
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '标记已读失败，请重试。';
      return 0;
    }
    this.items = this.items.map((item: NotificationItem): NotificationItem => {
      const updated: NotificationItem = {
        id: item.id,
        reason: item.reason,
        available: item.available,
        target: item.target,
        commentId: item.commentId,
        actors: item.actors,
        actorCount: item.actorCount,
        text: item.text,
        createdAt: item.createdAt,
        unread: false,
        observation: item.observation
      };
      return updated;
    });
    this.unread = { comments: 0, likes: 0, mentions: 0, total: 0 };
    this.statusMessage = res.data > 0 ? `已将 ${res.data} 条通知标为已读。` : '当前已全部已读。';
    return res.data;
  }

  /**
   * Connects to `GET /v1/community/notifications/stream` SSE refresh endpoint;
   * refreshes inbox on stream events and falls back cleanly to standard polling
   * if SSE is unavailable or ends.
   */
  async syncWithForegroundStream(): Promise<boolean> {
    this.stopForegroundStream();
    const cancel = new HttpCancellationToken();
    this.activeStreamCancel = cancel;
    this.streamConnected = true;
    const res = await this.client.streamNotificationRefresh(cancel);
    this.streamConnected = false;
    if (res.cancelled) {
      return false;
    }
    if (res.ok && res.data !== undefined && res.data.length > 0) {
      await this.loadNotifications(true);
      return true;
    }
    // Graceful polling fallback when stream closes or fails
    return this.loadNotifications(true);
  }

  stopForegroundStream(): void {
    if (this.activeStreamCancel !== undefined) {
      this.activeStreamCancel.cancel();
      this.activeStreamCancel = undefined;
    }
    this.streamConnected = false;
  }
}
