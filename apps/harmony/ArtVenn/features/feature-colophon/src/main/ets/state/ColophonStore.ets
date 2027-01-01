import {
  CommentImageInput,
  CommentMentionInput,
  DiscussionComment,
  DiscussionReply,
  DiscussionTargetType,
  MentionCandidate,
  OwnCommentItem,
  generateRequestUuid,
  normalizeLineBreaks,
  validateCommentBody,
  validateCommentImageOffset,
  validateMentionQuery
} from '@artvenn/core-model';
import { CommunityInteractionClient } from '@artvenn/core-network';

export const MAX_COMMENT_IMAGES: number = 6;
export const MAX_COMMENT_MENTIONS: number = 20;

/**
 * State controller for Layout A 「界栏」 vertical colophons (Calligraphy mode)
 * and horizontal comments (Normal mode) across Catalog, Work, and Article targets (H3).
 */
@ObservedV2
export class ColophonStore {
  @Trace targetType: DiscussionTargetType = 'catalog';
  @Trace targetId: string = '';
  @Trace workTitle: string = '';
  @Trace currentAccountId: string = '';

  @Trace hotComments: DiscussionComment[] = [];
  @Trace comments: DiscussionComment[] = [];
  @Trace page: number = 1;
  @Trace totalPages: number = 1;
  @Trace visibleTotal: number = 0;
  @Trace loading: boolean = false;
  @Trace submitting: boolean = false;
  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  // Composer state (in-place vertical inscribing or horizontal reply)
  @Trace composerOpen: boolean = false;
  @Trace composerText: string = '';
  @Trace replyingToRootId: string = '';
  @Trace replyingToCommentId: string = '';
  @Trace replyingToAuthorName: string = '';
  @Trace attachedImages: CommentImageInput[] = [];
  @Trace attachedMentions: CommentMentionInput[] = [];

  // Mention autocomplete
  @Trace mentionQuery: string = '';
  @Trace mentionCandidates: MentionCandidate[] = [];
  @Trace mentionLoading: boolean = false;

  // Locate & Delete confirmation state
  @Trace highlightedCommentId: string = '';
  @Trace pendingDeleteCommentId: string = '';
  @Trace ownComments: OwnCommentItem[] = [];

  private pinnedParam: string | undefined = undefined;
  private loadGeneration: number = 0;
  private submitGeneration: number = 0;
  private mentionSearchGen: number = 0;
  private readonly inFlightLikeCommentIds: Set<string> = new Set<string>();
  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  setCurrentAccountId(accountId: string | undefined): void {
    this.currentAccountId = accountId ?? '';
  }

  resetForAccountChange(): void {
    this.loadGeneration += 1;
    this.submitGeneration += 1;
    this.mentionSearchGen += 1;
    this.inFlightLikeCommentIds.clear();
    this.hotComments = [];
    this.comments = [];
    this.ownComments = [];
    this.page = 1;
    this.totalPages = 1;
    this.visibleTotal = 0;
    this.loading = false;
    this.submitting = false;
    this.errorMessage = '';
    this.statusMessage = '';
    this.highlightedCommentId = '';
    this.pendingDeleteCommentId = '';
    this.pinnedParam = undefined;
    this.cancelComposer();
  }

  async openDiscussion(
    type: DiscussionTargetType,
    id: string,
    title: string = '',
    pinned?: string
  ): Promise<void> {
    const switchingTarget = this.targetType !== type || this.targetId !== id;
    if (switchingTarget) {
      this.hotComments = [];
      this.comments = [];
      this.page = 1;
      this.totalPages = 1;
      this.visibleTotal = 0;
      this.inFlightLikeCommentIds.clear();
      this.cancelComposer();
    }
    this.targetType = type;
    this.targetId = id;
    this.workTitle = title;
    this.pinnedParam = pinned;
    this.highlightedCommentId = '';
    this.pendingDeleteCommentId = '';
    this.errorMessage = '';
    this.statusMessage = '';
    await this.loadPage(1);
  }

