import {
  DirectConversation,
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
  @Trace sending: boolean = false;
  @Trace composerText: string = '';
  @Trace quotedMessage: DirectMessageItem | undefined = undefined;
  @Trace timestampsRevealed: boolean = false;

  @Trace errorMessage: string = '';
  @Trace statusMessage: string = '';

  private readonly client: CommunityInteractionClient;

  constructor(client: CommunityInteractionClient) {
    this.client = client;
  }

  async refreshUnreadCount(): Promise<number> {
    const res = await this.client.readDirectMessageUnread();
    if (res.ok && res.data !== undefined) {
      this.unreadConversations = res.data;
      return res.data;
    }
    return this.unreadConversations;
  }

  async loadConversations(reset: boolean = true): Promise<boolean> {
    this.loadingList = true;
    this.errorMessage = '';
    const res = await this.client.listDirectConversations(reset ? undefined : this.nextCursor, 20);
    this.loadingList = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '无法载入私信列表。';
      return false;
    }
    this.nextCursor = res.data.nextCursor;
    if (reset) {
      this.conversations = res.data.items.slice();
    } else {
      const merged = this.conversations.slice();
      for (let i = 0; i < res.data.items.length; i++) {
        merged.push(res.data.items[i]);
      }
      this.conversations = merged;
    }
    await this.refreshUnreadCount();
    return true;
  }

  async openConversation(conversationId: string): Promise<boolean> {
    this.loadingThread = true;
    this.errorMessage = '';
    this.quotedMessage = undefined;
    this.pendingRecipientId = '';
    const res = await this.client.readDirectConversation(conversationId, undefined, undefined, 30);
    this.loadingThread = false;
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
        if (readRes.ok && readRes.data !== undefined) {
          this.activeConversation = readRes.data;
          this.replaceConversationInList(readRes.data);
          await this.refreshUnreadCount();
        }
      }
    }
    return true;
  }

  async openConversationWithAuthor(authorId: string): Promise<void> {
    this.loadingThread = true;
    this.errorMessage = '';
    const res = await this.client.findDirectConversationWith(authorId);
    this.loadingThread = false;
    if (res.ok && res.data !== null && res.data !== undefined) {
      await this.openConversation(res.data.id);
      return;
    }
    this.activeConversation = undefined;
    this.messages = [];
    this.pendingRecipientId = authorId;
  }

  closeConversation(): void {
    this.activeConversation = undefined;
    this.pendingRecipientId = '';
    this.messages = [];
    this.quotedMessage = undefined;
    this.timestampsRevealed = false;
  }

  setQuotedMessage(msg: DirectMessageItem | undefined): void {
    this.quotedMessage = msg;
  }

  setTimestampsRevealed(revealed: boolean): void {
    this.timestampsRevealed = revealed;
  }

  async sendMessage(): Promise<boolean> {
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
      const quoteSnippet = this.quotedMessage.text.slice(0, 40);
      rawText = `「${quoteSnippet}」\n${rawText}`;
    }
    const check = validateDirectMessageBody(rawText);
    if (!check.valid) {
      this.errorMessage = '消息内容为空、超长或包含不支持的控制字符。';
      return false;
    }

    this.sending = true;
    this.errorMessage = '';
    const res = await this.client.sendDirectMessage({
      conversationId: this.activeConversation?.id,
      recipientId: this.activeConversation === undefined ? this.pendingRecipientId : undefined,
      text: check.normalized,
      requestId: generateRequestUuid()
    });
    this.sending = false;
    if (!res.ok || res.data === undefined) {
      this.errorMessage = res.errorMessage ?? '私信发送失败，请重试。';
      return false;
    }

    const nextMsgs = this.messages.slice();
    nextMsgs.push(res.data);
    this.messages = nextMsgs;
    this.composerText = '';
    this.quotedMessage = undefined;
    if (this.activeConversation === undefined) {
      await this.openConversation(res.data.conversationId);
    }
    return true;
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
    this.replaceConversationInList(res.data);
    if (this.activeConversation?.id === conversationId) {
      this.activeConversation = res.data;
    }
    this.statusMessage = res.data.hidden ? '已隐藏此会话。' : '已取消隐藏。';
    return true;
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
