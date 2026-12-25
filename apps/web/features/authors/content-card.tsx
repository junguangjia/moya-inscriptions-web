"use client";
import {
  localCatalogMediaSrc,
  localCatalogRenditions,
} from "../detail/local-catalog-media";
import type { ContentCard as Card } from "@moya/contracts";
import { CatalogCardMedia, CatalogProvinceBadge } from "../home/catalog-card";
import type { CatalogCardVariant } from "../home/catalog-card";
import { formatCatalogCardColophon } from "../home/catalog-card-meta";
import { useFeedPostSlot, useMasonrySlot } from "../home/catalog-masonry";
import { DesktopCardFrame } from "../home/desktop-card-frame";
import type { MediaPriority } from "../media/responsive-media";
import { QuickActionCardAction } from "../quick-actions/quick-action-card-action";
import { useProductShell } from "../product-shell/product-shell";
import { useContentActions } from "./content-actions";
import { FeedPost } from "./feed-post";
import styles from "../home/home-screen.module.css";

/**
 * The UI-only name of an untitled work where a label is required (action
 * labels, share text); the stored title stays empty (C07).
 */
export const UNTITLED_WORK_LABEL = "未命名作品";

export const contentLabel = (item: Pick<Card, "target" | "title">) =>
  item.target.type === "work" && item.title === ""
    ? UNTITLED_WORK_LABEL
    : item.title;

