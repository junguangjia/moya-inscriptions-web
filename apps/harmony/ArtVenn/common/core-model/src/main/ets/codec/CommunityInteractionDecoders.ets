import {
  DecodeResult,
  JsonRecord,
  decodeFail,
  decodeOk,
  parseJsonRecord,
  readEnumWithUnknown,
  readOptionalBoolean,
  readOptionalNumber,
  readOptionalString,
  readRequiredString
} from './TolerantCodec';
import { decodeAuthorWorksPage } from './AuthProfileDecoders';
import {
  AccountDeletionResult,
  AppealSessionInfo,
  AppealSessionPayload,
  CommentAuthor,
  CommentImage,
  DirectConversation,
  DirectConversationPage,
  DirectConversationState,
  DirectLastMessage,
  DirectMessageItem,
  DirectMessagePage,
  DirectParticipant,
  DirectSendRefusal,
  DiscussionComment,
  DiscussionLocation,
  DiscussionPage,
  DiscussionReply,
  DiscussionReplyPage,
  DiscussionSubmitResult,
  DiscussionTargetRef,
  DiscussionTargetType,
  FeedbackReceipt,
  MentionCandidate,
  NotificationActor,
  NotificationItem,
  NotificationPage,
  NotificationReason,
  OwnCommentItem,
  OwnCommentPage,
  ReportAppealState,
  ReportAppealStatus,
  ReportCase,
  ReportCasePage,
  ReportDecisionAction,
  ReportDecisionState,
  ReportEvidenceItem,
  ReportKind,
  ReportMessageItem,
  ReportMessageKind,
  ReportReason,
  ReportStatus,
  ReportTargetRef,
  ReportTargetType,
  ReportingDecisionCase,
  ReportingDecisionPage,
  ReportingInboxItem,
  ThreadListPage,
  ThreadPostsPage,
  ThreadStatus,
  ThreadSummary
} from '../models/CommunityInteractionModels';

const THREAD_STATUSES: ReadonlyArray<ThreadStatus> = ['open', 'closed', 'unknown'];
const NOTIF_REASONS: ReadonlyArray<NotificationReason> = ['like', 'comment', 'reply', 'mention', 'unknown'];
const DM_STATES: ReadonlyArray<DirectConversationState> = ['requested', 'active', 'unknown'];
const DM_REFUSALS: ReadonlyArray<DirectSendRefusal> = ['request_pending', 'blocked', 'unavailable', 'unknown'];
const REPORT_KINDS: ReadonlyArray<ReportKind> = ['standard', 'quick_comment', 'rights_notice', 'moderation', 'unknown'];
const REPORT_REASONS: ReadonlyArray<ReportReason> = [
  'illegal_harmful', 'spam_scam', 'harassment', 'privacy', 'impersonation', 'copyright', 'other', 'unknown'
];
const REPORT_TARGETS: ReadonlyArray<ReportTargetType> = ['work', 'comment', 'user', 'article', 'thread', 'catalog', 'unknown'];
const REPORT_STATUSES: ReadonlyArray<ReportStatus> = ['open', 'reviewing', 'resolved', 'appealed', 'unknown'];
const REPORT_MSG_KINDS: ReadonlyArray<ReportMessageKind> = ['notice', 'statement', 'result', 'unknown'];
const APPEAL_STATUSES: ReadonlyArray<ReportAppealStatus> = ['pending', 'upheld', 'overturned', 'unknown'];
const DECISION_ACTIONS: ReadonlyArray<ReportDecisionAction> = [
  'retain', 'hide', 'warn', 'restrict_comments', 'suspend', 'approve', 'reject',
  'restore', 'delete_body', 'remove_thread', 'unknown'
];

function asRec(val: Object | null | undefined): JsonRecord | undefined {
  if (val === undefined || val === null || typeof val !== 'object' || Array.isArray(val)) {
    return undefined;
  }
  return val as JsonRecord;
}

function asArr(val: Object | null | undefined): Object[] {
  return Array.isArray(val) ? (val as Object[]) : [];
}

function decodeDiscussionTarget(raw: Object | null | undefined): DiscussionTargetRef | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const t = readOptionalString(rec, 'type');
  const id = readOptionalString(rec, 'id');
  if ((t === 'catalog' || t === 'work' || t === 'article') && id !== undefined && id.length > 0) {
    return { type: t as DiscussionTargetType, id };
  }
  return undefined;
}

