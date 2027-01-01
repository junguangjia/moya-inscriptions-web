import type {
  CatalogCommentId,
  CatalogId,
  PublicUserId,
} from "@moya/contracts";
import type {
  CommentModerationState,
  OperatorReadScope,
  ModerationEventAction as ContractModerationEventAction,
  OperatorComment,
  OperatorCommentKind,
  PublicationPolicy,
} from "@moya/contracts/internal/community-operator";

import type {
  CatalogCommentRecord,
  CatalogCommentReplyRecord,
  CatalogCommentWithReplies,
  CommentListingRecord,
  CommentPageRecord,
} from "../../domain/catalog-comment.js";

export interface CommentPageQuery {
  readonly catalogId: CatalogId;
  readonly page: number;
  readonly pageSize: number;
  /** Bounded first page of replies embedded in each returned comment. */
  readonly embeddedReplyLimit: number;
  /**
   * Upper bound of the hot section selected by the store: visible roots with
   * at least one visible reply, most replies first, then newest, then id.
   * 0 when the caller pinned a set instead of asking for a fresh selection.
   */
  readonly hotLimit: number;
  /** Roots the latest list excludes in addition to the hot ones selected here. */
  readonly pinned: readonly CatalogCommentId[];
}

export interface ReplyPageQuery {
  readonly rootCommentId: CatalogCommentId;
  readonly page: number;
  readonly pageSize: number;
}

export interface CommentInsert {
  readonly id: CatalogCommentId;
  readonly catalogId: CatalogId;
  readonly authorId: PublicUserId;
  readonly text: string;
  readonly moderation: CommentModerationState;
  readonly createdAt: Date;
}

export interface ReplyInsert {
  readonly id: CatalogCommentId;
  readonly rootCommentId: CatalogCommentId;
  readonly authorId: PublicUserId;
  readonly text: string;
  readonly moderation: CommentModerationState;
  readonly createdAt: Date;
  /** A sibling reply under the same root; the adapter rejects any other target. */
  readonly replyToReplyId?: CatalogCommentId;
}

/** Every comment action is also an audit action (the service's `record` relies on it). */
export type ModerationEventAction = ContractModerationEventAction;

/**
 * The receipt of one operator or AI command. `requestId` is the stable identity
 * of one command target and `fingerprint` binds the exact command it stands
 * for. The store writes it in the same transaction as the mutation and its
 * audit row: a repeated identical command returns the stored result without
 * mutating again, and the same identity carrying a different command is a
 * conflict.
 */
export interface CommandReceipt {
  readonly requestId: string;
  readonly fingerprint: string;
}

/** The mode a command under a receipt committed, found in force, or answered from it. */
export interface PublicationPolicyWrite {
  readonly policy: PublicationPolicy;
  readonly updatedAt: Date;
  readonly updatedBy: string;
  /** Already in force, so nothing was recorded. */
  readonly unchanged?: true;
  /** This command's receipt answered, so nothing ran. */
  readonly replayed?: true;
}

export interface ModerationEvent {
  readonly id: string;
  readonly occurredAt: Date;
  readonly operatorLabel: string;
  readonly action: ModerationEventAction;
  readonly subjectKind: "comment" | "reply" | "user" | "setting";
  readonly subjectId: string;
  readonly detail?: string;
}

/**
 * The audit row a comment transition writes with it: everything except the
 * subject, which the store fills from the row it actually changed.
 */
export type ModerationEventDraft = Omit<
  ModerationEvent,
  "subjectKind" | "subjectId"
> & { readonly reason?: string };

/** What the moderation write actually changed; null when the id is unknown. */
export interface ModeratedSubject {
  readonly id: CatalogCommentId;
  readonly kind: "comment" | "reply";
  readonly moderation: CommentModerationState;
  /** The staff cases a restore closed, absent where it closed none. */
  readonly closedCases?: readonly string[];
  /** `ai-admin` only: its receipt answered, and nothing ran. */
  readonly replayed?: true;
}

/**
 * The review listing: bounded filters, a plain substring search over text and
 * author handle/display name, and a review order that is never the public hot
 * ordering. Counts come back for the same filters, from the same snapshot.
 */
export interface OperatorCommentQueryInput {
  readonly moderation?: CommentModerationState;
  readonly kind?: OperatorCommentKind;
  readonly catalogId?: CatalogId;
  readonly search?: string;
  readonly authorId?: string;
  readonly from?: string;
  readonly to?: string;
  readonly order: "newest" | "oldest";
  readonly page: number;
  readonly pageSize: number;
}

