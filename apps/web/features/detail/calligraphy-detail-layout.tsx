"use client";

import {
  useCallback,
  useContext,
  useEffect,
  useId,
  useMemo,
  useRef,
  useState,
} from "react";
import type { ReactNode } from "react";

import { FeedPostStage } from "../authors/feed-post-stage";
import { MediaFallback } from "../home/card-media-parts";
import {
  CatalogDetailReadingStrip,
  type CatalogDetailReadingStripHandle,
} from "./catalog-detail-reading-strip";
import { buildDetailReadingSections } from "./detail-reading-structure";
import { DetailInteractionsContext } from "./detail-interactions";
import { CatalogDetailScrollContext } from "./catalog-detail-scroll";
import type { CatalogDetailPresentation } from "./catalog-detail-presentation";
import styles from "./catalog-detail.module.css";

export const CalligraphyDetailLayout = ({
  activeMediaIndex,
  colophon,
  detail,
  detailActions,
  information,
  positionKey,
  onActiveMediaIndexChange,
  onOpenViewer,
  viewerOpen,
}: {
  readonly activeMediaIndex: number;
  readonly colophon?: ReactNode;
  readonly detail: CatalogDetailPresentation;
  readonly detailActions?: ReactNode;
  readonly information: ReactNode;
  readonly positionKey?: string | undefined;
  readonly onActiveMediaIndexChange: (index: number) => void;
  readonly onOpenViewer: (index: number, opener: HTMLElement) => void;
  readonly viewerOpen: boolean;
}) => {
  const reading = useRef<CatalogDetailReadingStripHandle>(null);
  const readingRegion = useRef<HTMLDivElement>(null);
  const sectionRail = useRef<HTMLElement>(null);
  const detailScroll = useContext(CatalogDetailScrollContext);
  const readingId = useId();
  const readingSections = useMemo(
    () => buildDetailReadingSections(detail),
    [detail],
  );
  const [activeRegion, setActiveRegion] = useState<"information" | "comments">(
    "information",
  );
  const [activeSection, setActiveSection] = useState<string | null>(
    () => readingSections[0]?.key ?? null,
  );
  const hasColophon =
    colophon !== undefined && colophon !== null && colophon !== false;
  const like = useRef<{ run: () => void } | null>(null);
  const [canLike, setCanLike] = useState(false);
  const registerLike = useCallback((run: () => void, enabled: boolean) => {
    const registration = { run };
    like.current = registration;
    setCanLike(enabled);
    return () => {
      if (like.current !== registration) return;
      like.current = null;
      setCanLike(false);
    };
  }, []);
  const revealReading = useCallback(() => {
    const region = readingRegion.current;
    if (region === null) return;
    if (detailScroll !== null)
      detailScroll.restore(detailScroll.collapseTop(region));
    else region.scrollIntoView?.({ block: "nearest", behavior: "auto" });
  }, [detailScroll]);
  const onComment = useCallback(() => {
    if (reading.current?.scrollToComments()) {
      setActiveRegion("comments");
      setActiveSection(null);
      revealReading();
    }
  }, [revealReading]);
  const onInformation = useCallback(() => {
    reading.current?.scrollToStart();
    setActiveRegion("information");
    setActiveSection(readingSections[0]?.key ?? null);
    revealReading();
  }, [readingSections, revealReading]);
  const onJumpSection = useCallback(
    (sectionKey: string) => {
      if (reading.current?.scrollToSection(sectionKey)) {
        setActiveSection(sectionKey);
        revealReading();
      }
    },
    [revealReading],
  );
  useEffect(() => {
    if (activeRegion !== "information" || activeSection === null) return;
    const chip = [
      ...(sectionRail.current?.querySelectorAll<HTMLButtonElement>(
        "[data-detail-section-jump]",
      ) ?? []),
    ].find((button) => button.dataset.detailSectionJump === activeSection);
    chip?.scrollIntoView?.({
      behavior: "auto",
      block: "nearest",
      inline: "nearest",
    });
  }, [activeRegion, activeSection]);
  const interactions = useMemo(
    () => ({ onComment, registerLike }),
    [onComment, registerLike],
  );
  const textOnly = detail.contentType === "work" && detail.media.length === 0;
  const hasSectionRail = readingSections.length >= 2;
  const showSectionRail = hasSectionRail && activeRegion === "information";

  return (
    <DetailInteractionsContext.Provider value={interactions}>
      <div
        className={styles.calligraphyDetail}
        data-detail-calligraphy-layout=""
      >
        {detail.media.length > 0 ? (
          <div data-detail-calligraphy-media="">
            <FeedPostStage
              activeMediaIndex={activeMediaIndex}
              burstEnabled={canLike}
              enableLivePlayback
              imageFit="contain"
              live={detail.media[0]?.live !== undefined}
              media={detail.media}
              onActiveMediaIndexChange={onActiveMediaIndexChange}
              onDoubleTap={() => like.current?.run()}
              onOpenViewer={onOpenViewer}
              viewerOpen={viewerOpen}
            />
          </div>
        ) : textOnly ? null : (
          <div data-detail-media-state="missing">
            <MediaFallback
              label={`暂无公开图像：${detail.title}`}
              state="missing"
            />
          </div>
        )}
        {detailActions === undefined ? null : (
          <div className={styles.calligraphyActions}>{detailActions}</div>
        )}
        <div
          className={styles.calligraphyReading}
          data-detail-rail-freed={
            hasSectionRail && activeRegion === "comments" ? "" : undefined
          }
          ref={readingRegion}
        >
          <div className={styles.calligraphyStickyNav}>
            <nav
              aria-label="详情与评论"
              className={styles.calligraphyNavigation}
              data-detail-reading-navigation=""
              dir="ltr"
            >
              <button
                aria-controls={readingId}
                aria-pressed={activeRegion === "comments"}
                data-detail-reading-target="comments"
                disabled={!hasColophon}
                onClick={onComment}
                type="button"
              >
                评论
              </button>
              <button
                aria-controls={readingId}
                aria-pressed={activeRegion === "information"}
                data-detail-reading-target="information"
                onClick={onInformation}
                type="button"
              >
                详情
              </button>
            </nav>
            {hasSectionRail ? (
              <div
                aria-hidden={!showSectionRail}
                className={styles.calligraphySectionRailWrap}
                data-detail-rail-open={showSectionRail ? "" : undefined}
                data-detail-section-rail-wrap=""
              >
                <div className={styles.calligraphySectionRailInner}>
                  <nav
                    ref={sectionRail}
                    aria-label="详情目录"
                    className={styles.calligraphySectionRail}
                    data-detail-section-rail=""
                    dir="rtl"
                  >
                    {readingSections.map((section) => {
                      const isActive =
                        showSectionRail && activeSection === section.key;
                      return (
                        <button
                          key={section.key}
                          aria-current={isActive ? "location" : undefined}
                          data-detail-section-active={isActive ? "" : undefined}
                          data-detail-section-jump={section.key}
                          onClick={() => onJumpSection(section.key)}
                          tabIndex={showSectionRail ? 0 : -1}
                          type="button"
                        >
                          {section.label}
                        </button>
                      );
                    })}
                  </nav>
                </div>
              </div>
            ) : null}
          </div>
          <CatalogDetailReadingStrip
            ref={reading}
            colophon={colophon}
            detailId={detail.id}
            id={readingId}
            information={information}
            onActiveSectionChange={setActiveSection}
            onRegionChange={setActiveRegion}
            onRevealReading={revealReading}
            positionKey={positionKey}
          />
        </div>
      </div>
    </DetailInteractionsContext.Provider>
  );
};