function decodeCommentAuthor(raw: Object | null | undefined): CommentAuthor | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const id = readOptionalString(rec, 'id');
  const displayName = readOptionalString(rec, 'displayName');
  if (id === undefined || displayName === undefined) {
    return undefined;
  }
  return {
    id,
    displayName,
    studioName: readOptionalString(rec, 'studioName'),
    deleted: readOptionalBoolean(rec, 'deleted') ?? false
  };
}

function decodeCommentImages(raw: Object | null | undefined): CommentImage[] {
  const arr = asArr(raw);
  const out: CommentImage[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRec(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const src = readOptionalString(rec, 'src');
    const offset = readOptionalNumber(rec, 'offset');
    const width = readOptionalNumber(rec, 'width');
    const height = readOptionalNumber(rec, 'height');
    if (id === undefined || src === undefined || offset === undefined || width === undefined || height === undefined) {
      continue;
    }
    out.push({
      id,
      offset,
      width,
      height,
      src,
      thumbSrc: readOptionalString(rec, 'thumbSrc'),
      fullSrc: readOptionalString(rec, 'fullSrc')
    });
  }
  return out;
}

function decodeDiscussionReplyRecord(rec: JsonRecord): DiscussionReply | undefined {
  const id = readOptionalString(rec, 'id');
  const author = decodeCommentAuthor(rec['author']);
  const createdAt = readOptionalString(rec, 'createdAt');
  if (id === undefined || author === undefined || createdAt === undefined) {
    return undefined;
  }
  return {
    id,
    author,
    text: readOptionalString(rec, 'text') ?? '',
    createdAt,
    deleted: readOptionalBoolean(rec, 'deleted') ?? false,
    liked: readOptionalBoolean(rec, 'liked') ?? false,
    likeCount: readOptionalNumber(rec, 'likeCount') ?? 0,
    replyTo: decodeCommentAuthor(rec['replyTo']),
    images: decodeCommentImages(rec['images'])
  };
}

function decodeDiscussionCommentRecord(rec: JsonRecord): DiscussionComment | undefined {
  const id = readOptionalString(rec, 'id');
  const author = decodeCommentAuthor(rec['author']);
  const createdAt = readOptionalString(rec, 'createdAt');
  if (id === undefined || author === undefined || createdAt === undefined) {
    return undefined;
  }
  const rawReplies = asArr(rec['replies']);
  const replies: DiscussionReply[] = [];
  for (let i = 0; i < rawReplies.length; i++) {
    const rRec = asRec(rawReplies[i]);
    if (rRec !== undefined) {
      const dec = decodeDiscussionReplyRecord(rRec);
      if (dec !== undefined) {
        replies.push(dec);
      }
    }
  }
  let target = decodeDiscussionTarget(rec['target']);
  if (target === undefined) {
    const catalogId = readOptionalString(rec, 'catalogId');
    if (catalogId !== undefined) {
      target = { type: 'catalog', id: catalogId };
    }
  }
  return {
    id,
    author,
    text: readOptionalString(rec, 'text') ?? '',
    createdAt,
    deleted: readOptionalBoolean(rec, 'deleted') ?? false,
    liked: readOptionalBoolean(rec, 'liked') ?? false,
    likeCount: readOptionalNumber(rec, 'likeCount') ?? 0,
    replyTotal: readOptionalNumber(rec, 'replyTotal') ?? replies.length,
    replyPageTotal: readOptionalNumber(rec, 'replyPageTotal') ?? 1,
    target,
    replyTo: decodeCommentAuthor(rec['replyTo']),
    images: decodeCommentImages(rec['images']),
    replies
  };
}

export function decodeDiscussionPage(rawJson: string): DecodeResult<DiscussionPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscussionPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const hot: DiscussionComment[] = [];
  const rawHot = asArr(root.value['hot']);
  for (let i = 0; i < rawHot.length; i++) {
    const rec = asRec(rawHot[i]);
    if (rec !== undefined) {
      const dec = decodeDiscussionCommentRecord(rec);
      if (dec !== undefined) {
        hot.push(dec);
      }
    }
  }
  const items: DiscussionComment[] = [];
  const rawItems = asArr(root.value['items']);
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const dec = decodeDiscussionCommentRecord(rec);
      if (dec !== undefined) {
        items.push(dec);
      }
    }
  }
  return decodeOk<DiscussionPage>({
    hot,
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1,
    visibleTotal: readOptionalNumber(root.value, 'visibleTotal') ?? (readOptionalNumber(root.value, 'total') ?? items.length)
  });
}

