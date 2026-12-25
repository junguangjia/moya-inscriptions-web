// @vitest-environment jsdom
import { act, StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { Root } from "react-dom/client";

const {
  works,
  workCards,
  collection,
  identity,
  author,
  draftsCard,
  cardItems,
  layout,
  readingGrid,
} = vi.hoisted(() => ({
  works: vi.fn(),
  workCards: vi.fn(),
  collection: vi.fn(),
  // Whom the author client reads for; an account change starts a new epoch.
  identity: { account: null as string | null, epoch: 0 },
  cardItems: [] as import("@moya/contracts").ContentCard[],
  author: {
    cache: new Map<string, unknown>(),
    viewer: null as { id: string; displayName?: string } | null,
    revision: 1,
    listRevision: 1,
    checking: false,
    collectionRevisions: { likes: 0, favorites: 0 },
    guestFavorites: [] as import("@moya/contracts").ContentIdentity[],
  },
  draftsCard: vi.fn(),
  layout: { feedLayout: "double" as "single" | "double" },
  readingGrid: vi.fn(),
}));
vi.mock("./author-data", async (original) => ({
  ...(await original<typeof import("./author-data")>()),
  authorClient: {
    works,
    workCards,
    collection,
    card: vi.fn(async (target) => ({
      target,
      aliases: [],
      title: "访客收藏",
      kind: null,
      media: null,
      authorId: null,
      firstPublishedAt: null,
    })),
    account: () => identity.account,
    accountEpoch: () => identity.epoch,
  },
}));
vi.mock("./author-context", () => ({ useAuthors: () => author }));
vi.mock("../product-shell/product-shell", () => ({
  useProductShell: () => ({ platform: "phone", feedLayout: layout.feedLayout }),
}));
vi.mock("./profile-reading-grid", () => ({
  ProfileReadingGrid: (props: {
    items: import("@moya/contracts").ContentCard[];
  }) => {
    readingGrid(props);
    return (
      <div data-fixed-reading="">
        {props.items.map((item) => (
          <article
            key={item.target.id}
            data-work-card={item.target.id}
            data-content-type={item.target.type}
            data-content-id={item.target.id}
            role="listitem"
          />
        ))}
      </div>
    );
  },
}));
vi.mock("./content-card", () => ({
  ContentCard: ({ item }: { item: import("@moya/contracts").ContentCard }) => {
    cardItems.push(item);
    return <article data-work-card={item.target.id} role="listitem" />;
  },
}));
vi.mock("../publishing/ui/drafts/drafts-card", () => ({
  DraftsCard: (props: { accountId: string; active: boolean }) => {
    draftsCard(props);
    return <article data-drafts-card={props.accountId} role="listitem" />;
  },
}));

import { ProfileList, workCard, workCardExcerpt } from "./profile-list";
import { AuthorRequestError, authorClient } from "./author-data";
import {
  readOwnWorkAudience,
  resetOwnWorkAudiences,
} from "./own-work-audience";
import {
  readWorkSeed,
  readWorkSnapshot,
  resetWorkSnapshots,
  forgetWorkSnapshot,
} from "./work-snapshots";

import type { UserWork, WorkMedia } from "@moya/contracts";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const OWNER = `user-${"1".repeat(32)}`;
const VISITOR = `user-${"2".repeat(32)}`;
const work = (n: number, overrides: Partial<UserWork> = {}): UserWork => ({
  id: `work-${String(n).padStart(32, "0")}`,
  authorId: OWNER,
  authorName: "作者",
  title: `作品${n}`,
  text: "",
  firstPublishedAt: "2026-09-01T00:00:00.000Z",
  media: [],
  version: 1,
  canEdit: author.viewer?.id === OWNER,
  ...(author.viewer?.id === OWNER
    ? { visibility: "public" as const, publiclyVisible: true }
    : {}),
  available: true,
  ...overrides,
});
const itemId = (n: number) => `media-item-${String(n).padStart(32, "0")}`;
const still = (n: number): WorkMedia => ({
  id: itemId(n),
  src: `/api/community/publishing/media/${itemId(n)}/display/base`,
  width: 800 + n,
  height: 600,
  kind: "static",
});
const live = (n: number): WorkMedia => ({
  id: itemId(n),
  src: `/api/community/publishing/media/${itemId(n)}/display/base`,
  width: 900,
  height: 1200,
  kind: "live",
  motionSrc: `/api/community/publishing/media/${itemId(n)}/motion/base`,
  hasAudio: true,
});

let root: Root | null = null;
const render = async (props: {
  authorId: string | null;
  owner: boolean;
  tab?: "works" | "favorites" | "likes";
  strict?: boolean;
}) => {
  const node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
  const content = (
    <ProfileList
      active
      authorId={props.authorId}
      entryId="entry-1"
      owner={props.owner}
      tab={props.tab ?? "works"}
    />
  );
  await act(async () =>
    root!.render(props.strict ? <StrictMode>{content}</StrictMode> : content),
  );
  await act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 0));
  });
  return node;
};
const cards = (node: HTMLElement) =>
  Array.from(node.querySelectorAll("[role='listitem']")).map((card) =>
    card.getAttribute("data-drafts-card") !== null
      ? "drafts"
      : card.getAttribute("data-work-card"),
  );

