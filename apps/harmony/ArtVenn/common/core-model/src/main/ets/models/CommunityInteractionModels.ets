import { DiscoverTargetType } from './CatalogModels';
import { AuthSessionProfile, PublishedWorkItem } from './AuthProfileModels';

/**
 * Pure ArkTS domain models for H3 (「界栏」 Vertical Colophons & Discussions,
 * Inline Images, Mentions, Threads, 4-Bucket Inbox & SSE, 1:1 Direct Messages,
 * Feedback, Reporting/Moderation, Restricted Appeals, and 6-Step Account Deletion).
 * Aligned field-for-field with `services/public-api/openapi/openapi.json`.
 */

export type DiscussionTargetType = 'catalog' | 'work' | 'article';

export interface DiscussionTargetRef {
  readonly type: DiscussionTargetType;
  readonly id: string;
}

export interface CommentAuthor {
  readonly id: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
  readonly deleted: boolean;
}

export interface CommentImage {
  readonly id: string;
  readonly offset: number;
  readonly width: number;
  readonly height: number;
  readonly src: string;
  readonly thumbSrc: string | undefined;
  readonly fullSrc: string | undefined;
}

export interface CommentImageInput {
  readonly itemId: string;
  readonly offset: number;
}

export interface CommentMentionInput {
  readonly userId: string;
  readonly handle: string;
  readonly start: number;
  readonly end: number;
}

export interface DiscussionReply {
  readonly id: string;
  readonly author: CommentAuthor;
  readonly text: string;
  readonly createdAt: string;
  readonly deleted: boolean;
  readonly liked: boolean;
  readonly likeCount: number;
  readonly replyTo: CommentAuthor | undefined;
  readonly images: ReadonlyArray<CommentImage>;
}

export interface DiscussionComment {
  readonly id: string;
  readonly author: CommentAuthor;
  readonly text: string;
  readonly createdAt: string;
  readonly deleted: boolean;
  readonly liked: boolean;
  readonly likeCount: number;
  readonly replyTotal: number;
  readonly replyPageTotal: number;
  readonly target: DiscussionTargetRef | undefined;
  readonly replyTo: CommentAuthor | undefined;
  readonly images: ReadonlyArray<CommentImage>;
  readonly replies: ReadonlyArray<DiscussionReply>;
}

export interface DiscussionPage {
  readonly hot: ReadonlyArray<DiscussionComment>;
  readonly items: ReadonlyArray<DiscussionComment>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
  readonly totalPages: number;
  readonly visibleTotal: number;
}

export interface DiscussionReplyPage {
  readonly items: ReadonlyArray<DiscussionReply>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
  readonly totalPages: number;
  readonly visibleTotal: number;
}

export interface DiscussionSubmitResult {
  readonly id: string;
  readonly rootId: string;
  readonly awaitingApproval: boolean;
  readonly item: DiscussionComment | undefined;
}

export interface DiscussionLocation {
  readonly rootId: string;
  readonly page: number;
  readonly replyPage: number | undefined;
}

export interface OwnCommentItem {
  readonly id: string;
  readonly rootId: string;
  readonly text: string;
  readonly createdAt: string;
  readonly deleted: boolean;
  readonly target: DiscussionTargetRef | undefined;
  readonly images: ReadonlyArray<CommentImage>;
}

export interface OwnCommentPage {
  readonly items: ReadonlyArray<OwnCommentItem>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
  readonly totalPages: number;
}

export interface MentionCandidate {
  readonly id: string;
  readonly handle: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
}

export interface CreateCommentRequest {
  readonly text: string;
  readonly requestId?: string;
  readonly images?: ReadonlyArray<CommentImageInput>;
  readonly mentions?: ReadonlyArray<CommentMentionInput>;
  readonly replyTo?: string;
}

// ---- Threads ----

export type ThreadStatus = 'open' | 'closed' | 'unknown';

export interface ThreadSummary {
  readonly id: string;
  readonly title: string;
  readonly description: string;
  readonly heat: number;
  readonly postCount: number;
  readonly status: ThreadStatus;
  readonly tags: ReadonlyArray<string>;
  readonly createdAt: string;
  readonly latestActivityAt: string | undefined;
  readonly unread: boolean | undefined;
}

export interface ThreadListPage {
  readonly anchor: string | undefined;
  readonly items: ReadonlyArray<ThreadSummary>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
  readonly totalPages: number;
}

