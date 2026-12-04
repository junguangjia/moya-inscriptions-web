// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const {
  shell,
  actions,
  work: readWork,
  colophons,
} = vi.hoisted(() => ({
  shell: {
    openContent: vi.fn(),
    openFeedViewer: vi.fn(() => true),
    activeFeedViewer: null,
  },
  actions: {
    environment: {
      onAction: vi.fn(),
      likedIds: [],
      favoriteIds: [],
      likeCount: 35,
      favoriteCount: 2,
      commentCount: 12,
      ready: true,
    },
    canLike: true,
    ensureLiked: vi.fn(() => Promise.resolve(true)),
  },
  work: vi.fn(),
  colophons: [] as Array<Record<string, unknown>>,
}));
vi.mock("../product-shell/product-shell", () => ({
  useProductShell: () => shell,
}));
vi.mock("./content-actions", () => ({
  useContentActions: () => actions,
}));
vi.mock("./author-data", () => ({
  authorClient: { work: readWork, account: () => null, accountEpoch: () => 0 },
}));
// The phone single-column masonry slot.
vi.mock("../home/catalog-masonry", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../home/catalog-masonry")>()),
  useFeedPostSlot: () => true,
}));
// The colophons have their own tests; here only what the post hands them.
vi.mock("./feed-colophon", async (importOriginal) => {
  const actual = await importOriginal<typeof import("./feed-colophon")>();
  const { useFeedStage } = await import("./feed-post-stage-context");
  return {
    ...actual,
    FeedColophon: (props: Record<string, unknown>) => {
      const strip = useFeedStage()?.strip ?? null;
      colophons.push({ ...props, strip });
      return <section data-feed-colophon="" />;
    },
  };
});
vi.mock("./feed-post-author", () => ({
  FeedPostAuthor: ({ authorId }: { authorId: string }) => (
    <div data-feed-post-author={authorId} />
  ),
}));

import { ContentCard } from "./content-card";
import { resetFeedPostClickGuard } from "./feed-post-click-guard";
import { resetWorkSnapshots } from "./work-snapshots";
import {
  clearDetailCommentsRequest,
  detailCommentsRequested,
} from "../detail/detail-comments-request";

import type { ContentCard as Card } from "@moya/contracts";
import type { Root } from "react-dom/client";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const workId = `work-${"d".repeat(32)}`;
const authorId = `user-${"f".repeat(32)}`;
const itemId = (letter: string) => `item-${letter.repeat(32)}`;
const still = (letter: string, width = 600, height = 800) => ({
  id: itemId(letter),
  src: `/api/community/publishing/media/${itemId(letter)}/cover/base`,
  width,
  height,
});
const year = new Date().getFullYear();
const work = (overrides: Partial<Card> = {}): Card => ({
  aliases: [],
  target: { type: "work", id: workId },
  title: "春日临帖",
  kind: null,
  authorId,
  firstPublishedAt: `${year}-09-13T12:00:00.000Z`,
  media: still("e"),
  ...overrides,
});
const catalog = (overrides: Partial<Card> = {}): Card =>
  work({
    target: { type: "catalog", id: "runtime-inscription" },
    title: "九成宫醴泉铭",
    kind: "inscription",
    authorId: null,
    firstPublishedAt: null,
    province: "陕西",
    ...overrides,
  });

interface FeedViewerRequest {
  readonly target: unknown;
  readonly media: readonly { readonly id: string }[];
  readonly index: number;
  readonly opener: HTMLElement;
  readonly direction: string;
}

const roots: Root[] = [];
const render = (item: Card) => {
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  roots.push(root);
  act(() => root.render(<ContentCard item={item} />));
  return container.querySelector<HTMLElement>("article")!;
};
const button = (post: HTMLElement, label: string) =>
  post.querySelector<HTMLButtonElement>(`button[aria-label="${label}"]`);
const tapImage = (post: HTMLElement) =>
  act(() => {
    post
      .querySelector("[data-feed-slide-image]")!
      .dispatchEvent(
        new MouseEvent("click", { bubbles: true, cancelable: true, detail: 1 }),
      );
  });
/** A click as a pointer (detail > 0) or a keyboard (detail 0) sends it. */
const press = (element: Element, detail = 1) =>
  act(() => {
    element.dispatchEvent(
      new MouseEvent("click", { bubbles: true, cancelable: true, detail }),
    );
  });
const bodyOpener = (post: HTMLElement) =>
  post.querySelector<HTMLButtonElement>("[data-feed-post-body-open]");
