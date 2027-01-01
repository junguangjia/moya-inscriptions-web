import {
  DirectConversation,
  DirectLastMessage,
  DirectMessageItem,
  DirectSendRefusal,
  generateRequestUuid,
  validateDirectMessageBody
} from '@artvenn/core-model';
import { CommunityInteractionClient } from '@artvenn/core-network';

export function describeSendRefusal(refusal: DirectSendRefusal | undefined): string {
  if (refusal === 'request_pending') {
    return '已发出私信请求，等待对方回复后可继续发送。';
  }
  if (refusal === 'blocked') {
    return '由于屏蔽或隐私设置，当前无法发送消息。';
  }
  if (refusal === 'unavailable') {
    return '对方账户当前不可接收私信。';
  }
  return '当前暂无法发送私信。';
}

/**
 * 1:1 Direct Message conversations & chat thread controller (H3):
 * - Enforces request gate (`canSend`, `sendRefusal`, `state: requested|active`).
 * - Supports quote replies, pull-left timestamp reveal, cursor paging, read
 *   receipts (`readDirectMessagesUpTo`), hide/unhide, and mute/unmute.
 */
@ObservedV2
export class DirectMessagesStore {
  @Trace conversations: DirectConversation[] = [];
  @Trace nextCursor: string | undefined = undefined;
  @Trace unreadConversations: number = 0;
  @Trace loadingList: boolean = false;

  // Active thread state
  @Trace activeConversation: DirectConversation | undefined = undefined;
  @Trace pendingRecipientId: string = '';
  @Trace messages: DirectMessageItem[] = [];
  @Trace nextBefore: number | undefined = undefined;
  @Trace loadingThread: boolean = false;
  @Trace loadingOlder: boolean = false;
  @Trace sending: boolean = false;
  @Trace composerText: string = '';
  @Trace quotedMessage: DirectMessageItem | undefined = undefined;
  @Trace timestampsRevealed: boolean = false;

  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  private openGeneration: number = 0;
  private listGeneration: number = 0;
  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  resetForAccountChange(): void {
    this.openGeneration += 1;
    this.listGeneration += 1;
    this.conversations = [];
    this.nextCursor = undefined;
    this.unreadConversations = 0;
    this.loadingList = false;
    this.activeConversation = undefined;
    this.pendingRecipientId = '';
    this.messages = [];
    this.nextBefore = undefined;
    this.loadingThread = false;
    this.loadingOlder = false;
    this.sending = false;
    this.composerText = '';
    this.quotedMessage = undefined;
    this.timestampsRevealed = false;
    this.errorMessage = '';
    this.statusMessage = '';
  }

  async refreshUnreadCount(): Promise<number> {
    const gen = this.listGeneration;
    const res = await this.client.readDirectMessageUnread();
    if (gen !== this.listGeneration) {
      return this.unreadConversations;
    }
    if (res.ok && res.data !== undefined) {
      this.unreadConversations = res.data;
      return res.data;
    }
    return this.unreadConversations;
  }

  async loadConversations(reset: boolean = true): Promise<boolean> {
    if (!reset && (this.loadingList || this.nextCursor === undefined)) {
      return false;
    }
    const gen = ++this.listGeneration;
    this.loadingList = true;
    this.errorMessage = '';
    try {
      const res = await this.client.listDirectConversations(reset ? undefined : this.nextCursor, 20);
      if (gen !== this.listGeneration) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '无法载入私信列表。';
        return false;
      }
      this.nextCursor = res.data.nextCursor;
      if (reset) {
        this.conversations = res.data.items.slice();
      } else {
        const seen = new Set<string>();
        const merged: DirectConversation[] = [];
        for (let i = 0; i < this.conversations.length; i++) {
          const item = this.conversations[i];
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
        this.conversations = merged;
      }
      await this.refreshUnreadCount();
      return true;
    } finally {
      if (gen === this.listGeneration) {
        this.loadingList = false;
      }
    }
  }

