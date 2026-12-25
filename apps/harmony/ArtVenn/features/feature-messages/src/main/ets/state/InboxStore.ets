import {
  NotificationFilter,
  NotificationItem,
  NotificationStreamEvent,
  NotificationUnreadSummary
} from '@artvenn/core-model';
import { CommunityInteractionClient, HttpCancellationToken } from '@artvenn/core-network';

export const FAVORITES_NO_NOTIFICATION_COPY: string = '收藏不产生通知';

const SSE_BACKOFF_MS: ReadonlyArray<number> = [2000, 4000, 8000, 15000];

/**
 * 4-bucket Notification Inbox & Foreground SSE Stream controller (H3):
 * - Maps buckets (`全部`, `评论和@`, `赞和收藏` with `收藏不产生通知`, `@我`)
 *   to OpenAPI `readNotifications` filters (`all`, `comments`, `likes`, `mentions`).
 * - Marks observed notifications read via `POST /v1/community/notifications/read`
 *   (`{ read: true }`), updating ONLY the active filter's unread counter without
 *   wiping unrelated buckets.
 * - Immediately refreshes via REST on foreground resume, then maintains a live
 *   incremental `GET /v1/community/notifications/stream` SSE listener with
 *   exponential backoff and clean cancellation.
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
  @Trace streamEventsReceived: number = 0;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  private activeStreamCancel: HttpCancellationToken | undefined = undefined;
  private reconnectTimerId: number | undefined = undefined;
  private reconnectAttempt: number = 0;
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

  async markObservedRead(): Promise<boolean> {
    if (this.latestObservation.length === 0) {
      return false;
    }
    const filterAtRequest = this.activeFilter;
    const res = await this.client.markObservedNotificationsRead(this.latestObservation);
    if (!res.ok || res.data !== true) {
      this.errorMessage = res.errorMessage ?? '标记已读失败，请重试。';
      return false;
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
    // Only zero the unread bucket that was actually marked read (`observed.filter`);
    // preserve unrelated unread buckets honestly!
    const prev = this.unread;
    if (filterAtRequest === 'comments') {
      this.unread = {
        comments: 0,
        likes: prev.likes,
        mentions: prev.mentions,
        total: Math.max(0, prev.total - prev.comments)
      };
    } else if (filterAtRequest === 'likes') {
      this.unread = {
        comments: prev.comments,
        likes: 0,
        mentions: prev.mentions,
        total: Math.max(0, prev.total - prev.likes)
      };
    } else if (filterAtRequest === 'mentions') {
      this.unread = {
        comments: prev.comments,
        likes: prev.likes,
        mentions: 0,
        total: Math.max(0, prev.total - prev.mentions)
      };
    } else {
      this.unread = { comments: 0, likes: 0, mentions: 0, total: 0 };
    }
    this.statusMessage = '已将当前分类通知标为已读。';
    return true;
  }

  /**
   * Immediately refreshes via REST on foreground resume, then connects to live
   * incremental SSE (`GET /v1/community/notifications/stream`) without blocking
   * the initial inbox paint.
   */
  async syncWithForegroundStream(enableAutoReconnect: boolean = true): Promise<boolean> {
    this.stopForegroundStream();
    // 1. Immediate foreground refresh so inbox paints without waiting for SSE EOF.
    const initialOk = await this.loadNotifications(true);
    // 2. Start live incremental SSE stream; each flushed event triggers refresh.
    const cancel = new HttpCancellationToken();
    this.activeStreamCancel = cancel;
    this.reconnectAttempt = 0;
    this.streamConnected = true;
    const streamRes = await this.client.streamNotificationRefresh((event: NotificationStreamEvent) => {
      this.streamEventsReceived += 1;
      if (event.eventName === 'refresh' || event.data.length > 0) {
        this.loadNotifications(true);
      }
    }, cancel);
    this.streamConnected = false;

    if (!streamRes.cancelled && streamRes.statusCode !== 401 && enableAutoReconnect && this.activeStreamCancel === cancel) {
      const delayMs = SSE_BACKOFF_MS[Math.min(this.reconnectAttempt, SSE_BACKOFF_MS.length - 1)];
      this.reconnectAttempt += 1;
      this.reconnectTimerId = setTimeout(() => {
        if (this.activeStreamCancel === cancel && !cancel.isCancelled()) {
          this.syncWithForegroundStream(true);
        }
      }, delayMs);
    }
    return initialOk || streamRes.ok;
  }

  stopForegroundStream(): void {
    if (this.reconnectTimerId !== undefined) {
      clearTimeout(this.reconnectTimerId);
      this.reconnectTimerId = undefined;
    }
    if (this.activeStreamCancel !== undefined) {
      this.activeStreamCancel.cancel();
      this.activeStreamCancel = undefined;
    }
    this.streamConnected = false;
  }
}
