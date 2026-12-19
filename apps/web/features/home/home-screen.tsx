"use client";

import { useAuthReturnView } from "../auth/auth-return";

import {
  forwardRef,
  useCallback,
  useEffect,
  useImperativeHandle,
  useRef,
  useState,
} from "react";

import { CatalogCard } from "./catalog-card";
import { CatalogMasonry } from "./catalog-masonry";
import { CatalogFilterSlot } from "./catalog-filter-slot";
import { HomeFeedPager } from "./home-feed-pager";
import { TimelineFeed } from "./timeline/timeline-feed";
import { homeFeeds, parseHomeFeed } from "./home-feed";
import styles from "./home-screen.module.css";
import { listMediaPriority } from "../media/responsive-media";
import { useProductShell } from "../product-shell/product-shell";
import { AndroidOpenInApp } from "../product-shell/android-open-in-app";
import { AnimatedCategoryIcon, Icon } from "@moya/ui";
import { AnimatedTopTabs } from "../shell/animated-top-tabs";

import type { ReactNode } from "react";
import type { CatalogSummary, ContentIdentity } from "@moya/contracts";
import type { HomeFeedPagerHandle } from "./home-feed-pager";
import type { HomeFeed, HomeFeedState, HomeSurfaceData } from "./home-feed";

const feedLabels = {
  discover: "发现",
  timeline: "时间轴",
  inscriptions: "碑刻",
  calligraphy: "书帖",
} as const satisfies Record<HomeFeed, string>;

const homeTabItems = homeFeeds.map((id) => ({
  id,
  label: feedLabels[id],
  ...(id === "discover" ? {} : { icon: <AnimatedCategoryIcon name={id} /> }),
}));
const desktopHomeTabItems = homeTabItems.map((item) =>
  item.id === "discover" ? { ...item, icon: <Icon name="category" /> } : item,
);

interface HomeTabMotion {
  readonly setProgress: (progress: number) => void;
}

// Pager frames update only the header. Populated Home feeds must not rerender
// or remeasure their masonry for every fractional position of a swipe.
const HomeTabs = forwardRef<
  HomeTabMotion,
  {
    activeFeed: HomeFeed;
    desktop?: boolean;
    onSelect: (feed: HomeFeed) => void;
  }
>(function HomeTabs({ activeFeed, onSelect, desktop = false }, ref) {
  const [progress, setProgress] = useState(homeFeeds.indexOf(activeFeed));
  useImperativeHandle(ref, () => ({ setProgress }), []);
  return (
    <AnimatedTopTabs
      items={desktop ? desktopHomeTabItems : homeTabItems}
      activeKey={activeFeed}
      progress={progress}
      onSelect={onSelect}
      ariaLabel="首页内容范围"
      idPrefix="home"
      orientation={desktop ? "vertical" : "horizontal"}
    />
  );
});

const feedMessages = {
  discover: {
    empty: ["暂无公开档案", "当前没有可展示的公开内容。"],
    unavailable: ["档案服务暂时不可用", "请稍后再试。"],
    unexpectedError: ["无法加载公开档案", "发生了未预期的错误。"],
  },
  topics: {
    empty: ["暂无专题", "当前没有可展示的专题。"],
    unavailable: ["专题内容尚未接入", "真实策展内容服务尚未提供。"],
    unexpectedError: ["无法加载专题", "发生了未预期的错误。"],
  },
} as const;

const FeedMessage = ({
  feed,
  state,
}: {
  readonly feed: "discover" | "topics";
  readonly state: "empty" | "loading" | "unavailable" | "unexpected-error";
}) => {
  if (state === "loading") {
    return (
      <section
        className={styles.stateMessage}
        data-home-feed-state="loading"
        role="status"
      >
        <span className={styles.stateMark} aria-hidden="true">
          ···
        </span>
        <h2>正在加载</h2>
      </section>
    );
  }
  const copy = feedMessages[feed];
  const [title, description] =
    state === "unexpected-error" ? copy.unexpectedError : copy[state];
  return (
    <section
      className={styles.stateMessage}
      data-home-feed-state={state}
      role={state === "unexpected-error" ? "alert" : "status"}
    >
      <span className={styles.stateMark} aria-hidden="true">
        {state === "empty" ? "空" : "!"}
      </span>
      <h2>{title}</h2>
      <p>{description}</p>
    </section>
  );
};

const renderFeedState = <T,>(
  feed: "discover" | "topics",
  state: HomeFeedState<T>,
  populated: (items: readonly T[]) => ReactNode,
) => {
  if (state.state === "populated") return populated(state.items);
  return <FeedMessage feed={feed} state={state.state} />;
};

export interface HomeScreenProps {
  readonly renderFeedColophon?: (
    target: ContentIdentity,
    title: string,
  ) => ReactNode;
  readonly renderDiscover?: (active: boolean) => ReactNode;
  readonly headerStart?: ReactNode;
  readonly headerEnd?: ReactNode;
  readonly data: HomeSurfaceData;
  readonly initialFeed?: HomeFeed;
  readonly onFeedChange?: (feed: HomeFeed) => void;
  readonly renderInscriptions?: (active: boolean) => ReactNode;
  readonly renderTimeline?: (active: boolean) => ReactNode;
  readonly renderCalligraphy?: (active: boolean) => ReactNode;
}

