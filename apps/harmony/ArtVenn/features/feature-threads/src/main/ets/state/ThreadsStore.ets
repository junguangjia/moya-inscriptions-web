import {
  DiscussionComment,
  PublishedWorkItem,
  ThreadSummary,
  generateRequestUuid,
  validateProposedThreadDescription,
  validateProposedThreadTitle
} from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  CommunityInteractionClient
} from '@artvenn/core-network';

export const PROPOSE_THREAD_CANONICAL_NOTICE: string =
  '发布后立即公开，不显示发起人，暂不能修改或撤回。';

/**
 * State controller for `近闻 › 话题` (Threads heat list, detail, posts,
 * real top-answer & comment previews, authenticated work likes, read-state
 * tracking, and user-proposed threads under H3).
 */
@ObservedV2
export class ThreadsStore {
  @Trace threads: ThreadSummary[] = [];
  @Trace page: number = 1;
  @Trace totalPages: number = 1;
  @Trace loading: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  // Detail & focused answer reader state
  @Trace selectedThread: ThreadSummary | undefined = undefined;
  @Trace threadPosts: PublishedWorkItem[] = [];
  @Trace detailLoading: boolean = false;
  @Trace focusedAnswerIndex: number = -1;
  @Trace focusedAnswerWorkId: string = '';
  @Trace previewRevision: number = 0;

  // Propose Thread sheet state
  @Trace proposeSheetOpen: boolean = false;
  @Trace proposeTitleInput: string = '';
  @Trace proposeDescriptionInput: string = '';
  @Trace proposing: boolean = false;
  @Trace proposeErrorMessage: string = '';

  private anchor: string | undefined = undefined;
  private openThreadGen: number = 0;
  private listThreadsGen: number = 0;
  private previewAccountScope: string = 'guest';
  private readonly client: CommunityInteractionClient;
  private communityClient: CommunityAuthProfileClient | undefined = undefined;

  private readonly loadedTopAnswerThreadIds: Set<string> = new Set<string>();
  private readonly topAnswerByThreadId: Map<string, PublishedWorkItem> = new Map<string, PublishedWorkItem>();
  private readonly loadedWorkPreviewIds: Set<string> = new Set<string>();
  private readonly commentsByWorkId: Map<string, ReadonlyArray<DiscussionComment>> = new Map<string, ReadonlyArray<DiscussionComment>>();
  private readonly commentTotalByWorkId: Map<string, number> = new Map<string, number>();
  private readonly likedByWorkId: Map<string, boolean> = new Map<string, boolean>();
  private readonly likeCountByWorkId: Map<string, number> = new Map<string, number>();
  private readonly inFlightLikeWorkIds: Set<string> = new Set<string>();
  private readonly mutatedLikeWorkIds: Set<string> = new Set<string>();

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  attachSocialClient(communityClient: CommunityAuthProfileClient): void {
    this.communityClient = communityClient;
  }

  resetForAccountChange(accountScope: string = 'guest'): void {
    this.previewAccountScope = accountScope.length > 0 ? accountScope : 'guest';
    this.openThreadGen += 1;
    this.listThreadsGen += 1;
    this.inFlightLikeWorkIds.clear();
    this.mutatedLikeWorkIds.clear();
    this.clearPreviewCaches();
    this.focusedAnswerIndex = -1;
    this.focusedAnswerWorkId = '';
    this.selectedThread = undefined;
    this.threadPosts = [];
    this.detailLoading = false;
    this.proposeSheetOpen = false;
    this.proposeTitleInput = '';
    this.proposeDescriptionInput = '';
    this.proposing = false;
    this.proposeErrorMessage = '';
    this.errorMessage = '';
    this.statusMessage = '';
  }

  clearPreviewCaches(): void {
    this.loadedTopAnswerThreadIds.clear();
    this.topAnswerByThreadId.clear();
    this.loadedWorkPreviewIds.clear();
    this.commentsByWorkId.clear();
    this.commentTotalByWorkId.clear();
    this.likedByWorkId.clear();
    this.likeCountByWorkId.clear();
    this.mutatedLikeWorkIds.clear();
    this.previewRevision += 1;
  }