export interface OperatorQueueCountsRecord {
  readonly pending: number;
  readonly visible: number;
  readonly hidden: number;
  readonly all: number;
}

/** A review item as the store knows it; the Catalog title is added by the service. */
export type OperatorCommentRecord = Omit<
  OperatorComment,
  "catalogTitle" | "contentTitle"
>;

export interface OperatorCommentListing extends CommentPageRecord<OperatorCommentRecord> {
  readonly counts: OperatorQueueCountsRecord;
}

export interface ModerationEventQueryInput {
  readonly subjectId?: string;
  readonly action?: ModerationEventAction;
  readonly page: number;
  readonly pageSize: number;
}

export interface ModerationSummaryRecord {
  readonly queue: OperatorQueueCountsRecord;
  readonly actions: Readonly<Record<ModerationEventAction, number>>;
  readonly recentEvents: readonly ModerationEvent[];
}

/**
 * Application-owned comment, moderation and setting port for the community
 * namespace. The Backend is the sole writer; nothing here deletes a row.
 */
export interface CommunityCommentPort {
  /**
   * The combined listing for one Catalog record: the hot section, then the
   * latest page excluding hot and pinned roots. Read in one snapshot, so the
   * two lists and the total agree with each other.
   */
  readVisibleComments(
    query: CommentPageQuery,
  ): Promise<CommentListingRecord<CatalogCommentWithReplies>>;

  /** Visible replies under one visible root, in server order. */
  readVisibleReplies(
    query: ReplyPageQuery,
  ): Promise<CommentPageRecord<CatalogCommentReplyRecord>>;

  /** The root comment regardless of moderation state, for write and moderation paths. */
  findComment(id: CatalogCommentId): Promise<CatalogCommentRecord | null>;

  findReply(id: CatalogCommentId): Promise<CatalogCommentReplyRecord | null>;

  insertComment(comment: CommentInsert): Promise<CatalogCommentRecord>;

  insertReply(reply: ReplyInsert): Promise<CatalogCommentReplyRecord>;

  /**
   * Applies the moderation transition to a root comment or a reply. `from`
   * lists the states the edge may leave, so an out-of-machine transition
   * matches no row and returns null (the service reports a conflict when the
   * subject exists, 404 when it does not). When `audit` is given, the
   * transition and its audit row are written in one transaction, and nothing
   * is recorded when no row matches.
   */
  applyCommentModeration(
    id: CatalogCommentId,
    moderation: CommentModerationState,
    from: readonly CommentModerationState[],
    operatorLabel: string,
    at: Date,
    audit?: ModerationEventDraft,
    receipt?: CommandReceipt,
  ): Promise<ModeratedSubject | null>;

  /** Bounded operator listing with its status counts; V1 keeps no large review queue. */
  readOperatorComments(
    query: OperatorCommentQueryInput,
    scope?: OperatorReadScope,
  ): Promise<OperatorCommentListing>;

  /** One review item by id, whichever table holds it; null when unknown. */
  findOperatorComment(
    id: CatalogCommentId,
  ): Promise<OperatorCommentRecord | null>;

  /** The audit trail, newest first, optionally for one subject or action. */
  readModerationEvents(
    query: ModerationEventQueryInput,
    scope?: OperatorReadScope,
  ): Promise<CommentPageRecord<ModerationEvent>>;

  /** Queue counts now, action counts inside [from, to), the last few events. */
  readModerationSummary(
    range: {
      readonly from: Date;
      readonly to: Date;
    },
    scope?: OperatorReadScope,
  ): Promise<ModerationSummaryRecord>;

  readPublicationPolicy(): Promise<{
    readonly policy: PublicationPolicy;
    readonly updatedAt: Date;
    readonly updatedBy: string;
  }>;

  /**
   * Writes the mode; a write of the mode already in force changes nothing.
   * When `audit` is given, the switch and its moderation event commit in one
   * transaction, and nothing is recorded when no row changed. `receipt` is the
   * AI path's: it commits there too, the mode already in force included, so a
   * repeat of the command answers what it stored even after someone else moved
   * the mode. Null without one.
   */
  writePublicationPolicy(
    policy: PublicationPolicy,
    operatorLabel: string,
    at: Date,
    audit?: ModerationEventDraft,
    receipt?: CommandReceipt,
  ): Promise<PublicationPolicyWrite | null>;

  recordModerationEvent(event: ModerationEvent): Promise<void>;
}