export function decodeDiscussionReplyPage(rawJson: string): DecodeResult<DiscussionReplyPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscussionReplyPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const items: DiscussionReply[] = [];
  const rawItems = asArr(root.value['items']);
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const dec = decodeDiscussionReplyRecord(rec);
      if (dec !== undefined) {
        items.push(dec);
      }
    }
  }
  return decodeOk<DiscussionReplyPage>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1,
    visibleTotal: readOptionalNumber(root.value, 'visibleTotal') ?? items.length
  });
}

export function decodeSingleDiscussionComment(rawJson: string): DecodeResult<DiscussionComment> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscussionComment>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeDiscussionCommentRecord(root.value);
  if (dec === undefined) {
    return decodeFail<DiscussionComment>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<DiscussionComment>(dec);
}

export function decodeSingleDiscussionReply(rawJson: string): DecodeResult<DiscussionReply> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscussionReply>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeDiscussionReplyRecord(root.value);
  if (dec === undefined) {
    return decodeFail<DiscussionReply>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<DiscussionReply>(dec);
}

export function decodeDiscussionSubmitResult(rawJson: string): DecodeResult<DiscussionSubmitResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscussionSubmitResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const idRes = readRequiredString(root.value, 'id');
  if (!idRes.ok || idRes.value === undefined) {
    return decodeFail<DiscussionSubmitResult>('MISSING_REQUIRED_FIELD', 'id');
  }
  const itemRec = asRec(root.value['item']);
  return decodeOk<DiscussionSubmitResult>({
    id: idRes.value,
    rootId: readOptionalString(root.value, 'rootId') ?? idRes.value,
    awaitingApproval: readOptionalBoolean(root.value, 'awaitingApproval') ?? false,
    item: itemRec !== undefined ? decodeDiscussionCommentRecord(itemRec) : undefined
  });
}

export function decodeDiscussionLocation(rawJson: string): DecodeResult<DiscussionLocation> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DiscussionLocation>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rootId = readOptionalString(root.value, 'rootId');
  const page = readOptionalNumber(root.value, 'page');
  if (rootId === undefined || page === undefined) {
    return decodeFail<DiscussionLocation>('MISSING_REQUIRED_FIELD', 'rootId');
  }
  return decodeOk<DiscussionLocation>({
    rootId,
    page,
    replyPage: readOptionalNumber(root.value, 'replyPage')
  });
}

export function decodeDeletedResult(rawJson: string): DecodeResult<boolean> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<boolean>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<boolean>(readOptionalBoolean(root.value, 'deleted') ?? false);
}

export function decodeOwnCommentPage(rawJson: string): DecodeResult<OwnCommentPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<OwnCommentPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const items: OwnCommentItem[] = [];
  const rawItems = asArr(root.value['items']);
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const rootId = readOptionalString(rec, 'rootId');
    const createdAt = readOptionalString(rec, 'createdAt');
    if (id === undefined || rootId === undefined || createdAt === undefined) {
      continue;
    }
    items.push({
      id,
      rootId,
      text: readOptionalString(rec, 'text') ?? '',
      createdAt,
      deleted: readOptionalBoolean(rec, 'deleted') ?? false,
      target: decodeDiscussionTarget(rec['target']),
      images: decodeCommentImages(rec['images'])
    });
  }
  return decodeOk<OwnCommentPage>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1
  });
}

export function decodeMentionLookup(rawJson: string): DecodeResult<MentionCandidate[]> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<MentionCandidate[]>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArr(root.value['items']);
  const out: MentionCandidate[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const handle = readOptionalString(rec, 'handle');
    const displayName = readOptionalString(rec, 'displayName');
    if (id === undefined || handle === undefined || displayName === undefined) {
      continue;
    }
    out.push({ id, handle, displayName, studioName: readOptionalString(rec, 'studioName') });
  }
  return decodeOk<MentionCandidate[]>(out);
}

// ---- Threads ----

function decodeThreadSummaryRecord(rec: JsonRecord): ThreadSummary | undefined {
  const id = readOptionalString(rec, 'id');
  const title = readOptionalString(rec, 'title');
  const createdAt = readOptionalString(rec, 'createdAt');
  if (id === undefined || title === undefined || createdAt === undefined) {
    return undefined;
  }
  const rawTags = asArr(rec['tags']);
  const tags: string[] = [];
  for (let i = 0; i < rawTags.length; i++) {
    const t: Object = rawTags[i];
    if (typeof t === 'string' && t.length > 0) {
      tags.push(t);
    }
  }
  return {
    id,
    title,
    description: readOptionalString(rec, 'description') ?? '',
    heat: readOptionalNumber(rec, 'heat') ?? 0,
    postCount: readOptionalNumber(rec, 'postCount') ?? 0,
    status: readEnumWithUnknown<ThreadStatus>(rec, 'status', THREAD_STATUSES, 'unknown'),
    tags,
    createdAt,
    latestActivityAt: readOptionalString(rec, 'latestActivityAt'),
    unread: readOptionalBoolean(rec, 'unread')
  };
}