  async openConversation(conversationId: string): Promise<boolean> {
    const gen = ++this.openGeneration;
    const switching = this.activeConversation?.id !== conversationId;
    this.loadingThread = true;
    this.loadingOlder = false;
    this.errorMessage = '';
    this.statusMessage = '';
    this.quotedMessage = undefined;
    this.pendingRecipientId = '';
    if (switching) {
      this.messages = [];
      this.nextBefore = undefined;
      this.composerText = '';
      this.timestampsRevealed = false;
    }
    try {
      const res = await this.client.readDirectConversation(conversationId, undefined, undefined, 30);
      if (gen !== this.openGeneration) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '无法打开私信会话。';
        return false;
      }
      this.activeConversation = res.data.conversation;
      // Backend `GET /v1/community/messages/{id}` returns newest-first (`ORDER BY sequence DESC`);
      // normalize to oldest-first ascending chronological order for chat display & accurate maxSeq!
      const chronological = res.data.items.slice().sort((a: DirectMessageItem, b: DirectMessageItem) => a.sequence - b.sequence);
      this.messages = chronological;
      this.nextBefore = res.data.nextBefore;

      if (chronological.length > 0) {
        const maxSeq = chronological[chronological.length - 1].sequence;
        if (maxSeq > res.data.conversation.readSequence) {
          const readRes = await this.client.readDirectMessagesUpTo(conversationId, maxSeq, generateRequestUuid());
          if (gen === this.openGeneration && readRes.ok && readRes.data !== undefined) {
            this.activeConversation = readRes.data;
            this.replaceConversationInList(readRes.data);
            await this.refreshUnreadCount();
          }
        }
      }
      return true;
    } finally {
      if (gen === this.openGeneration) {
        this.loadingThread = false;
      }
    }
  }

  async loadOlderMessages(): Promise<boolean> {
    if (
      this.activeConversation === undefined ||
      this.nextBefore === undefined ||
      this.loadingOlder ||
      this.loadingThread
    ) {
      return false;
    }
    const gen = this.openGeneration;
    const targetConvId = this.activeConversation.id;
    const beforeCursor = this.nextBefore;
    this.loadingOlder = true;
    this.errorMessage = '';
    try {
      const res = await this.client.readDirectConversation(targetConvId, beforeCursor, undefined, 30);
      if (gen !== this.openGeneration || this.activeConversation?.id !== targetConvId) {
        return false;
      }
      if (!res.ok || res.data === undefined) {
        this.errorMessage = res.errorMessage ?? '无法加载更早的私信记录。';
        return false;
      }
      const seen = new Set<string>();
      const combined: DirectMessageItem[] = [];
      for (let i = 0; i < res.data.items.length; i++) {
        const item = res.data.items[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          combined.push(item);
        }
      }
      for (let i = 0; i < this.messages.length; i++) {
        const item = this.messages[i];
        if (!seen.has(item.id)) {
          seen.add(item.id);
          combined.push(item);
        }
      }
      combined.sort((a: DirectMessageItem, b: DirectMessageItem) => a.sequence - b.sequence);
      this.messages = combined;
      this.nextBefore = res.data.nextBefore;
      return true;
    } finally {
      if (gen === this.openGeneration) {
        this.loadingOlder = false;
      }
    }
  }

  async openConversationWithAuthor(authorId: string): Promise<void> {
    const gen = ++this.openGeneration;
    this.loadingThread = true;
    this.loadingOlder = false;
    this.errorMessage = '';
    this.statusMessage = '';
    this.activeConversation = undefined;
    this.messages = [];
    this.nextBefore = undefined;
    this.quotedMessage = undefined;
    this.composerText = '';
    this.pendingRecipientId = '';
    try {
      const res = await this.client.findDirectConversationWith(authorId);
      if (gen !== this.openGeneration) {
        return;
      }
      if (!res.ok) {
        this.errorMessage = res.errorMessage ?? '无法查询私信会话，请稍后重试。';
        return;
      }
      if (res.data !== null && res.data !== undefined) {
        await this.openConversation(res.data.id);
        return;
      }
      this.activeConversation = undefined;
      this.messages = [];
      this.pendingRecipientId = authorId;
    } finally {
      if (gen === this.openGeneration) {
        this.loadingThread = false;
      }
    }
  }

  closeConversation(): void {
    this.openGeneration += 1;
    this.activeConversation = undefined;
    this.pendingRecipientId = '';
    this.messages = [];
    this.nextBefore = undefined;
    this.quotedMessage = undefined;
    this.composerText = '';
    this.timestampsRevealed = false;
    this.loadingThread = false;
    this.loadingOlder = false;
    this.errorMessage = '';
  }

  setQuotedMessage(msg: DirectMessageItem | undefined): void {
    this.quotedMessage = msg;
  }

  setTimestampsRevealed(revealed: boolean): void {
    this.timestampsRevealed = revealed;
  }

  private stripExistingQuotePrefix(text: string): string {
    if (text.startsWith('「')) {
      const closeIdx = text.indexOf('」\n');
      if (closeIdx > 1) {
        return text.slice(closeIdx + 2);
      }
    }
    return text;
  }

  async sendMessage(): Promise<boolean> {
    if (this.sending) {
      return false;
    }
    if (this.activeConversation === undefined && this.pendingRecipientId.trim().length === 0) {
      this.errorMessage = '缺少收件人或会话信息，无法发送私信。';
      return false;
    }
    if (this.activeConversation !== undefined && !this.activeConversation.canSend) {
      this.errorMessage = describeSendRefusal(this.activeConversation.sendRefusal);
      return false;
    }
    let rawText = this.composerText;
    if (this.quotedMessage !== undefined && this.quotedMessage.text !== undefined && this.quotedMessage.text.length > 0) {
      const plainQuote = this.stripExistingQuotePrefix(this.quotedMessage.text).trim();
      if (plainQuote.length > 0) {
        const quoteSnippet = Array.from(plainQuote).slice(0, 40).join('');
        rawText = `「${quoteSnippet}」\n${rawText}`;
      }
    }
    const check = validateDirectMessageBody(rawText);
    if (!check.valid) {
      this.errorMessage = '消息内容为空、超长或包含不支持的控制字符。';
      return false;
    }

    const gen = this.openGeneration;
    const targetConvId = this.activeConversation?.id;
    const targetRecipientId = this.pendingRecipientId;
    this.sending = true;
    this.errorMessage = '';
    try {
      const res = await this.client.sendDirectMessage({
        conversationId: targetConvId,
        recipientId: targetConvId === undefined ? targetRecipientId : undefined,
        text: check.normalized,
        requestId: generateRequestUuid()
      });
      if (!res.ok || res.data === undefined) {
        if (gen === this.openGeneration) {
          this.errorMessage = res.errorMessage ?? '私信发送失败，请重试。';
        }
        return false;
      }

      this.updateConversationPreview(res.data);

      const stillSameTarget = gen === this.openGeneration && (
        targetConvId !== undefined
          ? this.activeConversation?.id === targetConvId
          : this.pendingRecipientId === targetRecipientId
      );
      if (stillSameTarget) {
        const nextMsgs = this.messages.slice();
        nextMsgs.push(res.data);
        this.messages = nextMsgs;
        this.composerText = '';
        this.quotedMessage = undefined;
        if (targetConvId === undefined) {
          await this.openConversation(res.data.conversationId);
        }
      }
      return true;
    } finally {
      this.sending = false;
    }
  }

  async toggleMute(conversationId: string, currentlyMuted: boolean): Promise<boolean> {
    const res = currentlyMuted
      ? await this.client.unmuteDirectConversation(conversationId, generateRequestUuid())
      : await this.client.muteDirectConversation(conversationId, generateRequestUuid());
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '免打扰设置失败。';
      return false;
    }
    this.replaceConversationInList(res.data);
    if (this.activeConversation?.id === conversationId) {
      this.activeConversation = res.data;
    }
    this.statusMessage = res.data.muted ? '已设为免打扰。' : '已恢复消息提醒。';
    return true;
  }

  async toggleHide(conversationId: string, currentlyHidden: boolean): Promise<boolean> {
    const res = currentlyHidden
      ? await this.client.unhideDirectConversation(conversationId, generateRequestUuid())
      : await this.client.hideDirectConversation(conversationId, generateRequestUuid());
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '隐藏会话操作失败。';
      return false;
    }
    if (res.data.hidden) {
      this.conversations = this.conversations.filter((c: DirectConversation) => c.id !== conversationId);
      if (this.activeConversation?.id === conversationId) {
        this.closeConversation();
      }
      this.statusMessage = '已隐藏此会话。';
    } else {
      this.replaceConversationInList(res.data);
      if (this.activeConversation?.id === conversationId) {
        this.activeConversation = res.data;
      }
      this.statusMessage = '已取消隐藏。';
    }
    return true;
  }

  private updateConversationPreview(sent: DirectMessageItem): void {
    const next: DirectConversation[] = [];
    let matched: DirectConversation | undefined = undefined;
    for (let i = 0; i < this.conversations.length; i++) {
      const c = this.conversations[i];
      if (c.id === sent.conversationId) {
        const preview: DirectLastMessage = {
          senderId: sent.senderId,
          sequence: sent.sequence,
          text: sent.text,
          removed: sent.removed,
          createdAt: sent.createdAt
        };
        matched = {
          id: c.id,
          state: c.state,
          canSend: c.canSend,
          sendRefusal: c.sendRefusal,
          hidden: c.hidden,
          muted: c.muted,
          readSequence: Math.max(c.readSequence, sent.sequence),
          unreadCount: c.unreadCount,
          createdAt: c.createdAt,
          participant: c.participant,
          lastMessage: preview
        };
      } else {
        next.push(c);
      }
    }
    if (matched !== undefined) {
      next.unshift(matched);
      this.conversations = next;
    }
  }

  private replaceConversationInList(updated: DirectConversation): void {
    const next: DirectConversation[] = [];
    let found = false;
    for (let i = 0; i < this.conversations.length; i++) {
      if (this.conversations[i].id === updated.id) {
        next.push(updated);
        found = true;
      } else {
        next.push(this.conversations[i]);
      }
    }
    if (!found) {
      next.unshift(updated);
    }
    this.conversations = next;
  }
}
