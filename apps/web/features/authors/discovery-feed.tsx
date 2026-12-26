"use client";
import {
  loadDiscoverPage,
  savePassed,
  type ListStart,
} from "./discover-queue-state";
import { DiscoverInterestCard } from "./discover-interest-card";
import {
  useDiscoverPreferences,
  useInterestOptions,
} from "../settings/discover-recommendations";
import { discoverRequestPreferences } from "../product-shell/preferences";
import { useDiscoverPassed } from "./discover-passed";
import { useAuthReturnView } from "../auth/auth-return";
import { useCallback, useEffect, useRef, useState } from "react";
import type {
  ContentCard as Card,
  DiscoveryPage,
  InscriptionFilters,
} from "@moya/contracts";
import type { ReactNode } from "react";
import { CatalogFilters, emptyFilters, hasFilters } from "./catalog-filters";
import { authorClient, AuthorRequestError } from "./author-data";
import { useAuthors } from "./author-context";
import { ContentCard } from "./content-card";
import { useProductShell } from "../product-shell/product-shell";
import { CatalogMasonry } from "../home/catalog-masonry";
import { isUltraWideCatalogMedia } from "../home/catalog-card";
import { listMediaPriority } from "../media/responsive-media";
const isUltraWideCard = (item: Card) =>
  isUltraWideCatalogMedia(item.media ?? undefined);