beforeEach(() => {
  layout.feedLayout = "double";
  author.cache.clear();
  author.viewer = null;
  identity.account = null;
  identity.epoch = 0;
  resetWorkSnapshots();
  resetOwnWorkAudiences();
  workCards.mockResolvedValue(null);
  author.revision = 1;
  author.listRevision = 1;
  author.guestFavorites = [];
  author.checking = false;
  author.collectionRevisions = { likes: 0, favorites: 0 };
  works.mockImplementation(async () => ({
    items: [work(1), work(2)],
    page: 1,
    pageSize: 12,
    total: 2,
  }));
});
afterEach(async () => {
  await act(async () => root?.unmount());
  root = null;
  cardItems.length = 0;
  document.body.replaceChildren();
  vi.restoreAllMocks();
  vi.clearAllMocks();
  collection.mockReset();
  workCards.mockReset();
  vi.unstubAllGlobals();
});

describe("Profile works drafts card", () => {
  it("uses the fixed reading renderer with the owner's real works and keeps drafts out of its grid", async () => {
    layout.feedLayout = "single";
    author.viewer = { id: OWNER };
    works.mockResolvedValue({
      items: [work(1), work(2, { available: false })],
      total: 2,
      page: 1,
      pageSize: 12,
    });
    const node = await render({ authorId: OWNER, owner: true });
    expect(node.querySelector("[data-fixed-reading]")).not.toBeNull();
    expect(cards(node)).toEqual([work(1).id, work(2).id]);
    expect(draftsCard).not.toHaveBeenCalled();
    expect(readingGrid.mock.lastCall?.[0]).toMatchObject({
      platform: "phone",
      active: true,
      label: "作品展读",
    });
    expect(readWorkSnapshot(work(2).id)?.id).toBe(work(2).id);
    expect(works).toHaveBeenCalledTimes(1);
  });

  it("omits unavailable third-party works in reading mode", async () => {
    layout.feedLayout = "single";
    author.viewer = { id: VISITOR };
    works.mockResolvedValue({
      items: [work(1), work(2, { available: false })],
      total: 2,
      page: 1,
      pageSize: 12,
    });
    const node = await render({ authorId: OWNER, owner: false });
    expect(cards(node)).toEqual([work(1).id]);
  });

  it.each([
    { feedLayout: "single", tab: "favorites" },
    { feedLayout: "single", tab: "likes" },
    { feedLayout: "double", tab: "favorites" },
    { feedLayout: "double", tab: "likes" },
  ] as const)(
    "clears cached $tab after a deferred 403 and recovers on retry in $feedLayout layout",
    async ({ feedLayout, tab }) => {
      layout.feedLayout = feedLayout;
      author.viewer = { id: VISITOR };
      const cacheKey = `list:${VISITOR}:entry-1:${OWNER}:${tab}`;
      const cached = workCard(work(1));
      const refreshed = workCard(work(2));
      author.cache.set(cacheKey, {
        items: [cached],
        page: 1,
        total: 1,
      });
      let refuse!: (reason: unknown) => void;
      const pending = new Promise<never>((_, reject) => {
        refuse = reject;
      });
      collection.mockReturnValueOnce(pending).mockResolvedValueOnce({
        items: [refreshed],
        total: 1,
        page: 1,
        pageSize: 12,
      });

      const node = await render({ authorId: OWNER, owner: false, tab });
      expect(cards(node)).toEqual([cached.target.id]);
      expect(node.querySelector('[role="alert"]')).toBeNull();
      expect(node.querySelector('[role="status"]')?.textContent).toContain(
        "正在加载",
      );
      expect(collection).toHaveBeenCalledOnce();
      expect(collection).toHaveBeenLastCalledWith(OWNER, tab, 1);

      await act(async () => {
        refuse(new AuthorRequestError(403, "该列表仅自己可见"));
        await pending.catch(() => undefined);
      });
      expect(cards(node)).toEqual([]);
      expect(author.cache.get(cacheKey)).toMatchObject({ items: [], total: 0 });
      expect(node.querySelector('[role="alert"]')?.textContent).toContain(
        "该列表仅自己可见",
      );

      const retry = node.querySelector<HTMLButtonElement>(
        '[role="alert"] button',
      )!;
      expect(retry).not.toBeNull();
      await act(async () => retry.click());
      expect(collection).toHaveBeenCalledTimes(2);
      expect(collection).toHaveBeenNthCalledWith(2, OWNER, tab, 1);
      expect(cards(node)).toEqual([refreshed.target.id]);
      expect(node.querySelector('[role="alert"]')).toBeNull();
      expect(author.cache.get(cacheKey)).toMatchObject({
        items: [refreshed],
        total: 1,
      });
    },
  );
  it("finishes revalidating cached Works when StrictMode replays the mount", async () => {
    author.viewer = { id: OWNER };
    author.cache.set(`list:${OWNER}:entry-1:${OWNER}:works`, {
      items: [workCard(work(1))],
      page: 1,
      total: 1,
    });
    works.mockResolvedValue({ items: [work(2)], total: 1 });
    const node = await render({ authorId: OWNER, owner: true, strict: true });
    expect(cards(node)).toEqual(["drafts", work(2).id]);
    expect(node.textContent).not.toContain("正在加载");
  });

  it("puts the drafts card first in the signed-in owner's own Works tab", async () => {
    author.viewer = { id: OWNER };
    const node = await render({ authorId: OWNER, owner: true });
    expect(cards(node)).toEqual(["drafts", work(1).id, work(2).id]);
    expect(draftsCard).toHaveBeenLastCalledWith({
      accountId: OWNER,
      active: true,
      onSettled: expect.any(Function),
    });
  });

  it("never gives a visitor the drafts card", async () => {
    author.viewer = { id: VISITOR };
    const node = await render({ authorId: OWNER, owner: false });
    expect(cards(node)).toEqual([work(1).id, work(2).id]);
    expect(draftsCard).not.toHaveBeenCalled();
  });

  it("never gives a signed-out visitor the drafts card", async () => {
    const node = await render({ authorId: OWNER, owner: false });
    expect(cards(node)).toEqual([work(1).id, work(2).id]);
    expect(draftsCard).not.toHaveBeenCalled();
  });

  it("does not trust an owner flag that disagrees with the confirmed viewer", async () => {
    author.viewer = { id: VISITOR };
    const node = await render({ authorId: OWNER, owner: true });
    expect(cards(node)).not.toContain("drafts");
    expect(draftsCard).not.toHaveBeenCalled();
  });

  it("keeps drafts out of the owner's other tabs", async () => {
    author.viewer = { id: OWNER };
    const node = await render({
      authorId: OWNER,
      owner: true,
      tab: "favorites",
    });
    expect(cards(node)).not.toContain("drafts");
    expect(draftsCard).not.toHaveBeenCalled();
  });
});