export const HomeScreen = ({
  renderFeedColophon,
  renderDiscover,
  headerStart,
  headerEnd,
  data,
  initialFeed = "discover",
  onFeedChange,
  renderInscriptions,
  renderTimeline,
  renderCalligraphy,
}: HomeScreenProps) => {
  const rootRef = useRef<HTMLDivElement>(null);
  const pagerRef = useRef<HomeFeedPagerHandle>(null);
  const [filterSlot, setFilterSlot] = useState<HTMLDivElement | null>(null);
  const tabMotion = useRef<HomeTabMotion>(null);
  const updateTabProgress = useCallback((progress: number) => {
    tabMotion.current?.setProgress(progress);
  }, []);
  const activeFeedRef = useRef<HomeFeed>(parseHomeFeed(initialFeed));
  const scrollPositionsRef = useRef<Record<HomeFeed, number>>({
    discover: 0,
    timeline: 0,
    inscriptions: 0,
    calligraphy: 0,
  });
  const {
    activeDestination,
    desktop,
    feedLayout,
    openCatalog,
    platform,
    readActiveScrollTop,
    registerActiveHomeScrollElement,
    restoreActiveScrollTop,
  } = useProductShell();
  const authReturnView = useAuthReturnView("home", () => ({
    feed: activeFeedRef.current,
    positions: {
      ...scrollPositionsRef.current,
      [activeFeedRef.current]: readActiveScrollTop(),
    },
  }));
  const [activeFeed, setActiveFeed] = useState<HomeFeed>(
    () => authReturnView?.feed ?? parseHomeFeed(initialFeed),
  );
  const restoredHome = useRef(false);
  useEffect(() => {
    if (!authReturnView || restoredHome.current) return;
    restoredHome.current = true;
    scrollPositionsRef.current = authReturnView.positions;
    pagerRef.current?.scrollToFeed(authReturnView.feed);
    restoreActiveScrollTop(authReturnView.positions[authReturnView.feed]);
  }, [authReturnView, restoreActiveScrollTop]);
  activeFeedRef.current = activeFeed;
  useEffect(() => onFeedChange?.(activeFeed), [activeFeed, onFeedChange]);

  // The pager writes the incoming feed's height before it commits, and a shorter
  // feed clamps the document's scroll, so the outgoing position is read first.
  const saveLeavingFeedScroll = useCallback(() => {
    if (platform === "pc") {
      scrollPositionsRef.current[activeFeedRef.current] = readActiveScrollTop();
    }
  }, [platform, readActiveScrollTop]);
  const commitFeed = useCallback(
    (feed: HomeFeed) => {
      if (feed === activeFeed) return;
      setActiveFeed(feed);
      if (platform === "pc") {
        restoreActiveScrollTop(scrollPositionsRef.current[feed]);
      }
    },
    [activeFeed, platform, restoreActiveScrollTop],
  );

  const panels = {
    discover:
      renderDiscover?.(
        activeFeed === "discover" && activeDestination === "home",
      ) ??
      renderFeedState(
        "discover",
        data.discover,
        (items: readonly CatalogSummary[]) => (
          <CatalogMasonry
            feedLayout={feedLayout}
            getKey={(item) => item.id}
            spanAtAlignedRows
            items={items}
            platform={platform}
            renderItem={(item, onMediaSettled, index) => (
              <CatalogCard
                {...(renderFeedColophon
                  ? {
                      colophon: renderFeedColophon(
                        { type: "catalog", id: item.id },
                        item.title,
                      ),
                    }
                  : {})}
                item={item}
                onMediaSettled={onMediaSettled}
                onOpenCatalog={(catalog, opener) =>
                  openCatalog(catalog.id, opener)
                }
                priority={
                  activeFeed === "discover" && activeDestination === "home"
                    ? listMediaPriority(index)
                    : undefined
                }
                variant="feed"
              />
            )}
          />
        ),
      ),
    timeline: renderTimeline?.(
      activeFeed === "timeline" && activeDestination === "home",
    ) ?? (
      <TimelineFeed
        active={activeFeed === "timeline" && activeDestination === "home"}
        state={data.timeline}
      />
    ),
    inscriptions: renderInscriptions?.(
      activeFeed === "inscriptions" && activeDestination === "home",
    ) ?? <FeedMessage feed="discover" state="empty" />,
    calligraphy: renderCalligraphy?.(
      activeFeed === "calligraphy" && activeDestination === "home",
    ) ?? <FeedMessage feed="discover" state="empty" />,
  } satisfies Readonly<Record<HomeFeed, ReactNode>>;

  return (
    <div
      ref={rootRef}
      className={styles.homeSurface}
      data-active-home-feed={activeFeed}
      data-home-platform={platform}
      data-home-surface=""
      data-desktop-presentation={desktop ? "true" : undefined}
      tabIndex={-1}
    >
      <header
        className={styles.homeHeader}
        data-author-bar={headerEnd ? "" : undefined}
      >
        {desktop && (
          <h1 className={styles.desktopTitle}>{feedLabels[activeFeed]}</h1>
        )}
        {headerStart}
        <HomeTabs
          ref={tabMotion}
          activeFeed={activeFeed}
          desktop={desktop}
          onSelect={(feed) => pagerRef.current?.scrollToFeed(feed)}
        />
        <div ref={setFilterSlot} className={styles.filterHost} />
        {headerEnd ?? (
          <span aria-hidden="true" className={styles.settingsClearance} />
        )}
        <AndroidOpenInApp className={styles.androidAppLink} feed={activeFeed} />
      </header>
      <CatalogFilterSlot.Provider value={filterSlot}>
        <HomeFeedPager
          ref={pagerRef}
          activeFeed={activeFeed}
          onBeforeCommit={saveLeavingFeedScroll}
          onCommit={commitFeed}
          onProgress={updateTabProgress}
          panels={panels}
          platform={platform}
          primaryVisible={activeDestination === "home"}
          registerActiveScrollElement={registerActiveHomeScrollElement}
        />
      </CatalogFilterSlot.Provider>
    </div>
  );
};
