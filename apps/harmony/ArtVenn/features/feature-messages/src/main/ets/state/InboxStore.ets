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
  @Trace lastScheduledBackoffMs: number = 0;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  private activeStreamCancel: HttpCancellationToken | undefined = undefined;
  private reconnectTimerId: number | undefined = undefined;
  private reconnectAttempt: number = 0;
  private streamGeneration: number = 0;
  private loadGen: number = 0;
  private accountGen: number = 0;
  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  resetForAccountChange(): void {
    this.stopForegroundStream();
    this.accountGen += 1;
    this.loadGen += 1;
    this.activeFilter = 'all';
    this.items = [];
    this.unread = { comments: 0, likes: 0, mentions: 0, total: 0 };
    this.nextCursor = undefined;
    this.latestObservation = '';
    this.loading = false;
    this.streamEventsReceived = 0;
    this.lastScheduledBackoffMs = 0;
    this.errorMessage = '';
    this.statusMessage = '';
  }

  unreadForActiveFilter(): number {
    if (this.activeFilter === 'comments') {
      return this.unread.comments;
    }
    if (this.activeFilter === 'likes') {
      return this.unread.likes;
    }
    if (this.activeFilter === 'mentions') {
      return this.unread.mentions;
    }
    return this.unread.total;
  }

  async selectFilter(filter: NotificationFilter): Promise<void> {
    this.activeFilter = filter;
    await this.loadNotifications(true);
  }

  async loadNotifications(reset: boolean = true): Promise<boolean> {
    if (!reset && (this.loading || this.nextCursor === undefined)) {
      return false;
    }
    const gen = ++this.loadGen;
    const filterAtRequest = this.activeFilter;
    this.loading = true;
    this.errorMessage = '';
    const cursor = reset ? undefined : this.nextCursor;
    try {
      const res = await this.client.readNotifications(filterAtRequest, 20, cursor);
      if (gen !== this.loadGen) {
        return false;
      }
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
        const seen = new Set<string>();
        const merged: NotificationItem[] = [];
        for (let i = 0; i < this.items.length; i++) {
          const item = this.items[i];
          if (!seen.has(item.id)) {
            seen.add(item.id);
            merged.push(item);
          }
        }
        for (let i = 0; i < res.data.items.length; i++) {
          const item = res.data.items[i];
          if (!seen.has(item.id)) {
            seen.add(item.id);
            merged.push(item);
          }
        }
        this.items = merged;
      }
      return true;
    } finally {
      if (gen === this.loadGen) {
        this.loading = false;
      }
    }
  }

  async markObservedRead(): Promise<boolean> {
    if (this.latestObservation.length === 0) {
      return false;
    }
    const acctGen = this.accountGen;
    const filterAtRequest = this.activeFilter;
    const observation = this.latestObservation;
    const res = await this.client.markObservedNotificationsRead(observation);
    if (acctGen !== this.accountGen) {
      return false;
    }
    if (!res.ok || res.data !== true) {
      this.errorMessage = res.errorMessage ?? '标记已读失败，请重试。';
      return false;
    }
    if (filterAtRequest === this.activeFilter) {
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
    }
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
   * the initial inbox paint. Guards against cancellation races across the
   * initial REST await via a monotonic `streamGeneration` and preserves
   * exponential backoff across reconnect cycles until a live event arrives.
   */
  async syncWithForegroundStream(enableAutoReconnect: boolean = true): Promise<boolean> {
    this.stopForegroundStream();
    this.reconnectAttempt = 0;
    this.lastScheduledBackoffMs = 0;
    const gen = ++this.streamGeneration;
    return this.runForegroundStreamCycle(gen, enableAutoReconnect);
  }

  /**
   * Executes one refresh + SSE listen cycle under `gen`, preserving
   * `reconnectAttempt` across retries so `SSE_BACKOFF_MS` advances monotonically
   * (`2000 -> 4000 -> 8000 -> 15000 ms`) until a live SSE event resets it.
   */
  private async runForegroundStreamCycle(
    gen: number,
    enableAutoReconnect: boolean
  ): Promise<boolean> {
    // 1. Immediate foreground refresh so inbox paints without waiting for SSE EOF.
    const initialOk = await this.loadNotifications(true);
    // Abort cleanly if stopped or superseded while initial REST refresh was in flight!
    if (gen !== this.streamGeneration) {
      return false;
    }
    // 2. Open live incremental SSE stream; each flushed event resets backoff & refreshes.
    const cancel = new HttpCancellationToken();
    this.activeStreamCancel = cancel;
    this.streamConnected = true;
    const streamRes = await this.client.streamNotificationRefresh((event: NotificationStreamEvent) => {
      if (gen !== this.streamGeneration || cancel.isCancelled()) {
        return;
      }
      this.reconnectAttempt = 0;
      this.lastScheduledBackoffMs = 0;
      this.streamEventsReceived += 1;
      if (event.eventName === 'refresh' || event.data.length > 0) {
        this.loadNotifications(true);
      }
    }, cancel);
    if (gen === this.streamGeneration) {
      this.streamConnected = false;
    }

    if (
      gen === this.streamGeneration &&
      !streamRes.cancelled &&
      streamRes.statusCode !== 401 &&
      enableAutoReconnect &&
      this.activeStreamCancel === cancel
    ) {
      const delayMs = SSE_BACKOFF_MS[Math.min(this.reconnectAttempt, SSE_BACKOFF_MS.length - 1)];
      this.reconnectAttempt += 1;
      this.lastScheduledBackoffMs = delayMs;
      this.reconnectTimerId = setTimeout(() => {
        this.reconnectTimerId = undefined;
        if (gen === this.streamGeneration && this.activeStreamCancel === cancel && !cancel.isCancelled()) {
          this.runForegroundStreamCycle(gen, true);
        }
      }, delayMs);
    }
    return initialOk || streamRes.ok;
  }

  /** Runs the next backoff cycle immediately for deterministic unit-test verification. */
  async runReconnectAttemptForTest(enableAutoReconnect: boolean = true): Promise<boolean> {
    if (this.reconnectTimerId !== undefined) {
      clearTimeout(this.reconnectTimerId);
      this.reconnectTimerId = undefined;
    }
    return this.runForegroundStreamCycle(this.streamGeneration, enableAutoReconnect);
  }

  stopForegroundStream(): void {
    this.streamGeneration += 1;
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
