"use client";
import { useEffect, useMemo, useRef, useState } from "react";
import type {
  AuthorProfile,
  ContentCard as Card,
  UserWork,
} from "@moya/contracts";
import {
  authorClient,
  AuthorRequestError,
  CARD_GALLERY_MAXIMUM,
} from "./author-data";
import { useAuthors } from "./author-context";
import { peekAuthorBadge } from "./author-badges";
import { contentKey, readLocalHistory } from "./local-library";
import { resolveLocalContent } from "./local-content-list";
import { CatalogMasonry } from "../home/catalog-masonry";
import { useProductShell } from "../product-shell/product-shell";
import { ContentCard } from "./content-card";
import { ProfileReadingGrid } from "./profile-reading-grid";
import type { ProfileCardDisplay } from "./profile-reading-grid";
import {
  forgetAuthorWorkSnapshots,
  recordWorkSnapshots,
  workReadCurrent,
  workSnapshotToken,
} from "./work-snapshots";
import type { WorkSnapshotToken } from "./work-snapshots";
import { setOwnWorkAudience } from "./own-work-audience";
import { DraftsCard } from "../publishing/ui/drafts/drafts-card";
import {
  WORK_EXCERPT_MAXIMUM,
  codePointLength,
  normalizePublishingBody,
} from "../publishing/publishing-data";
import type { ProfileTab } from "../product-shell/product-history";

/**
 * The opening of a work body for its card: the shared normalization, then at
 * most the excerpt maximum in code points, trimmed after cutting (the same
 * excerpt the discovery feed builds).
 */
export const workCardExcerpt = (body: string): string => {
  const normalized = normalizePublishingBody(body);
  return codePointLength(normalized) <= WORK_EXCERPT_MAXIMUM
    ? normalized
    : [...normalized].slice(0, WORK_EXCERPT_MAXIMUM).join("").trim();
};

/**
 * A Works tab card from the work itself, showing the same still the Home
 * feed shows: `coverSrc` is the revision's card cover under its edit and
 * cover crop (M03). Only a work record without the field at all falls back
 * to the cover entry's display image; `null` is the account saying this
 * revision has no presentable cover, and then the card is its text. The
 * entry named by `coverMediaId` (else the first media) still supplies the
 * card's identity, the LIVE indicator and the placeholder colour. When the
 * work carries `coverRenditions`, the candidate that is `coverSrc` gives the
 * cover's own size, so the box reserved before the image loads matches
 * Home's; without them the measurements stay the display image's. The
 * author's feed framing travels as Home's cards carry it: each shown image's
 * own, and `coverFeed` on the card image (sent only without a cover
 * composition). The body's opening rides along so an untitled card shows
 * real text instead of nothing (C07).
 */