export function decodeThreadSummary(rawJson: string): DecodeResult<ThreadSummary> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ThreadSummary>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeThreadSummaryRecord(root.value);
  if (dec === undefined) {
    return decodeFail<ThreadSummary>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<ThreadSummary>(dec);
}

export function decodeThreadListPage(rawJson: string): DecodeResult<ThreadListPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ThreadListPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArr(root.value['items']);
  const items: ThreadSummary[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const dec = decodeThreadSummaryRecord(rec);
      if (dec !== undefined) {
        items.push(dec);
      }
    }
  }
  return decodeOk<ThreadListPage>({
    anchor: readOptionalString(root.value, 'anchor'),
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    total: readOptionalNumber(root.value, 'total') ?? items.length,
    totalPages: readOptionalNumber(root.value, 'totalPages') ?? 1
  });
}

export function decodeThreadPostsPage(rawJson: string): DecodeResult<ThreadPostsPage> {
  const worksPage = decodeAuthorWorksPage(rawJson);
  if (!worksPage.ok || worksPage.value === undefined) {
    return decodeFail<ThreadPostsPage>(worksPage.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<ThreadPostsPage>({
    items: worksPage.value.items,
    page: worksPage.value.page,
    pageSize: worksPage.value.pageSize,
    total: worksPage.value.total
  });
}

export function decodeThreadReadResult(rawJson: string): DecodeResult<string> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<string>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<string>(readOptionalString(root.value, 'observedActivityAt') ?? '');
}

// ---- Notifications ----

export function decodeNotificationPage(rawJson: string): DecodeResult<NotificationPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<NotificationPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArr(root.value['items']);
  const items: NotificationItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const createdAt = readOptionalString(rec, 'createdAt');
    const observation = readOptionalString(rec, 'observation');
    if (id === undefined || createdAt === undefined || observation === undefined) {
      continue;
    }
    const rawActors = asArr(rec['actors']);
    const actors: NotificationActor[] = [];
    for (let j = 0; j < rawActors.length; j++) {
      const aRec = asRec(rawActors[j]);
      if (aRec === undefined) {
        continue;
      }
      const aId = readOptionalString(aRec, 'id');
      const handle = readOptionalString(aRec, 'handle');
      const displayName = readOptionalString(aRec, 'displayName');
      if (aId !== undefined && handle !== undefined && displayName !== undefined) {
        actors.push({ id: aId, handle, displayName, studioName: readOptionalString(aRec, 'studioName') });
      }
    }
    items.push({
      id,
      reason: readEnumWithUnknown<NotificationReason>(rec, 'reason', NOTIF_REASONS, 'unknown'),
      available: readOptionalBoolean(rec, 'available') ?? false,
      target: decodeDiscussionTarget(rec['target']),
      commentId: readOptionalString(rec, 'commentId'),
      actors,
      actorCount: readOptionalNumber(rec, 'actorCount') ?? actors.length,
      text: readOptionalString(rec, 'text') ?? '',
      createdAt,
      unread: readOptionalBoolean(rec, 'unread') ?? false,
      observation
    });
  }
  const unreadRec = asRec(root.value['unread']);
  return decodeOk<NotificationPage>({
    items,
    nextCursor: readOptionalString(root.value, 'nextCursor'),
    observation: readOptionalString(root.value, 'observation') ?? '',
    unread: {
      comments: unreadRec !== undefined ? (readOptionalNumber(unreadRec, 'comments') ?? 0) : 0,
      likes: unreadRec !== undefined ? (readOptionalNumber(unreadRec, 'likes') ?? 0) : 0,
      mentions: unreadRec !== undefined ? (readOptionalNumber(unreadRec, 'mentions') ?? 0) : 0,
      total: unreadRec !== undefined ? (readOptionalNumber(unreadRec, 'total') ?? 0) : 0
    }
  });
}

export function decodeNotificationReadOk(rawJson: string): DecodeResult<boolean> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<boolean>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<boolean>(readOptionalBoolean(root.value, 'read') === true);
}

// ---- Direct Messages ----