export interface ThreadPostsPage {
  readonly items: ReadonlyArray<PublishedWorkItem>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
}

export interface ProposeThreadRequest {
  readonly title: string;
  readonly description?: string;
  readonly requestId: string;
}

// ---- Notifications & SSE ----

export type NotificationFilter = 'all' | 'likes' | 'comments' | 'mentions';
export type NotificationReason = 'like' | 'comment' | 'reply' | 'mention' | 'unknown';

export interface NotificationActor {
  readonly id: string;
  readonly handle: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
}

export interface NotificationItem {
  readonly id: string;
  readonly reason: NotificationReason;
  readonly available: boolean;
  readonly target: DiscussionTargetRef | undefined;
  readonly commentId: string | undefined;
  readonly actors: ReadonlyArray<NotificationActor>;
  readonly actorCount: number;
  readonly text: string;
  readonly createdAt: string;
  readonly unread: boolean;
  readonly observation: string;
}

export interface NotificationUnreadSummary {
  readonly comments: number;
  readonly likes: number;
  readonly mentions: number;
  readonly total: number;
}

export interface NotificationPage {
  readonly items: ReadonlyArray<NotificationItem>;
  readonly nextCursor: string | undefined;
  readonly observation: string;
  readonly unread: NotificationUnreadSummary;
}

export interface NotificationStreamEvent {
  readonly eventName: string;
  readonly data: string;
}

// ---- Direct Messages ----

export type DirectConversationState = 'requested' | 'active' | 'unknown';
export type DirectSendRefusal = 'request_pending' | 'blocked' | 'unavailable' | 'unknown';

export interface DirectParticipant {
  readonly id: string;
  readonly displayName: string;
  readonly studioName: string | undefined;
  readonly available: boolean;
}

export interface DirectLastMessage {
  readonly senderId: string;
  readonly sequence: number;
  readonly text: string | undefined;
  readonly removed: boolean;
  readonly createdAt: string;
}

export interface DirectConversation {
  readonly id: string;
  readonly state: DirectConversationState;
  readonly canSend: boolean;
  readonly sendRefusal: DirectSendRefusal | undefined;
  readonly hidden: boolean;
  readonly muted: boolean;
  readonly readSequence: number;
  readonly unreadCount: number;
  readonly createdAt: string;
  readonly participant: DirectParticipant;
  readonly lastMessage: DirectLastMessage | undefined;
}

export interface DirectConversationPage {
  readonly items: ReadonlyArray<DirectConversation>;
  readonly nextCursor: string | undefined;
}

export interface DirectMessageItem {
  readonly id: string;
  readonly conversationId: string;
  readonly senderId: string;
  readonly sequence: number;
  readonly text: string | undefined;
  readonly removed: boolean;
  readonly createdAt: string;
}

export interface DirectMessagePage {
  readonly conversation: DirectConversation;
  readonly items: ReadonlyArray<DirectMessageItem>;
  readonly nextBefore: number | undefined;
}

export interface SendDirectMessageRequest {
  readonly conversationId?: string;
  readonly recipientId?: string;
  readonly text: string;
  readonly requestId: string;
}

// ---- Moderation, Reporting, Decisions, Restricted Appeals & Feedback ----

export type ReportKind = 'standard' | 'quick_comment' | 'rights_notice' | 'moderation' | 'unknown';
export type SubmittableReportReason =
  | 'illegal_harmful'
  | 'spam_scam'
  | 'harassment'
  | 'privacy'
  | 'impersonation'
  | 'copyright'
  | 'other';
export type ReportReason = SubmittableReportReason | 'unknown';
export type ReportTargetType = 'work' | 'comment' | 'user' | 'article' | 'thread' | 'catalog' | 'unknown';
export type ReportStatus = 'open' | 'reviewing' | 'resolved' | 'appealed' | 'unknown';
export type ReportMessageKind = 'notice' | 'statement' | 'result' | 'unknown';
export type ReportAppealStatus = 'pending' | 'upheld' | 'overturned' | 'unknown';
export type ReportDecisionAction =
  | 'retain'
  | 'hide'
  | 'warn'
  | 'restrict_comments'
  | 'suspend'
  | 'approve'
  | 'reject'
  | 'restore'
  | 'delete_body'
  | 'remove_thread'
  | 'unknown';

export interface ReportTargetRef {
  readonly type: ReportTargetType;
  readonly id: string;
}

