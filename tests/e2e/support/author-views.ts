import type { AuthorWorkCard, AuthorBadge, UserWork } from "@moya/contracts";

/** These synthetic works use the first still as their cover, with no crop. */
export const fixtureWorkCard = (work: UserWork): AuthorWorkCard => {
  const first = work.media[0];
  return {
    card: {
      target: { type: "work", id: work.id },
      aliases: [],
      title: work.title.trim(),
      ...(work.text
        ? { excerpt: [...work.text].slice(0, 160).join("").trim() }
        : {}),
      authorId: work.authorId,
      firstPublishedAt: work.firstPublishedAt,
      kind: null,
      live: first?.kind === "live",
      media: first
        ? {
            id: first.id,
            src: first.src,
            width: first.width,
            height: first.height,
          }
        : null,
    },
    mediaCount: work.media.length,
    available: work.available,
    ownerVersion: work.publiclyVisible === false,
    ...(work.canEdit
      ? {
          visibility: work.visibility ?? "public",
          publiclyVisible: work.publiclyVisible ?? work.available,
        }
      : {}),
  };
};

export const fixtureBadge = ({
  id,
  handle,
  displayName,
  studioName,
  avatar,
  following,
}: AuthorBadge): AuthorBadge => ({
  id,
  handle,
  displayName,
  studioName,
  avatar,
  following,
});