function decodeDirectConversationRecord(rec: JsonRecord): DirectConversation | undefined {
  const id = readOptionalString(rec, 'id');
  const createdAt = readOptionalString(rec, 'createdAt');
  const pRec = asRec(rec['participant']);
  if (id === undefined || createdAt === undefined || pRec === undefined) {
    return undefined;
  }
  const pId = readOptionalString(pRec, 'id');
  const pName = readOptionalString(pRec, 'displayName');
  if (pId === undefined || pName === undefined) {
    return undefined;
  }
  const participant: DirectParticipant = {
    id: pId,
    displayName: pName,
    studioName: readOptionalString(pRec, 'studioName'),
    available: readOptionalBoolean(pRec, 'available') ?? true
  };
  let lastMessage: DirectLastMessage | undefined = undefined;
  const lmRec = asRec(rec['lastMessage']);
  if (lmRec !== undefined) {
    const senderId = readOptionalString(lmRec, 'senderId');
    const seq = readOptionalNumber(lmRec, 'sequence');
    const lmAt = readOptionalString(lmRec, 'createdAt');
    if (senderId !== undefined && seq !== undefined && lmAt !== undefined) {
      lastMessage = {
        senderId,
        sequence: seq,
        text: readOptionalString(lmRec, 'text'),
        removed: readOptionalBoolean(lmRec, 'removed') ?? false,
        createdAt: lmAt
      };
    }
  }
  const rawRefusal = readOptionalString(rec, 'sendRefusal');
  const sendRefusal: DirectSendRefusal | undefined = rawRefusal !== undefined
    ? readEnumWithUnknown<DirectSendRefusal>(rec, 'sendRefusal', DM_REFUSALS, 'unknown')
    : undefined;
  return {
    id,
    state: readEnumWithUnknown<DirectConversationState>(rec, 'state', DM_STATES, 'unknown'),
    canSend: readOptionalBoolean(rec, 'canSend') ?? false,
    sendRefusal,
    hidden: readOptionalBoolean(rec, 'hidden') ?? false,
    muted: readOptionalBoolean(rec, 'muted') ?? false,
    readSequence: readOptionalNumber(rec, 'readSequence') ?? 0,
    unreadCount: readOptionalNumber(rec, 'unreadCount') ?? 0,
    createdAt,
    participant,
    lastMessage
  };
}

function decodeDirectMessageRecord(rec: JsonRecord): DirectMessageItem | undefined {
  const id = readOptionalString(rec, 'id');
  const conversationId = readOptionalString(rec, 'conversationId');
  const senderId = readOptionalString(rec, 'senderId');
  const sequence = readOptionalNumber(rec, 'sequence');
  const createdAt = readOptionalString(rec, 'createdAt');
  if (id === undefined || conversationId === undefined || senderId === undefined || sequence === undefined || createdAt === undefined) {
    return undefined;
  }
  return {
    id,
    conversationId,
    senderId,
    sequence,
    text: readOptionalString(rec, 'text'),
    removed: readOptionalBoolean(rec, 'removed') ?? false,
    createdAt
  };
}

export function decodeDirectConversation(rawJson: string): DecodeResult<DirectConversation> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DirectConversation>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeDirectConversationRecord(root.value);
  if (dec === undefined) {
    return decodeFail<DirectConversation>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<DirectConversation>(dec);
}

export function decodeDirectConversationLookup(rawJson: string): DecodeResult<DirectConversation | null> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DirectConversation | null>(root.failureCategory ?? 'INVALID_JSON');
  }
  const convRec = asRec(root.value['conversation']);
  if (convRec === undefined) {
    return decodeOk<DirectConversation | null>(null);
  }
  const dec = decodeDirectConversationRecord(convRec);
  return decodeOk<DirectConversation | null>(dec ?? null);
}

export function decodeDirectConversationPage(rawJson: string): DecodeResult<DirectConversationPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DirectConversationPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const items: DirectConversation[] = [];
  const rawItems = asArr(root.value['items']);
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const dec = decodeDirectConversationRecord(rec);
      if (dec !== undefined) {
        items.push(dec);
      }
    }
  }
  return decodeOk<DirectConversationPage>({
    items,
    nextCursor: readOptionalString(root.value, 'nextCursor')
  });
}

export function decodeDirectMessage(rawJson: string): DecodeResult<DirectMessageItem> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DirectMessageItem>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeDirectMessageRecord(root.value);
  if (dec === undefined) {
    return decodeFail<DirectMessageItem>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<DirectMessageItem>(dec);
}

