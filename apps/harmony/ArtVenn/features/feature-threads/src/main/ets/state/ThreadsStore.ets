import {
  PublishedWorkItem,
  ThreadSummary,
  generateRequestUuid,
  validateProposedThreadDescription,
  validateProposedThreadTitle
} from '@artvenn/core-model';
import { CommunityInteractionClient } from '@artvenn/core-network';

export const PROPOSE_THREAD_CANONICAL_NOTICE: string =
  '发布后立即公开，不显示发起人，暂不能修改或撤回。';

/**
 * State controller for `近闻 › 话题` (Threads heat list, detail, posts,
 * read-state tracking, and user-proposed threads under H3).
 */
@ObservedV2
export class ThreadsStore {
  @Trace threads: ThreadSummary[] = [];
  @Trace page: number = 1;
  @Trace totalPages: number = 1;
  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  // Detail state
  @Trace selectedThread: ThreadSummary | undefined = undefined;
  @Trace threadPosts: PublishedWorkItem[] = [];
  @Trace detailLoading: boolean = false;

  // Propose Thread sheet state
  @Trace proposeSheetOpen: boolean = false;
  @Trace proposeTitleInput: string = '';
  @Trace proposeDescriptionInput: string = '';
  @Trace proposing: boolean = false;

  private anchor: string | undefined = undefined;
  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  async loadThreads(reset: boolean = true): Promise<void> {
    if (reset) {
      this.anchor = undefined;
      this.page = 1;
    }
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.listThreads(reset ? 1 : this.page + 1, 20, this.anchor);
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入话题列表。';
      return;
    }
    this.anchor = res.data.anchor ?? this.anchor;
    this.page = res.data.page;
    this.totalPages = res.data.totalPages;
    if (reset) {
      this.threads = res.data.items.slice();
    } else {
      const merged = this.threads.slice();
      for (let i = 0; i < res.data.items.length; i++) {
        merged.push(res.data.items[i]);
      }
      this.threads = merged;
    }
  }

  async openThread(threadId: string, isSignedIn: boolean = false): Promise<void> {
    this.detailLoading = true;
    this.errorMessage = '';
    const res = await this.client.readThread(threadId);
    if (!res.ok || res.data === undefined) {
      this.detailLoading = false;
      this.errorMessage = res.errorMessage ?? '无法打开该话题。';
      return;
    }
    this.selectedThread = res.data;
    const postsRes = await this.client.listThreadPosts(threadId, 1, 24);
    this.detailLoading = false;
    if (postsRes.ok && postsRes.data !== undefined) {
      this.threadPosts = postsRes.data.items.slice();
    } else {
      this.threadPosts = [];
    }
    if (isSignedIn) {
      const readRes = await this.client.markThreadRead(threadId);
      if (readRes.ok) {
        this.threads = this.threads.map((t: ThreadSummary): ThreadSummary => {
          if (t.id !== threadId) {
            return t;
          }
          const updated: ThreadSummary = {
            id: t.id,
            title: t.title,
            description: t.description,
            heat: t.heat,
            postCount: t.postCount,
            status: t.status,
            tags: t.tags,
            createdAt: t.createdAt,
            latestActivityAt: t.latestActivityAt,
            unread: false
          };
          return updated;
        });
      }
    }
  }

  closeThreadDetail(): void {
    this.selectedThread = undefined;
    this.threadPosts = [];
  }

  async submitProposedThread(): Promise<boolean> {
    const titleCheck = validateProposedThreadTitle(this.proposeTitleInput);
    if (!titleCheck.valid) {
      this.errorMessage = '话题标题不符合要求（不可换行或含隐藏控制字符）。';
      return false;
    }
    let normalizedDesc: string | undefined = undefined;
    if (this.proposeDescriptionInput.trim().length > 0) {
      const descCheck = validateProposedThreadDescription(this.proposeDescriptionInput);
      if (!descCheck.valid) {
        this.errorMessage = '话题说明不符合要求（不可含制表符或控制字符）。';
        return false;
      }
      normalizedDesc = descCheck.normalized;
    }

    this.proposing = true;
    this.errorMessage = '';
    const res = await this.client.proposeThread({
      title: titleCheck.normalized,
      description: normalizedDesc,
      requestId: generateRequestUuid()
    });
    this.proposing = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '提出话题失败，请稍后重试。';
      return false;
    }

    this.proposeSheetOpen = false;
    this.proposeTitleInput = '';
    this.proposeDescriptionInput = '';
    this.statusMessage = `话题「${res.data.title}」已公开。`;
    const next = this.threads.slice();
    next.unshift(res.data);
    this.threads = next;
    return true;
  }
}
