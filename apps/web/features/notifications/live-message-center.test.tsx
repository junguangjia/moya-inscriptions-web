// @vitest-environment jsdom
import { act, useEffect, useState } from "react";
import type { ReactNode } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
const { inbox, author, client, shell } = vi.hoisted(() => ({
  shell: {
    activeContent: null as { type: "work"; id: string } | null,
    activeProfile: null as { entryId: string } | null,
    activeTopicId: null as string | null,
    activeDestination: "home",
    navigatePrimary: vi.fn(),
    openProfile: vi.fn(),
  },
  inbox: {
    page: {
      observation: "synthetic-inbox-observation",
      unread: { total: 1, likes: 0, comments: 1, mentions: 0 },
      nextCursor: null,
      items: [
        {
          id: "notification-example",
          available: true,
          unread: true,
          target: { type: "work", id: "work-example" },
          commentId: "comment-example",
          actors: [{ id: "user-example", displayName: "书法学徒" }],
          actorCount: 1,
          reason: "comment",
          text: "收到的评论内容",
          createdAt: "2026-09-22T03:57:28.000Z",
          observation: "synthetic-item-observation",
        },
      ],
    },
    loading: false,
    error: "",
    setFilter: vi.fn(),
    revalidate: vi.fn(),
    refresh: vi.fn(),
    visit: vi.fn(() => () => {}),
    read: vi.fn(),
    more: vi.fn(),
  },
  author: {
    viewer: { id: "recipient-example" },
    checking: false,
    sessionError: false,
    cache: new Map(),
  },
  client: { locate: vi.fn(), card: vi.fn(), badge: vi.fn(), people: vi.fn() },
}));
vi.mock("./notification-context", () => ({ useNotifications: () => inbox }));
vi.mock("../authors/author-context", () => ({ useAuthors: () => author }));
vi.mock("../authors/author-data", () => ({ authorClient: client }));
vi.mock("../authors/author-profile", () => ({
  MyComments: () => <p>Sent comments</p>,
}));
vi.mock("../authors/author-dialog", () => ({
  AuthorDialog: ({
    children,
    onClose,
    onBack,
    title,
    titleContent,
  }: {
    children: ReactNode;
    onClose: () => void;
    onBack?: () => void;
    title: string;
    titleContent?: ReactNode;
  }) => (
    <div role="dialog" aria-label={title}>
      <button data-close="" onClick={onClose}>
        Close
      </button>
      <button data-back="" onClick={onBack}>
        Back
      </button>
      <h2>{titleContent ?? title}</h2>
      {children}
    </div>
  ),
}));
vi.mock("../product-shell/product-shell", () => ({
  useProductShell: () => shell,
}));
import { LiveMessageTrigger } from "./live-message-center";
import { resetAuthorBadges } from "../authors/author-badges";
import type { DirectMessagePanelAdapter } from "./live-message-center";
import local from "./notifications.module.css";
(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;
let node: HTMLDivElement, root: ReturnType<typeof createRoot>;
const item = inbox.page.items[0]!;
const button = (name: string) =>
  [...node.querySelectorAll("button")].find(
    (element) =>
      element.textContent === name ||
      element.getAttribute("aria-label")?.startsWith(name),
  )!;
const click = async (element: HTMLElement) => act(async () => element.click());
beforeEach(async () => {
  vi.clearAllMocks();
  resetAuthorBadges();
  shell.activeContent = null;
  shell.activeProfile = null;
  shell.activeTopicId = null;
  shell.activeDestination = "home";
  window.history.replaceState({}, "", "/");
  inbox.page.items.splice(1);
  item.reason = "comment";
  author.checking = false;
  author.sessionError = false;
  item.unread = true;
  inbox.loading = false;
  inbox.error = "";
  inbox.read.mockResolvedValue(undefined);
  client.locate.mockResolvedValue({});
  client.card.mockResolvedValue({});
  client.badge.mockResolvedValue({ avatar: null });
  client.people.mockResolvedValue({
    items: [],
    total: 0,
    page: 1,
    pageSize: 20,
  });
  node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
  await act(async () => root.render(<LiveMessageTrigger />));
  await click(button("打开消息"));
});
afterEach(async () => {
  await act(async () => root.unmount());
  node.remove();
});
describe("Owner notification reading interactions", () => {
  it.each([
    { category: "赞和收藏", reason: "like" },
    { category: "评论", reason: "comment" },
    { category: "评论", reason: "reply" },
    { category: "评论", reason: "mention" },
  ])(
    "uses the public profile thumbnail for $reason actors and deduplicates reads",
    async ({ category, reason }) => {
      const actor = item.actors[0]!;
      const original = "/api/community/media/user-media-example";
      const thumbnail = `${original}/avatar-128`;
      item.reason = reason;
      inbox.page.items.push({ ...item, id: "notification-same-actor" });
      inbox.page.items.push({
        ...item,
        id: "notification-unavailable",
        available: false,
        actors: [{ id: "unavailable-actor", displayName: "不可用" }],
      });
      client.badge.mockResolvedValue({
        avatar: { src: original, renditions: [{ src: thumbnail, width: 128 }] },
      });

      expect(client.badge).not.toHaveBeenCalled();
      await click(button(category));
      if (reason === "mention") await click(button("提到我"));

      expect(client.badge).toHaveBeenCalledExactlyOnceWith(actor.id);
      expect(node.querySelectorAll(`img[src="${thumbnail}"]`)).toHaveLength(2);

      const avatar = button(`打开${actor.displayName}的主页`);
      const photo = avatar.querySelector("img")!;
      await act(async () => photo.dispatchEvent(new Event("error")));
      expect(avatar.querySelector("img")).toBeNull();
      expect(avatar.textContent).toBe("书");
    },
  );

  it("keeps the actor initial when the public profile has no avatar", async () => {
    item.reason = "like";
    await click(button("赞和收藏"));

    const avatar = button(`打开${item.actors[0]!.displayName}的主页`);
    expect(avatar.querySelector("img")).toBeNull();
    expect(avatar.textContent).toBe("书");
  });

  it("uses the fans response for photos and returns to the same fans page from a profile's work", async () => {
    const first = {
      id: "fan-first",
      displayName: "第一页粉丝",
      handle: "fan-first",
      avatar: null,
    };
    const photo = "/api/community/media/user-media-fan";
    const second = {
      id: "fan-second",
      displayName: "第二页粉丝",
      handle: "fan-second",
      avatar: { src: photo },
    };
    client.people.mockImplementation(async (_id, _list, page) => ({
      items: [page === 1 ? first : second],
      total: 2,
      page,
      pageSize: 1,
    }));

    await click(button("粉丝"));
    await click(button("下一页"));
    const secondFan = node
      .querySelector<HTMLButtonElement>(`img[src="${photo}"]`)!
      .closest("button")!;
    expect(secondFan.textContent).toContain(second.displayName);
    expect(client.badge).not.toHaveBeenCalled();
    await click(secondFan);
    await click(node.querySelector<HTMLButtonElement>("[data-close]")!);
    await act(async () => {
      await new Promise<void>((resolve) =>
        requestAnimationFrame(() => resolve()),
      );
    });
    expect(shell.openProfile).toHaveBeenCalledWith(
      second.id,
      expect.any(HTMLElement),
    );

    shell.activeProfile = { entryId: "fan-profile" };
    await act(async () => root.render(<LiveMessageTrigger />));
    shell.activeProfile = null;
    shell.activeContent = { type: "work", id: "fan-work" };
    await act(async () => root.render(<LiveMessageTrigger />));
    expect(node.querySelector('[role="dialog"]')).toBeNull();
    shell.activeProfile = { entryId: "fan-profile" };
    shell.activeContent = null;
    await act(async () => root.render(<LiveMessageTrigger />));
    shell.activeProfile = null;
    await act(async () => root.render(<LiveMessageTrigger />));

    expect(client.people).toHaveBeenLastCalledWith(
      author.viewer.id,
      "followers",
      2,
    );
    expect(node.querySelector(`img[src="${photo}"]`)).not.toBeNull();
    await click(node.querySelector<HTMLButtonElement>("[data-back]")!);
    await click(button("粉丝"));
    expect(client.people).toHaveBeenLastCalledWith(
      author.viewer.id,
      "followers",
      1,
    );
    expect(node.textContent).toContain(first.displayName);
    expect(node.querySelector(`img[src="${photo}"]`)).toBeNull();
  });

  it.each(["评论", "赞和收藏"])(
    "enters %s once and refreshes through its current category visit",
    async (category) => {
      await click(button(category));
      expect(node.textContent).not.toContain("全部标为已读");
      expect(node.textContent).not.toContain("未读");
      expect(
        node.querySelector('[data-notification-unread][aria-label="未读"]'),
      ).not.toBeNull();
      expect(node.querySelector("time")?.dateTime).toBe(item.createdAt);
      inbox.refresh.mockClear();
      await click(button("刷新消息"));
      expect(inbox.visit).toHaveBeenCalledExactlyOnceWith(
        category === "评论" ? "comments" : "likes",
      );
      expect(inbox.read).not.toHaveBeenCalled();
      expect(inbox.refresh).toHaveBeenCalledOnce();
    },
  );
  it.each(["comments", "likes", "mentions"] as const)(
    "opens the direct %s entry once and preserves dismissal",
    async (category) => {
      await act(async () => root.render(null));
      window.history.replaceState({}, "", `/?notifications=${category}`);
      inbox.setFilter.mockClear();
      await act(async () => root.render(<LiveMessageTrigger />));
      expect(node.querySelector('[role="dialog"]')).not.toBeNull();
      expect(inbox.setFilter).toHaveBeenCalledExactlyOnceWith(category);
      expect(
        node
          .querySelector("[data-message-view]")
          ?.getAttribute("data-message-view"),
      ).toBe(category === "likes" ? "reactions" : "comments");
      if (category === "mentions")
        expect(
          node.querySelector('[role="tab"][aria-selected="true"]')?.textContent,
        ).toBe("提到我");
      await click(node.querySelector<HTMLButtonElement>("[data-close]")!);
      await act(async () => root.render(<LiveMessageTrigger />));
      expect(node.querySelector('[role="dialog"]')).toBeNull();
      expect(inbox.read).not.toHaveBeenCalled();
      expect(inbox.visit).toHaveBeenCalledExactlyOnceWith(category);
    },
  );
  it("keeps one visit during same-account session checks and does not visit sent comments", async () => {
    await click(button("评论"));
    expect(inbox.visit).toHaveBeenCalledExactlyOnceWith("comments");
    author.checking = true;
    await act(async () => root.render(<LiveMessageTrigger />));
    author.checking = false;
    await act(async () => root.render(<LiveMessageTrigger />));
    expect(inbox.visit).toHaveBeenCalledTimes(1);
    author.sessionError = true;
    await act(async () => root.render(<LiveMessageTrigger />));
    author.sessionError = false;
    await act(async () => root.render(<LiveMessageTrigger />));
    expect(inbox.visit).toHaveBeenCalledTimes(1);
    await click(button("发出的评论"));
    expect(inbox.visit).toHaveBeenCalledTimes(1);
    await click(button("提到我"));
    expect(inbox.visit.mock.calls.at(-1)).toEqual(["mentions"]);
  });
  it("lets only the active header consume a direct entry", async () => {
    await act(async () => root.render(null));
    window.history.replaceState(
      {},
      "",
      "/?notifications=comments&feed=discover",
    );
    inbox.setFilter.mockClear();
    await act(async () =>
      root.render(
        <>
          <section hidden>
            <LiveMessageTrigger />
          </section>
          <LiveMessageTrigger />
        </>,
      ),
    );
    expect(node.querySelectorAll('[role="dialog"]')).toHaveLength(1);
    expect(node.querySelector('section [role="dialog"]')).toBeNull();
    expect(inbox.setFilter).toHaveBeenCalledExactlyOnceWith("comments");
    expect(
      new URLSearchParams(window.location.search).get("notifications"),
    ).toBeNull();
    expect(new URLSearchParams(window.location.search).get("feed")).toBe(
      "discover",
    );
  });
  // parallel-community-integration-qa: C's profile 私信 action stores an entry
  // request that the live host must open for, on the view holding the DM panel.
  const entryAdapter = (token: number | null) => ({
    render: () => <p data-dm-panel="">DM panel</p>,
    useUnreadConversationCount: () => 0,
    useOpenRequest: () => token,
  });
  it("opens only the active host on the direct-message view for an adapter entry request", async () => {
    await act(async () => root.render(null));
    const adapter = entryAdapter(7);
    await act(async () =>
      root.render(
        <>
          <section hidden>
            <LiveMessageTrigger directMessages={adapter} />
          </section>
          <LiveMessageTrigger directMessages={adapter} />
        </>,
      ),
    );
    expect(node.querySelectorAll('[role="dialog"]')).toHaveLength(1);
    expect(node.querySelector('section [role="dialog"]')).toBeNull();
    expect(
      node.querySelector('[role="dialog"] [data-dm-panel]'),
    ).not.toBeNull();
  });
  it("opens once the overlay that issued the entry request stops making the host inert", async () => {
    await act(async () => root.render(null));
    const adapter = entryAdapter(9);
    await act(async () =>
      root.render(
        <div data-overlay-backdrop="" inert>
          <LiveMessageTrigger directMessages={adapter} />
        </div>,
      ),
    );
    expect(node.querySelector('[role="dialog"]')).toBeNull();
    await act(async () => {
      node.querySelector("[data-overlay-backdrop]")!.removeAttribute("inert");
      await new Promise((resolve) => setTimeout(resolve, 120));
    });
    expect(node.querySelectorAll('[role="dialog"]')).toHaveLength(1);
    expect(
      node.querySelector('[role="dialog"] [data-dm-panel]'),
    ).not.toBeNull();
  });
  it("does not open without an entry request", async () => {
    await act(async () => root.render(null));
    await act(async () =>
      root.render(<LiveMessageTrigger directMessages={entryAdapter(null)} />),
    );
    expect(node.querySelector('[role="dialog"]')).toBeNull();
  });
  it.each(["detail", "topic", "profile"])(
    "waits for profile closure and closes the restored %s once before opening only the active host",
    async (overlay) => {
      await act(async () => root.render(null));
      const back = vi
        .spyOn(window.history, "back")
        .mockImplementation(() => {});
      const adapter = entryAdapter(11);
      shell.activeProfile = { entryId: "profile-entry" };
      const tree = () => (
        <div data-overlay-backdrop="" inert>
          <section data-primary-destination="home" data-active="true">
            <LiveMessageTrigger directMessages={adapter} />
          </section>
          <section
            data-primary-destination="discussion"
            data-active="false"
            hidden
          >
            <LiveMessageTrigger directMessages={adapter} />
          </section>
        </div>
      );
      await act(async () => root.render(tree()));
      expect(back).not.toHaveBeenCalled();
      shell.activeProfile = null;
      if (overlay === "detail")
        shell.activeContent = { type: "work", id: "work-example" };
      else if (overlay === "topic") {
        shell.activeTopicId = "article-example";
        window.history.replaceState(
          { kind: "topic", topicId: shell.activeTopicId },
          "",
          "/",
        );
      } else shell.activeProfile = { entryId: "earlier-profile-entry" };
      await act(async () => root.render(tree()));
      expect(back).toHaveBeenCalledOnce();
      expect(node.querySelector('[role="dialog"]')).toBeNull();
      await act(async () => root.render(tree()));
      expect(back).toHaveBeenCalledOnce();
      shell.activeContent = null;
      shell.activeTopicId = null;
      shell.activeProfile = null;
      await act(async () => {
        root.render(tree());
      });
      await act(async () => {
        node.querySelector("[data-overlay-backdrop]")!.removeAttribute("inert");
        await new Promise((resolve) => setTimeout(resolve, 80));
      });
      expect(node.querySelectorAll('[role="dialog"]')).toHaveLength(1);
      expect(node.querySelector('section[hidden] [role="dialog"]')).toBeNull();
      back.mockRestore();
    },
  );
  it("keeps the issuing profile while account confirmation spans its Back transition", async () => {
    await act(async () => root.render(null));
    const back = vi.spyOn(window.history, "back").mockImplementation(() => {});
    const adapter = entryAdapter(13);
    author.checking = true;
    shell.activeProfile = { entryId: "issuing-profile-entry" };
    const tree = () => (
      <div data-overlay-backdrop="" inert>
        <section data-primary-destination="home" data-active="true">
          <LiveMessageTrigger directMessages={adapter} />
        </section>
      </div>
    );
    await act(async () => root.render(tree()));
    shell.activeProfile = { entryId: "earlier-profile-entry" };
    await act(async () => root.render(tree()));
    expect(back).not.toHaveBeenCalled();
    expect(node.querySelector('[role="dialog"]')).toBeNull();
    author.checking = false;
    await act(async () => root.render(tree()));
    expect(back).toHaveBeenCalledOnce();
    shell.activeProfile = null;
    await act(async () => root.render(tree()));
    await act(async () => {
      node.querySelector("[data-overlay-backdrop]")!.removeAttribute("inert");
      await new Promise((resolve) => setTimeout(resolve, 80));
    });
    expect(node.querySelectorAll('[role="dialog"]')).toHaveLength(1);
    back.mockRestore();
  });
  it("retains the request when profile isolation lasts longer than thirty frames", async () => {
    await act(async () => root.render(null));
    const adapter = entryAdapter(12);
    await act(async () =>
      root.render(
        <div data-overlay-backdrop="" inert>
          <LiveMessageTrigger directMessages={adapter} />
        </div>,
      ),
    );
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 650));
    });
    expect(node.querySelector('[role="dialog"]')).toBeNull();
    await act(async () => {
      node.querySelector("[data-overlay-backdrop]")!.removeAttribute("inert");
      await new Promise((resolve) => setTimeout(resolve, 80));
    });
    expect(node.querySelectorAll('[role="dialog"]')).toHaveLength(1);
  });
  it("ignores an unknown category and retains ordinary message navigation", async () => {
    await act(async () => root.render(null));
    window.history.replaceState({}, "", "/?notifications=unknown");
    await act(async () => root.render(<LiveMessageTrigger />));
    expect(node.querySelector('[role="dialog"]')).toBeNull();
    await click(button("打开消息"));
    expect(
      node
        .querySelector("[data-message-view]")
        ?.getAttribute("data-message-view"),
    ).toBe("home");
  });
  it("opening a comment reads only its observation and removes the dot after server confirmation", async () => {
    await click(button("评论"));
    const entry = node.querySelector("[data-notification-id]")!;
    await click(
      [...entry.querySelectorAll("button")].find((element) =>
        element.textContent?.includes("查看原内容"),
      )!,
    );
    expect(client.locate).toHaveBeenCalledWith(item.target, item.commentId, []);
    expect(inbox.read).toHaveBeenCalledExactlyOnceWith(item.observation);
    item.unread = false;
    await act(async () => root.render(<LiveMessageTrigger />));
    expect(node.querySelector("[data-notification-unread]")).toBeNull();
  });
  it("opening the message center does not consume new incoming activity", () => {
    expect(inbox.revalidate).toHaveBeenCalledOnce();
    expect(inbox.read).not.toHaveBeenCalled();
  });
  // parallel-community-integration-qa: an open conversation replaces the home
  // content as in the accepted chat. The panel stays mounted, fills the body
  // and hands the participant to the dialog header.
  it("gives an open conversation the whole body and the header, and restores home on Back", async () => {
    let mounts = 0;
    const Panel = ({
      onDepthChange,
      onTitleChange,
      backRequested,
    }: Parameters<DirectMessagePanelAdapter["render"]>[0]) => {
      const [open, setOpen] = useState(false);
      const [mount] = useState(() => ++mounts);
      useEffect(() => onDepthChange(open ? 1 : 0), [open, onDepthChange]);
      useEffect(() => {
        if (backRequested > 0) setOpen(false);
      }, [backRequested]);
      useEffect(() => {
        if (!open) return;
        onTitleChange({
          label: "书法学徒",
          content: <button aria-label="查看书法学徒的主页">书法学徒</button>,
        });
        return () => onTitleChange(null);
      }, [open, onTitleChange]);
      return open ? (
        <div data-dm-view="conversation" data-mount={mount} />
      ) : (
        <button data-dm-row="" onClick={() => setOpen(true)}>
          row
        </button>
      );
    };
    const adapter: DirectMessagePanelAdapter = {
      render: (props) => <Panel {...props} />,
      useUnreadConversationCount: () => 0,
    };
    inbox.error = "动态暂时不可用";
    await act(async () => root.render(null));
    await act(async () =>
      root.render(<LiveMessageTrigger directMessages={adapter} />),
    );
    await click(button("打开消息"));
    const content = () => node.querySelector("[data-message-live]")!;
    const heading = () => node.querySelector('[role="dialog"] h2')!;
    expect(node.querySelector('nav[aria-label="消息分类"]')).not.toBeNull();
    expect(content().className).not.toContain(local.directOpen);
    expect(heading().textContent).toBe("消息");
    expect(content().textContent).toContain("动态暂时不可用");

    await click(node.querySelector("[data-dm-row]") as HTMLElement);
    expect(node.querySelector('nav[aria-label="消息分类"]')).toBeNull();
    expect(
      [...node.querySelectorAll("h3")].map((h) => h.textContent),
    ).not.toContain("私信");
    expect(content().className).toContain(local.directOpen);
    expect(
      content().querySelector(`.${local.directRegion} [data-dm-view]`),
    ).not.toBeNull();
    expect(
      heading().querySelector('button[aria-label="查看书法学徒的主页"]'),
    ).not.toBeNull();
    expect(
      node.querySelector('[role="dialog"]')!.getAttribute("aria-label"),
    ).toBe("书法学徒");
    expect(content().textContent).not.toContain("动态暂时不可用");

    await click(node.querySelector("[data-back]") as HTMLElement);
    expect(node.querySelector('nav[aria-label="消息分类"]')).not.toBeNull();
    expect(content().className).not.toContain(local.directOpen);
    expect(heading().textContent).toBe("消息");
    expect(node.querySelector("[data-dm-row]")).not.toBeNull();
    // The panel kept its state across the change: it was never remounted.
    expect(mounts).toBe(1);
    inbox.error = "";
  });
  // parallel-community-integration-qa: window focus and reconnect revalidate
  // the confirmed account; an open conversation must survive that.
  it.each(["checking", "sessionError"] as const)(
    "keeps an open conversation mounted while the confirmed account revalidates (%s)",
    async (flag) => {
      let mounts = 0;
      const Panel = ({
        onDepthChange,
      }: Parameters<DirectMessagePanelAdapter["render"]>[0]) => {
        const [open, setOpen] = useState(false);
        useState(() => ++mounts);
        useEffect(() => onDepthChange(open ? 1 : 0), [open, onDepthChange]);
        return open ? (
          <div data-dm-view="conversation" />
        ) : (
          <button data-dm-row="" onClick={() => setOpen(true)}>
            row
          </button>
        );
      };
      const adapter: DirectMessagePanelAdapter = {
        render: (props) => <Panel {...props} />,
        useUnreadConversationCount: () => 0,
      };
      await act(async () => root.render(null));
      await act(async () =>
        root.render(<LiveMessageTrigger directMessages={adapter} />),
      );
      await click(button("打开消息"));
      await click(node.querySelector("[data-dm-row]") as HTMLElement);
      expect(
        node.querySelector('[data-dm-view="conversation"]'),
      ).not.toBeNull();

      author[flag] = true;
      await act(async () =>
        root.render(<LiveMessageTrigger directMessages={adapter} />),
      );
      expect(
        node.querySelector('[data-dm-view="conversation"]'),
      ).not.toBeNull();
      expect(node.textContent).not.toContain("正在确认账户");
      author[flag] = false;
      await act(async () =>
        root.render(<LiveMessageTrigger directMessages={adapter} />),
      );
      expect(
        node.querySelector('[data-dm-view="conversation"]'),
      ).not.toBeNull();
      expect(mounts).toBe(1);
    },
  );
  it("shows only followers, reactions, and comments in the message categories bar without a reporting shortcut", async () => {
    await click(button("打开消息"));
    const nav = node.querySelector('nav[aria-label="消息分类"]');
    expect(nav).not.toBeNull();
    const kinds = [...nav!.querySelectorAll("[data-kind]")].map((element) =>
      element.getAttribute("data-kind"),
    );
    expect(kinds).toEqual(["followers", "reactions", "comments"]);
    const labels = [...nav!.querySelectorAll("button")].map((element) =>
      element.getAttribute("aria-label"),
    );
    expect(labels).toEqual(["粉丝", "赞和收藏", "评论，1 条未读动态"]);
    expect(button("举报与系统通知")).toBeUndefined();
  });
  it("still shows the account states while no account is confirmed", async () => {
    const viewer = author.viewer;
    author.viewer = null as unknown as typeof viewer;
    author.checking = true;
    await act(async () => root.render(null));
    await act(async () => root.render(<LiveMessageTrigger />));
    await click(button("打开消息"));
    expect(node.textContent).toContain("正在确认账户");
    author.checking = false;
    author.viewer = viewer;
  });
});