export const workCard = (work: UserWork): Card => {
  const cover =
    work.media.find((media) => media.id === work.coverMediaId) ??
    work.media[0] ??
    null;
  const src =
    work.coverSrc === undefined ? (cover?.src ?? null) : work.coverSrc;
  const anchor =
    src === null
      ? undefined
      : work.coverRenditions?.find((entry) => entry.src === src);
  const excerpt = workCardExcerpt(work.text);
  // The same shown images a feed card lists: the work's display stills in
  // order, the Live flag instead of motion, capped like the Backend's cards.
  const gallery = work.media.slice(0, CARD_GALLERY_MAXIMUM).map((entry) => {
    // Card candidates stop at the still itself, like the Backend's cards.
    const renditions = entry.renditions?.filter(
      (candidate) =>
        candidate.width <= entry.width && candidate.height <= entry.height,
    );
    return {
      id: entry.id,
      src: entry.src,
      width: entry.width,
      height: entry.height,
      ...(entry.kind === "live" ? { live: true } : {}),
      ...(renditions === undefined || renditions.length === 0
        ? {}
        : { renditions }),
      ...(entry.placeholderColor === undefined
        ? {}
        : { placeholderColor: entry.placeholderColor }),
      ...(entry.feed === undefined ? {} : { feed: entry.feed }),
    };
  });
  return {
    target: { type: "work", id: work.id },
    title: work.title,
    ...(excerpt === "" ? {} : { excerpt }),
    aliases: [],
    kind: null,
    authorId: work.authorId,
    firstPublishedAt: work.firstPublishedAt,
    live: cover?.kind === "live" && src !== null,
    media:
      cover === null || src === null
        ? null
        : {
            id: cover.id,
            src,
            width: anchor?.width ?? cover.width,
            height: anchor?.height ?? cover.height,
            ...(anchor === undefined || work.coverRenditions === undefined
              ? {}
              : { renditions: work.coverRenditions }),
            ...(cover.placeholderColor === undefined
              ? {}
              : { placeholderColor: cover.placeholderColor }),
            ...(work.coverFeed === undefined ? {} : { feed: work.coverFeed }),
          },
    ...(cover === null || src === null || gallery.length === 0
      ? {}
      : { gallery, mediaCount: work.media.length }),
  };
};
interface ListState {
  items: Card[];
  /** Preserve server boundaries across hidden rows and duplicate keys. */
  pages?: { items: Card[]; checkedAt: number }[];
  display?: Map<Card, ProfileCardDisplay>;
  page: number;
  total: number;
  /** What the list answers; a change rebuilds it from page one. */
  listKey: string;
  startedAt?: number;
  token?: WorkSnapshotToken;
}
const PAGE_SIZE = 12;
const RECHECK_WINDOW = 30_000;
const MAX_WINDOW_AGE = 30 * 60_000;
const LIST_LIMIT = 12;
const entryKey = (card: Card) => `${card.target.type}:${card.target.id}`;
const expired = (list: ListState, now: number) =>
  list.startedAt !== undefined &&
  (now < list.startedAt || now - list.startedAt >= MAX_WINDOW_AGE);
const stale = (checkedAt: number, now: number) =>
  now < checkedAt || now - checkedAt >= RECHECK_WINDOW;

// The owning profile has already restored its scroll position. Prefer the
// focused opener when visible, otherwise use the first card below the tabs.
// Drafts are outside the server sequence in both layouts.
const visiblePage = (
  root: HTMLElement | null | undefined,
  pages: NonNullable<ListState["pages"]>,
) => {
  if (!root) return 1;
  const tabs = root
    .closest("[data-author-profile]")
    ?.querySelector('[role="tablist"]');
  const top = Math.max(0, tabs?.getBoundingClientRect().bottom ?? 0);
  const selector = "[data-content-type][data-content-id]";
  const onScreen = (node: Element) => {
    const rect = node.getBoundingClientRect();
    return (
      rect.height > 0 && rect.bottom > top && rect.top < window.innerHeight
    );
  };
  let card = document.activeElement?.closest<HTMLElement>(selector);
  if (!card || !root.contains(card) || !onScreen(card)) {
    card = null;
    for (const node of root.querySelectorAll<HTMLElement>(selector)) {
      if (!onScreen(node)) continue;
      card = node;
      break;
    }
  }
  if (!card) return 1;
  const key = `${card.dataset.contentType}:${card.dataset.contentId}`;
  return Math.max(
    1,
    pages.findIndex((page) =>
      page.items.some((item) => entryKey(item) === key),
    ) + 1,
  );
};
const visibleCards = (list: ListState) => {
  const { token, items } = list;
  if (!token) return items;
  const latest = workSnapshotToken();
  if (token.epoch !== latest.epoch || token.account !== latest.account)
    return [];
  if (token.generation === latest.generation) return items;
  return items.filter(
    (item) =>
      item.target.type !== "work" ||
      !item.authorId ||
      workReadCurrent(token, item.authorId, item.target.id),
  );
};
/** The owner's drafts card, placed before the works in the Works tab. */
const draftsEntry = { drafts: true } as const;
type ListEntry = Card | typeof draftsEntry;
const isDraftsEntry = (entry: ListEntry): entry is typeof draftsEntry =>
  "drafts" in entry;