export interface ReportEvidenceItem {
  readonly id: string;
  readonly fileName: string;
  readonly mimeType: string;
  readonly size: number;
  readonly sensitive: boolean;
  readonly downloadPath: string;
  readonly createdAt: string;
}

export interface ReportMessageItem {
  readonly id: string;
  readonly kind: ReportMessageKind;
  readonly text: string;
  readonly createdAt: string;
}

export interface ReportAppealState {
  readonly text: string;
  readonly status: ReportAppealStatus;
  readonly createdAt: string;
}

export interface ReportDecisionState {
  readonly id: string;
  readonly action: ReportDecisionAction;
  readonly reason: string;
  readonly createdAt: string;
  readonly reversedAt: string | undefined;
  readonly reviewReason: string | undefined;
}

export interface ReportCase {
  readonly id: string;
  readonly kind: ReportKind;
  readonly status: ReportStatus;
  readonly reason: ReportReason | undefined;
  readonly description: string;
  readonly target: ReportTargetRef;
  readonly canonicalPath: string;
  readonly urgent: boolean;
  readonly version: number;
  readonly createdAt: string;
  readonly updatedAt: string;
  readonly evidence: ReadonlyArray<ReportEvidenceItem>;
  readonly messages: ReadonlyArray<ReportMessageItem>;
  readonly decision: ReportDecisionState | undefined;
  readonly appeal: ReportAppealState | undefined;
}

export interface ReportCasePage {
  readonly items: ReadonlyArray<ReportCase>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
}

export interface ReportingInboxItem {
  readonly id: string;
  readonly caseId: string;
  readonly kind: ReportMessageKind;
  readonly text: string;
  readonly createdAt: string;
  readonly readAt: string | undefined;
}

export interface ReportingDecisionCase {
  readonly caseId: string;
  readonly kind: ReportKind;
  readonly target: ReportTargetRef;
  readonly canonicalPath: string;
  readonly decision: ReportDecisionState;
  readonly appeal: ReportAppealState | undefined;
  readonly evidence: ReadonlyArray<ReportEvidenceItem>;
  readonly messages: ReadonlyArray<ReportMessageItem>;
}

export interface ReportingDecisionPage {
  readonly items: ReadonlyArray<ReportingDecisionCase>;
  readonly page: number;
  readonly pageSize: number;
  readonly total: number;
}

export interface CreateStandardReportRequest {
  readonly kind: 'standard';
  readonly reason: SubmittableReportReason;
  readonly targetType: 'work' | 'user' | 'article' | 'thread' | 'catalog';
  readonly targetId: string;
  readonly description?: string;
  readonly requestId: string;
}

export interface CreateQuickCommentReportRequest {
  readonly kind: 'quick_comment';
  readonly commentId: string;
  readonly requestId: string;
}

export interface CreateRightsNoticeRequest {
  readonly kind: 'rights_notice';
  readonly targetType: 'work' | 'comment' | 'user' | 'article' | 'thread' | 'catalog';
  readonly targetId: string;
  readonly claimantName: string;
  readonly contact: string;
  readonly rightsBasis: string;
  readonly description: string;
  readonly sourceCaseId?: string;
  readonly requestId: string;
}

export type CreateReportRequest =
  | CreateStandardReportRequest
  | CreateQuickCommentReportRequest
  | CreateRightsNoticeRequest;

export interface UploadReportEvidenceRequest {
  readonly fileName: string;
  readonly mimeType: string;
  readonly contentBase64: string;
  readonly sensitive: boolean;
  readonly requestId: string;
}

export interface AppealSessionPayload {
  readonly credentialValue: string;
  readonly expiresAt: string;
  readonly profile: AuthSessionProfile;
}

export interface AppealSessionInfo {
  readonly expiresAt: string;
  readonly profile: AuthSessionProfile;
}

export interface AccountDeletionResult {
  readonly outcome: string;
  readonly deletedAt: string;
}

export interface SubmitFeedbackRequest {
  readonly submissionId: string;
  readonly message: string;
  readonly imageIds?: ReadonlyArray<string>;
}

export interface FeedbackReceipt {
  readonly id: string;
  readonly createdAt: string;
}

export function isDiscoverTargetForDiscussion(t: DiscussionTargetType): DiscoverTargetType | undefined {
  if (t === 'catalog' || t === 'work') {
    return t;
  }
  return undefined;
}
