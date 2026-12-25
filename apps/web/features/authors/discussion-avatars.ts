"use client";
import type {
  CommentItem,
  CommentUserPresentation,
} from "../comments/comment-types";
import { useAuthorAvatarSources } from "./author-avatar-sources";

export const useDiscussionAvatars = (rows: readonly CommentItem[]) => {
  const avatarSource = useAuthorAvatarSources(
    rows.flatMap((row) =>
      // A deleted author (account-deletion-v1) has no profile to read.
      [row.user, ...row.replies.map((reply) => reply.user)]
        .filter((user) => user.deleted !== true)
        .map((user) => user.id),
    ),
  );

  return (user: CommentUserPresentation): CommentUserPresentation => ({
    ...user,
    avatarSrc: avatarSource(user.id),
  });
};
