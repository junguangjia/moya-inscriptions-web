"use client";
import { useId, useMemo, useRef, useState } from "react";
import type { ReactNode } from "react";
import type { CatalogSummary } from "@moya/contracts";
import { suppressFollowingPointerClicks } from "../authors/feed-post-click-guard";
import { FeedPostStage } from "../authors/feed-post-stage";
import type { FeedPostStageHandle } from "../authors/feed-post-stage";
import { requestDetailComments } from "../detail/detail-comments-request";
import {
  localCatalogMediaSrc,
  localCatalogRenditions,
} from "../detail/local-catalog-media";
import type { DetailMediaPresentation } from "../detail/catalog-detail-presentation";
import type { MediaPriority } from "../media/responsive-media";
import { useOptionalProductShell } from "../product-shell/product-shell";
import { FeedPostActions } from "../quick-actions/feed-post-actions";
import type { FeedPostTrailingAction } from "../quick-actions/feed-post-actions";
import { quickActionContentKey } from "../quick-actions/quick-action-types";
import type { ContentQuickActionEnvironment } from "../quick-actions/quick-action-types";
import { CatalogProvinceBadge, MediaFallback } from "./card-media-parts";
import {
  formatCatalogCardMeta,
  resolveCatalogCardExcerpt,
} from "./catalog-card-meta";
import { FeedPostCatalogBody } from "./feed-post-catalog-body";
import styles from "./home-screen.module.css";

/**
 * A Catalog summary in the phone single-column feed (书帖, Topics, Search):
 * the post style with its representative image, title, single-line metadata,
 * collapsible ≤2-line reading excerpt (zero scroll-time requests), and actions.
 */
export const CatalogFeedPost = ({
  item,
  feedSpan,
  quickActions,
  onOpenCatalog,
  onMediaSettled,
  priority,
  colophon,
}: {
  readonly item: CatalogSummary;
  readonly feedSpan: "full" | undefined;
  readonly quickActions: ContentQuickActionEnvironment | null;
  readonly onOpenCatalog?:
    ((item: CatalogSummary, opener: HTMLButtonElement) => void) | undefined;
  readonly onMediaSettled?: (() => void) | undefined;
  readonly priority?: MediaPriority | undefined;
  readonly colophon?: ReactNode;
}) => {
  const stageRef = useRef<FeedPostStageHandle>(null);
  const shell = useOptionalProductShell();
  const [expanded, setExpanded] = useState(false);
  const [overflow, setOverflow] = useState(false);
  const bodyId = useId();
  const content = { kind: "catalog", id: item.id, title: item.title } as const;
  const target = { type: "catalog", id: item.id } as const;
  const catalogMeta = formatCatalogCardMeta(item);
  const catalogExcerpt = resolveCatalogCardExcerpt(item);
  const hasBody = catalogExcerpt !== null;
  const expandable = hasBody && overflow;
  const media = useMemo((): DetailMediaPresentation[] => {
    const image = item.representativeMedia;
    return image === undefined
      ? []
      : [
          {
            id: image.id,
            src: localCatalogMediaSrc(image.src, item.id, image.id),
            renditions: localCatalogRenditions(image.renditions),
            alt: item.title,
            width: image.width,
            height: image.height,
            placeholderColor: image.placeholderColor,
          },
        ];
  }, [item]);
  const open = (opener: HTMLElement) => {
    if (onOpenCatalog !== undefined && opener instanceof HTMLButtonElement)
      onOpenCatalog(item, opener);
  };
  const openFromBody = (opener: HTMLButtonElement, pointer: boolean) => {
    open(opener);
    if (pointer) suppressFollowingPointerClicks();
  };
  const toggle = () => setExpanded((value) => !value);
  const trailing: FeedPostTrailingAction = expandable
    ? {
        kind: "expand",
        expanded,
        controls: bodyId,
        onToggle: toggle,
      }
    : { kind: "detail", onOpen: open };
  const liked =
    quickActions?.likedIds.includes(quickActionContentKey(content)) ?? false;
  const viewer = shell?.activeFeedViewer ?? null;
  const badge = <CatalogProvinceBadge province={item.province} />;
  return (
    <article
      className={`${styles.card} ${styles.feedCard} ${styles.post}`}
      data-catalog-card=""
      data-catalog-card-variant="feed"
      data-catalog-feed-span={feedSpan}
      data-catalog-id={item.id}
      data-catalog-kind={item.kind}
      data-feed-post=""
      data-feed-post-expanded={expanded ? "true" : undefined}
      role="listitem"
    >
      {media.length > 0 ? (
        <FeedPostStage
          ref={stageRef}
          comments={colophon}
          badge={badge}
          burstEnabled={quickActions !== null && quickActions.ready !== false}
          media={media}
          onDoubleTap={() => {
            if (quickActions !== null && !liked)
              void quickActions.onAction("like", content);
          }}
          onOpenViewer={(index, opener) => {
            const opened =
              shell?.openFeedViewer({
                target,
                media,
                index,
                opener,
                direction: "rtl",
              }) ?? false;
            if (!opened && shell === null) open(opener);
          }}
          priority={priority}
          viewerOpen={
            viewer !== null &&
            viewer.target.type === "catalog" &&
            viewer.target.id === item.id
          }
          {...(onMediaSettled === undefined ? {} : { onMediaSettled })}
        />
      ) : (
        <div className={styles.postStage} data-feed-stage-frame="">
          <MediaFallback
            label={`暂无公开图像：${item.title}`}
            state="missing"
          />
          {badge}
        </div>
      )}
      <h3 className={styles.postTitle} data-feed-post-title="">
        <button
          aria-label={`打开${item.title}`}
          className={styles.postTitleButton}
          data-open-catalog=""
          disabled={onOpenCatalog === undefined}
          onClick={(event) => open(event.currentTarget)}
          type="button"
        >
          <span className={styles.postTitleText}>{item.title}</span>
        </button>
      </h3>
      {catalogMeta === "" ? null : (
        <p className={styles.postMeta} data-feed-post-meta="">
          {catalogMeta}
        </p>
      )}
      {hasBody ? (
        <FeedPostCatalogBody
          expanded={expanded}
          id={bodyId}
          isTranscription={catalogExcerpt.isTranscription}
          label={item.title}
          onOpen={onOpenCatalog === undefined ? undefined : openFromBody}
          onOverflowChange={setOverflow}
          text={catalogExcerpt.text}
        />
      ) : null}
      {onOpenCatalog === undefined ? null : (
        <FeedPostActions
          content={content}
          environment={quickActions}
          onComment={(opener) => {
            if (colophon !== undefined && stageRef.current?.scrollToComments())
              return;
            requestDetailComments(item.id);
            open(opener);
          }}
          trailing={trailing}
        />
      )}
    </article>
  );
};