const interestEntry = { interestCard: true } as const;
interface Snapshot {
  items: Card[];
  cursor: DiscoveryPage | null;
  start?: ListStart;
  ordering?: Record<string, { ordinal: number; version: string }>;
  ended?: boolean;
  filters: InscriptionFilters;
  search: string;
}
export const FilteredInscriptions = ({ active }: { active: boolean }) => (
  <div data-phase4-inscriptions="">
    <DiscoveryFeed kind="inscription" active={active} />
  </div>
);
type FeedProps = { active: boolean } & (
  | { kind: "all" | "inscription"; children?: never }
  | { kind: "calligraphy"; children: ReactNode }
);
const ScopedDiscoveryFeed = ({ kind, active, children }: FeedProps) => {
  const author = useAuthors(),
    shell = useProductShell(),
    key = `discovery:${author.viewer?.id ?? "guest"}:${kind}`;
  const prefs = useDiscoverPreferences();
  const offerInterests =
    kind === "all" &&
    active &&
    !author.checking &&
    prefs.enabled &&
    !prefs.dismissed &&
    !Object.values(prefs.interests).some((v) => v?.length);
  const { options: interests } = useInterestOptions(
    author.viewer?.id ?? null,
    offerInterests,
  );
  const returnCapture = useRef({
    filters: emptyFilters,
    search: "",
    start: null as ListStart | null,
    count: 0,
  });
  const authReturnView = useAuthReturnView(`discovery:${kind}`, () => ({
    ...returnCapture.current,
    top: active ? shell.readActiveScrollTop() : null,
    anchor: active ? (shell.activeContent?.id ?? null) : null,
  }));
  const restoreDone = useRef(false);
  const [snapshot, setSnapshot] = useState<Snapshot>(
      () =>
        (author.cache.get(key) as Snapshot | undefined) ?? {
          items: [],
          cursor: null,
          filters:
            kind === "all"
              ? emptyFilters
              : (authReturnView?.filters ?? emptyFilters),
          search: kind === "all" ? "" : (authReturnView?.search ?? ""),
        },
    ),
    [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [restart, setRestart] = useState(false);
  // The ordinary calligraphy feed uses the paged Catalog, in its original order.
  const showAllBooks =
    kind === "calligraphy" && !hasFilters(snapshot.filters, snapshot.search);
  const state = useRef(snapshot),
    request = useRef<AbortController | null>(null),
    loading = useRef(false),
    epoch = useRef(0),
    sentinel = useRef<HTMLDivElement>(null),
    failed = useRef<{ reset: boolean; confirmation: boolean } | null>(null);
  state.current = snapshot;
  returnCapture.current = {
    filters: snapshot.filters,
    search: snapshot.search,
    start: snapshot.start ?? null,
    count: snapshot.items.length,
  };
  useEffect(() => {
    author.cache.set(key, snapshot);
  }, [key, snapshot, author.cache]);
  const feed = useRef<HTMLElement>(null);
  const [allPassed, setAllPassed] = useState(false);
  const confirmed = useRef("");
  const revalidated = useRef<string | null>(null);
  const observePass = useCallback((ordinals: number[]) => {
    const current = state.current,
      queue = current.start?.queue;
    if (!queue) return;
    void savePassed(queue, ordinals).then((progress) => {
      if (!progress || progress.queue !== queue || state.current !== current)
        return;
      const passed = new Set(progress.passed);
      setAllPassed(
        current.items.length > 0 &&
          current.items.every((item) => {
            const ordinal =
              current.ordering?.[item.target.type + ":" + item.target.id]
                ?.ordinal;
            return (
              ordinal !== undefined &&
              (ordinal <= progress.after || passed.has(ordinal))
            );
          }),
      );
    });
  }, []);
  useDiscoverPassed(
    feed,
    kind === "all" &&
      active &&
      !shell.activeContent &&
      !shell.activeProfile &&
      !shell.settingsOpen,
    snapshot,
    observePass,
  );
  const inCategory = (item: Card) =>
    kind === "all" || (item.target.type === "catalog" && item.kind === kind);
  const load = async (reset = false, confirmation = false) => {
    if (
      loading.current ||
      (kind === "calligraphy" &&
        !hasFilters(state.current.filters, state.current.search))
    )
      return;
    loading.current = true;
    const run = ++epoch.current;
    setBusy(true);
    setError("");
    const current = state.current;
    try {
      if (kind === "all") {
        const personal = await loadDiscoverPage({
          owner: author.viewer?.id ?? null,
          cursor: current.cursor
            ? {
                queue: current.cursor.sequence,
                after: current.cursor.nextAfter,
              }
            : null,
          start: current.start ?? authReturnView?.start ?? null,
          restore: !!authReturnView && !restoreDone.current,
          reset,
          current: () => run === epoch.current,
          preferences: discoverRequestPreferences,
        });
        if (run !== epoch.current) return;
        const { page, start, replace } = personal;
        const ordering = { ...(replace ? {} : current.ordering) };
        page.items.forEach((item, index) => {
          ordering[item.target.type + ":" + item.target.id] = {
            ordinal: page.ordinals[index]!,
            version: page.rankingVersion,
          };
        });
        setAllPassed(false);
        setSnapshot({
          ...current,
          items: replace ? page.items : [...current.items, ...page.items],
          start,
          ordering,
          cursor: {
            items: [],
            sequence: page.queue,
            nextAfter:
              page.ordinals.at(-1) ?? current.cursor?.nextAfter ?? start.after,
            hasMore: page.hasMore,
          },
          ended:
            confirmation && !replace && !page.hasMore && !page.items.length,
        });
        if (personal.guestRecovery) void author.refresh();
      } else {
        const controller = new AbortController();
        request.current = controller;
        const result = await authorClient.discovery(
          {
            kind,
            pageSize: kind === "calligraphy" ? 24 : 12,
            filters: current.filters,
            search: current.search,
            after: reset ? 0 : (current.cursor?.nextAfter ?? 0),
            ...(!reset && current.cursor
              ? { sequence: current.cursor.sequence }
              : {}),
          },
          controller.signal,
        );
        if (run !== epoch.current) return;
        const items = result.items.filter(inCategory);
        setSnapshot((old) => ({
          ...old,
          items: reset ? items : [...old.items, ...items],
          cursor: result,
        }));
      }
      failed.current = null;
      setRestart(false);
    } catch (e) {
      if (run === epoch.current) {
        setRestart(e instanceof AuthorRequestError && e.status === 409);
        const tooLong =
          kind !== "all" &&
          e instanceof AuthorRequestError &&
          [414, 431].includes(e.status);
        setError(
          tooLong
            ? "筛选条件过长，请减少选项或缩短关键词"
            : e instanceof Error
              ? e.message
              : "内容加载失败",
        );
        failed.current = { reset, confirmation };
      }
    } finally {
      if (run === epoch.current) {
        loading.current = false;
        setBusy(false);
      }
    }
  };
  useEffect(
    () => () => {
      epoch.current++;
      request.current?.abort();
      loading.current = false;
    },
    [],
  );
  useEffect(() => {
    if (
      !author.checking &&
      active &&
      !showAllBooks &&
      !state.current.cursor &&
      !loading.current &&
      !error
    )
      void load();
  }, [
    active,
    author.checking,
    key,
    error,
    showAllBooks,
    snapshot.filters,
    snapshot.search,
  ]);
  useEffect(() => {
    if (
      !authReturnView ||
      restoreDone.current ||
      author.checking ||
      loading.current ||
      busy ||
      error ||
      !snapshot.cursor
    )
      return;
    if (
      snapshot.items.length < authReturnView.count &&
      snapshot.cursor.hasMore
    ) {
      void load();
      return;
    }
    if (!active) return;
    restoreDone.current = true;
    if (authReturnView.top === null) return;
    shell.restoreActiveScrollTop(authReturnView.top);
    if (authReturnView.anchor && !shell.activeContent) {
      const card = Array.from(
        feed.current?.querySelectorAll<HTMLElement>("[data-content-id]") ?? [],
      ).find((node) => node.dataset.contentId === authReturnView.anchor);
      card?.scrollIntoView?.({ block: "nearest" });
    }
  }, [active, authReturnView, author.checking, busy, error, snapshot]);
  useEffect(() => {
    if (
      kind !== "all" ||
      !active ||
      !allPassed ||
      busy ||
      error ||
      !snapshot.cursor ||
      snapshot.cursor.hasMore ||
      snapshot.ended
    )
      return;
    const boundary = snapshot.cursor.sequence + ":" + snapshot.cursor.nextAfter;
    if (confirmed.current === boundary) return;
    confirmed.current = boundary;
    void load(false, true);
  }, [kind, active, allPassed, busy, error, snapshot]);
  const applyFilters = (filters: InscriptionFilters, search: string) => {
    if (filters === snapshot.filters && search === snapshot.search) return;
    // Invalidate pagination and revalidation before displaying the new criteria.
    epoch.current++;
    request.current?.abort();
    loading.current = false;
    restoreDone.current = true;
    failed.current = null;
    setRestart(false);
    setBusy(false);
    setError("");
    state.current = { items: [], cursor: null, filters, search };
    setSnapshot(state.current);
    shell.restoreActiveScrollTop(0);
  };
  useEffect(() => {
    if (
      !sentinel.current ||
      !active ||
      shell.activeContent ||
      shell.activeProfile ||
      busy ||
      error ||
      !snapshot.cursor?.hasMore
    )
      return;
    const cursor = snapshot.cursor;
    const observer = new IntersectionObserver(
      (entries) => {
        if (
          state.current.cursor === cursor &&
          entries.some((i) => i.isIntersecting)
        )
          void load();
      },
      { rootMargin: "300px" },
    );
    observer.observe(sentinel.current);
    return () => observer.disconnect();
  }, [
    active,
    shell.activeContent,
    shell.activeProfile,
    busy,
    error,
    snapshot.cursor,
  ]);
  // Cached cards are checked again on a return (leaving the feed or closing
  // a page over it) and on a new listRevision, never on a passive session
  // check alone. Cards read while nothing was cached are already current.
  const revalidationKey = `${key}:${author.listRevision}`;
  useEffect(() => {
    if (!active || shell.activeContent || shell.activeProfile) {
      revalidated.current = null;
      return;
    }
    if (author.checking) return;
    if (!state.current.items.length) revalidated.current = revalidationKey;
    if (loading.current || revalidated.current === revalidationKey) return;
    const run = epoch.current;
    let cancelled = false;
    const revalidate = async () => {
      const original = state.current.items;
      const cards = new Map<string, Card>();
      try {
        for (let offset = 0; offset < original.length; offset += 12) {
          if (cancelled || run !== epoch.current) return;
          const batch = await Promise.all(
            original.slice(offset, offset + 12).map((i) =>
              authorClient.card(i.target).catch((e) => {
                if (e instanceof AuthorRequestError && e.status === 404)
                  return null;
                throw e;
              }),
            ),
          );
          for (const item of batch)
            if (item && inCategory(item))
              cards.set(`${item.target.type}:${item.target.id}`, item);
        }
        if (cancelled || run !== epoch.current) return;
        revalidated.current = revalidationKey;
        setSnapshot((old) => ({
          ...old,
          items: old.items.flatMap((item) => {
            const key = `${item.target.type}:${item.target.id}`;
            return original.some(
              (i) =>
                i.target.type === item.target.type &&
                i.target.id === item.target.id,
            )
              ? cards.has(key)
                ? [cards.get(key)!]
                : []
              : [item];
          }),
        }));
      } catch {
        /* Uncertain network state never withdraws cached content. */
      }
    };
    void revalidate();
    return () => {
      cancelled = true;
    };
  }, [
    active,
    author.checking,
    revalidationKey,
    shell.activeContent,
    shell.activeProfile,
  ]);
  const showInterestCard =
    offerInterests && interests.length >= 4 && snapshot.items.length >= 6;
  const rows: readonly (Card | typeof interestEntry)[] = showInterestCard
    ? [...snapshot.items.slice(0, 6), interestEntry, ...snapshot.items.slice(6)]
    : snapshot.items;
  const controls = kind !== "all" && (
    <CatalogFilters
      active={active}
      kind={kind}
      filters={snapshot.filters}
      search={snapshot.search}
      onApply={applyFilters}
    />
  );
  if (showAllBooks)
    return (
      <section aria-label="书帖">
        {controls}
        {children}
      </section>
    );
  return (
    <section
      ref={feed}
      aria-label={
        kind === "all"
          ? "发现内容"
          : kind === "calligraphy"
            ? "书帖筛选结果"
            : "碑刻筛选结果"
      }
      data-analytics-sequence={snapshot.cursor?.sequence}
    >
      {controls}
      {/*
        The visible feed's first cards load first (likely the page's LCP).
        The inscription tab stays two-column on phone and tablet whatever the
        single-column setting says.
      */}
      <CatalogMasonry
        items={rows}
        getKey={(i) =>
          "target" in i ? i.target.type + ":" + i.target.id : "interest-card"
        }
        spanAtAlignedRows={kind === "all"}
        isFullSpan={(item) =>
          !("target" in item) || (kind !== "all" && isUltraWideCard(item))
        }
        feedLayout={
          kind === "all" || shell.platform === "pc"
            ? shell.feedLayout
            : "double"
        }
        platform={shell.platform}
        renderItem={(item, onMediaSettled, index) => {
          if (!("target" in item))
            return <DiscoverInterestCard options={interests} />;
          const placement =
            snapshot.ordering?.[item.target.type + ":" + item.target.id];
          const card = (
            <ContentCard
              item={item}
              showCalligraphyPeriod={kind === "calligraphy"}
              onMediaSettled={onMediaSettled}
              priority={active ? listMediaPriority(index) : undefined}
            />
          );
          return placement ? (
            <div
              style={{ display: "contents" }}
              data-discover-ordinal={placement.ordinal}
              data-discover-version={placement.version}
            >
              {card}
            </div>
          ) : (
            card
          );
        }}
      />
      {!busy && !error && snapshot.cursor && !snapshot.items.length && (
        <p role="status">没有符合条件的内容</p>
      )}
      {error && (
        <div role="alert">
          <p>{error}</p>
          <button
            className="phase4-button"
            onClick={() =>
              void load(
                restart || failed.current?.reset || false,
                !restart && Boolean(failed.current?.confirmation),
              )
            }
          >
            {restart ? "重新加载内容（顺序将更新）" : "重试"}
          </button>
        </div>
      )}
      {/*
        The footer keeps one stable 加载更多 element across loads and every
        re-render above (author, shell or publishing progress updates): the
        button stays mounted while a page loads (disabled, aria-busy) and the
        status text sits beside it, so nothing is torn down and re-created
        while the sentinel keeps fetching.
      */}
      <div ref={sentinel} className="phase4-load">
        {snapshot.cursor?.hasMore ? (
          <button
            aria-busy={busy || undefined}
            className="phase4-button"
            disabled={busy}
            onClick={() => void load()}
            type="button"
          >
            加载更多
          </button>
        ) : null}
        {snapshot.ended && (
          <>
            <span role="status">已看完全部内容</span>
            <button
              className="phase4-button"
              type="button"
              onClick={() => void load(true)}
            >
              再看一轮
            </button>
          </>
        )}
        {busy ? <span role="status">正在加载…</span> : null}
      </div>
    </section>
  );
};

export const DiscoveryFeed = (props: FeedProps) => {
  const author = useAuthors();
  return (
    <ScopedDiscoveryFeed
      key={`${author.viewer?.id ?? "guest"}:${props.kind}`}
      {...props}
    />
  );
};