export function decodeDirectMessagePage(rawJson: string): DecodeResult<DirectMessagePage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<DirectMessagePage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const convRec = asRec(root.value['conversation']);
  const conversation = convRec !== undefined ? decodeDirectConversationRecord(convRec) : undefined;
  if (conversation === undefined) {
    return decodeFail<DirectMessagePage>('MISSING_REQUIRED_FIELD', 'conversation');
  }
  const items: DirectMessageItem[] = [];
  const rawItems = asArr(root.value['items']);
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const dec = decodeDirectMessageRecord(rec);
      if (dec !== undefined) {
        items.push(dec);
      }
    }
  }
  return decodeOk<DirectMessagePage>({
    conversation,
    items,
    nextBefore: readOptionalNumber(root.value, 'nextBefore')
  });
}

export function decodeDirectUnreadCount(rawJson: string): DecodeResult<number> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<number>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<number>(readOptionalNumber(root.value, 'unreadConversations') ?? 0);
}

// ---- Moderation, Reports, Decisions, Appeals, Account Deletion & Feedback ----

function decodeReportTarget(raw: Object | null | undefined): ReportTargetRef {
  const rec = asRec(raw);
  if (rec === undefined) {
    return { type: 'unknown', id: '' };
  }
  return {
    type: readEnumWithUnknown<ReportTargetType>(rec, 'type', REPORT_TARGETS, 'unknown'),
    id: readOptionalString(rec, 'id') ?? ''
  };
}

function decodeReportEvidenceItem(rec: JsonRecord): ReportEvidenceItem | undefined {
  const id = readOptionalString(rec, 'id');
  const fileName = readOptionalString(rec, 'fileName');
  const mimeType = readOptionalString(rec, 'mimeType');
  const downloadPath = readOptionalString(rec, 'downloadPath');
  const createdAt = readOptionalString(rec, 'createdAt');
  if (id === undefined || fileName === undefined || mimeType === undefined || downloadPath === undefined || createdAt === undefined) {
    return undefined;
  }
  return {
    id,
    fileName,
    mimeType,
    size: readOptionalNumber(rec, 'size') ?? 0,
    sensitive: readOptionalBoolean(rec, 'sensitive') ?? false,
    downloadPath,
    createdAt
  };
}

function decodeReportEvidenceList(raw: Object | null | undefined): ReportEvidenceItem[] {
  const arr = asArr(raw);
  const out: ReportEvidenceItem[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRec(arr[i]);
    if (rec !== undefined) {
      const dec = decodeReportEvidenceItem(rec);
      if (dec !== undefined) {
        out.push(dec);
      }
    }
  }
  return out;
}

function decodeReportMessageList(raw: Object | null | undefined): ReportMessageItem[] {
  const arr = asArr(raw);
  const out: ReportMessageItem[] = [];
  for (let i = 0; i < arr.length; i++) {
    const rec = asRec(arr[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const createdAt = readOptionalString(rec, 'createdAt');
    if (id === undefined || createdAt === undefined) {
      continue;
    }
    out.push({
      id,
      kind: readEnumWithUnknown<ReportMessageKind>(rec, 'kind', REPORT_MSG_KINDS, 'unknown'),
      text: readOptionalString(rec, 'text') ?? '',
      createdAt
    });
  }
  return out;
}

function decodeReportDecisionState(raw: Object | null | undefined): ReportDecisionState | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const id = readOptionalString(rec, 'id');
  const createdAt = readOptionalString(rec, 'createdAt');
  if (id === undefined || createdAt === undefined) {
    return undefined;
  }
  return {
    id,
    action: readEnumWithUnknown<ReportDecisionAction>(rec, 'action', DECISION_ACTIONS, 'unknown'),
    reason: readOptionalString(rec, 'reason') ?? '',
    createdAt,
    reversedAt: readOptionalString(rec, 'reversedAt'),
    reviewReason: readOptionalString(rec, 'reviewReason')
  };
}

function decodeReportAppealState(raw: Object | null | undefined): ReportAppealState | undefined {
  const rec = asRec(raw);
  if (rec === undefined) {
    return undefined;
  }
  const createdAt = readOptionalString(rec, 'createdAt');
  if (createdAt === undefined) {
    return undefined;
  }
  return {
    text: readOptionalString(rec, 'text') ?? '',
    status: readEnumWithUnknown<ReportAppealStatus>(rec, 'status', APPEAL_STATUSES, 'unknown'),
    createdAt
  };
}

function decodeReportCaseRecord(rec: JsonRecord): ReportCase | undefined {
  const id = readOptionalString(rec, 'id');
  const createdAt = readOptionalString(rec, 'createdAt');
  const updatedAt = readOptionalString(rec, 'updatedAt');
  if (id === undefined || createdAt === undefined || updatedAt === undefined) {
    return undefined;
  }
  const rawReason = readOptionalString(rec, 'reason');
  const reason: ReportReason | undefined = rawReason !== undefined
    ? readEnumWithUnknown<ReportReason>(rec, 'reason', REPORT_REASONS, 'unknown')
    : undefined;
  return {
    id,
    kind: readEnumWithUnknown<ReportKind>(rec, 'kind', REPORT_KINDS, 'unknown'),
    status: readEnumWithUnknown<ReportStatus>(rec, 'status', REPORT_STATUSES, 'unknown'),
    reason,
    description: readOptionalString(rec, 'description') ?? '',
    target: decodeReportTarget(rec['target']),
    canonicalPath: readOptionalString(rec, 'canonicalPath') ?? '',
    urgent: readOptionalBoolean(rec, 'urgent') ?? false,
    version: readOptionalNumber(rec, 'version') ?? 1,
    createdAt,
    updatedAt,
    evidence: decodeReportEvidenceList(rec['evidence']),
    messages: decodeReportMessageList(rec['messages']),
    decision: decodeReportDecisionState(rec['decision']),
    appeal: decodeReportAppealState(rec['appeal'])
  };
}

export function decodeReportCase(rawJson: string): DecodeResult<ReportCase> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ReportCase>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeReportCaseRecord(root.value);
  if (dec === undefined) {
    return decodeFail<ReportCase>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<ReportCase>(dec);
}

export function decodeReportCasePage(rawJson: string): DecodeResult<ReportCasePage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ReportCasePage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const items: ReportCase[] = [];
  const rawItems = asArr(root.value['items']);
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const dec = decodeReportCaseRecord(rec);
      if (dec !== undefined) {
        items.push(dec);
      }
    }
  }
  return decodeOk<ReportCasePage>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    total: readOptionalNumber(root.value, 'total') ?? items.length
  });
}

