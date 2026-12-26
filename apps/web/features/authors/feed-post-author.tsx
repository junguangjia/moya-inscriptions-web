"use client";
import { useState } from "react";
import { useProductShell } from "../product-shell/product-shell";
import { requestIdentity } from "../shell/request-identity";
import { useAuthors } from "./author-context";
import { setBadgeFollowing, useAuthorBadge } from "./author-badges";
import { authorClient } from "./author-data";
import { UserIdentity } from "./user-identity";
import styles from "../home/home-screen.module.css";

/**
 * The header of a single-column work post: avatar and name open the author's
 * profile; a signed-in viewer can follow another author in place.
 */
export const FeedPostAuthor = ({ authorId }: { authorId: string }) => {
  const author = useAuthors();
  const shell = useProductShell();
  const profile = useAuthorBadge(authorId);
  const [busy, setBusy] = useState(false);
  const viewer = author.viewer?.id ?? null;
  const self = viewer === authorId;
  const avatarSrc = self ? author.avatarSrc : (profile?.avatarSrc ?? null);
  const name = profile?.displayName ?? "";
  const follow = async () => {
    if (viewer === null || !profile || busy) return;
    const enabled = !profile.following;
    setBusy(true);
    try {
      await authorClient.command("relationships/follow", {
        requestId: requestIdentity(),
        targetId: authorId,
        enabled,
      });
      // Only this author's badges and the viewer's own counts change.
      setBadgeFollowing(viewer, authorId, enabled);
      author.refreshOwnProfile();
    } catch (error) {
      author.notify(error instanceof Error ? error.message : "关注未完成");
    } finally {
      setBusy(false);
    }
  };
  return (
    <div
      className={styles.postHeader}
      data-feed-post-author=""
      data-author-state={profile === undefined ? "loading" : undefined}
    >
      <button
        type="button"
        className={styles.postAuthor}
        aria-label={name === "" ? "查看作者" : `查看 ${name} 的主页`}
        onClick={(event) => shell.openProfile(authorId, event.currentTarget)}
      >
        <span className={styles.postAvatar}>
          {avatarSrc ? (
            <img
              src={avatarSrc}
              alt=""
              width="36"
              height="36"
              loading="lazy"
              decoding="async"
            />
          ) : (
            [...name][0]
          )}
        </span>
        {name === "" ? null : (
          <UserIdentity name={name} studioName={profile?.studioName} />
        )}
      </button>
      {viewer === null || self || !profile ? null : (
        <button
          type="button"
          className={styles.postFollow}
          aria-pressed={profile.following}
          aria-busy={busy || undefined}
          data-feed-post-follow=""
          data-following={profile.following}
          disabled={busy || author.checking}
          onClick={() => void follow()}
        >
          {profile.following ? "已关注" : "关注"}
        </button>
      )}
    </div>
  );
};