  async loadPage(targetPage: number): Promise<void> {
    if (this.targetId.length === 0) {
      return;
    }
    const gen = ++this.loadGeneration;
    this.loading = true;
    this.errorMessage = '';
    const res = await this.client.readDiscussion(this.targetType, this.targetId, {
      page: targetPage,
      pageSize: 20,
      pinned: this.pinnedParam
    });
    if (gen !== this.loadGeneration) {
      return;
    }
    this.loading = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入题跋。';
      return;
    }
    this.hotComments = res.data.hot.slice();
    this.comments = res.data.items.slice();
    this.page = res.data.page;
    this.totalPages = res.data.totalPages;
    this.visibleTotal = res.data.visibleTotal;
    if (this.pinnedParam === undefined && res.data.hot.length > 0) {
      const ids: string[] = [];
      for (let i = 0; i < res.data.hot.length && i < 3; i++) {
        ids.push(res.data.hot[i].id);
      }
      this.pinnedParam = ids.join(',');
    }
  }

  async loadMoreReplies(rootId: string, replyPage: number = 1): Promise<boolean> {
    const gen = this.loadGeneration;
    const reqType = this.targetType;
    const reqId = this.targetId;
    const res = await this.client.readDiscussionReplies(reqType, reqId, rootId, replyPage, 20);
    if (gen !== this.loadGeneration || this.targetType !== reqType || this.targetId !== reqId) {
      return false;
    }
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入更多回复。';
      return false;
    }
    const fetchedReplies = res.data.items;
    this.comments = this.comments.map((c: DiscussionComment): DiscussionComment => {
      if (c.id !== rootId) {
        return c;
      }
      let mergedReplies: DiscussionReply[] = fetchedReplies.slice();
      if (replyPage > 1 && c.replies.length > 0) {
        const seenIds = new Set<string>();
        const combined: DiscussionReply[] = [];
        for (let i = 0; i < c.replies.length; i++) {
          seenIds.add(c.replies[i].id);
          combined.push(c.replies[i]);
        }
        for (let i = 0; i < fetchedReplies.length; i++) {
          if (!seenIds.has(fetchedReplies[i].id)) {
            seenIds.add(fetchedReplies[i].id);
            combined.push(fetchedReplies[i]);
          }
        }
        mergedReplies = combined;
      }
      const nextComment: DiscussionComment = {
        id: c.id,
        author: c.author,
        text: c.text,
        createdAt: c.createdAt,
        deleted: c.deleted,
        liked: c.liked,
        likeCount: c.likeCount,
        replyTotal: res.data !== undefined ? res.data.visibleTotal : c.replyTotal,
        replyPageTotal: res.data !== undefined ? res.data.totalPages : c.replyPageTotal,
        target: c.target,
        replyTo: c.replyTo,
        images: c.images,
        replies: mergedReplies
      };
      return nextComment;
    });
    return true;
  }

  /** Locates a notification's target comment with truthful unavailable feedback. */
  async locateComment(type: DiscussionTargetType, id: string, commentId: string, title: string = ''): Promise<boolean> {
    const gen = ++this.loadGeneration;
    this.targetType = type;
    this.targetId = id;
    this.workTitle = title;
    // Clear stale pinned IDs from any previously viewed discussion before locating.
    this.pinnedParam = undefined;
    this.loading = true;
    this.errorMessage = '';
    const locRes = await this.client.locateOwnDiscussion(type, id, commentId, {
      page: 1,
      pageSize: 20
    });
    if (gen !== this.loadGeneration) {
      return false;
    }
    if (!locRes.ok || locRes.data === undefined) {
      this.loading = false;
      this.highlightedCommentId = '';
      this.errorMessage = locRes.statusCode === 404
        ? '该条题跋已不可见或已被作者删除。'
        : (locRes.errorMessage ?? '无法定位该条题跋。');
      return false;
    }
    this.highlightedCommentId = commentId;
    await this.loadPage(locRes.data.page);
    if (locRes.data.replyPage !== undefined && locRes.data.replyPage >= 1) {
      await this.loadMoreReplies(locRes.data.rootId, locRes.data.replyPage);
    }
    return true;
  }

  beginInscribe(rootId: string = '', replyToId: string = '', replyToName: string = ''): void {
    this.composerOpen = true;
    this.replyingToRootId = rootId;
    this.replyingToCommentId = replyToId;
    this.replyingToAuthorName = replyToName;
    this.errorMessage = '';
    this.statusMessage = '';
  }

  cancelComposer(): void {
    this.composerOpen = false;
    this.composerText = '';
    this.replyingToRootId = '';
    this.replyingToCommentId = '';
    this.replyingToAuthorName = '';
    this.attachedImages = [];
    this.attachedMentions = [];
    this.mentionQuery = '';
    this.mentionCandidates = [];
  }

  attachInlineImage(itemId: string, utf16Offset: number): boolean {
    if (this.attachedImages.length >= MAX_COMMENT_IMAGES) {
      this.errorMessage = `单条题跋最多附带 ${MAX_COMMENT_IMAGES} 张图片。`;
      return false;
    }
    for (let i = 0; i < this.attachedImages.length; i++) {
      if (this.attachedImages[i].itemId === itemId) {
        this.errorMessage = '该图片已在当前题跋中附带。';
        return false;
      }
    }
    const trimmed = normalizeLineBreaks(this.composerText).trim();
    if (!validateCommentImageOffset(trimmed, utf16Offset)) {
      this.errorMessage = '图片插入位置无效，请重新选择文字位置。';
      return false;
    }
    const next = this.attachedImages.slice();
    next.push({ itemId, offset: utf16Offset });
    // Enforce Backend non-decreasing image offsets (`validCommentImageOffsets`).
    next.sort((a: CommentImageInput, b: CommentImageInput) => a.offset - b.offset);
    this.attachedImages = next;
    this.errorMessage = '';
    return true;
  }

  removeAttachedImage(index: number): void {
    if (index < 0 || index >= this.attachedImages.length) {
      return;
    }
    const next = this.attachedImages.slice();
    next.splice(index, 1);
    this.attachedImages = next;
  }

  async searchMentions(rawQuery: string): Promise<void> {
    this.mentionQuery = rawQuery;
    const reqGen = ++this.mentionSearchGen;
    const check = validateMentionQuery(rawQuery);
    if (!check.valid) {
      this.mentionCandidates = [];
      this.mentionLoading = false;
      return;
    }
    this.mentionLoading = true;
    const res = await this.client.lookupMentionPeople(check.normalized);
    if (reqGen !== this.mentionSearchGen) {
      return;
    }
    this.mentionLoading = false;
    if (res.ok && res.data !== undefined) {
      this.mentionCandidates = res.data.slice();
    } else {
      this.mentionCandidates = [];
    }
  }

  insertMention(candidate: MentionCandidate): boolean {
    if (this.attachedMentions.length >= MAX_COMMENT_MENTIONS) {
      this.errorMessage = `单条题跋最多提及 ${MAX_COMMENT_MENTIONS} 位书友。`;
      return false;
    }
    for (let i = 0; i < this.attachedMentions.length; i++) {
      if (this.attachedMentions[i].userId === candidate.id) {
        this.mentionCandidates = [];
        this.mentionQuery = '';
        return false;
      }
    }
    let baseText = this.composerText;
    if (this.mentionQuery.length > 0 && baseText.endsWith(`@${this.mentionQuery}`)) {
      baseText = baseText.slice(0, baseText.length - (this.mentionQuery.length + 1));
    } else if (baseText.endsWith('@')) {
      baseText = baseText.slice(0, baseText.length - 1);
    }
    // Backend `validMentionReferences` strictly matches `normalizeMentionText(text).slice(start, end) === '@' + handle`.
    const tokenText = `@${candidate.handle} `;
    const start = baseText.length;
    this.composerText = `${baseText}${tokenText}`;
    const end = start + candidate.handle.length + 1;
    const next = this.attachedMentions.slice();
    next.push({ userId: candidate.id, handle: candidate.handle, start, end });
    this.attachedMentions = next;
    this.mentionCandidates = [];
    this.mentionQuery = '';
    return true;
  }

  /**
   * Recomputes ascending, non-overlapping, unique-userId mention offsets strictly
   * matching Backend `validMentionReferences(trimmedText, mentions)`, checking
   * handle word boundaries so `@li` never falsely matches inside `@liwei` and
   * supporting mentions inserted out of order.
   */
  private resolveValidatedMentions(trimmedText: string): CommentMentionInput[] {
    const candidates: CommentMentionInput[] = [];
    const seenUserIds: Set<string> = new Set<string>();
    const isHandleChar = (ch: string): boolean => /^[a-zA-Z0-9_-]$/.test(ch);
    for (let i = 0; i < this.attachedMentions.length; i++) {
      const m = this.attachedMentions[i];
      if (seenUserIds.has(m.userId)) {
        continue;
      }
      const needle = `@${m.handle}`;
      let pos = 0;
      while (pos <= trimmedText.length - needle.length) {
        const idx = trimmedText.indexOf(needle, pos);
        if (idx < 0) {
          break;
        }
        const end = idx + needle.length;
        const afterOk = end >= trimmedText.length || !isHandleChar(trimmedText.charAt(end));
        if (afterOk) {
          seenUserIds.add(m.userId);
          candidates.push({ userId: m.userId, handle: m.handle, start: idx, end });
          break;
        }
        pos = idx + 1;
      }
    }
    candidates.sort((a: CommentMentionInput, b: CommentMentionInput) => a.start - b.start);
    const resolved: CommentMentionInput[] = [];
    let lastEnd = 0;
    for (let i = 0; i < candidates.length && resolved.length < MAX_COMMENT_MENTIONS; i++) {
      if (candidates[i].start >= lastEnd) {
        resolved.push(candidates[i]);
        lastEnd = candidates[i].end;
      }
    }
    return resolved;
  }

  async submitComposer(): Promise<boolean> {
    if (this.submitting) {
      return false;
    }
    const bodyCheck = validateCommentBody(this.composerText);
    if (!bodyCheck.valid) {
      this.errorMessage = '题跋内容超长或包含非法控制字符。';
      return false;
    }
    // Backend `normalizeMentionText` trims leading/trailing whitespace before checking mention & image offsets.
    const canonicalText = bodyCheck.normalized.trim();
    if (canonicalText.length === 0 && this.attachedImages.length === 0) {
      this.errorMessage = '请输入题跋正文或附带图片后再落款。';
      return false;
    }
    const sortedImages = this.attachedImages.slice().sort((a: CommentImageInput, b: CommentImageInput) => a.offset - b.offset);
    const seenImgIds: Set<string> = new Set<string>();
    let prevOffset = 0;
    for (let i = 0; i < sortedImages.length; i++) {
      const img = sortedImages[i];
      if (seenImgIds.has(img.itemId) || img.offset < prevOffset || !validateCommentImageOffset(canonicalText, img.offset)) {
        this.errorMessage = '内嵌图片位置无效或存在重复图片，请调整后重试。';
        return false;
      }
      seenImgIds.add(img.itemId);
      prevOffset = img.offset;
    }
    const validatedMentions = this.resolveValidatedMentions(canonicalText);

    const gen = this.loadGeneration;
    const subGen = ++this.submitGeneration;
    this.submitting = true;
    this.errorMessage = '';
    const reqId = generateRequestUuid();
    // Reply to a root comment MUST omit `replyTo`; only replying to a sibling DiscussionReply sets `replyTo`.
    const siblingReplyTo =
      this.replyingToCommentId.length > 0 && this.replyingToCommentId !== this.replyingToRootId
        ? this.replyingToCommentId
        : undefined;
    try {
      const res = this.replyingToRootId.length > 0
        ? await this.client.submitDiscussionReply(this.targetType, this.targetId, this.replyingToRootId, {
            text: canonicalText,
            requestId: reqId,
            replyTo: siblingReplyTo,
            images: sortedImages.length > 0 ? sortedImages : undefined,
            mentions: validatedMentions.length > 0 ? validatedMentions : undefined
          })
        : await this.client.submitDiscussion(this.targetType, this.targetId, {
            text: canonicalText,
            requestId: reqId,
            images: sortedImages.length > 0 ? sortedImages : undefined,
            mentions: validatedMentions.length > 0 ? validatedMentions : undefined
          });

      if (gen !== this.loadGeneration) {
        return res.ok;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '发送题跋失败，请重试。';
        return false;
      }

      const awaiting = res.data.awaitingApproval;
      this.cancelComposer();
      this.statusMessage = awaiting ? '已提交，等待审核后公开显示。' : '已落款。';
      await this.loadPage(1);
      return true;
    } finally {
      if (subGen === this.submitGeneration) {
        this.submitting = false;
      }
    }
  }

  async toggleLikeComment(commentId: string): Promise<boolean> {
    if (this.inFlightLikeCommentIds.has(commentId)) {
      return false;
    }
    let targetLiked = false;
    let found = false;
    for (let i = 0; i < this.comments.length; i++) {
      if (this.comments[i].id === commentId) {
        targetLiked = this.comments[i].liked;
        found = true;
        break;
      }
      for (let j = 0; j < this.comments[i].replies.length; j++) {
        if (this.comments[i].replies[j].id === commentId) {
          targetLiked = this.comments[i].replies[j].liked;
          found = true;
          break;
        }
      }
    }
    if (!found) {
      return false;
    }

    const gen = this.loadGeneration;
    const nextLiked = !targetLiked;
    this.inFlightLikeCommentIds.add(commentId);
    this.applyLocalLike(commentId, nextLiked);

    try {
      const res = await this.client.setCommentLike(commentId, nextLiked, generateRequestUuid());
      if (gen !== this.loadGeneration) {
        return res.ok;
      }
      if (!res.ok) {
        // Targeted single-comment rollback so concurrent likes, replies, or cross-work switches are never clobbered!
        this.applyLocalLike(commentId, targetLiked);
        this.errorMessage = res.errorMessage ?? '点赞操作失败，已恢复原状态。';
        return false;
      }
      return true;
    } finally {
      if (gen === this.loadGeneration) {
        this.inFlightLikeCommentIds.delete(commentId);
      }
    }
  }

  private applyLocalLike(commentId: string, nextLiked: boolean): void {
    this.comments = this.comments.map((c: DiscussionComment): DiscussionComment => {
      if (c.id === commentId) {
        const updatedRoot: DiscussionComment = {
          id: c.id,
          author: c.author,
          text: c.text,
          createdAt: c.createdAt,
          deleted: c.deleted,
          liked: nextLiked,
          likeCount: Math.max(0, c.likeCount + (nextLiked ? 1 : -1)),
          replyTotal: c.replyTotal,
          replyPageTotal: c.replyPageTotal,
          target: c.target,
          replyTo: c.replyTo,
          images: c.images,
          replies: c.replies
        };
        return updatedRoot;
      }
      const nextReplies: DiscussionReply[] = c.replies.map((r: DiscussionReply): DiscussionReply => {
        if (r.id !== commentId) {
          return r;
        }
        const updatedReply: DiscussionReply = {
          id: r.id,
          author: r.author,
          text: r.text,
          createdAt: r.createdAt,
          deleted: r.deleted,
          liked: nextLiked,
          likeCount: Math.max(0, r.likeCount + (nextLiked ? 1 : -1)),
          replyTo: r.replyTo,
          images: r.images
        };
        return updatedReply;
      });
      const updatedParent: DiscussionComment = {
        id: c.id,
        author: c.author,
        text: c.text,
        createdAt: c.createdAt,
        deleted: c.deleted,
        liked: c.liked,
        likeCount: c.likeCount,
        replyTotal: c.replyTotal,
        replyPageTotal: c.replyPageTotal,
        target: c.target,
        replyTo: c.replyTo,
        images: c.images,
        replies: nextReplies
      };
      return updatedParent;
    });
  }

  requestDeleteBranch(commentId: string): void {
    this.pendingDeleteCommentId = commentId;
  }

  cancelDeleteBranch(): void {
    this.pendingDeleteCommentId = '';
  }

  async confirmDeleteBranch(): Promise<boolean> {
    if (this.submitting || this.pendingDeleteCommentId.length === 0) {
      return false;
    }
    const gen = this.loadGeneration;
    const subGen = ++this.submitGeneration;
    const targetId = this.pendingDeleteCommentId;
    this.submitting = true;
    this.errorMessage = '';
    try {
      const res = await this.client.deleteOwnCommentBranch(targetId, generateRequestUuid());
      if (gen !== this.loadGeneration) {
        return res.ok && res.data === true;
      }
      this.pendingDeleteCommentId = '';
      if (!res.ok || res.data !== true) {
        this.errorMessage = res.errorMessage ?? '删除失败，请重试。';
        return false;
      }
      this.statusMessage = '已删除该条题跋及其回复分支。';
      await this.loadPage(this.page);
      return true;
    } finally {
      if (subGen === this.submitGeneration) {
        this.submitting = false;
      }
    }
  }

  async loadOwnComments(page: number = 1): Promise<void> {
    this.loading = true;
    const res = await this.client.readOwnComments(page, 20);
    this.loading = false;
    if (res.ok && res.data !== undefined) {
      this.ownComments = res.data.items.slice();
    } else {
      this.errorMessage = res.errorMessage ?? '无法载入我的题跋记录。';
    }
  }
}