/** jsdom lays out no text: give the body three 24px lines that overflow. */
const overflowBody = (post: HTMLElement) => {
  const paragraph = post.querySelector<HTMLElement>("[data-card-excerpt]")!;
  Object.defineProperty(paragraph, "clientWidth", { value: 300 });
  paragraph.style.lineHeight = "24px";
  act(() => window.dispatchEvent(new Event("resize")));
};

beforeEach(() => {
  vi.useFakeTimers();
  readWork.mockReturnValue(new Promise(() => {}));
});

afterEach(() => {
  for (const root of roots.splice(0)) act(() => root.unmount());
  resetFeedPostClickGuard();
  resetWorkSnapshots();
  colophons.length = 0;
  document.body.replaceChildren();
  vi.clearAllMocks();
  vi.restoreAllMocks();
  vi.useRealTimers();
});

describe("ContentCard as a phone single-column post", () => {
  it("stacks author, stage, dots, title, actions and date without a long-press layer", () => {
    const post = render(
      work({ gallery: [still("e"), still("a"), still("b")], mediaCount: 3 }),
    );
    expect(post.hasAttribute("data-feed-post")).toBe(true);
    expect(
      [...post.children].map(
        (child) =>
          [...child.attributes]
            .map((a) => a.name)
            .find((name) => name.startsWith("data-")) ?? child.className,
      ),
    ).toEqual([
      "data-feed-post-author",
      "data-feed-stage-frame",
      "data-feed-post-dots",
      "data-feed-post-title",
      "data-feed-post-actions",
      "data-feed-post-date",
    ]);
    expect(
      post
        .querySelector("[data-feed-post-author]")
        ?.getAttribute("data-feed-post-author"),
    ).toBe(authorId);
    expect(post.querySelector("[data-quick-actions]")).toBeNull();
    expect(
      post.querySelector('[data-feed-post-count="comment"]')?.textContent,
    ).toBe("12");
  });

  it("shows every gallery image in order, else the one card image", () => {
    const gallery = render(
      work({ gallery: [still("e"), still("a"), still("b")], mediaCount: 5 }),
    );
    expect(
      [...gallery.querySelectorAll<HTMLElement>("[data-feed-slide]")].map(
        (slide) => slide.dataset.mediaId,
      ),
    ).toEqual([itemId("e"), itemId("a"), itemId("b")]);
    const single = render(work());
    expect(single.querySelectorAll("[data-feed-slide]")).toHaveLength(1);
  });

  it("opens the feed viewer on a tap, right to left like the post", () => {
    const item = work({ gallery: [still("e"), still("a")], mediaCount: 2 });
    const post = render(item);
    tapImage(post);
    act(() => {
      vi.advanceTimersByTime(300);
    });
    expect(shell.openFeedViewer).toHaveBeenCalledOnce();
    const [[request]] = shell.openFeedViewer.mock.calls as unknown as [
      [FeedViewerRequest],
    ];
    expect(request.target).toEqual(item.target);
    expect(request.media.map((media) => media.id)).toEqual([
      itemId("e"),
      itemId("a"),
    ]);
    expect(request.index).toBe(0);
    expect(request.direction).toBe("rtl");
    expect(request.opener).toBe(post.querySelector("[data-feed-slide-image]"));
    expect(shell.openContent).not.toHaveBeenCalled();
  });

  it("likes on a double tap of the image", () => {
    const post = render(work());
    tapImage(post);
    tapImage(post);
    expect(actions.ensureLiked).toHaveBeenCalledOnce();
    act(() => {
      vi.advanceTimersByTime(1000);
    });
    expect(shell.openFeedViewer).not.toHaveBeenCalled();
  });

  it("continues the stage into the colophons, which hold their input in the strip", () => {
    const post = render(work({ gallery: [still("e"), still("a")] }));
    const colophon = post.querySelector("[data-feed-colophon]")!;
    expect(colophon.closest("[data-feed-stage-comments]")).not.toBeNull();
    // The strip the colophons continue, where their input is held.
    const strip = post.querySelector("[data-feed-stage]")!;
    expect(strip.contains(colophon)).toBe(true);
    expect(colophons.at(-1)).toEqual({
      target: { type: "work", id: workId },
      title: "春日临帖",
      fallbackCount: 12,
      strip,
    });
    // No composer outside the post any more.
    expect(
      document.querySelector("[data-colophon-composer-outlet]"),
    ).toBeNull();
    // The seal leads there.
    expect(post.querySelector("[data-feed-post-dot-comments]")).not.toBeNull();
  });

  it("scrolls the stage to the colophons from the comment button, never to Detail", () => {
    const post = render(work({ gallery: [still("e"), still("a")] }));
    const strip = post.querySelector<HTMLElement>("[data-feed-stage]")!;
    const scrollTo = vi.fn();
    Object.defineProperties(strip, {
      clientWidth: { configurable: true, get: () => 390 },
      scrollTo: { configurable: true, value: scrollTo },
    });
    const comment = button(post, "评论")!;
    act(() => comment.click());
    expect(scrollTo).toHaveBeenCalledOnce();
    const [[options]] = scrollTo.mock.calls as [[ScrollToOptions]];
    expect(Math.abs(options.left ?? 0)).toBe(780);
    expect(options.behavior).toBe("smooth");
    expect(shell.openContent).not.toHaveBeenCalled();
    expect(detailCommentsRequested(workId)).toBe(false);
    // Nothing opens by itself.
    expect(document.querySelector("[data-colophon-composer]")).toBeNull();
  });

  it("opens a text-only work's Detail comments from the comment button", () => {
    const post = render(work({ media: null, excerpt: "只有文字" }));
    expect(post.querySelector("[data-feed-stage-frame]")).toBeNull();
    expect(post.querySelector("[data-feed-post-dots]")).toBeNull();
    expect(post.querySelector("[data-feed-colophon]")).toBeNull();
    const comment = button(post, "评论")!;
    act(() => comment.click());
    expect(shell.openContent).toHaveBeenCalledWith(
      { type: "work", id: workId },
      comment,
    );
    expect(detailCommentsRequested(workId)).toBe(true);
    clearDetailCommentsRequest();
  });

  it("previews titled and untitled short bodies without an expand action", async () => {
    readWork.mockResolvedValue({ available: true, text: "短正文" });
    const post = render(work({ excerpt: "短正文" }));
    expect(post.querySelector("[data-card-excerpt]")?.textContent).toBe(
      "短正文",
    );
    expect(button(post, "展开正文")).toBeNull();
    await act(async () => {
      await Promise.resolve();
    });
    expect(post.querySelector("[data-feed-post-body]")?.textContent).toBe(
      "短正文",
    );
    expect(button(post, "展开正文")).toBeNull();
    const untitled = render(work({ title: "", excerpt: "短正文" }));
    expect(untitled.querySelector("h3")).toBeNull();
    expect(untitled.querySelector("[data-card-excerpt]")?.textContent).toBe(
      "短正文",
    );
    // Either one's text opens Detail through the post's only 查看详情.
    for (const each of [post, untitled]) {
      const opener = bodyOpener(each)!;
      expect(opener.getAttribute("aria-label")).toBe("查看详情");
      expect(opener.closest("[data-feed-post-body-state]")).not.toBeNull();
      expect(each.querySelectorAll('[aria-label="查看详情"]')).toHaveLength(1);
      act(() => opener.click());
      expect(shell.openContent).toHaveBeenLastCalledWith(
        { type: "work", id: workId },
        opener,
      );
    }
    expect(shell.openContent).toHaveBeenCalledTimes(2);
  });

  it("opens Detail from the body text, collapsed and expanded", async () => {
    const height = vi
      .spyOn(HTMLElement.prototype, "scrollHeight", "get")
      .mockReturnValue(120);
    const long = "临《兰亭》第三遍。".repeat(30);
    readWork.mockResolvedValue({ available: true, text: long });
    const post = render(work({ title: "", excerpt: long.slice(0, 160) }));
    overflowBody(post);
    act(() => bodyOpener(post)!.click());
    expect(shell.openContent).toHaveBeenLastCalledWith(
      { type: "work", id: workId },
      bodyOpener(post),
    );
    // Opening never toggles the body.
    expect(post.hasAttribute("data-feed-post-expanded")).toBe(false);
    act(() => button(post, "展开正文")!.click());
    await act(async () => {
      await Promise.resolve();
    });
    expect(post.querySelector("[data-feed-post-body]")?.textContent).toBe(long);
    const opener = bodyOpener(post)!;
    act(() => opener.click());
    expect(shell.openContent).toHaveBeenCalledTimes(2);
    expect(shell.openContent).toHaveBeenLastCalledWith(
      { type: "work", id: workId },
      opener,
    );
    expect(post.getAttribute("data-feed-post-expanded")).toBe("true");
    height.mockRestore();
  });

  it("ignores further pointer taps for 500 ms after the body opens Detail", () => {
    const post = render(work({ excerpt: "短正文" }));
    const opener = bodyOpener(post)!;
    // A double tap on the text opens Detail once.
    press(opener, 1);
    press(opener, 2);
    expect(shell.openContent).toHaveBeenCalledOnce();
    expect(shell.openContent).toHaveBeenCalledWith(
      { type: "work", id: workId },
      opener,
    );
    // Nor does another tap meanwhile view, like or open.
    tapImage(post);
    tapImage(post);
    press(button(post, "喜欢")!);
    act(() => {
      vi.advanceTimersByTime(499);
    });
    expect(shell.openFeedViewer).not.toHaveBeenCalled();
    expect(actions.ensureLiked).not.toHaveBeenCalled();
    expect(actions.environment.onAction).not.toHaveBeenCalled();
    expect(shell.openContent).toHaveBeenCalledOnce();
    // Keyboard and assistive activation pass at once.
    press(button(post, "喜欢")!, 0);
    expect(actions.environment.onAction).toHaveBeenCalledOnce();
    act(() => {
      vi.advanceTimersByTime(1);
    });
    press(opener);
    expect(shell.openContent).toHaveBeenCalledTimes(2);
  });

  it("keeps pointer taps working after a keyboard opens Detail", () => {
    const post = render(work({ title: "有题", excerpt: "短正文" }));
    // Keyboard activation (detail 0) of the body or the title arms no guard.
    press(bodyOpener(post)!, 0);
    press(button(post, "打开有题")!, 0);
    expect(shell.openContent).toHaveBeenCalledTimes(2);
    press(button(post, "喜欢")!);
    expect(actions.environment.onAction).toHaveBeenCalledOnce();
  });

  it("keeps the title's pointer tap as before: no guard follows it", () => {
    const post = render(work({ title: "有题", excerpt: "短正文" }));
    // Only body text arms the double-tap guard; a quick Back stays usable.
    press(button(post, "打开有题")!);
    press(button(post, "喜欢")!);
    expect(shell.openContent).toHaveBeenCalledOnce();
    expect(actions.environment.onAction).toHaveBeenCalledOnce();
  });

  it("expands and collapses only from its trailing action and keeps the preview after collapse", async () => {
    const height = vi
      .spyOn(HTMLElement.prototype, "scrollHeight", "get")
      .mockReturnValue(120);
    const long = "临《兰亭》第三遍。".repeat(30);
    readWork.mockResolvedValue({ available: true, text: long });
    const post = render(work({ excerpt: long.slice(0, 160) }));
    const title = post.querySelector<HTMLButtonElement>(
      "[data-feed-post-title] button",
    )!;
    // Browser line-height and layout are mocked because jsdom does not lay out text.
    overflowBody(post);
    const bodyId = post.querySelector("[data-feed-post-body-state]")!.id;
    const expand = button(post, "展开正文")!;
    expect(expand.getAttribute("aria-expanded")).toBe("false");
    expect(expand.getAttribute("aria-controls")).toBe(bodyId);
    act(() => expand.click());
    expect(expand.getAttribute("aria-expanded")).toBe("true");
    expect(post.getAttribute("data-feed-post-expanded")).toBe("true");
    await act(async () => {
      await Promise.resolve();
    });
    expect(post.querySelector("[data-feed-post-body]")?.textContent).toBe(long);
    act(() => button(post, "收起正文")!.click());
    expect(button(post, "展开正文")?.getAttribute("aria-expanded")).toBe(
      "false",
    );
    expect(
      post.querySelector("[data-feed-post-body-collapsed]"),
    ).not.toBeNull();
    expect(post.querySelector("[data-feed-post-body]")?.textContent).toBe(long);
    expect(shell.openContent).not.toHaveBeenCalled();
    // The title of an overflowing body opens Detail and controls nothing.
    expect(title.getAttribute("aria-label")).toBe("打开春日临帖");
    expect(title.hasAttribute("aria-expanded")).toBe(false);
    expect(title.hasAttribute("aria-controls")).toBe(false);
    expect(title.hasAttribute("data-open-catalog")).toBe(false);
    act(() => title.click());
    expect(shell.openContent).toHaveBeenCalledWith(
      { type: "work", id: workId },
      title,
    );
    expect(
      post.querySelector("[data-feed-post-body-collapsed]"),
    ).not.toBeNull();
    height.mockRestore();
  });

  it("offers Detail instead of expanding a work without text", () => {
    const post = render(work({ title: "" }));
    expect(button(post, "展开正文")).toBeNull();
    const detail = button(post, "查看详情")!;
    act(() => detail.click());
    expect(shell.openContent).toHaveBeenCalledWith(
      { type: "work", id: workId },
      detail,
    );
  });

  it("opens official content from its title and the detail action", () => {
    const post = render(catalog());
    expect(post.querySelector("[data-feed-post-author]")).toBeNull();
    expect(post.querySelector("[data-feed-post-date]")).toBeNull();
    const title = button(post, "打开九成宫醴泉铭")!;
    expect(title.closest("[data-feed-post-title]")).not.toBeNull();
    act(() => title.click());
    expect(shell.openContent).toHaveBeenLastCalledWith(
      { type: "catalog", id: "runtime-inscription" },
      title,
    );
    const detail = button(post, "查看详情")!;
    act(() => detail.click());
    expect(shell.openContent).toHaveBeenLastCalledWith(
      { type: "catalog", id: "runtime-inscription" },
      detail,
    );
    // The province badge stays on the image.
    expect(
      post
        .querySelector("[data-catalog-province]")
        ?.closest("[data-feed-stage-frame]"),
    ).not.toBeNull();
    // Sparse Catalog falls back to kind meta without duplicating province or creating an empty excerpt.
    expect(post.querySelector("[data-feed-post-meta]")?.textContent).toBe(
      "碑刻",
    );
    expect(post.querySelector("[data-feed-post-catalog-body]")).toBeNull();
  });

  it("renders Catalog bibliographic meta, transcription excerpt, and local expand/collapse above 2 lines with zero work requests", () => {
    const height = vi
      .spyOn(HTMLElement.prototype, "scrollHeight", "get")
      .mockReturnValue(72);
    const post = render(
      catalog({
        periodLabel: "唐 · 贞观六年",
        contributors: [
          { name: "魏徵", role: "textAuthor" },
          { name: "欧阳询", role: "calligrapher" },
        ],
        scriptStyle: "楷书",
        excerpt: "维大唐贞观六年岁次壬辰四月己亥朔十六日甲寅。".repeat(4),
        excerptSource: "transcription",
      }),
    );
    expect(post.querySelector("[data-feed-post-meta]")?.textContent).toBe(
      "唐 · 贞观六年 · 欧阳询 · 楷书",
    );
    expect(
      post.querySelector("[data-feed-post-transcription-tag]")?.textContent,
    ).toBe("释文：");
    overflowBody(post);
    const expand = button(post, "展开正文")!;
    expect(expand.getAttribute("aria-expanded")).toBe("false");
    act(() => expand.click());
    expect(post.getAttribute("data-feed-post-expanded")).toBe("true");
    expect(button(post, "收起正文")).not.toBeNull();
    act(() => button(post, "收起正文")!.click());
    expect(post.hasAttribute("data-feed-post-expanded")).toBe(false);
    expect(readWork).not.toHaveBeenCalled();

    const opener = bodyOpener(post)!;
    press(opener, 1);
    press(opener, 2);
    expect(shell.openContent).toHaveBeenCalledOnce();
    expect(shell.openContent).toHaveBeenCalledWith(
      { type: "catalog", id: "runtime-inscription" },
      opener,
    );

    // Excerpts fitting within 2 lines (48px at 24px line-height) keep the trailing Detail button.
    height.mockReturnValue(48);
    const twoLinePost = render(
      catalog({
        periodLabel: "唐",
        excerpt: "恰好两行以内的简短摘录。",
        excerptSource: "summary",
      }),
    );
    overflowBody(twoLinePost);
    expect(button(twoLinePost, "展开正文")).toBeNull();
    expect(button(twoLinePost, "查看详情")).not.toBeNull();
    height.mockRestore();
  });

  it("shows this year's date without the year and older dates with it", () => {
    expect(
      render(work()).querySelector("[data-feed-post-date] time")?.textContent,
    ).toBe("9月13日");
    const older = render(
      work({ firstPublishedAt: `${year - 1}-09-13T12:00:00.000Z` }),
    );
    expect(older.querySelector("[data-feed-post-date] time")?.textContent).toBe(
      `${year - 1}年9月13日`,
    );
    expect(
      render(work({ firstPublishedAt: null })).querySelector(
        "[data-feed-post-date]",
      ),
    ).toBeNull();
  });
});
