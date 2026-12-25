// @vitest-environment jsdom
import { act, createRef } from "react";
import { createRoot } from "react-dom/client";
import type { Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/*
 * Owner acceptance (2026-09-26): as in the accepted discussion preview, a post
 * opens inside its Thread as a 帖子 page with the Work's comments; header Back
 * or browser Back (a swipe) returns to the Thread without closing it.
 */
const work = {
  id: `work-${"1".repeat(32)}`,
  authorId: `user-${"3".repeat(32)}`,
  authorName: "书法学徒",
  canEdit: false,
  firstPublishedAt: "2026-09-24T00:00:00.000Z",
  title: "打卡第2天：两张（合成示例）",
  text: "今天临了两张。",
  media: [
    { id: "m1", src: "/api/community/publishing/media/m1/display/base" },
    { id: "m2", src: "/api/community/publishing/media/m2/display/base" },
  ],
};
const populated = {
  state: "populated",
  thread: {
    title: "示例话题：九宫格临帖打卡（示例）",
    description: "每天上传一到三张临帖照片。",
    tags: ["临帖"],
    heat: 14,
    postCount: 1,
    status: "open",
    latestActivityAt: null,
  },
};
const fixture: { thread: object; items: object[] } = {
  thread: populated,
  items: [work],
};
const account = vi.hoisted(() => ({ viewer: null as { id: string } | null }));
vi.mock("./use-threads", () => ({
  useThread: () => ({ state: fixture.thread, retry: vi.fn() }),
  useThreadPosts: () => ({
    state:
      fixture.items.length > 0
        ? { state: "populated", items: fixture.items, hasMore: false }
        : { state: "empty" },
    busy: false,
    loadMore: vi.fn(),
  }),
}));
vi.mock("./thread-data", () => ({
  authorClient: {
    account: () => account.viewer?.id ?? null,
    threads: { markRead: vi.fn(async () => undefined) },
  },
}));
vi.mock("../authors/author-context", () => ({
  useAuthors: () => account,
}));
vi.mock("../publishing/publishing-entry", () => ({
  usePublishingEntry: () => ({ openEditor: vi.fn(), checking: false }),
}));
vi.mock("../publishing/publishing-provider", () => ({
  useSubmission: () => ({ state: { status: "idle" } }),
}));
import { ThreadDetail } from "./thread-detail";
import { authorClient } from "./thread-data";
import { readOwnWorkAudience } from "../authors/own-work-audience";
// @ts-expect-error -- Vite serves the stylesheet's own text for a ?raw import.
import threadDetailCss from "./thread-detail.module.css?raw";
import detailStyles from "./thread-detail.module.css";
import sharedStyles from "../discussion-preview/discussion-preview.module.css";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;
let root: Root | null = null;
let node: HTMLDivElement;
const onClose = vi.fn();
const renderComments = vi.fn((workId: string) => (
  <p data-live-discussion={workId}>评论区</p>
));
const heading = () => node.querySelector("h1")?.textContent;
const back = () => node.querySelector<HTMLButtonElement>("header button")!;
const openPost = async (id = work.id) =>
  act(async () =>
    node
      .querySelector<HTMLButtonElement>(`[data-thread-post="${id}"] button`)!
      .click(),
  );
const element = ({ commentsHidden = false, covered = false } = {}) => (
  <ThreadDetail
    id={`thread-${"2".repeat(32)}`}
    backButtonRef={createRef<HTMLButtonElement>()}
    onClose={onClose}
    renderComments={renderComments}
    covered={covered}
    {...(commentsHidden ? { commentsHidden } : {})}
  />
);
beforeEach(async () => {
  window.history.replaceState(null, "", "/");
  fixture.thread = populated;
  fixture.items = [work];
  account.viewer = null;
  vi.mocked(authorClient.threads.markRead).mockClear();
  node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
  onClose.mockReset();
  renderComments.mockClear();
  await act(async () => root!.render(element()));
});
afterEach(async () => {
  await act(async () => root?.unmount());
  // Let the unmounted post page consume its own history entry first.
  await new Promise((resolve) => setTimeout(resolve, 30));
  root = null;
  document.body.replaceChildren();
});

describe("ThreadDetail posts", () => {
  it("drops a covered post across accounts without consuming its child history", async () => {
    account.viewer = { id: work.authorId };
    await act(async () => root!.render(element()));
    await openPost();
    const threadEntry = window.history.state;
    const post = `[data-thread-post-detail="${work.id}"]`;
    expect(node.querySelector(post)).not.toBeNull();
    const read = vi.mocked(authorClient.threads.markRead);
    expect(read).toHaveBeenCalledTimes(1);

    window.history.pushState(
      { ...threadEntry, kind: "profile" },
      "",
      "/#profile",
    );
    await act(async () => root!.render(element({ covered: true })));
    account.viewer = { id: `user-${"4".repeat(32)}` };
    fixture.items = [];
    await act(async () => root!.render(element({ covered: true })));
    expect(window.history.state.kind).toBe("profile");
    expect(heading()).toBe("帖子");
    expect(node.querySelector(post)).toBeNull();
    expect(read).toHaveBeenCalledTimes(1);

    window.history.replaceState(threadEntry, "", "/");
    await act(async () => root!.render(element()));
    expect(node.querySelector(post)).toBeNull();
    expect(back().getAttribute("aria-label")).toBe("返回话题");
    expect(read).toHaveBeenCalledTimes(2);
  });

  it("opens a post inside the Thread with its images and the Work's comments", async () => {
    expect(heading()).toBe("话题");
    await openPost();
    expect(heading()).toBe("帖子");
    expect(back().getAttribute("aria-label")).toBe("返回话题");
    const detail = node.querySelector(`[data-thread-post-detail="${work.id}"]`);
    expect(detail?.textContent).toContain("示例话题：九宫格临帖打卡（示例）");
    expect(detail?.textContent).toContain("今天临了两张。");
    expect(detail?.querySelectorAll("img")).toHaveLength(2);
    expect(renderComments).toHaveBeenCalledWith(work.id);
    expect(
      node.querySelector(`[data-live-discussion="${work.id}"]`),
    ).not.toBeNull();
  });

  it("returns to the Thread on header Back without closing it", async () => {
    await openPost();
    await act(async () => {
      back().click();
      await new Promise((resolve) => setTimeout(resolve, 20));
    });
    expect(heading()).toBe("话题");
    expect(
      node.querySelector(`[data-thread-post="${work.id}"]`),
    ).not.toBeNull();
    expect(onClose).not.toHaveBeenCalled();
  });

  it("returns to the Thread on browser Back (a swipe) without closing it", async () => {
    await openPost();
    expect(heading()).toBe("帖子");
    await act(async () => {
      window.history.back();
      await new Promise((resolve) => setTimeout(resolve, 20));
    });
    expect(heading()).toBe("话题");
    expect(onClose).not.toHaveBeenCalled();
  });

  it("records the author's own audience, so a self-only post shows its closed note", async () => {
    // DiscussionSection reads this record to replace the composer with
    // 此作品当前仅你可见 for a Work nobody else can see, as Work Detail does.
    const own = {
      ...work,
      id: `work-${"4".repeat(32)}`,
      canEdit: true,
      visibility: "self",
      publiclyVisible: false,
    };
    fixture.items = [own];
    await act(async () => root!.render(element()));
    expect(readOwnWorkAudience(own.authorId, own.id)).toBeNull();
    await openPost(own.id);
    expect(readOwnWorkAudience(own.authorId, own.id)).toEqual({
      publiclyVisible: false,
      visibility: "self",
    });
  });

  it("keeps the open post page when its Thread reloads", async () => {
    await openPost();
    fixture.thread = { state: "loading" };
    await act(async () => root!.render(element()));
    expect(heading()).toBe("帖子");
    expect(
      node.querySelector(`[data-thread-post-detail="${work.id}"]`),
    ).not.toBeNull();
  });

  it("closes from the Thread itself through header Back", async () => {
    await act(async () => back().click());
    expect(onClose).toHaveBeenCalledOnce();
  });
});

/*
 * unified-media-pipeline-v1 (CW13): post images pick small inline candidates
 * and reserve their size; both layouts letterbox, so no placeholder colour.
 */
describe("ThreadDetail post images", () => {
  const item = `media-item-${"5".repeat(32)}`;
  const path = (variant: string) =>
    `/api/community/publishing/media/${item}/${variant}/base`;
  const candidate = (variant: string, width: number, height: number) => ({
    src: path(variant),
    width,
    height,
    contentType: "image/webp",
  });
  const responsive = {
    ...work,
    id: `work-${"8".repeat(32)}`,
    media: [
      {
        id: item,
        src: path("display"),
        width: 2048,
        height: 1536,
        placeholderColor: "#575049",
        renditions: [
          candidate("thumb", 480, 360),
          candidate("display", 2048, 1536),
          candidate("full", 4032, 3024),
        ],
      },
    ],
  };

  it("offers inline candidates up to the anchor in thumbnails and the gallery", async () => {
    fixture.items = [responsive];
    await act(async () => root!.render(element()));
    const thumbnail = node.querySelector<HTMLImageElement>(
      `[data-thread-post="${responsive.id}"] img`,
    )!;
    expect(thumbnail.getAttribute("src")).toBe(path("display"));
    expect(thumbnail.getAttribute("srcset")).toBe(
      `${path("thumb")} 480w, ${path("display")} 2048w`,
    );
    expect(thumbnail.getAttribute("sizes")).toBe(
      "(min-width: 760px) 238px, calc(33.34vw - 16px)",
    );
    expect(thumbnail.getAttribute("width")).toBe("2048");
    expect(thumbnail.getAttribute("height")).toBe("1536");
    expect(thumbnail.style.backgroundColor).toBe("");
    await openPost(responsive.id);
    const gallery = node.querySelector<HTMLImageElement>(
      `[data-thread-post-detail="${responsive.id}"] img`,
    )!;
    expect(gallery.getAttribute("srcset")).toBe(
      `${path("thumb")} 480w, ${path("display")} 2048w`,
    );
    expect(gallery.getAttribute("sizes")).toBe(
      "(min-width: 768px) 656px, calc(100vw - 40px)",
    );
    expect(gallery.getAttribute("width")).toBe("2048");
    expect(gallery.getAttribute("height")).toBe("1536");
    expect(gallery.style.backgroundColor).toBe("");
  });
});

/*
 * pc-browse-only-v1: a browse-only Thread reads its posts without comments
 * (live, the preview's or the pending note) and without the 参与话题 entry.
 */
describe("ThreadDetail browse-only", () => {
  const compose = () => node.querySelector("[data-thread-compose]");
  const hint = "文字加最多 3 张静态图片";
  const comments = () => {
    expect(renderComments).not.toHaveBeenCalled();
    expect(node.querySelector("[data-live-discussion]")).toBeNull();
    expect(node.querySelector("[data-preview-comments]")).toBeNull();
    expect(node.querySelector("[data-live-comments]")).toBeNull();
    expect(node.querySelector("[data-comment-composer-outlet]")).toBeNull();
    expect(node.textContent).not.toContain("评论功能尚未接入此帖子。");
  };

  it("keeps 参与话题, its hint and the inviting empty copy by default", async () => {
    expect(compose()?.textContent).toBe("参与话题");
    expect(node.textContent).toContain(hint);
    fixture.items = [];
    await act(async () => root!.render(element()));
    expect(node.textContent).toContain("还没有帖子，来分享你的观察。");
  });

  it("hides 参与话题 and its hint, with a neutral empty copy", async () => {
    await act(async () => root!.render(element({ commentsHidden: true })));
    expect(compose()).toBeNull();
    expect(
      [...node.querySelectorAll("button")].map((button) => button.textContent),
    ).not.toContain("参与话题");
    expect(node.textContent).not.toContain(hint);
    fixture.items = [];
    await act(async () => root!.render(element({ commentsHidden: true })));
    expect(node.textContent).toContain("还没有帖子。");
    expect(node.textContent).not.toContain("来分享你的观察");
  });

  it("opens a post with its content and no comments", async () => {
    await act(async () => root!.render(element({ commentsHidden: true })));
    await openPost();
    expect(heading()).toBe("帖子");
    const detail = node.querySelector(`[data-thread-post-detail="${work.id}"]`);
    expect(detail?.textContent).toContain("今天临了两张。");
    expect(detail?.querySelectorAll("img")).toHaveLength(2);
    comments();
  });

  it("shows no pending note without a live discussion either", async () => {
    await act(async () =>
      root!.render(
        <ThreadDetail
          id={`thread-${"2".repeat(32)}`}
          backButtonRef={createRef<HTMLButtonElement>()}
          onClose={onClose}
          commentsHidden
        />,
      ),
    );
    await openPost();
    comments();
  });

  it("keeps the open post when the mode flips either way", async () => {
    await openPost();
    expect(
      node.querySelector(`[data-live-discussion="${work.id}"]`),
    ).not.toBeNull();
    renderComments.mockClear();
    await act(async () => root!.render(element({ commentsHidden: true })));
    expect(heading()).toBe("帖子");
    comments();
    await act(async () => root!.render(element()));
    expect(heading()).toBe("帖子");
    expect(
      node.querySelector(`[data-live-discussion="${work.id}"]`),
    ).not.toBeNull();
  });
});

/*
 * #390 r2 D1: a member's 说明 is plain text with line breaks; the Thread page
 * shows them instead of running the lines together.
 */
describe("ThreadDetail description", () => {
  const description = () =>
    node.querySelector<HTMLElement>("[data-thread-description]");
  const expand = () =>
    [...node.querySelectorAll<HTMLButtonElement>("button")].find(
      (button) => button.textContent === "展开",
    );
  const showing = async (text: string) => {
    fixture.thread = {
      ...populated,
      thread: { ...populated.thread, description: text },
    };
    await act(async () => root!.render(element()));
  };

  it("keeps the 说明's line breaks, on the description only", async () => {
    await showing("说明第一行\n说明第二行");
    expect(description()?.textContent).toBe("说明第一行\n说明第二行");
    expect(description()?.classList.contains(detailStyles.description!)).toBe(
      true,
    );
    expect(
      description()?.classList.contains(sharedStyles.topicDescription!),
    ).toBe(true);
    expect(
      [...node.querySelectorAll("*")].filter((element) =>
        element.classList.contains(detailStyles.description!),
      ),
    ).toEqual([description()]);
    const css = String(threadDetailCss).replace(/\/\*[\s\S]*?\*\//gu, "");
    expect(css.replace(/\s+/gu, " ").trim()).toBe(
      ".description { white-space: pre-line; }",
    );
  });

  it("without layout, falls back to the text: more than three lines or past 95 characters", async () => {
    await showing("一\n二\n三");
    expect(expand()).toBeUndefined();
    await showing("一\n二\n三\n四");
    expect(expand()?.getAttribute("aria-expanded")).toBe("false");
    await showing("字".repeat(96));
    expect(expand()).toBeDefined();
  });
});

/*
 * Review 3: the clamp counts wrapped lines too, so 展开 is decided from the
 * rendered paragraph (scrollHeight against its clamped clientHeight), not the
 * text. jsdom lays nothing out: `lay` stands in for the paragraph's box.
 */
describe("ThreadDetail description measured", () => {
  const layout = { scroll: 0, client: 0 };
  const lay = (scroll: number, client: number) => {
    layout.scroll = scroll;
    layout.client = client;
  };
  const properties = ["scrollHeight", "clientHeight"] as const;
  const originals = properties.map((name) =>
    Object.getOwnPropertyDescriptor(HTMLElement.prototype, name),
  );
  const observers = new Set<TestResizeObserver>();
  class TestResizeObserver implements ResizeObserver {
    readonly targets: Element[] = [];
    constructor(private readonly callback: ResizeObserverCallback) {}
    observe(target: Element) {
      this.targets.push(target);
      observers.add(this);
    }
    unobserve() {}
    disconnect() {
      observers.delete(this);
    }
    fire() {
      this.callback([], this);
    }
  }
  /** The paragraph's box changes size (the column narrows or widens). */
  const resize = async (scroll: number, client: number) => {
    lay(scroll, client);
    await act(async () => {
      for (const observer of [...observers]) observer.fire();
    });
  };
  const description = () =>
    node.querySelector<HTMLElement>("[data-thread-description]");
  const toggle = () =>
    [...node.querySelectorAll<HTMLButtonElement>("button")].find((button) =>
      button.classList.contains(sharedStyles.expandDescription!),
    );
  const showing = async (text: string) => {
    fixture.thread = {
      ...populated,
      thread: { ...populated.thread, description: text },
    };
    await act(async () => root!.render(element()));
  };
  /** Two typed paragraphs of 30: 61 characters, which wrap to four lines at 393 px. */
  const paragraphs = `${"甲".repeat(30)}\n${"乙".repeat(30)}`;

  beforeEach(() => {
    lay(0, 0);
    properties.forEach((name) =>
      Object.defineProperty(HTMLElement.prototype, name, {
        configurable: true,
        get(this: HTMLElement) {
          if (!this.hasAttribute("data-thread-description")) return 0;
          return name === "scrollHeight" ? layout.scroll : layout.client;
        },
      }),
    );
    vi.stubGlobal("ResizeObserver", TestResizeObserver);
  });
  afterEach(() => {
    vi.unstubAllGlobals();
    observers.clear();
    properties.forEach((name, index) => {
      const original = originals[index];
      if (original)
        Object.defineProperty(HTMLElement.prototype, name, original);
      else Reflect.deleteProperty(HTMLElement.prototype, name);
    });
  });

  it("offers 展开 when the rendered 说明 is clipped, though short", async () => {
    expect(paragraphs.length).toBeLessThanOrEqual(95);
    lay(84, 63); // four 21 px lines in the three-line box
    await showing(paragraphs);
    expect(description()?.dataset.expanded).toBe("false");
    expect(toggle()?.textContent).toBe("展开");
    expect(toggle()?.getAttribute("aria-expanded")).toBe("false");
    await act(async () => toggle()!.click());
    expect(description()?.dataset.expanded).toBe("true");
    expect(toggle()?.textContent).toBe("收起");
  });

  it("offers no 展开 when the rendered 说明 fits, however long", async () => {
    lay(63, 63);
    await showing(paragraphs);
    expect(toggle()).toBeUndefined();
    lay(64, 63); // within the 1 px tolerance
    await showing("字".repeat(96)); // a wide column fits it in three lines
    expect(toggle()).toBeUndefined();
  });

  it("measures again when the paragraph is resized or its text changes", async () => {
    lay(63, 63);
    await showing(paragraphs);
    expect(toggle()).toBeUndefined();
    expect([...observers].flatMap((observer) => observer.targets)).toEqual([
      description(),
    ]);
    await resize(84, 63); // a narrower column wraps the second paragraph
    expect(toggle()?.textContent).toBe("展开");
    await resize(63, 63); // wider again: nothing is hidden
    expect(toggle()).toBeUndefined();
    lay(84, 63);
    await showing(`${paragraphs}\n丙`);
    expect(toggle()?.textContent).toBe("展开");
  });

  it("keeps the button once expanded, measuring only while collapsed", async () => {
    lay(84, 63);
    await showing(paragraphs);
    await act(async () => toggle()!.click());
    expect(toggle()?.textContent).toBe("收起");
    // Unclamped, the box holds the whole text; nothing measures it then.
    expect(observers.size).toBe(0);
    lay(84, 84);
    await showing(`${paragraphs}。`);
    expect(toggle()?.textContent).toBe("收起");
    // Collapsed again in a column where it now fits: the button stays.
    lay(63, 63);
    await act(async () => toggle()!.click());
    expect(description()?.dataset.expanded).toBe("false");
    expect(observers.size).toBe(1);
    expect(toggle()?.textContent).toBe("展开");
  });

  it("measures again when the Thread comes back from a post", async () => {
    lay(63, 63);
    await showing(paragraphs);
    expect(toggle()).toBeUndefined();
    await openPost();
    expect(observers.size).toBe(0);
    lay(84, 63);
    await act(async () => {
      back().click();
      await new Promise((resolve) => setTimeout(resolve, 20));
    });
    expect(heading()).toBe("话题");
    expect(toggle()?.textContent).toBe("展开");
  });
});