describe("Profile works cards", () => {
  /** A cover derivative under a cover crop: never the display image. */
  const croppedCover = (n: number) =>
    `/api/community/publishing/media/${itemId(n)}/cover/${"3".repeat(32)}`;

  it("uses the revision's chosen cover, marks a Live cover and passes only the card media fields", () => {
    const card = workCard(
      work(1, {
        media: [still(1), live(2)],
        coverMediaId: itemId(2),
        coverSrc: croppedCover(2),
      }),
    );
    expect(card.media).toEqual({
      id: itemId(2),
      src: croppedCover(2),
      width: 900,
      height: 1200,
    });
    expect(card.live).toBe(true);
  });

  it("lists the work's images as the card gallery, like a feed card", () => {
    const detail = (n: number, variant: string, width: number) => ({
      src: `/api/community/publishing/media/${itemId(n)}/${variant}/base`,
      width,
      height: width === 801 ? 600 : Math.round((width * 600) / 801),
      contentType: "image/webp" as const,
    });
    const card = workCard(
      work(1, {
        media: [
          {
            ...still(1),
            // Detail candidates: the card keeps those up to the still.
            renditions: [
              detail(1, "thumb", 480),
              detail(1, "display", 801),
              detail(1, "full", 1602),
            ],
            placeholderColor: "#4a4038",
          },
          live(2),
        ],
      }),
    );
    expect(card.mediaCount).toBe(2);
    expect(card.gallery).toEqual([
      {
        id: itemId(1),
        src: still(1).src,
        width: 801,
        height: 600,
        renditions: [detail(1, "thumb", 480), detail(1, "display", 801)],
        placeholderColor: "#4a4038",
      },
      // A Live entry is its still and the flag, never its motion.
      { id: itemId(2), src: live(2).src, width: 900, height: 1200, live: true },
    ]);
    // At most ten entries; the total stays the work's.
    const many = workCard(
      work(2, { media: Array.from({ length: 12 }, (_, n) => still(n + 1)) }),
    );
    expect(many.gallery).toHaveLength(10);
    expect(many.mediaCount).toBe(12);
    // A text-only work has neither.
    expect(workCard(work(3))).not.toHaveProperty("gallery");
    expect(workCard(work(3))).not.toHaveProperty("mediaCount");
  });

  // #341: the Works tab frames the work as Home's cards do.
  it("carries the author's feed framing onto its shown images and its card image", () => {
    const card = workCard(
      work(1, {
        media: [
          { ...still(1), feed: { fit: "cover", y: 0.2 } },
          still(2),
          { ...live(3), feed: { fit: "contain" } },
        ],
        coverMediaId: itemId(1),
        coverSrc: still(1).src,
        coverFeed: { fit: "cover", y: 0.2 },
      }),
    );
    expect(card.gallery?.map((entry) => entry.feed)).toEqual([
      { fit: "cover", y: 0.2 },
      undefined,
      { fit: "contain" },
    ]);
    expect(card.gallery?.[1]).not.toHaveProperty("feed");
    expect(card.media?.feed).toEqual({ fit: "cover", y: 0.2 });
    // A cover composition: the account sends no `coverFeed`, and the card
    // image never takes its item's framing.
    const composed = workCard(
      work(1, {
        media: [{ ...still(1), feed: { fit: "contain" } }],
        coverMediaId: itemId(1),
        coverSrc: `/api/community/publishing/media/${itemId(1)}/cover/${"3".repeat(32)}`,
      }),
    );
    expect(composed.media).not.toHaveProperty("feed");
    expect(composed.gallery?.[0]?.feed).toEqual({ fit: "contain" });
  });

  it("takes the card still from the revision's cover crop, not the display image", () => {
    // M03/L10: the cover crop belongs to the revision, so the Works tab must
    // not fall back to the uncropped display image of the cover item.
    const cropped = workCard(
      work(1, {
        media: [still(1), still(2)],
        coverMediaId: itemId(2),
        coverSrc: croppedCover(2),
      }),
    );
    expect(cropped.media?.src).toBe(croppedCover(2));
    expect(cropped.media?.src).not.toBe(still(2).src);
    // The bytes are the cover's; the measurements are still the entry's own,
    // because a work record carries no size beside `coverSrc`, so the box
    // reserved before the image loads can differ from the Home feed's.
    expect(cropped.media?.width).toBe(still(2).width);
    expect(cropped.media?.height).toBe(still(2).height);
    // Only a record without the field at all falls back to the cover entry.
    const legacy = workCard(
      work(1, { media: [still(1), still(2)], coverMediaId: itemId(2) }),
    );
    expect(legacy.media).toEqual({
      id: itemId(2),
      src: still(2).src,
      width: still(2).width,
      height: still(2).height,
    });
  });

  // unified-media-pipeline-v1 (CW4): the cover framing's own candidates give
  // the Works-tab card the same reservation and candidates as Home's card.
  it("reserves the cover crop's own size from its candidates", () => {
    const candidate = (variant: "thumb" | "cover", width: number) => ({
      src: `/api/community/publishing/media/${itemId(2)}/${variant}/${"3".repeat(32)}`,
      width,
      height: width,
      contentType: "image/webp" as const,
    });
    const coverRenditions = [candidate("thumb", 480), candidate("cover", 1080)];
    const card = workCard(
      work(1, {
        media: [still(1), { ...still(2), placeholderColor: "#4a4038" }],
        coverMediaId: itemId(2),
        coverSrc: croppedCover(2),
        coverRenditions,
      }),
    );
    expect(card.media).toEqual({
      id: itemId(2),
      src: croppedCover(2),
      width: 1080,
      height: 1080,
      renditions: coverRenditions,
      placeholderColor: "#4a4038",
    });
    // Candidates that do not contain `coverSrc` describe another image.
    const unrelated = workCard(
      work(1, {
        media: [still(1), still(2)],
        coverMediaId: itemId(2),
        coverSrc: still(2).src,
        coverRenditions,
      }),
    );
    expect(unrelated.media).toEqual({
      id: itemId(2),
      src: still(2).src,
      width: still(2).width,
      height: still(2).height,
    });
  });

  it("shows the work's text when the account reports no presentable cover", () => {
    const card = workCard(
      work(1, {
        title: "",
        text: "只有正文可展示",
        media: [live(2)],
        coverMediaId: itemId(2),
        coverSrc: null,
      }),
    );
    expect(card.media).toBeNull();
    // Nothing claims a Live cover that is not shown.
    expect(card.live).toBe(false);
    expect(card.excerpt).toBe("只有正文可展示");
  });

  it("gives an untitled work with media the body opening while its title stays empty", () => {
    const card = workCard(
      work(1, {
        title: "",
        text: "  正文开头，卡片用它做文字行  ",
        media: [still(1)],
        coverSrc: still(1).src,
      }),
    );
    expect(card.title).toBe("");
    expect(card.excerpt).toBe("正文开头，卡片用它做文字行");
    expect(card.media?.src).toBe(still(1).src);
  });

  it("falls back to the first media without a known cover, and a static cover is not Live", () => {
    for (const coverMediaId of [undefined, null, itemId(9)]) {
      const card = workCard(
        work(1, {
          media: [still(1), live(2)],
          ...(coverMediaId === undefined ? {} : { coverMediaId }),
        }),
      );
      expect(card.media?.id).toBe(itemId(1));
      expect(card.live).toBe(false);
    }
  });

  it("gives a text-only work its body opening instead of a cover", () => {
    const card = workCard(
      work(1, { title: "", text: "  \r\n第一行\r\n第二行  \n", media: [] }),
    );
    expect(card.media).toBeNull();
    expect(card.live).toBe(false);
    expect(card.title).toBe("");
    expect(card.excerpt).toBe("第一行\n第二行");
    expect("excerpt" in workCard(work(2, { text: " \n " }))).toBe(false);
  });

  it("cuts the excerpt at 160 code points with the shared rule and trims after cutting", () => {
    const astral = "𠀀".repeat(159);
    // 159 astral characters, a space, then more: the cut ends on the space.
    expect(workCardExcerpt(`${astral} 后面的文字`)).toBe(astral);
    const long = "字".repeat(200);
    const excerpt = workCardExcerpt(long);
    expect([...excerpt]).toHaveLength(160);
    expect(workCardExcerpt("短正文")).toBe("短正文");
  });

  it("renders the Works tab from the works themselves", async () => {
    works.mockResolvedValue({
      items: [
        work(1, {
          media: [still(1), live(2)],
          coverMediaId: itemId(2),
          coverSrc: croppedCover(2),
        }),
        work(2, { title: "", text: "只有正文", coverSrc: null }),
      ],
      page: 1,
      pageSize: 12,
      total: 2,
    });
    const node = await render({ authorId: OWNER, owner: false });
    expect(cards(node)).toEqual([work(1).id, work(2).id]);
    expect(cardItems.at(-2)).toMatchObject({
      target: { type: "work", id: work(1).id },
      live: true,
      media: { id: itemId(2), src: croppedCover(2) },
    });
    expect(cardItems.at(-1)).toMatchObject({
      target: { type: "work", id: work(2).id },
      title: "",
      excerpt: "只有正文",
      media: null,
    });
  });
});

