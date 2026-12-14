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
  InscriptionFilterOptions,
} from "@moya/contracts";
import { authorClient, AuthorRequestError } from "./author-data";
import { useAuthors } from "./author-context";
import { ContentCard } from "./content-card";
import { useProductShell } from "../product-shell/product-shell";
import { CatalogMasonry } from "../home/catalog-masonry";
import { isUltraWideCatalogMedia } from "../home/catalog-card";
import { listMediaPriority } from "../media/responsive-media";
// Owner decision 2026-10-09: the inscription filter is hidden, not removed.
const INSCRIPTION_FILTER_ENABLED = false;
const emptyFilters: InscriptionFilters = {
  dynasty: [],
  textAuthor: [],
  calligrapher: [],
  originalRegion: [],
  script: [],
};
/** A hidden filter must never stay applied, so restored filters are dropped. */
const restoredFilters = (filters: InscriptionFilters | undefined) =>
  INSCRIPTION_FILTER_ENABLED ? (filters ?? emptyFilters) : emptyFilters;
// The title search lives in the same hidden form, so it is dropped too.
const restoredSearch = (search: string | undefined) =>
  INSCRIPTION_FILTER_ENABLED ? (search ?? "") : "";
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
const ScopedDiscoveryFeed = ({
  kind,
  active,
}: {
  kind: "all" | "inscription";
  active: boolean;
}) => {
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
    top: 0,
    anchor: null as string | null,
  });
  const authReturnView = useAuthReturnView(`discovery:${kind}`, () => ({
    ...returnCapture.current,
    top: shell.readActiveScrollTop(),
    anchor: shell.activeContent?.id ?? returnCapture.current.anchor,
  }));
  const restoreDone = useRef(false);
  const [snapshot, setSnapshot] = useState<Snapshot>(
      () =>
        (author.cache.get(key) as Snapshot | undefined) ?? {
          items: [],
          cursor: null,
          filters: restoredFilters(authReturnView?.filters),
          search: restoredSearch(authReturnView?.search),
        },
    ),
    [draftFilters, setDraftFilters] = useState(snapshot.filters),
    [search, setSearch] = useState(snapshot.search),
    [options, setOptions] = useState<InscriptionFilterOptions | null>(null),
    [optionsError, setOptionsError] = useState(false),
    [busy, setBusy] = useState(false),
    [error, setError] = useState(""),
    [restart, setRestart] = useState(false);
  const state = useRef(snapshot),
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
    top: returnCapture.current.top,
    anchor: shell.activeContent?.id ?? null,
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
  const load = async (reset = false, confirmation = false) => {
    if (loading.current) return;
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
        const result = await authorClient.discovery({
          kind,
          pageSize: 12,
          filters: current.filters,
          search: current.search,
          after: reset ? 0 : (current.cursor?.nextAfter ?? 0),
          ...(!reset && current.cursor
            ? { sequence: current.cursor.sequence }
            : {}),
        });
        if (run !== epoch.current) return;
        setSnapshot((old) => ({
          ...old,
          items: reset ? result.items : [...old.items, ...result.items],
          cursor: result,
        }));
      }
      failed.current = null;
      setRestart(false);
    } catch (e) {
      if (run === epoch.current) {
        setRestart(e instanceof AuthorRequestError && e.status === 409);
        setError(e instanceof Error ? e.message : "内容加载失败");
        failed.current = { reset, confirmation };
      }
    } finally {
      if (run === epoch.current) {
        loading.current = false;
        setBusy(false);
      }
    }
  };
  useEffect(() => {
    setSnapshot(
      (author.cache.get(key) as Snapshot | undefined) ?? {
        items: [],
        cursor: null,
        filters: restoredFilters(authReturnView?.filters),
        search: restoredSearch(authReturnView?.search),
      },
    );
    return () => {
      epoch.current++;
      loading.current = false;
    };
  }, [key]);
  useEffect(() => {
    if (
      !author.checking &&
      active &&
      !state.current.cursor &&
      !loading.current &&
      !error
    )
      void load();
  }, [active, author.checking, key, error]);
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
    shell.restoreActiveScrollTop(authReturnView.top);
    if (authReturnView.anchor && !shell.activeContent) {
      const card = Array.from(
        document.querySelectorAll<HTMLElement>("[data-content-id]"),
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
  const readFilters = () =>
    authorClient
      .filters()
      .then((value) => {
        setOptions(value);
        setOptionsError(false);
      })
      .catch(() => setOptionsError(true));
  useEffect(() => {
    if (INSCRIPTION_FILTER_ENABLED && kind === "inscription")
      void readFilters();
  }, [kind]);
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
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((i) => i.isIntersecting)) void load();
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
            if (item) cards.set(`${item.target.type}:${item.target.id}`, item);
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
  const labels = {
    dynasty: "朝代",
    textAuthor: "撰文者",
    calligrapher: "书者",
    originalRegion: "原刻地区",
    script: "书体",
  } as const;
  return (
    <section
      ref={feed}
      aria-label={kind === "all" ? "发现内容" : "碑刻筛选结果"}
      data-analytics-sequence={snapshot.cursor?.sequence}
    >
      {INSCRIPTION_FILTER_ENABLED && kind === "inscription" && (
        <details data-inscription-filter="">
          <summary className="phase4-button">筛选碑刻</summary>
          {optionsError && (
            <p role="alert">
              筛选数据暂时无法读取{" "}
              <button
                className="phase4-button"
                onClick={() => void readFilters()}
              >
                重试读取筛选项
              </button>
            </p>
          )}
          {options &&
            Object.values(options).every(
              (d) =>
                d.values.length === 0 && d.unknown === 0 && d.unsupplied === 0,
            ) && <p>暂无可供筛选的碑刻数据</p>}
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (busy) return;
              state.current = {
                ...state.current,
                filters: draftFilters,
                search: search.trim(),
              };
              setSnapshot(state.current);
              void load(true);
            }}
          >
            <div className="phase4-filters">
              {(Object.keys(labels) as (keyof InscriptionFilters)[]).map(
                (dimension) => (
                  <fieldset key={dimension}>
                    <legend>{labels[dimension]}</legend>
                    {[
                      ...(options?.[dimension].values ?? []),
                      "@unknown",
                      "@unsupplied",
                    ].map((value) => (
                      <label key={value}>
                        <input
                          type="checkbox"
                          checked={draftFilters[dimension].includes(value)}
                          onChange={(e) =>
                            setDraftFilters((old) => ({
                              ...old,
                              [dimension]: e.target.checked
                                ? [...old[dimension], value]
                                : old[dimension].filter((v) => v !== value),
                            }))
                          }
                        />
                        {value === "@unknown"
                          ? "未知"
                          : value === "@unsupplied"
                            ? "未提供"
                            : value}
                      </label>
                    ))}
                  </fieldset>
                ),
              )}
            </div>
            <label>
              标题或别名
              <input
                value={search}
                maxLength={200}
                onChange={(e) => setSearch(e.target.value)}
              />
            </label>
            <div className="phase4-actions">
              <button type="submit" disabled={busy}>
                应用筛选
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => {
                  setDraftFilters(emptyFilters);
                  setSearch("");
                  state.current = {
                    ...state.current,
                    filters: emptyFilters,
                    search: "",
                  };
                  setSnapshot(state.current);
                  void load(true);
                }}
              >
                清除筛选
              </button>
            </div>
            <p className="phase4-muted">
              同一项可多选，不同项同时满足；原刻地区与现藏地不同。
            </p>
          </form>
        </details>
      )}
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
          !("target" in item) ||
          (kind === "inscription" && isUltraWideCard(item))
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

export const DiscoveryFeed = ({
  kind,
  active,
}: {
  kind: "all" | "inscription";
  active: boolean;
}) => {
  const author = useAuthors();
  return (
    <ScopedDiscoveryFeed
      key={`${author.viewer?.id ?? "guest"}:${kind}`}
      kind={kind}
      active={active}
    />
  );
};
