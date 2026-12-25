"use client";
import { useSyncExternalStore } from "react";
import type { ContentIdentity, DiscussionTarget } from "@moya/contracts";
import { authorClient } from "./author-data";
import { contentKey } from "./local-library";

/*
 * The latest comment total a reader has received for each content, from
 * either its state read or its discussion read (both count with the same
 * Backend rule). Every mounted card and Detail of that content shows the
 * newest total without another request: posting or deleting a comment
 * re-reads the discussion, and that read publishes here. No count is ever
 * guessed locally (a comment awaiting approval is not public).
 */
const counts = new Map<string, number>();
const revisions = new Map<string, number>();
const listeners = new Set<() => void>();

const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
  };
};

const keyOf = (viewerId: string | null, target: ContentIdentity) =>
  `${viewerId ?? "guest"}:${contentKey(target)}`;

/** Capture before a state read so a later discussion publication wins. */
export const commentCountRevision = (
  viewerId: string | null,
  target: ContentIdentity,
): number => revisions.get(keyOf(viewerId, target)) ?? 0;

/** Records the comment total `viewerId` received for a discussed content. */
export const publishCommentCount = (
  viewerId: string | null,
  target: DiscussionTarget,
  count: number,
  expectedRevision?: number,
): void => {
  if (target.type === "article") return;
  const key = keyOf(viewerId, target);
  const revision = revisions.get(key) ?? 0;
  if (expectedRevision !== undefined && expectedRevision !== revision) return;
  revisions.set(key, revision + 1);
  if (counts.get(key) === count) return;
  counts.set(key, count);
  for (const listener of listeners) listener();
};

/** The newest comment total this reader received for the content, if any. */
export const usePublishedCommentCount = (
  viewerId: string | null,
  target: ContentIdentity,
): number | undefined => {
  const read = () => counts.get(keyOf(viewerId, target));
  return useSyncExternalStore(subscribe, read, read);
};

// Only mounted views of this exact reader and content observe a reaction.
// A single read-back confirms the aggregates for all of them, including undo.
type Reaction = "like" | "favorite";
type ReactionListener = (
  event:
    | { kind: "saved"; action: Reaction; enabled: boolean }
    | {
        kind: "confirmed";
        state: Awaited<ReturnType<typeof authorClient.state>>;
      }
    | { kind: "denied" },
) => void;
const reactions = new Map<
  string,
  {
    listeners: Set<ReactionListener>;
    revision: number;
  }
>();

export const subscribeReactions = (
  viewerId: string,
  target: ContentIdentity,
  listener: ReactionListener,
) => {
  const key = keyOf(viewerId, target);
  const channel = reactions.get(key) ?? {
    listeners: new Set<ReactionListener>(),
    revision: 0,
  };
  reactions.set(key, channel);
  channel.listeners.add(listener);
  return () => {
    channel.listeners.delete(listener);
    if (!channel.listeners.size) reactions.delete(key);
  };
};

/** A refusal supersedes any in-flight confirmation for this reader and item. */
export const rejectReactionAccess = (
  viewerId: string,
  target: ContentIdentity,
  error: unknown,
) => {
  if (
    !error ||
    typeof error !== "object" ||
    !("status" in error) ||
    typeof error.status !== "number" ||
    ![401, 403, 404, 410].includes(error.status)
  )
    return;
  const key = keyOf(viewerId, target);
  const channel = reactions.get(key);
  if (!channel) return;
  channel.revision++;
  revisions.set(key, (revisions.get(key) ?? 0) + 1);
  if (counts.delete(key)) for (const listener of listeners) listener();
  for (const listener of channel.listeners) listener({ kind: "denied" });
};

export const confirmReaction = async (
  viewerId: string,
  target: ContentIdentity,
  action: Reaction,
  enabled: boolean,
) => {
  const channel = reactions.get(keyOf(viewerId, target));
  if (!channel) return;
  const revision = ++channel.revision;
  for (const listener of channel.listeners)
    listener({ kind: "saved", action, enabled });
  const countRevision = commentCountRevision(viewerId, target);
  try {
    const confirmed = await authorClient.state(target);
    if (revision !== channel.revision || !channel.listeners.size) return;
    for (const listener of channel.listeners)
      listener({ kind: "confirmed", state: confirmed });
    publishCommentCount(
      viewerId,
      target,
      confirmed.commentCount,
      countRevision,
    );
  } catch (error) {
    // An outage leaves the saved flag and an unknown count. A refusal
    // withdraws the entire state from every mounted copy.
    if (revision === channel.revision && channel.listeners.size)
      rejectReactionAccess(viewerId, target, error);
  }
};