  ensureThreadTopAnswerLoaded(thread: ThreadSummary): void {
    if (thread.postCount <= 0 || this.loadedTopAnswerThreadIds.has(thread.id)) {
      return;
    }
    const gen = this.listThreadsGen;
    this.loadedTopAnswerThreadIds.add(thread.id);
    this.client.listThreadPosts(thread.id, 1, 1).then((res) => {
      if (gen !== this.listThreadsGen) {
        return;
      }
      if (res.ok && res.data !== undefined && res.data.items.length > 0) {
        this.topAnswerByThreadId.set(thread.id, res.data.items[0]);
        this.previewRevision += 1;
      } else if (!res.ok) {
        this.loadedTopAnswerThreadIds.delete(thread.id);
      }
    });
  }

  topAnswerFor(threadId: string): PublishedWorkItem | undefined {
    const _rev = this.previewRevision;
    return this.topAnswerByThreadId.get(threadId);
  }

  ensureWorkPreviewLoaded(workId: string, isSignedIn: boolean): void {
    const scope = this.previewAccountScope;
    const cacheKey = `${scope}:${workId}:${isSignedIn ? 'auth' : 'guest'}`;
    if (this.loadedWorkPreviewIds.has(cacheKey)) {
      return;
    }
    const gen = this.listThreadsGen;
    this.loadedWorkPreviewIds.add(cacheKey);
    this.client.readDiscussion('work', workId, { page: 1, pageSize: 2 }).then((res) => {
      if (gen !== this.listThreadsGen || scope !== this.previewAccountScope) {
        return;
      }
      if (res.ok && res.data !== undefined) {
        this.commentsByWorkId.set(workId, res.data.items.slice(0, 2));
        this.commentTotalByWorkId.set(workId, res.data.visibleTotal);
        this.previewRevision += 1;
      } else {
        this.loadedWorkPreviewIds.delete(cacheKey);
      }
    });
    if (isSignedIn && this.communityClient !== undefined) {
      this.communityClient.readOwnContentState('work', workId).then((res) => {
        if (gen !== this.listThreadsGen || scope !== this.previewAccountScope) {
          return;
        }
        if (res.ok && res.data !== undefined) {
          if (!this.inFlightLikeWorkIds.has(workId) && !this.mutatedLikeWorkIds.has(workId)) {
            this.likedByWorkId.set(workId, res.data.liked);
            this.likeCountByWorkId.set(workId, res.data.likeCount);
          }
          if (!this.commentTotalByWorkId.has(workId)) {
            this.commentTotalByWorkId.set(workId, res.data.commentCount);
          }
          this.previewRevision += 1;
        } else {
          this.loadedWorkPreviewIds.delete(cacheKey);
        }
      });
    }
  }

  workCommentsFor(workId: string): ReadonlyArray<DiscussionComment> {
    const _rev = this.previewRevision;
    return this.commentsByWorkId.get(workId) ?? [];
  }

  workCommentTotalFor(workId: string): number {
    const _rev = this.previewRevision;
    return this.commentTotalByWorkId.get(workId) ?? (this.commentsByWorkId.get(workId)?.length ?? 0);
  }

  isWorkLiked(workId: string): boolean {
    const _rev = this.previewRevision;
    return this.likedByWorkId.get(workId) ?? false;
  }

  workLikeCountFor(workId: string): number {
    const _rev = this.previewRevision;
    return this.likeCountByWorkId.get(workId) ?? 0;
  }

  async toggleWorkLike(workId: string, isSignedIn: boolean): Promise<boolean> {
    if (!isSignedIn || this.communityClient === undefined || this.inFlightLikeWorkIds.has(workId)) {
      return false;
    }
    const gen = this.listThreadsGen;
    const prevLiked = this.likedByWorkId.get(workId) ?? false;
    const prevCount = this.likeCountByWorkId.get(workId) ?? 0;
    const nextLiked = !prevLiked;
    this.inFlightLikeWorkIds.add(workId);
    this.mutatedLikeWorkIds.add(workId);
    this.likedByWorkId.set(workId, nextLiked);
    this.likeCountByWorkId.set(workId, Math.max(0, prevCount + (nextLiked ? 1 : -1)));
    this.previewRevision += 1;

    try {
      const res = await this.communityClient.setContentLike(
        { type: 'work', id: workId },
        nextLiked,
        generateRequestUuid()
      );
      if (gen !== this.listThreadsGen) {
        return false;
      }
      if (!res.ok) {
        this.likedByWorkId.set(workId, prevLiked);
        this.likeCountByWorkId.set(workId, prevCount);
        this.previewRevision += 1;
        return false;
      }
      return true;
    } finally {
      this.inFlightLikeWorkIds.delete(workId);
    }
  }