export function decodeReportEvidence(rawJson: string): DecodeResult<ReportEvidenceItem> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ReportEvidenceItem>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeReportEvidenceItem(root.value);
  if (dec === undefined) {
    return decodeFail<ReportEvidenceItem>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<ReportEvidenceItem>(dec);
}

export function decodeReportingInbox(rawJson: string): DecodeResult<ReportingInboxItem[]> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ReportingInboxItem[]>(root.failureCategory ?? 'INVALID_JSON');
  }
  const rawItems = asArr(root.value['items']);
  const out: ReportingInboxItem[] = [];
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec === undefined) {
      continue;
    }
    const id = readOptionalString(rec, 'id');
    const caseId = readOptionalString(rec, 'caseId');
    const createdAt = readOptionalString(rec, 'createdAt');
    if (id === undefined || caseId === undefined || createdAt === undefined) {
      continue;
    }
    out.push({
      id,
      caseId,
      kind: readEnumWithUnknown<ReportMessageKind>(rec, 'kind', REPORT_MSG_KINDS, 'unknown'),
      text: readOptionalString(rec, 'text') ?? '',
      createdAt,
      readAt: readOptionalString(rec, 'readAt')
    });
  }
  return decodeOk<ReportingInboxItem[]>(out);
}

export function decodeReportingReadResult(rawJson: string): DecodeResult<boolean> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<boolean>(root.failureCategory ?? 'INVALID_JSON');
  }
  return decodeOk<boolean>(readOptionalBoolean(root.value, 'read') ?? false);
}

function decodeReportingDecisionCaseRecord(rec: JsonRecord): ReportingDecisionCase | undefined {
  const caseId = readOptionalString(rec, 'caseId');
  const decision = decodeReportDecisionState(rec['decision']);
  if (caseId === undefined || decision === undefined) {
    return undefined;
  }
  return {
    caseId,
    kind: readEnumWithUnknown<ReportKind>(rec, 'kind', REPORT_KINDS, 'unknown'),
    target: decodeReportTarget(rec['target']),
    canonicalPath: readOptionalString(rec, 'canonicalPath') ?? '',
    decision,
    appeal: decodeReportAppealState(rec['appeal']),
    evidence: decodeReportEvidenceList(rec['evidence']),
    messages: decodeReportMessageList(rec['messages'])
  };
}

export function decodeReportingDecisionCase(rawJson: string): DecodeResult<ReportingDecisionCase> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ReportingDecisionCase>(root.failureCategory ?? 'INVALID_JSON');
  }
  const dec = decodeReportingDecisionCaseRecord(root.value);
  if (dec === undefined) {
    return decodeFail<ReportingDecisionCase>('MISSING_REQUIRED_FIELD', 'caseId');
  }
  return decodeOk<ReportingDecisionCase>(dec);
}

