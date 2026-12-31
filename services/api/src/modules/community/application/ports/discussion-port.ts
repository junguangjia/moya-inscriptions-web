import type { MentionReference, CommentImageInput } from "@moya/contracts";
import type { PublishingMediaReadTarget } from "./work-publishing-port.js";
import type {
  AnswerAwareTarget as DiscussionTarget,
  ThreadAnswerPage,
  ThreadAnswerPreview,
  OwnThreadAnswer,
  DiscussionPage,
  DiscussionReply,
  DiscussionReplyPage,
  OwnComment,
} from "@moya/contracts";
import type { AuthorPage } from "./author-community-port.js";
export interface DiscussionQuery {
  readonly page: number;
  readonly pageSize: number;
  readonly pinned?: readonly string[];
  readonly includeAnswers?: boolean;
}
export interface DiscussionPort {
  threadAnswerPreviews?(
    ids: readonly string[],
    viewer: string | null,
    anchor?: string,
  ): Promise<ReadonlyMap<string, ThreadAnswerPreview>>;
  discussionTarget(id: string): Promise<DiscussionTarget>;
  readDiscussion(
    target: DiscussionTarget,
    viewer: string | null,
    query: DiscussionQuery,
  ): Promise<DiscussionPage | ThreadAnswerPage>;
  readDiscussionReplies(
    target: DiscussionTarget,
    rootId: string,
    viewer: string | null,
    query: DiscussionQuery,
  ): Promise<DiscussionReplyPage>;
  submitDiscussion(
    target: DiscussionTarget,
    actor: string,
    text: string,
    rootId?: string,
    replyTo?: string,
    mentions?: readonly MentionReference[],
    images?: readonly CommentImageInput[],
    requestId?: string,
  ): Promise<{
    id: string;
    rootId: string;
    item: DiscussionReply;
    awaitingApproval: boolean;
  }>;
  resolveDiscussionImage?(
    commentId: string,
    itemId: string,
    variant: "thumb" | "display" | "full",
    viewer: string | null,
    operator?: boolean,
  ): Promise<PublishingMediaReadTarget | null>;
  setDiscussionLike(
    actor: string,
    id: string,
    enabled: boolean,
    requestId: string,
  ): Promise<void>;
  deleteDiscussionBody(
    actor: string,
    id: string,
    requestId: string,
  ): Promise<void>;
  removeDiscussionThread(
    operator: string,
    rootId: string,
    requestId: string,
    expectedCount: number,
    reason?: string,
  ): Promise<{ removed: number }>;
  operatorDeleteBody(
    operator: string,
    id: string,
    requestId: string,
    reason?: string,
  ): Promise<"deleted" | "already_deleted" | "replayed">;
  ownComments(
    actor: string,
    query: DiscussionQuery,
  ): Promise<AuthorPage<OwnComment | OwnThreadAnswer>>;
  locateDiscussion(
    target: DiscussionTarget,
    id: string,
    viewer: string,
    query: DiscussionQuery,
  ): Promise<{ rootId: string; page: number; replyPage: number }>;
}
