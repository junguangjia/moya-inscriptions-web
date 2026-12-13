"use client";

import { useEffect, useRef } from "react";

import { useDetailInteractions } from "../detail/detail-interactions";
import { FeedPostActions } from "../quick-actions/feed-post-actions";
import { QuickActionIcon } from "../quick-actions/quick-action-card-action";
import { quickActionContentKey } from "../quick-actions/quick-action-types";
import actionStyles from "../authors/content-actions.module.css";
import reportStyles from "../reporting/reporting.module.css";

import type { CatalogDetailPresentation } from "../detail/catalog-detail-presentation";
import type { ContentQuickActionEnvironment } from "../quick-actions/quick-action-types";

const QaMoreButton = () => (
  <button
    aria-label="更多操作"
    className={reportStyles.more}
    data-qa-detail-more=""
    type="button"
  >
    <svg aria-hidden="true" fill="currentColor" viewBox="0 0 24 24">
      <circle cx="5" cy="12" r="1.5" />
      <circle cx="12" cy="12" r="1.5" />
      <circle cx="19" cy="12" r="1.5" />
    </svg>
  </button>
);

/**
 * Pure presentation-only Detail action bar for the offline QA harness.
 * Mirrors production ContentActions geometry (like, comment, share, favorite,
 * more) using local in-memory QA state with zero backend requests.
 */
export const QaDetailActions = ({
  commentCount = null,
  detail,
  quickActions,
}: {
  readonly commentCount?: number | null;
  readonly detail: CatalogDetailPresentation;
  readonly quickActions: ContentQuickActionEnvironment;
}) => {
  const interactions = useDetailInteractions();
  const content = {
    kind:
      detail.contentType === "work" ? ("work" as const) : ("catalog" as const),
    id: detail.id,
    title: detail.title,
  };
  const key = quickActionContentKey(content);
  const liked = quickActions.likedIds.includes(key);
  const favorited = quickActions.favoriteIds.includes(key);
  const latestRef = useRef({ content, liked, quickActions });
  latestRef.current = { content, liked, quickActions };
  const registerLike = interactions?.registerLike;

  useEffect(
    () =>
      registerLike?.(() => {
        if (!latestRef.current.liked) {
          void latestRef.current.quickActions.onAction(
            "like",
            latestRef.current.content,
          );
        }
      }, true),
    [registerLike],
  );

  if (interactions !== null) {
    return (
      <FeedPostActions
        content={content}
        environment={{
          ...quickActions,
          commentCount,
          ready: true,
        }}
        onComment={interactions.onComment}
        report={<QaMoreButton />}
      />
    );
  }

  return (
    <div
      aria-label="内容操作"
      className={`phase4-detail-actions ${actionStyles.actions}`}
      data-detail-content-actions=""
      data-qa-detail-actions=""
      role="group"
    >
      {(["favorite", "like", "share"] as const).map((action) => {
        const active =
          action === "favorite" ? favorited : action === "like" ? liked : false;
        return (
          <button
            key={action}
            aria-label={
              action === "favorite"
                ? "收藏"
                : action === "like"
                  ? "喜欢"
                  : "分享"
            }
            aria-pressed={action === "share" ? undefined : active}
            className={actionStyles.action}
            data-active={active}
            onClick={() => {
              void quickActions.onAction(action, content);
            }}
            type="button"
          >
            <QuickActionIcon
              action={action}
              filled={action !== "share" && active}
            />
          </button>
        );
      })}
      <QaMoreButton />
    </div>
  );
};