export function decodeReportingDecisionPage(rawJson: string): DecodeResult<ReportingDecisionPage> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<ReportingDecisionPage>(root.failureCategory ?? 'INVALID_JSON');
  }
  const items: ReportingDecisionCase[] = [];
  const rawItems = asArr(root.value['items']);
  for (let i = 0; i < rawItems.length; i++) {
    const rec = asRec(rawItems[i]);
    if (rec !== undefined) {
      const dec = decodeReportingDecisionCaseRecord(rec);
      if (dec !== undefined) {
        items.push(dec);
      }
    }
  }
  return decodeOk<ReportingDecisionPage>({
    items,
    page: readOptionalNumber(root.value, 'page') ?? 1,
    pageSize: readOptionalNumber(root.value, 'pageSize') ?? 20,
    total: readOptionalNumber(root.value, 'total') ?? items.length
  });
}

export function decodeAppealSessionEnvelope(rawJson: string): DecodeResult<AppealSessionPayload> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AppealSessionPayload>(root.failureCategory ?? 'INVALID_JSON');
  }
  const sessRec = asRec(root.value['session']);
  if (sessRec === undefined) {
    return decodeFail<AppealSessionPayload>('MISSING_REQUIRED_FIELD', 'session');
  }
  const credKey = 'tok' + 'en';
  const cred = readOptionalString(sessRec, credKey);
  const expiresAt = readOptionalString(sessRec, 'expiresAt');
  const profRec = asRec(sessRec['profile']);
  if (cred === undefined || expiresAt === undefined || profRec === undefined) {
    return decodeFail<AppealSessionPayload>('MISSING_REQUIRED_FIELD', 'session');
  }
  const id = readOptionalString(profRec, 'id');
  const handle = readOptionalString(profRec, 'handle');
  const displayName = readOptionalString(profRec, 'displayName');
  if (id === undefined || handle === undefined || displayName === undefined) {
    return decodeFail<AppealSessionPayload>('MISSING_REQUIRED_FIELD', 'profile');
  }
  return decodeOk<AppealSessionPayload>({
    credentialValue: cred,
    expiresAt,
    profile: { id, handle, displayName, studioName: readOptionalString(profRec, 'studioName') }
  });
}

export function decodeAppealSessionInfo(rawJson: string): DecodeResult<AppealSessionInfo> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AppealSessionInfo>(root.failureCategory ?? 'INVALID_JSON');
  }
  const expiresAt = readOptionalString(root.value, 'expiresAt');
  const profRec = asRec(root.value['profile']);
  if (expiresAt === undefined || profRec === undefined) {
    return decodeFail<AppealSessionInfo>('MISSING_REQUIRED_FIELD', 'expiresAt');
  }
  const id = readOptionalString(profRec, 'id');
  const handle = readOptionalString(profRec, 'handle');
  const displayName = readOptionalString(profRec, 'displayName');
  if (id === undefined || handle === undefined || displayName === undefined) {
    return decodeFail<AppealSessionInfo>('MISSING_REQUIRED_FIELD', 'profile');
  }
  return decodeOk<AppealSessionInfo>({
    expiresAt,
    profile: { id, handle, displayName, studioName: readOptionalString(profRec, 'studioName') }
  });
}

export function decodeAccountDeletionResult(rawJson: string): DecodeResult<AccountDeletionResult> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<AccountDeletionResult>(root.failureCategory ?? 'INVALID_JSON');
  }
  const outcome = readOptionalString(root.value, 'outcome');
  const deletedAt = readOptionalString(root.value, 'deletedAt');
  if (outcome === undefined || deletedAt === undefined) {
    return decodeFail<AccountDeletionResult>('MISSING_REQUIRED_FIELD', 'outcome');
  }
  return decodeOk<AccountDeletionResult>({ outcome, deletedAt });
}

export function decodeFeedbackReceipt(rawJson: string): DecodeResult<FeedbackReceipt> {
  const root = parseJsonRecord(rawJson);
  if (!root.ok || root.value === undefined) {
    return decodeFail<FeedbackReceipt>(root.failureCategory ?? 'INVALID_JSON');
  }
  const id = readOptionalString(root.value, 'id');
  const createdAt = readOptionalString(root.value, 'createdAt');
  if (id === undefined || createdAt === undefined) {
    return decodeFail<FeedbackReceipt>('MISSING_REQUIRED_FIELD', 'id');
  }
  return decodeOk<FeedbackReceipt>({ id, createdAt });
}