describe("Profile works snapshots", () => {
  const deferred = () => {
    let resolve!: (value: unknown) => void;
    const promise = new Promise((done) => {
      resolve = done;
    });
    return { promise, resolve };
  };
  const page = (items: UserWork[]) => ({
    items,
    page: 1,
    pageSize: 12,
    total: items.length,
  });

  it("holds every work the Works tab read, the owner's unavailable ones included", async () => {
    author.viewer = { id: OWNER };
    identity.account = OWNER;
    identity.epoch = 1;
    const read = [
      work(1, { text: "第一篇的全文" }),
      work(2, { title: "", text: "无题的全文" }),
      work(3, { available: false }),
    ];
    works.mockResolvedValue(page(read));
    const node = await render({ authorId: OWNER, owner: true });
    expect(cards(node)).toEqual(["drafts", ...read.map((item) => item.id)]);
    for (const item of read) expect(readWorkSnapshot(item.id)).toEqual(item);
  });

  it("never seeds a visitor's unavailable work from a legacy response", async () => {
    author.viewer = { id: VISITOR };
    identity.account = VISITOR;
    identity.epoch = 1;
    const read = [work(1), work(2, { available: false })];
    works.mockResolvedValue(page(read));
    const node = await render({ authorId: OWNER, owner: false });
    expect(cards(node)).toEqual([work(1).id]);
    expect(readWorkSnapshot(work(1).id)).toEqual(read[0]);
    expect(readWorkSnapshot(work(2).id)).toBeNull();
  });

  it("holds nothing when the list leaves before the read answers", async () => {
    const pending = deferred();
    works.mockReturnValue(pending.promise);
    await render({ authorId: OWNER, owner: false });
    await act(async () => root?.unmount());
    root = null;
    await act(async () => pending.resolve(page([work(1)])));
    expect(readWorkSnapshot(work(1).id)).toBeNull();
  });

  it("holds nothing from a read that started under another account epoch", async () => {
    const pending = deferred();
    works.mockReturnValue(pending.promise);
    await render({ authorId: OWNER, owner: false });
    // A→B→A: the same account, but a new epoch, before the answer.
    identity.epoch++;
    await act(async () => pending.resolve(page([work(1)])));
    expect(readWorkSnapshot(work(1).id)).toBeNull();
  });

  it.each(["favorites", "likes"] as const)(
    "holds nothing from the %s tab",
    async (tab) => {
      collection.mockResolvedValue({
        items: [workCard(work(1, { text: "收藏卡片的正文" }))],
        page: 1,
        pageSize: 12,
        total: 1,
      });
      const node = await render({ authorId: OWNER, owner: false, tab });
      expect(cards(node)).toEqual([work(1).id]);
      expect(works).not.toHaveBeenCalled();
      expect(readWorkSnapshot(work(1).id)).toBeNull();
    },
  );
});