  async loadThreads(reset: boolean = true): Promise<void> {
    if (!reset && (this.loading || this.page >= this.totalPages)) {
      return;
    }
    const gen = ++this.listThreadsGen;
    if (reset) {
      this.anchor = undefined;
      this.page = 1;
      this.clearPreviewCaches();
    }
    this.loading = true;
    this.errorMessage = '';
    try {
      const res = await this.client.listThreads(reset ? 1 : this.page + 1, 20, this.anchor);
      if (gen !== this.listThreadsGen) {
        return;
      }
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
        const seen = new Set<string>();
        const merged: ThreadSummary[] = [];
        for (let i = 0; i < this.threads.length; i++) {
          const item = this.threads[i];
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
        this.threads = merged;
      }
    } finally {
      if (gen === this.listThreadsGen) {
        this.loading = false;
      }
    }
  }

  async openThread(
    threadId: string,
    isSignedIn: boolean = false,
    markReadOnOpen: boolean = true
  ): Promise<void> {
    const gen = ++this.openThreadGen;
    const switching = this.selectedThread?.id !== threadId;
    this.detailLoading = true;
    this.errorMessage = '';
    this.focusedAnswerIndex = -1;
    this.focusedAnswerWorkId = '';
    if (switching) {
      this.threadPosts = [];
    }
    try {
      const res = await this.client.readThread(threadId);
      if (gen !== this.openThreadGen) {
        return;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '无法打开该话题。';
        return;
      }
      this.selectedThread = res.data;
      const postsRes = await this.client.listThreadPosts(threadId, 1, 24);
      if (gen !== this.openThreadGen) {
        return;
      }
      if (postsRes.ok && postsRes.data !== undefined) {
        this.threadPosts = postsRes.data.items.slice();
        if (res.data.postCount > 0 && postsRes.data.items.length > 0) {
          this.topAnswerByThreadId.set(threadId, postsRes.data.items[0]);
          this.loadedTopAnswerThreadIds.add(threadId);
        }
      } else {
        this.threadPosts = [];
      }
      if (isSignedIn && markReadOnOpen) {
        const readRes = await this.client.markThreadRead(threadId);
        if (gen === this.openThreadGen && readRes.ok) {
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
    } finally {
      if (gen === this.openThreadGen) {
        this.detailLoading = false;
      }
    }
  }

  closeThreadDetail(): void {
    this.openThreadGen += 1;
    this.focusedAnswerIndex = -1;
    this.focusedAnswerWorkId = '';
    this.selectedThread = undefined;
    this.threadPosts = [];
    this.detailLoading = false;
  }

  async submitProposedThread(): Promise<boolean> {
    if (this.proposing) {
      return false;
    }
    const titleCheck = validateProposedThreadTitle(this.proposeTitleInput);
    if (!titleCheck.valid) {
      this.proposeErrorMessage = '话题标题不符合要求（不可换行或含隐藏控制字符）。';
      return false;
    }
    let normalizedDesc: string | undefined = undefined;
    if (this.proposeDescriptionInput.trim().length > 0) {
      const descCheck = validateProposedThreadDescription(this.proposeDescriptionInput);
      if (!descCheck.valid) {
        this.proposeErrorMessage = '话题说明不符合要求（不可含制表符或控制字符）。';
        return false;
      }
      normalizedDesc = descCheck.normalized;
    }

    this.proposing = true;
    this.proposeErrorMessage = '';
    try {
      const res = await this.client.proposeThread({
        title: titleCheck.normalized,
        description: normalizedDesc,
        requestId: generateRequestUuid()
      });
      if (!res.ok || res.data === undefined) {
        this.proposeErrorMessage = res.errorMessage ?? '话题发布失败，请稍后重试。';
        return false;
      }

      this.proposeTitleInput = '';
      this.proposeDescriptionInput = '';
      this.proposeSheetOpen = false;
      this.statusMessage = '已发布新话题。';
      await this.loadThreads(true);
      let hasProposed = false;
      for (let i = 0; i < this.threads.length; i++) {
        if (this.threads[i].id === res.data.id) {
          hasProposed = true;
          break;
        }
      }
      if (!hasProposed) {
        this.threads = [res.data, ...this.threads];
      }
      await this.openThread(res.data.id, true, true);
      return true;
    } finally {
      this.proposing = false;
    }
  }
}