export const ContentCard = ({
  item,
  onMediaSettled,
  priority,
  variant = "feed",
  openOnly,
  shareTitle,
  showCalligraphyPeriod = false,
}: {
  item: Card;
  openOnly?: boolean;
  shareTitle?: string;
  onMediaSettled?: () => void;
  /** Set by the list for the first cards of the first visible page only. */
  priority?: MediaPriority | undefined;
  variant?: CatalogCardVariant;
  showCalligraphyPeriod?: boolean;
}) => {
  const label = contentLabel(item);
  const shell = useProductShell();
  const post = useFeedPostSlot() && variant === "feed" && !openOnly;
  const actions = useContentActions(
    item.target,
    shareTitle ?? label,
    post ? "row" : "menu",
  );
  const excerpt = item.excerpt?.trim() ?? "";
  // A work without media is its text: no placeholder cover is invented (C07).
  const textOnly =
    item.target.type === "work" &&
    item.media === null &&
    (item.title !== "" || excerpt !== "");
  const metadata =
    variant === "inscription" && item.kind === "inscription"
      ? "碑刻"
      : showCalligraphyPeriod && item.kind === "calligraphy"
        ? ["书帖", item.periodLabel].filter(Boolean).join(" · ")
        : null;
  const desktop = useMasonrySlot()?.desktop;
  const desktopColophon =
    desktop && item.target.type === "catalog"
      ? formatCatalogCardColophon(item)
      : undefined;
  if (desktop)
    return (
      <DesktopCardFrame
        title={item.title}
        {...(desktopColophon === undefined
          ? {}
          : { colophon: desktopColophon })}
        metadata={[
          item.target.type === "work"
            ? "作品"
            : item.kind === "calligraphy"
              ? "书帖"
              : "碑刻",
          item.province,
        ]
          .filter(Boolean)
          .join(" · ")}
        preview={excerpt}
        data-catalog-card-variant={variant}
        data-card-text-only={textOnly ? "" : undefined}
        data-card-live={item.live === true && item.media ? "" : undefined}
        data-content-type={item.target.type}
        data-content-id={item.target.id}
        data-catalog-id={
          item.target.type === "catalog" ? item.target.id : undefined
        }
        media={
          textOnly ? null : (
            <CatalogCardMedia
              media={
                item.media
                  ? {
                      ...item.media,
                      ...(item.target.type === "catalog"
                        ? {
                            src: localCatalogMediaSrc(
                              item.media.src,
                              item.target.id,
                              item.media.id,
                            ),
                            renditions: localCatalogRenditions(
                              item.media.renditions,
                            ),
                          }
                        : {}),
                      alt: label,
                    }
                  : undefined
              }
              live={item.live === true}
              title={label}
              variant="feed"
              priority={priority}
              {...(onMediaSettled ? { onMediaSettled } : {})}
            />
          )
        }
        action={
          openOnly || shell.browseOnly ? (
            <button
              type="button"
              aria-label={`打开${label}`}
              className={styles.cardAction}
              data-open-catalog={
                item.target.type === "catalog" ? "" : undefined
              }
              onClick={(event) =>
                shell.openContent(item.target, event.currentTarget)
              }
            />
          ) : (
            <QuickActionCardAction
              className={styles.cardAction}
              content={{
                kind: item.target.type,
                id: item.target.id,
                title: label,
              }}
              environment={actions.environment}
              onActivate={(opener) => shell.openContent(item.target, opener)}
            />
          )
        }
      />
    );
  if (post)
    return (
      <FeedPost
        actions={actions}
        excerpt={excerpt}
        item={item}
        label={label}
        priority={priority}
        textOnly={textOnly}
        {...(onMediaSettled ? { onMediaSettled } : {})}
      />
    );
  return (
    <div>
      <article
        className={`${styles.card} ${variant === "inscription" ? styles.inscriptionCard : styles.feedCard}`}
        data-card-live={item.live === true && item.media ? "" : undefined}
        data-card-text-only={textOnly ? "" : undefined}
        data-catalog-card-variant={variant}
        data-catalog-id={
          item.target.type === "catalog" ? item.target.id : undefined
        }
        data-content-type={item.target.type}
        data-content-id={item.target.id}
        role={variant === "feed" ? "listitem" : undefined}
      >
        {textOnly ? (
          <div className={styles.cardText} data-card-text="">
            {item.title === "" ? null : (
              <h3 className={styles.cardTitle}>{item.title}</h3>
            )}
            {excerpt === "" ? null : (
              <p className={styles.cardExcerpt} data-card-excerpt="">
                {excerpt}
              </p>
            )}
          </div>
        ) : (
          <>
            {/* A work cover brings its feed framing (`feed`) along; the
                contract never gives one to a Catalog image. */}
            <CatalogCardMedia
              live={item.live === true}
              media={
                item.media
                  ? {
                      ...item.media,
                      ...(item.target.type === "catalog"
                        ? {
                            src: localCatalogMediaSrc(
                              item.media.src,
                              item.target.id,
                              item.media.id,
                            ),
                            renditions: localCatalogRenditions(
                              item.media.renditions,
                            ),
                          }
                        : {}),
                      alt: label,
                    }
                  : undefined
              }
              priority={priority}
              title={label}
              variant={variant}
              {...(onMediaSettled ? { onMediaSettled } : {})}
            />
            {/* A media-only work omits its empty title rather than inventing one. */}
            {item.title === "" && excerpt === "" && !metadata ? null : (
              <div className={styles.cardBody}>
                {item.title !== "" ? (
                  <h3 className={styles.cardTitle}>{item.title}</h3>
                ) : excerpt === "" ? null : (
                  <p className={styles.cardSummary} data-card-excerpt="">
                    {excerpt}
                  </p>
                )}
                {metadata && <p className={styles.cardMetadata}>{metadata}</p>}
              </div>
            )}
          </>
        )}
        {item.target.type === "catalog" ? (
          <CatalogProvinceBadge province={item.province} />
        ) : null}
        {openOnly || shell.browseOnly === true ? (
          // Browse-only: a click opens Detail; no long-press menu.
          <button
            type="button"
            aria-label={`打开${label}`}
            className={styles.cardAction}
            data-open-catalog={item.target.type === "catalog" ? "" : undefined}
            onClick={(event) =>
              shell.openContent(item.target, event.currentTarget)
            }
          />
        ) : (
          <QuickActionCardAction
            className={styles.cardAction}
            content={{
              kind: item.target.type,
              id: item.target.id,
              title: label,
            }}
            environment={actions.environment}
            onActivate={(opener) => shell.openContent(item.target, opener)}
          />
        )}
      </article>
    </div>
  );
};