interface Read {
  page: number;
  /** A changed page one rebuilds through here; a return, through what is seen. */
  through?: number | "visible";
  /** A return: a fresh page one keeps the list, a stable one the other pages. */
  resume?: boolean;
}
export const ProfileList = ({
  authorId,
  tab,
  entryId,
  owner,
  active,
}: {
  authorId: string | null;
  tab: Exclude<ProfileTab, "comments">;
  entryId: string;
  owner: boolean;
  active: boolean;
}) => {
  const context = useAuthors(),
    shell = useProductShell(),
    viewer = context.viewer?.id ?? null,
    self = owner && authorId !== null && viewer === authorId,
    suspended = context.checking || context.sessionError,
    guestFavorites =
      authorId === null && tab === "favorites" ? context.guestFavorites : null,
    collectionRevision =
      (self || authorId === null) && (tab === "favorites" || tab === "likes")
        ? context.collectionRevisions[tab]
        : 0,
    // Guest favorites by content: a reread of the same items changes nothing.
    listKey = `${context.listRevision}:${collectionRevision}:${guestFavorites?.map(contentKey).join(" ") ?? ""}`,
    // Keep independent scroll entries. An owner's grid can also seed another
    // entry for the same author without sharing with a different reader.
    cacheKey = `list:${viewer ?? "guest"}:${entryId}:${authorId ?? "guest"}:${tab}`,
    ownKey = tab === "works" && self ? `own-works:${viewer}` : null;
  const [list, setList] = useState<ListState>(() => {
      const cached = (context.cache.get(cacheKey) ??
        (ownKey && context.cache.get(ownKey))) as ListState | undefined;
      return cached && !expired(cached, Date.now())
        ? cached
        : {
            items: [],
            page: 0,
            total: 0,
            listKey,
          };
    }),
    [busy, setBusy] = useState(false),
    [error, setError] = useState("");
  const epoch = useRef(0),
    // The triggers the list last answered while active.
    answered = useRef<string | null>(null),
    loading = useRef(false),
    failed = useRef<Read | null>(null),
    sentinel = useRef<HTMLDivElement>(null),
    listRef = useRef(list);
  listRef.current = list;
  const save = (next: ListState) => {
    listRef.current = next;
    setList(next);
    context.cache.delete(cacheKey);
    context.cache.set(cacheKey, next);
    if (ownKey) context.cache.set(ownKey, next);
    const lists = [...context.cache.keys()].filter((key) =>
      key.startsWith("list:"),
    );
    if (lists.length > LIST_LIMIT) context.cache.delete(lists[0]!);
  };
  const readPage = async (
    page: number,
    token: WorkSnapshotToken,
    current: () => boolean,
    display: Map<Card, ProfileCardDisplay>,
  ) => {
    if (!authorId) throw new Error("账户列表不可用");
    if (tab === "works") {
      const result = await authorClient.workCards(authorId, page);
      if (!current()) return null;
      if (result === null) {
        const full = await authorClient.works(authorId, page);
        if (!current()) return null;
        if (
          self &&
          full.items.some((work) => !work.canEdit || work.authorId !== authorId)
        )
          throw new AuthorRequestError(401, "账户状态已变化，请重试读取");
        const works = full.items.filter(
          (work) =>
            work.authorId === authorId &&
            (self ||
              (work.available &&
                !work.canEdit &&
                work.visibility === undefined)) &&
            workReadCurrent(token, authorId, work.id),
        );
        recordWorkSnapshots(works, token);
        const items = works.map((work) => {
          const card = workCard(work);
          if (self)
            display.set(card, {
              imageCount: work.media.length,
              openOnly:
                !work.available ||
                work.visibility !== "public" ||
                work.publiclyVisible !== true,
              shareTitle: "作品",
            });
          return card;
        });
        return { items, total: full.total, received: full.items.length };
      }
      // A cover is not a complete work: a card only seeds a provisional
      // Detail, with the same account and withdrawal fence. Its byline is the
      // confirmed viewer on 我, else the open profile or the author's badge;
      // without one the card seeds nothing.
      const byline = self
        ? context.viewer
        : ((context.cache.get(`profile:${authorId}`) as
            AuthorProfile | undefined) ??
          peekAuthorBadge(viewer ?? "guest", authorId));
      if (
        self &&
        result.items.some(
          (item) =>
            item.visibility === undefined || item.card.authorId !== authorId,
        )
      )
        throw new AuthorRequestError(401, "账户状态已变化，请重试读取");
      const items: Card[] = [];
      const seeds: UserWork[] = [];
      for (const item of result.items) {
        const { card, mediaCount, visibility, publiclyVisible } = item;
        if (
          card.authorId !== authorId ||
          (!self &&
            (!item.available ||
              item.ownerVersion ||
              visibility !== undefined)) ||
          !workReadCurrent(token, authorId, card.target.id)
        )
          continue;
        if (self && visibility !== undefined && publiclyVisible !== undefined)
          setOwnWorkAudience(authorId, card.target.id, {
            visibility,
            publiclyVisible,
          });
        if (byline) {
          // A works card carries only its cover (no gallery): the seed's one
          // still, without motion until the Detail's read.
          const stills: NonNullable<Card["gallery"]> = card.media
            ? [card.media]
            : [];
          seeds.push({
            id: card.target.id,
            authorId,
            authorName: byline.displayName,
            ...(byline.studioName === undefined
              ? {}
              : { authorStudioName: byline.studioName }),
            title: card.title,
            text: card.excerpt ?? "",
            media: stills.map((still) => {
              const media = { ...still, kind: "static" as const };
              delete media.live;
              return media;
            }),
            firstPublishedAt: card.firstPublishedAt,
            version: 0,
            canEdit: self,
            available: item.available,
            ...(visibility === undefined ? {} : { visibility }),
            ...(publiclyVisible === undefined ? {} : { publiclyVisible }),
          });
        }
        // A still can belong to an edit while an older revision is public.
        // No image does not prove the two titles are the same, either.
        display.set(card, {
          imageCount: mediaCount,
          openOnly:
            item.ownerVersion ||
            !item.available ||
            (self && (visibility !== "public" || publiclyVisible !== true)),
          ...(self ? { shareTitle: "作品" } : {}),
        });
        items.push(card);
      }
      recordWorkSnapshots(seeds, token, true);
      return { items, total: result.total, received: result.items.length };
    }
    if (tab !== "favorites" && tab !== "likes")
      throw new Error("账户列表不可用");
    const result = await authorClient.collection(authorId, tab, page);
    return { ...result, received: result.items.length };
  };
  const load = async (request: Read) => {
    if (loading.current || !active || suspended) return;
    const token = workSnapshotToken();
    const old = listRef.current;
    const before = old.pages ?? [];
    const canKeep =
      before.length === old.page &&
      old.token !== undefined &&
      old.token.epoch === token.epoch &&
      old.token.account === token.account &&
      visibleCards(old).length === old.items.length;
    // As on Android, a return inside the window of page one's last check
    // keeps the list as it is.
    if (
      request.resume &&
      canKeep &&
      before[0] !== undefined &&
      !stale(before[0].checkedAt, Date.now())
    )
      return;
    loading.current = true;
    const run = ++epoch.current;
    const current = () =>
      run === epoch.current && token.epoch === authorClient.accountEpoch();
    // Never carry an older permission decision into a later page's new token.
    const q: Read =
      request.page > 1 && !canKeep
        ? { page: 1, through: request.page }
        : request;
    setBusy(true);
    setError("");
    try {
      const display = new Map<Card, ProfileCardDisplay>();
      const local =
        tab === "history"
          ? readLocalHistory(viewer)
          : authorId !== null
            ? null
            : (guestFavorites ?? []);
      const fetchPage = async (page: number) => {
        const slice = local?.slice((page - 1) * PAGE_SIZE, page * PAGE_SIZE);
        const result =
          local && slice
            ? {
                items: await resolveLocalContent(slice, authorClient.card),
                total: local.length,
                received: slice.length,
              }
            : await readPage(page, token, current, display);
        if (!current() || result === null) return null;
        return {
          items: result.items,
          checkedAt: Date.now(),
          total:
            result.received < PAGE_SIZE
              ? Math.min(result.total, page * PAGE_SIZE)
              : result.total,
        };
      };
      const first = await fetchPage(q.page);
      if (!current() || !first) return;
      type Page = NonNullable<Awaited<ReturnType<typeof fetchPage>>>;
      const stable = (page: number, answer: Page) => {
        const prior = before[page - 1]?.items;
        return (
          answer.total === old.total &&
          prior !== undefined &&
          prior.length === answer.items.length &&
          answer.items.every((item, i) => {
            const cached = prior[i]!;
            return (
              entryKey(item) === entryKey(cached) &&
              display.get(item)?.openOnly === old.display?.get(cached)?.openOnly
            );
          })
        );
      };
      let pages = q.page === 1 ? [] : [...before];
      let total = first.total;
      let startedAt = q.page === 1 ? first.checkedAt : old.startedAt;
      let anchor = 1;
      let visible: Page | null = null;
      // A stable first page lets an ordinary return check just the page the
      // reader sees. Rechecking one page never extends another page's age.
      const root = sentinel.current?.parentElement;
      if (q.resume && canKeep && old.page > 1 && stable(1, first)) {
        if (before.some((page) => stale(page.checkedAt, first.checkedAt)))
          anchor = visiblePage(root, before);
        if (
          anchor > 1 &&
          stale(before[anchor - 1]!.checkedAt, first.checkedAt)
        ) {
          visible = await fetchPage(anchor);
          if (!current() || !visible) return;
          total = visible.total;
        }
        if (!visible || stable(anchor, visible)) {
          pages = [...before];
          pages[0] = first;
          if (visible) pages[anchor - 1] = visible;
          startedAt = old.startedAt;
        }
      }
      if (pages.length < q.page) {
        pages.push(first);
        // A changed order or total requires contiguous pages. Reuse the
        // already-read anchor and stop as soon as the last page is known.
        // Later pages load again on scroll.
        const through =
          q.through === "visible"
            ? visiblePage(root, before)
            : (q.through ?? q.page);
        for (
          let page = q.page + 1;
          page <= through && (page - 1) * PAGE_SIZE < total;
          page++
        ) {
          const result =
            page === anchor && visible ? visible : await fetchPage(page);
          if (!current() || !result) return;
          pages.push(result);
          total = result.total;
        }
      }
      failed.current = null;
      pages.length = Math.min(
        pages.length,
        Math.max(1, Math.ceil(total / PAGE_SIZE)),
      );
      const unique = new Map<string, Card>();
      for (const page of pages)
        for (const item of page.items) {
          const key = entryKey(item);
          if (!unique.has(key)) unique.set(key, item);
          // Preserve metadata for both copies of a repeated boundary key.
          const cached = old.display?.get(item);
          if (cached && !display.has(item)) display.set(item, cached);
        }
      const kept = [...unique.values()].slice(0, total);
      save({
        ...old,
        items: kept,
        display,
        pages,
        page: pages.length,
        total,
        listKey,
        startedAt: startedAt ?? first.checkedAt,
        token,
      });
    } catch (e) {
      if (current()) {
        failed.current = q;
        if (
          e instanceof AuthorRequestError &&
          [401, 403, 404, 410].includes(e.status)
        ) {
          if (authorId && tab === "works") forgetAuthorWorkSnapshots(authorId);
          for (const key of context.cache.keys())
            if (
              key.startsWith("list:") &&
              key.endsWith(`:${authorId ?? "guest"}:${tab}`)
            )
              context.cache.delete(key);
          save({
            ...old,
            items: [],
            display: new Map(),
            page: 0,
            total: 0,
            pages: [],
          });
          failed.current = { page: 1 };
        }
        setError(e instanceof Error ? e.message : "列表加载失败");
      }
    } finally {
      if (run === epoch.current) {
        loading.current = false;
        setBusy(false);
      }
    }
  };
  const next = () => {
    const old = listRef.current;
    if (old.page * PAGE_SIZE < old.total) void load({ page: old.page + 1 });
  };
  useEffect(() => {
    if (!active) {
      answered.current = null;
      return;
    }
    // A session check alone (focus, another tab) changes nothing listed.
    const triggers = `${viewer}:${listKey}`;
    if (suspended || answered.current === triggers) return;
    answered.current = triggers;
    const old = listRef.current;
    const changed = old.listKey !== listKey;
    // As on Android, an untouched tail expires even if the head stayed fresh.
    if (expired(old, Date.now())) {
      save({
        ...old,
        items: [],
        pages: [],
        display: new Map(),
        page: 0,
        total: 0,
      });
      void load({ page: 1 });
    } else {
      void load({ page: 1, through: "visible", resume: !changed });
    }
    return () => {
      // An interrupted read runs again once the session is confirmed. Its
      // finally no longer matches the epoch, so clear busy here: a short
      // return may keep the list without reading.
      if (loading.current) {
        answered.current = null;
        setBusy(false);
      }
      epoch.current++;
      loading.current = false;
    };
  }, [active, suspended, viewer, listKey]);
  // Drafts are private: only the signed-in account viewing its own Works tab
  // gets the card; visitors and guests never do.
  const draftsOwner =
    tab === "works" && self && !context.sessionError ? authorId : null;
  const displayed = context.sessionError ? [] : visibleCards(list);
  const entries = useMemo<ListEntry[]>(
    () => (draftsOwner === null ? displayed : [draftsEntry, ...displayed]),
    [draftsOwner, displayed],
  );
  useEffect(() => {
    if (
      !sentinel.current ||
      !active ||
      suspended ||
      busy ||
      error ||
      list.page === 0 ||
      list.page * PAGE_SIZE >= list.total
    )
      return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((i) => i.isIntersecting)) next();
      },
      { rootMargin: "200px" },
    );
    observer.observe(sentinel.current);
    return () => observer.disconnect();
  }, [active, suspended, busy, error, list.page, list.total]);
  if (tab === "history" && !owner) return <p>浏览历史仅自己可见。</p>;
  return (
    <div>
      {!authorId && tab === "favorites" && (
        <p className="phase4-muted">
          收藏保存在此浏览器；登录后可合并到账户。清除浏览器数据可能移除本机收藏。
        </p>
      )}
      {shell.feedLayout === "single" ? (
        <ProfileReadingGrid
          items={displayed}
          display={list.display}
          platform={shell.platform}
          active={active}
          label={
            {
              works: "作品展读",
              favorites: "收藏展读",
              likes: "喜欢的作品",
              history: "浏览历史",
            }[tab]
          }
        />
      ) : (
        <CatalogMasonry<ListEntry>
          items={entries}
          getKey={(i) =>
            isDraftsEntry(i) ? "drafts" : `${i.target.type}:${i.target.id}`
          }
          isFullSpan={(i) =>
            !isDraftsEntry(i) &&
            !!i.media &&
            i.media.width / i.media.height >= 2.4
          }
          platform={shell.platform}
          feedLayout={shell.feedLayout}
          renderItem={(item, onMediaSettled) =>
            isDraftsEntry(item) ? (
              draftsOwner === null ? null : (
                <DraftsCard
                  accountId={draftsOwner}
                  active={active && !suspended}
                  onSettled={onMediaSettled}
                />
              )
            ) : (
              <ContentCard
                item={item}
                {...list.display?.get(item)}
                onMediaSettled={onMediaSettled}
              />
            )
          }
        />
      )}
      {error ? (
        <div role="alert">
          <p>{error}</p>
          <button
            className="phase4-button"
            onClick={() => {
              if (failed.current) void load(failed.current);
            }}
          >
            重试
          </button>
        </div>
      ) : !busy &&
        !displayed.length &&
        (shell.feedLayout !== "single" || list.page > 0) ? (
        <p>暂无可显示的内容</p>
      ) : null}
      <div ref={sentinel} className="phase4-load">
        {busy ||
        (shell.feedLayout === "single" && list.page === 0 && !error) ? (
          <span role="status">正在加载…</span>
        ) : !error && list.page * PAGE_SIZE < list.total ? (
          <button className="phase4-button" onClick={next}>
            加载更多
          </button>
        ) : null}
      </div>
    </div>
  );
};
