"use client";

import { useAuthors } from "./author-context";
import { useAuthorBadges } from "./author-badges";

/** Avatars for a list of authors, from the page's shared badge cache. */
export const useAuthorAvatarSources = (authorIds: readonly string[]) => {
  const author = useAuthors();
  const viewerId = author.viewer?.id ?? null;
  const badge = useAuthorBadges(authorIds.filter((id) => id !== viewerId));
  return (id: string) => {
    if (author.sessionError) return null;
    if (id === viewerId) return author.avatarSrc;
    return badge(id)?.avatarSrc ?? null;
  };
};