describe("Profile grid reads", () => {
  const entry = (n: number) => ({
    card: workCard(work(n)),
    ownerVersion: false,
    available: true,
    mediaCount: 0,
    ...(identity.account === OWNER
      ? { visibility: "public", publiclyVisible: true }
      : {}),
  });
  const batch = (page: number, total: number) => ({
    items: Array.from(
      { length: Math.min(12, total - (page - 1) * 12) },
      (_, i) => entry((page - 1) * 12 + i + 1),
    ),
    page,
    pageSize: 12,
    total,
  });
  const update = async (
    active: boolean,
    tab: "works" | "favorites" = "works",
  ) =>
    act(async () =>
      root!.render(
        <ProfileList
          active={active}
          authorId={OWNER}
          entryId="entry-1"
          owner
          tab={tab}
        />,
      ),
    );

  beforeEach(() => {
    author.viewer = { id: OWNER };
    identity.account = OWNER;
    layout.feedLayout = "single";
    vi.stubGlobal(
      "IntersectionObserver",
      class {
        observe() {}
        disconnect() {}
      },
    );
  });

  it("keeps cover counts and private labels without claiming a complete work", async () => {
    workCards.mockResolvedValue({
      ...batch(1, 1),
      items: [
        {
          ...entry(1),
          mediaCount: 6,
          ownerVersion: true,
          available: false,
          visibility: "self",
          publiclyVisible: false,
        },
      ],
    });
    const node = await render({ authorId: OWNER, owner: true });
    expect(cards(node)).toEqual([work(1).id]);
    const shown = readingGrid.mock.lastCall?.[0];
    expect(shown.items[0]).not.toHaveProperty("mediaCount");
    expect(shown.display.get(shown.items[0])).toMatchObject({
      imageCount: 6,
      openOnly: true,
    });
    expect(readOwnWorkAudience(OWNER, work(1).id)).toEqual({
      visibility: "self",
      publiclyVisible: false,
    });
    expect(readWorkSnapshot(work(1).id)).toBeNull();
    expect(works).not.toHaveBeenCalled();
  });

  it("seeds a provisional Detail from the author's own card, its cover without motion", async () => {
    author.viewer = { id: OWNER, displayName: "作者" };
    // A works card carries only its cover: the contract refuses a gallery.
    const card = workCard(
      work(1, { text: "卡片的开头", media: [live(1), still(2)] }),
    );
    delete card.gallery;
    delete card.mediaCount;
    workCards.mockResolvedValue({
      ...batch(1, 1),
      items: [
        {
          ...entry(1),
          card,
          mediaCount: 2,
          available: false,
          visibility: "self",
          publiclyVisible: false,
        },
      ],
    });
    await render({ authorId: OWNER, owner: true });
    // Not a complete record: only a Detail seed, which its read completes.
    expect(readWorkSnapshot(work(1).id)).toBeNull();
    const seed = readWorkSeed(work(1).id)!;
    expect(seed).toMatchObject({
      id: work(1).id,
      authorId: OWNER,
      authorName: "作者",
      title: card.title,
      text: "卡片的开头",
      canEdit: true,
      available: false,
      visibility: "self",
      publiclyVisible: false,
    });
    expect(seed.media.map(({ id, kind }) => [id, kind])).toEqual([
      [itemId(1), "static"],
    ]);
    expect(seed.media[0]).not.toHaveProperty("live");
  });

  it("never trusts owner-only fields under another reader, even with an owner prop", async () => {
    author.viewer = { id: VISITOR };
    identity.account = VISITOR;
    workCards.mockResolvedValue({
      ...batch(1, 3),
      items: [
        entry(1),
        { ...entry(2), available: false },
        {
          ...entry(3),
          ownerVersion: true,
          visibility: "public",
          publiclyVisible: true,
        },
      ],
    });
    const node = await render({ authorId: OWNER, owner: true });
    expect(cards(node)).toEqual([work(1).id]);
    expect(readOwnWorkAudience(OWNER, work(3).id)).toBeNull();
    // No byline known for the author: nothing to seed a Detail with.
    expect(readWorkSeed(work(1).id)).toBeNull();
  });

  it.each([VISITOR, null])(
    "seeds a read-only provisional Detail from another author's public card for %s",
    async (reader) => {
      author.viewer = reader === null ? null : { id: reader };
      identity.account = reader;
      // The open profile of the author supplies the byline.
      author.cache.set(`profile:${OWNER}`, {
        id: OWNER,
        displayName: "访客所见作者",
        studioName: "某某斋",
      });
      workCards.mockResolvedValue({
        ...batch(1, 3),
        items: [
          entry(1),
          { ...entry(2), available: false },
          { ...entry(3), ownerVersion: true },
        ],
      });
      await render({ authorId: OWNER, owner: false });
      expect(readWorkSnapshot(work(1).id)).toBeNull();
      expect(readWorkSeed(work(1).id)).toMatchObject({
        id: work(1).id,
        authorId: OWNER,
        authorName: "访客所见作者",
        authorStudioName: "某某斋",
        title: "作品1",
        canEdit: false,
        available: true,
      });
      expect(readWorkSeed(work(1).id)).not.toHaveProperty("visibility");
      expect(readWorkSeed(work(1).id)).not.toHaveProperty("publiclyVisible");
      expect(readWorkSeed(work(2).id)).toBeNull();
      expect(readWorkSeed(work(3).id)).toBeNull();
      // A seed is shown only to the account it was read for.
      identity.account = `user-${"3".repeat(32)}`;
      expect(readWorkSeed(work(1).id)).toBeNull();
    },
  );

  it("keeps three pages on a short return, ignores unrelated activity and stops when the total shrinks", async () => {
    const now = vi.spyOn(Date, "now").mockReturnValue(100_000);
    let total = 30;
    workCards.mockImplementation(async (_, page: number) => batch(page, total));
    const node = await render({ authorId: OWNER, owner: true });
    for (const page of [2, 3]) {
      await act(async () =>
        node.querySelector<HTMLButtonElement>(".phase4-load button")!.click(),
      );
      expect(workCards).toHaveBeenLastCalledWith(OWNER, page);
    }
    expect(cards(node)).toHaveLength(30);
    // Inside the window of page one's check, a return reads nothing.
    now.mockReturnValue(129_999);
    await update(false);
    await update(true);
    expect(workCards.mock.calls.map((args) => args[1])).toEqual([1, 2, 3]);
    now.mockReturnValue(130_000);
    await update(false);
    await update(true);
    expect(workCards.mock.calls.map((args) => args[1])).toEqual([1, 2, 3, 1]);
    expect(cards(node)).toHaveLength(30);
    author.collectionRevisions.likes++;
    await update(true);
    expect(workCards).toHaveBeenCalledTimes(4);
    // A passive session check (a new revision only) reads nothing either.
    author.revision++;
    await update(true);
    expect(workCards).toHaveBeenCalledTimes(4);
    total = 3;
    author.listRevision++;
    await update(true);
    expect(workCards).toHaveBeenCalledTimes(5);
    expect(cards(node)).toHaveLength(3);
    expect(node.querySelector(".phase4-load button")).toBeNull();
  });

  it("offers the next page again after a short return interrupted its read", async () => {
    const now = vi.spyOn(Date, "now").mockReturnValue(100_000);
    workCards.mockImplementation(async (_, page: number) => batch(page, 30));
    const node = await render({ authorId: OWNER, owner: true });
    workCards.mockReturnValueOnce(new Promise(() => undefined));
    await act(async () =>
      node.querySelector<HTMLButtonElement>(".phase4-load button")!.click(),
    );
    expect(node.querySelector(".phase4-load [role='status']")).not.toBeNull();
    // Leave while page two is still in flight and return inside the window.
    now.mockReturnValue(110_000);
    await update(false);
    await update(true);
    expect(workCards.mock.calls.map((args) => args[1])).toEqual([1, 2]);
    expect(node.querySelector(".phase4-load [role='status']")).toBeNull();
    await act(async () =>
      node.querySelector<HTMLButtonElement>(".phase4-load button")!.click(),
    );
    expect(workCards.mock.calls.map((args) => args[1])).toEqual([1, 2, 2]);
    expect(cards(node)).toHaveLength(24);
  });

  it("deduplicates page boundaries and does not let a forgotten work reappear before a denied return", async () => {
    workCards.mockResolvedValueOnce(batch(1, 14)).mockResolvedValueOnce({
      ...batch(2, 14),
      items: [entry(12), entry(14)],
    });
    const node = await render({ authorId: OWNER, owner: true });
    await act(async () =>
      node.querySelector<HTMLButtonElement>(".phase4-load button")!.click(),
    );
    expect(cards(node)).toHaveLength(13);
    expect(cards(node).at(-1)).toBe(work(14).id);
    await update(false);
    forgetWorkSnapshot(work(14).id);
    let refuse!: (reason: unknown) => void;
    workCards.mockReturnValueOnce(
      new Promise((_, reject) => {
        refuse = reject;
      }),
    );
    await update(true);
    expect(cards(node)).not.toContain(work(14).id);
    await act(async () =>
      refuse(new AuthorRequestError(403, "该列表仅自己可见")),
    );
    expect(cards(node)).toEqual([]);
    expect(works).not.toHaveBeenCalled();
  });

  it("rejects a public legacy page before reusing a private tail", async () => {
    const first = Array.from({ length: 12 }, (_, i) => work(i + 1));
    const privateWork = work(13, {
      visibility: "self",
      publiclyVisible: false,
    });
    works
      .mockResolvedValueOnce({ items: first, total: 13 })
      .mockResolvedValueOnce({ items: [privateWork], total: 13 })
      .mockResolvedValueOnce({
        items: first.map((work) => ({
          ...work,
          canEdit: false,
          visibility: undefined,
          publiclyVisible: undefined,
        })),
        total: 13,
      });
    const now = vi.spyOn(Date, "now").mockReturnValue(100_000);
    const node = await render({ authorId: OWNER, owner: true });
    await act(async () =>
      node.querySelector<HTMLButtonElement>(".phase4-load button")!.click(),
    );
    expect(cards(node)).toContain(privateWork.id);
    now.mockReturnValue(130_000);
    await update(false);
    await update(true);
    expect(cards(node)).toEqual([]);
    expect(works).toHaveBeenCalledTimes(3);
    expect(readWorkSnapshot(privateWork.id)).toBeNull();
    expect(node.querySelector('[role="alert"]')).not.toBeNull();
  });

  it("reads nothing on a session check, even with a new session revision, and rebuilds through the visible page on invalidation", async () => {
    workCards.mockImplementation(async (_, page: number) => batch(page, 14));
    const node = await render({ authorId: OWNER, owner: true });
    await act(async () =>
      node.querySelector<HTMLButtonElement>(".phase4-load button")!.click(),
    );
    const focus = async () => {
      author.checking = true;
      await update(true);
      author.checking = false;
      await update(true);
    };
    await focus();
    expect(workCards.mock.calls.map((args) => args[1])).toEqual([1, 2]);
    // WC-1: a passive same-reader check bumps revision only.
    author.revision++;
    await focus();
    expect(workCards.mock.calls.map((args) => args[1])).toEqual([1, 2]);
    expect(cards(node)).toHaveLength(14);
    vi.spyOn(
      node.querySelector<HTMLElement>(`[data-content-id="${work(13).id}"]`)!,
      "getBoundingClientRect",
    ).mockReturnValue(new DOMRect(0, 40, 200, 240));
    author.listRevision++;
    author.revision++;
    await update(true);
    expect(workCards.mock.calls.map((args) => args[1])).toEqual([1, 2, 1, 2]);
  });

  const deepGrid = async () => {
    const now = vi.spyOn(Date, "now").mockReturnValue(100_000);
    workCards.mockImplementation(async (_, page: number) => {
      const result = batch(page, 42);
      // A repeated boundary means the first item of page three is only
      // the 24th visible card. Locate it by its key, not by its index.
      if (page === 2) result.items[0] = entry(12);
      return result;
    });
    const node = await render({ authorId: OWNER, owner: true });
    for (let i = 0; i < 3; i++)
      await act(async () =>
        node.querySelector<HTMLButtonElement>(".phase4-load button")!.click(),
      );
    expect(cards(node)).toHaveLength(41);
    const rect = (n: number) =>
      vi
        .spyOn(
          node.querySelector<HTMLElement>(`[data-content-id="${work(n).id}"]`)!,
          "getBoundingClientRect",
        )
        .mockReturnValue(new DOMRect(0, 40, 200, 240));
    const anchor = rect(25);
    workCards.mockClear();
    now.mockReturnValue(131_000);
    return { node, now, anchor, rect };
  };
  const requestedPages = () => workCards.mock.calls.map((args) => args[1]);

  it("checks the head and the stale visible page, leaving other page ages and the anchor intact", async () => {
    const { node, now, anchor, rect } = await deepGrid();
    const order = cards(node);
    const original = node.querySelector(`[data-content-id="${work(25).id}"]`);
    const fresh = batch(3, 42);
    fresh.items[0]!.card.title = "更新后的作品";
    workCards.mockResolvedValueOnce(batch(1, 42)).mockResolvedValueOnce(fresh);
    await update(false);
    await update(true);
    expect(requestedPages()).toEqual([1, 3]);
    expect(cards(node)).toEqual(order);
    expect(node.querySelector(`[data-content-id="${work(25).id}"]`)).toBe(
      original,
    );
    expect(readingGrid.mock.lastCall![0].items[23].title).toBe("更新后的作品");
    // A passive session check inside page one's window reads nothing.
    now.mockReturnValue(135_000);
    author.revision++;
    await update(true);
    expect(requestedPages()).toEqual([1, 3]);
    anchor.mockRestore();
    rect(14);
    now.mockReturnValue(161_000);
    await update(false);
    await update(true);
    expect(requestedPages()).toEqual([1, 3, 1, 2]);
    now.mockReturnValue(100_000 + 30 * 60_000);
    await update(false);
    await update(true);
    expect(requestedPages()).toEqual([1, 3, 1, 2, 1]);
    expect(cards(node)).toHaveLength(12);
  });

  it("rebuilds a changed order without reading the anchor twice", async () => {
    const { node } = await deepGrid();
    const reordered = batch(3, 42);
    reordered.items.reverse();
    workCards
      .mockResolvedValueOnce(batch(1, 42))
      .mockResolvedValueOnce(reordered);
    await update(false);
    await update(true);
    // Through the visible page only; page four loads again on scroll.
    expect(requestedPages()).toEqual([1, 3, 2]);
    expect(cards(node)[23]).toBe(work(36).id);
    expect(cards(node)).toHaveLength(35);
    expect(node.querySelector(".phase4-load button")).not.toBeNull();
  });

  it("discards the old range when the anchor is denied and retries from page one", async () => {
    const { node } = await deepGrid();
    workCards
      .mockResolvedValueOnce(batch(1, 42))
      .mockRejectedValueOnce(new AuthorRequestError(403, "该列表仅自己可见"));
    await update(false);
    await update(true);
    expect(requestedPages()).toEqual([1, 3]);
    expect(cards(node)).toEqual([]);
    expect(author.cache.get(`own-works:${OWNER}`)).toMatchObject({
      items: [],
      pages: [],
      total: 0,
    });
    await act(async () =>
      node.querySelector<HTMLButtonElement>('[role="alert"] button')!.click(),
    );
    expect(requestedPages()).toEqual([1, 3, 1]);
    expect(cards(node)).toHaveLength(12);
  });

  it("ignores an overtaken anchor response after a newer refresh shrank the list", async () => {
    const { node } = await deepGrid();
    let release!: (value: ReturnType<typeof batch>) => void;
    workCards.mockResolvedValueOnce(batch(1, 42)).mockReturnValueOnce(
      new Promise((resolve) => {
        release = resolve;
      }),
    );
    await update(false);
    await update(true);
    expect(requestedPages()).toEqual([1, 3]);
    workCards.mockResolvedValueOnce(batch(1, 2));
    author.listRevision++;
    author.revision++;
    await update(true);
    await act(async () => release(batch(3, 42)));
    expect(requestedPages()).toEqual([1, 3, 1]);
    expect(cards(node)).toEqual([work(1).id, work(2).id]);
  });

  it("keeps restricted and unpublished edits openable without offering a quick menu", async () => {
    workCards.mockResolvedValue({
      ...batch(1, 4),
      items: [
        { ...entry(1), ownerVersion: true, mediaCount: 2 },
        { ...entry(2), publiclyVisible: false },
        { ...entry(3), available: false },
        entry(4),
      ],
    });
    const node = await render({ authorId: OWNER, owner: true });
    expect(cards(node)).toHaveLength(4);
    const { items, display } = readingGrid.mock.lastCall![0];
    for (const item of items.slice(0, 3))
      expect(display.get(item).openOnly).toBe(true);
    expect(display.get(items[3])).toMatchObject({
      openOnly: false,
      shareTitle: "作品",
    });
  });

  it("reads no guest favorites again on a session check that finds the same items", async () => {
    const card = vi.mocked(authorClient.card);
    author.viewer = null;
    identity.account = null;
    author.guestFavorites = [{ type: "work", id: work(1).id }];
    const node = await render({
      authorId: null,
      owner: true,
      tab: "favorites",
    });
    expect(cards(node)).toEqual([work(1).id]);
    expect(card).toHaveBeenCalledTimes(1);
    const show = () =>
      act(async () =>
        root!.render(
          <ProfileList
            active
            authorId={null}
            entryId="entry-1"
            owner
            tab="favorites"
          />,
        ),
      );
    author.checking = true;
    await show();
    author.guestFavorites = [{ type: "work", id: work(1).id }];
    await show();
    author.checking = false;
    await show();
    expect(card).toHaveBeenCalledTimes(1);
    author.guestFavorites = [
      { type: "work", id: work(2).id },
      { type: "work", id: work(1).id },
    ];
    await show();
    expect(card).toHaveBeenCalledTimes(3);
    expect(cards(node)).toEqual([work(2).id, work(1).id]);
  });

  it("shows guest favorites loaded after the visitor session check", async () => {
    author.viewer = null;
    identity.account = null;
    const node = await render({
      authorId: null,
      owner: true,
      tab: "favorites",
    });
    expect(cards(node)).toEqual([]);
    author.guestFavorites = [{ type: "work", id: work(1).id }];
    await act(async () =>
      root!.render(
        <ProfileList
          active
          authorId={null}
          entryId="entry-1"
          owner
          tab="favorites"
        />,
      ),
    );
    expect(cards(node)).toEqual([work(1).id]);
  });

  it("only reloads the matching visible owner collection", async () => {
    collection.mockResolvedValue({
      items: [],
      total: 0,
      page: 1,
      pageSize: 12,
    });
    await render({ authorId: OWNER, owner: true, tab: "favorites" });
    author.collectionRevisions.likes++;
    await update(true, "favorites");
    expect(collection).toHaveBeenCalledTimes(1);
    await update(false, "favorites");
    author.collectionRevisions.favorites++;
    await update(false, "favorites");
    expect(collection).toHaveBeenCalledTimes(1);
    await update(true, "favorites");
    expect(collection).toHaveBeenCalledTimes(2);
  });
});
