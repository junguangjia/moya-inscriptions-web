// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { author, shell, progress, upload, account, client, composer } =
  vi.hoisted(() => ({
    author: {
      checking: false,
      sessionError: false,
      viewer: null as { id: string } | null,
      signInHref: "/dev/community",
      notify: vi.fn<(text: string) => void>(),
      cache: { set: vi.fn<(key: string, value: unknown) => void>() },
    },
    shell: {
      openEditor: vi.fn(),
      openProfile: vi.fn(),
      openTopic:
        vi.fn<
          (topicId: string, opener: HTMLElement, scrollTop: number) => void
        >(),
      readActiveScrollTop: () => 0,
      platform: "phone" as PresentationPlatform,
      activeDestination: "discussion" as PrimaryDestination,
      activeEditor: null as unknown,
      activeTopicId: null as string | null,
      activeContent: null as unknown,
      activeProfile: null as unknown,
      activeFeedViewer: null as unknown,
      activeViewerMediaId: null as string | null,
      settingsOpen: false,
    },
    progress: { current: null as unknown },
    upload: { current: null as unknown },
    account: { epoch: 1 },
    client: {
      create:
        vi.fn<(command: CreateArticleDraftCommand) => Promise<ArticleDraft>>(),
      propose:
        vi.fn<(command: ProposeThreadCommand) => Promise<ThreadSummary>>(),
    },
    /** The real composer instead of the stub, for the wiring case. */
    composer: { real: false },
  }));
/**
 * As the real shell context does, `useProductShell` returns a fresh object on
 * every render while this is on, so a value captured by an earlier render
 * keeps what that render saw.
 */
const shellSnapshot = vi.hoisted(() => ({ on: false }));
vi.mock("../../authors/author-context", () => ({ useAuthors: () => author }));
vi.mock("../../product-shell/product-shell", () => ({
  useProductShell: () => (shellSnapshot.on ? { ...shell } : shell),
}));
vi.mock("../../publishing/publishing-provider", () => ({
  useGlobalUploadProgress: () => progress.current,
  useUploadSession: () => upload.current,
}));
// The account fence both creations check, and the Thread transport.
vi.mock(
  "../../../lib/public-api/author-community-client",
  async (importOriginal) => ({
    ...(await importOriginal<
      typeof import("../../../lib/public-api/author-community-client")
    >()),
    authorClient: {
      account: () => author.viewer?.id ?? null,
      accountEpoch: () => account.epoch,
      threads: { propose: client.propose },
    },
  }),
);
vi.mock(
  "../../../lib/public-api/article-authoring-client",
  async (importOriginal) => ({
    ...(await importOriginal<
      typeof import("../../../lib/public-api/article-authoring-client")
    >()),
    articleAuthoringClient: { create: client.create },
  }),
);
// Home's 时间轴 picker is covered by create-action.test.tsx.
vi.mock("../../home/timeline/timeline-detail", () => ({
  TimelineEntryPickerSheet: () => <div data-test-entry-picker="" />,
}));
// The composer has its own tests; this stub shows the proposal it was given
// and closes or reports a published Thread on request.
vi.mock("../../threads/thread-proposal-composer", async (importOriginal) => {
  const actual =
    await importOriginal<
      typeof import("../../threads/thread-proposal-composer")
    >();
  const Stub = ({
    proposal,
    onClose,
    onCreated,
  }: ComponentProps<typeof actual.ThreadProposalComposer>) => (
    <div data-test-thread-composer={proposal.title.value}>
      <button onClick={() => proposal.setTitle("临帖")} type="button">
        输入
      </button>
      <button onClick={onClose} type="button">
        关闭
      </button>
      <button
        onClick={() =>
          onCreated({
            id: `thread-${"3".repeat(32)}`,
          } as ThreadSummary)
        }
        type="button"
      >
        已发布
      </button>
    </div>
  );
  return {
    ...actual,
    ThreadProposalComposer: (
      props: ComponentProps<typeof actual.ThreadProposalComposer>,
    ) =>
      composer.real ? (
        <actual.ThreadProposalComposer {...props} />
      ) : (
        <Stub {...props} />
      ),
  };
});

import { ArticleRequestError } from "../../../lib/public-api/article-authoring-client";
import { PublishingEntryProvider } from "../../publishing/publishing-entry";
import { ThreadProposalProvider } from "../../threads/thread-proposal-provider";
import { THREAD_PROPOSAL_ORPHAN_NOTICE } from "../../threads/use-thread-proposal";
import { ArticleAvailability } from "./article-availability";
import {
  ARTICLE_DRAFT_EDITOR_REFUSED_NOTICE,
  ArticleCreateEntry,
} from "./article-create-entry";
import {
  ARTICLE_DRAFT_FAILED_NOTICE,
  ARTICLE_DRAFT_ORPHAN_NOTICE,
  ARTICLE_DRAFT_UNKNOWN_NOTICE,
} from "./use-article-draft-creation";

import type {
  ArticleDraft,
  CreateArticleDraftCommand,
  ProposeThreadCommand,
  ThreadSummary,
} from "@moya/contracts";
import type { ComponentProps } from "react";
import type { Root } from "react-dom/client";
import type { EditorTarget } from "../../product-shell/product-history";
import type { useGlobalUploadProgress } from "../../publishing/publishing-provider";
import type { EditorSessionView } from "../../publishing/publishing-runtime";
import type {
  UploadItemView,
  UploadManagerSnapshot,
} from "../../publishing/upload-manager";
import type { PresentationPlatform } from "../../shell/device-platform";
import type { PrimaryDestination } from "../../shell/primary-shell";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

type Progress = ReturnType<typeof useGlobalUploadProgress>;

const OWNER = `user-${"a".repeat(32)}`;
const OTHER = `user-${"f".repeat(32)}`;
const ARTICLE_ID = `article-${"e".repeat(32)}`;
const THREAD_ID = `thread-${"3".repeat(32)}`;

const idle: Progress = {
  target: null,
  active: false,
  paused: false,
  itemCount: 0,
  fraction: 0,
  summary: null,
  readiness: null,
  hasUnsavedChanges: false,
};
const sessionView = (
  target: EditorTarget,
  overrides: Partial<EditorSessionView> = {},
): EditorSessionView => ({
  target,
  threadId: null,
  saveMode: "saved",
  draftId: null,
  sessionId: null,
  workId: null,
  baseRevisionId: null,
  hasContent: true,
  ...overrides,
});
const uploading = (key: string): UploadItemView => ({
  key,
  kind: "static",
  qualityMode: "standard",
  notCameraOriginal: false,
  phase: "uploading",
  itemId: null,
  components: [
    {
      role: "still",
      contentType: null,
      byteSize: 100,
      bytesSent: 40,
      standardOutcome: null,
      phase: "uploading",
      failure: null,
    },
  ],
  failure: null,
  choice: null,
  recoverable: false,
  serverItem: null,
});
const snapshot = (items: UploadItemView[]): UploadManagerSnapshot => ({
  accountId: OWNER,
  status: "active",
  pauseReason: null,
  items,
});
const created = (): ArticleDraft => ({
  id: ARTICLE_ID as ArticleDraft["id"],
  ownerId: OWNER as ArticleDraft["ownerId"],
  title: "",
  coverRefId: null,
  document: {
    format: "blocknote",
    version: 1,
    blocks: [],
    references: {},
    galleries: {},
  },
  version: 1,
  status: "draft",
  publicVersion: null,
  updatedAt: "2026-10-10T00:00:00Z",
  fingerprint: "a".repeat(64),
});
const thread = (title: string): ThreadSummary => ({
  id: THREAD_ID as ThreadSummary["id"],
  title,
  description: "",
  tags: [],
  status: "open",
  heat: 0,
  postCount: 0,
  latestActivityAt: null,
  createdAt: "2026-11-29T00:00:00.000Z",
  unread: false,
});
const deferred = <Value,>() => {
  let resolve!: (value: Value) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<Value>((yes, no) => {
    resolve = yes;
    reject = no;
  });
  return { promise, resolve, reject };
};

/** Animation frames held until a test runs them. */
const frames = (() => {
  let queue = new Map<number, FrameRequestCallback>();
  let next = 0;
  return {
    install: () => {
      queue = new Map();
      vi.stubGlobal(
        "requestAnimationFrame",
        (callback: FrameRequestCallback) => {
          next += 1;
          queue.set(next, callback);
          return next;
        },
      );
      vi.stubGlobal("cancelAnimationFrame", (frame: number) => {
        queue.delete(frame);
      });
    },
    run: () =>
      act(() => {
        const due = [...queue.values()];
        queue.clear();
        for (const callback of due) callback(0);
      }),
  };
})();

const roots: Root[] = [];
const render = ({
  articles = true,
  provider = false,
}: {
  articles?: boolean;
  /** The application's ThreadProposalProvider above the entry. */
  provider?: boolean;
} = {}) => {
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  roots.push(root);
  let mount = 0;
  // A fresh element each time, so a render after a double changed is not
  // skipped as unchanged.
  const tree = () => {
    const entry = (
      <PublishingEntryProvider>
        <ArticleAvailability enabled={articles}>
          <ArticleCreateEntry key={mount} />
        </ArticleAvailability>
      </PublishingEntryProvider>
    );
    return provider ? (
      <ThreadProposalProvider>{entry}</ThreadProposalProvider>
    ) : (
      entry
    );
  };
  const action = () => {
    const found = container.querySelector<HTMLButtonElement>(
      "[data-create-work-action]",
    );
    if (found === null) throw new Error("Missing create action");
    return found;
  };
  act(() => root.render(tree()));
  return {
    container,
    plus: action(),
    rerender: () => act(() => root.render(tree())),
    /**
     * The navigation remounts the entry (the PC rail and the phone dock are
     * different trees); the result is the new action.
     */
    remount: () => {
      mount += 1;
      act(() => root.render(tree()));
      return action();
    },
  };
};

const menu = () => document.querySelector<HTMLElement>('[role="menu"]');
const menuItems = () =>
  [...document.querySelectorAll<HTMLButtonElement>('[role="menuitem"]')].map(
    (entry) => entry.textContent,
  );
const menuItem = (label: string) => {
  const found = [
    ...document.querySelectorAll<HTMLButtonElement>('[role="menuitem"]'),
  ].find((entry) => entry.textContent === label);
  if (found === undefined) throw new Error(`Missing ${label} item`);
  return found;
};
const menuAlert = () =>
  document.querySelector('[data-create-work-menu] [role="alert"]')
    ?.textContent ?? null;
const catcher = () =>
  document.querySelector<HTMLButtonElement>("[data-create-work-menu-catcher]")!;
const choices = () =>
  [...document.querySelectorAll<HTMLButtonElement>("dialog button")].map(
    (button) => button.textContent,
  );
const choice = (label: string) => {
  const found = [
    ...document.querySelectorAll<HTMLButtonElement>("dialog button"),
  ].find((button) => button.textContent === label);
  if (found === undefined) throw new Error(`Missing ${label} choice`);
  return found;
};
const dialogAlert = () =>
  document.querySelector('dialog [role="alert"]')?.textContent ?? null;
const cancelDialog = () =>
  act(() => {
    document
      .querySelector("dialog")
      ?.dispatchEvent(new Event("cancel", { cancelable: true }));
  });
const composerStub = () =>
  document.querySelector<HTMLElement>("[data-test-thread-composer]");
const stubButton = (label: string) => {
  const found = [
    ...document.querySelectorAll<HTMLButtonElement>(
      "[data-test-thread-composer] button",
    ),
  ].find((button) => button.textContent === label);
  if (found === undefined) throw new Error(`Missing ${label} in the composer`);
  return found;
};
const key = (target: Element, name: string) =>
  act(() => {
    target.dispatchEvent(
      new KeyboardEvent("keydown", {
        key: name,
        bubbles: true,
        cancelable: true,
      }),
    );
  });
const requestIds = () =>
  client.create.mock.calls.map(([command]) => command.requestId);
/** Lets a create's answer reach the menu or dialog. */
const flushAnswer = () =>
  act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 0));
  });
/** Lets jsdom's history steps (and their popstate) finish. */
const settleHistory = async () => {
  for (let step = 0; step < 6; step++)
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
};
/** The 讨论 menu, open. */
const openMenu = () => {
  const entry = render();
  act(() => entry.plus.click());
  if (menu() === null) throw new Error("The 讨论 menu did not open");
  return entry;
};

beforeEach(() => {
  author.checking = false;
  author.sessionError = false;
  author.viewer = { id: OWNER };
  shell.platform = "phone";
  shell.activeDestination = "discussion";
  shell.activeEditor = null;
  shell.activeTopicId = null;
  shell.activeContent = null;
  shell.activeProfile = null;
  shell.activeFeedViewer = null;
  shell.activeViewerMediaId = null;
  shell.settingsOpen = false;
  shell.openEditor.mockReturnValue(true);
  progress.current = idle;
  upload.current = { session: null, autosave: null, uploads: null };
  account.epoch = 1;
  composer.real = false;
  shellSnapshot.on = false;
  frames.install();
  Object.defineProperty(HTMLDialogElement.prototype, "showModal", {
    configurable: true,
    value: vi.fn(function (this: HTMLDialogElement) {
      this.open = true;
    }),
  });
  Object.defineProperty(HTMLDialogElement.prototype, "close", {
    configurable: true,
    value: vi.fn(function (this: HTMLDialogElement) {
      this.open = false;
    }),
  });
  window.history.replaceState({ screen: "discussion" }, "", "/");
});
afterEach(async () => {
  for (const root of roots.splice(0)) act(() => root.unmount());
  await settleHistory();
  document.body.replaceChildren();
  vi.unstubAllGlobals();
  vi.clearAllMocks();
  window.history.replaceState({}, "", "/");
});

describe("the dock action's name and glyph by destination", () => {
  it("names 讨论's action 发起讨论 with the 讨论 glyph; Home and 用户 keep 发布内容 and +", () => {
    const cases = [
      ["discussion", "发起讨论", "discussion"],
      ["home", "发布内容", "plus"],
      ["user", "发布内容", "plus"],
    ] as const;
    for (const platform of ["phone", "pc"] as const)
      for (const [destination, label, glyph] of cases) {
        shell.platform = platform;
        shell.activeDestination = destination;
        const { plus } = render();
        expect(plus.getAttribute("aria-label")).toBe(label);
        expect(plus.getAttribute("data-create-work-glyph")).toBe(glyph);
      }
  });

  it("sends a guest to sign-in from 讨论, announced as a dialog", () => {
    author.viewer = null;
    for (const platform of ["phone", "pc"] as const) {
      shell.platform = platform;
      const { plus } = render();
      expect(plus.getAttribute("aria-label")).toBe("发起讨论");
      expect(plus.getAttribute("data-create-work-glyph")).toBe("discussion");
      expect(plus.getAttribute("aria-haspopup")).toBe("dialog");
      expect(plus.hasAttribute("aria-expanded")).toBe(false);
      act(() => plus.click());
      expect(shell.openProfile).toHaveBeenLastCalledWith(null, plus);
    }
    expect(menu()).toBeNull();
    expect(document.querySelector("dialog")).toBeNull();
  });

  it("disables the action while the account is checked", () => {
    author.checking = true;
    const { plus } = render();
    expect(plus.disabled).toBe(true);
    expect(plus.getAttribute("aria-haspopup")).toBe("dialog");
    act(() => plus.click());
    expect(menu()).toBeNull();
    expect(shell.openProfile).not.toHaveBeenCalled();
  });

  it("resumes a kept session or background publication first, over the 讨论 glyph", () => {
    const target = { type: "work", id: `work-${"b".repeat(32)}` } as const;
    upload.current = {
      session: sessionView(target, { workId: target.id }),
      autosave: null,
      uploads: snapshot([uploading("a")]),
    };
    progress.current = {
      ...idle,
      target,
      active: true,
      summary: {
        total: 1,
        preparing: 0,
        needsChoice: 0,
        queued: 0,
        uploading: 1,
        uploaded: 0,
        processing: 0,
        ready: 0,
        failed: 0,
        paused: 0,
        missingLocal: 0,
        bytesSent: 40,
        bytesTotal: 100,
        active: true,
        unfinished: true,
        blocking: 1,
      },
      readiness: "1 项仍在上传",
    };
    const { plus } = render();
    expect(plus.getAttribute("aria-label")).toBe(
      "返回正在编辑的作品：1 项仍在上传",
    );
    expect(plus.getAttribute("data-create-work-glyph")).toBe("discussion");
    expect(plus.querySelector("[data-create-work-ring]")).not.toBeNull();
    expect(plus.getAttribute("aria-haspopup")).toBe("dialog");
    expect(plus.hasAttribute("aria-expanded")).toBe(false);
    act(() => plus.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(target, plus);
    expect(menu()).toBeNull();

    upload.current = {
      session: sessionView({ type: "new" }),
      autosave: null,
      uploads: null,
    };
    progress.current = {
      ...idle,
      target: { type: "new" },
      active: true,
      backgroundPublication: true,
      publicationStatus: "submitting",
      readiness: "正在发布…",
    };
    const second = render();
    expect(second.plus.getAttribute("aria-label")).toBe(
      "查看后台发布进度：正在发布…",
    );
    act(() => second.plus.click());
    expect(shell.openEditor).toHaveBeenLastCalledWith(
      { type: "new" },
      second.plus,
    );
    expect(menu()).toBeNull();
  });

  it("is the plain 发布作品 + with articles off", () => {
    for (const platform of ["phone", "pc"] as const) {
      shell.platform = platform;
      shell.openEditor.mockClear();
      const { plus } = render({ articles: false });
      expect(plus.getAttribute("aria-label")).toBe("发布作品");
      expect(plus.getAttribute("data-create-work-glyph")).toBe("plus");
      expect(plus.getAttribute("aria-haspopup")).toBe("dialog");
      act(() => plus.click());
      expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
        { type: "new" },
        plus,
      );
      expect(menu()).toBeNull();
      expect(document.querySelector("dialog")).toBeNull();
    }
  });
});

describe("the 讨论 menu on the phone layout", () => {
  it("opens above the action inside the dock and closes from the action", () => {
    const { plus } = render();
    expect(plus.getAttribute("aria-haspopup")).toBe("menu");
    expect(plus.getAttribute("aria-expanded")).toBe("false");
    act(() => plus.click());
    expect(plus.getAttribute("aria-expanded")).toBe("true");
    expect(menu()?.getAttribute("aria-label")).toBe("发起讨论");
    expect(menuItems()).toEqual(["提出话题", "写专题"]);
    expect(document.activeElement).toBe(menuItem("提出话题"));
    // Rendered inside the dock action: one parent with the action.
    expect(
      document.querySelector("[data-create-work-menu]")?.parentElement,
    ).toBe(plus.parentElement);
    expect(document.querySelector("dialog")).toBeNull();
    expect(shell.openEditor).not.toHaveBeenCalled();

    act(() => plus.click());
    expect(menu()).toBeNull();
    expect(plus.getAttribute("aria-expanded")).toBe("false");
    expect(document.activeElement).toBe(plus);
  });

  it("closes on Escape or the veil and gives the focus back to the action", () => {
    const { plus } = openMenu();
    key(menuItem("提出话题"), "Escape");
    expect(menu()).toBeNull();
    expect(document.activeElement).toBe(plus);
    act(() => plus.click());
    act(() => catcher().click());
    expect(menu()).toBeNull();
    expect(document.activeElement).toBe(plus);
  });

  it("closes on a destination change and when an overlay opens", () => {
    const { plus, rerender } = openMenu();
    shell.activeDestination = "home";
    rerender();
    expect(menu()).toBeNull();
    shell.activeDestination = "discussion";
    rerender();
    const overlays: (() => void)[] = [
      () => (shell.activeTopicId = THREAD_ID),
      () => (shell.activeEditor = { type: "new" }),
      () => (shell.activeContent = { type: "work", id: "work-x" }),
      () => (shell.activeProfile = { kind: "profile" }),
      () => (shell.activeFeedViewer = { mediaId: "m" }),
      () => (shell.activeViewerMediaId = "m"),
      () => (shell.settingsOpen = true),
    ];
    for (const open of overlays) {
      act(() => plus.click());
      expect(menu()).not.toBeNull();
      open();
      rerender();
      expect(menu()).toBeNull();
      shell.activeTopicId = null;
      shell.activeEditor = null;
      shell.activeContent = null;
      shell.activeProfile = null;
      shell.activeFeedViewer = null;
      shell.activeViewerMediaId = null;
      shell.settingsOpen = false;
      rerender();
    }
  });

  it("adds no history entry, so a system Back moves the shell and closes it", async () => {
    // The shell's own entries: Home under 讨论.
    window.history.replaceState({ screen: "home" }, "", "/");
    window.history.pushState({ screen: "discussion" }, "", "/");
    // The shell answers a history step by moving to that entry's destination.
    const moves: PrimaryDestination[] = [];
    const follow = (event: PopStateEvent) => {
      const screen = (event.state as { screen?: PrimaryDestination } | null)
        ?.screen;
      if (screen === undefined) return;
      moves.push(screen);
      shell.activeDestination = screen;
    };
    window.addEventListener("popstate", follow);
    try {
      const { plus, rerender } = render();
      const length = window.history.length;
      act(() => plus.click());
      expect(menu()).not.toBeNull();
      expect(window.history.length).toBe(length);
      expect(window.history.state).toEqual({ screen: "discussion" });

      act(() => window.history.back());
      await settleHistory();
      rerender();
      // The Back belonged to the shell, not to the menu (#390 r2 m-5).
      expect(moves).toEqual(["home"]);
      expect(window.history.state).toEqual({ screen: "home" });
      expect(menu()).toBeNull();
      expect(plus.getAttribute("aria-label")).toBe("发布内容");
    } finally {
      window.removeEventListener("popstate", follow);
    }
  });

  it("is the same menu on 近闻, 话题 and 专题: the sub-feed is not a destination", () => {
    // The sub-feed is the 讨论 screen's own state; a switch re-renders the
    // entry under the same 讨论 destination.
    const { plus, rerender } = render();
    for (const feed of ["近闻", "话题", "专题"]) {
      rerender();
      expect(plus.getAttribute("aria-label"), feed).toBe("发起讨论");
      expect(plus.getAttribute("aria-haspopup"), feed).toBe("menu");
      act(() => plus.click());
      expect(menu()?.getAttribute("aria-label"), feed).toBe("发起讨论");
      expect(menuItems(), feed).toEqual(["提出话题", "写专题"]);
      act(() => plus.click());
      expect(menu(), feed).toBeNull();
    }
  });

  it("写专题 opens the new draft's editor over 讨论 with no profile step", async () => {
    const { plus } = openMenu();
    client.create.mockResolvedValueOnce(created());
    act(() => menuItem("写专题").click());
    await flushAnswer();
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "article-draft", id: ARTICLE_ID },
      plus,
    );
    expect(shell.openProfile).not.toHaveBeenCalled();
    expect(author.cache.set).not.toHaveBeenCalled();
    expect(author.notify).not.toHaveBeenCalled();
    expect(menu()).toBeNull();
    expect(plus.getAttribute("aria-expanded")).toBe("false");
  });

  it("holds the menu while creating, then confirms the same creation after an unknown outcome", async () => {
    const { plus } = openMenu();
    const pending = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(pending.promise);
    act(() => menuItem("写专题").click());
    expect(menuItems()).toEqual(["提出话题", "正在创建…"]);
    const busy = menuItem("正在创建…");
    expect(busy.getAttribute("aria-busy")).toBe("true");
    expect(busy.getAttribute("aria-disabled")).toBe("true");
    expect(menuItem("提出话题").getAttribute("aria-disabled")).toBe("true");
    key(busy, "Escape");
    act(() => catcher().click());
    act(() => plus.click());
    expect(menu()).not.toBeNull();
    expect(client.create).toHaveBeenCalledOnce();

    pending.reject(new ArticleRequestError(504, null, true));
    await flushAnswer();
    expect(menuItems()).toEqual(["提出话题", "重试确认创建"]);
    expect(menuAlert()).toBe(ARTICLE_DRAFT_UNKNOWN_NOTICE);
    expect(shell.openEditor).not.toHaveBeenCalled();

    client.create.mockResolvedValueOnce(created());
    act(() => menuItem("重试确认创建").click());
    await flushAnswer();
    const [first, second] = requestIds();
    expect(second).toBe(first);
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "article-draft", id: ARTICLE_ID },
      plus,
    );
    expect(menu()).toBeNull();
  });

  it("starts a new creation after a refusal", async () => {
    openMenu();
    client.create.mockRejectedValueOnce(
      new ArticleRequestError(422, "article_invalid", false),
    );
    act(() => menuItem("写专题").click());
    await flushAnswer();
    expect(menuAlert()).toBe(ARTICLE_DRAFT_FAILED_NOTICE);
    expect(menuItems()).toEqual(["提出话题", "写专题"]);
    client.create.mockResolvedValueOnce(created());
    act(() => menuItem("写专题").click());
    await flushAnswer();
    const [first, second] = requestIds();
    expect(second).not.toBe(first);
  });

  it("points to the draft box when the shell refuses the editor, and gives the focus back to the action", async () => {
    const { plus } = openMenu();
    client.create.mockResolvedValueOnce(created());
    shell.openEditor.mockReturnValueOnce(false);
    act(() => menuItem("写专题").click());
    await flushAnswer();
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      ARTICLE_DRAFT_EDITOR_REFUSED_NOTICE,
    );
    expect(menu()).toBeNull();
    frames.run();
    expect(document.activeElement).toBe(plus);

    // Not into a hidden dock.
    act(() => plus.blur());
    act(() => plus.click());
    client.create.mockResolvedValueOnce(created());
    shell.openEditor.mockReturnValueOnce(false);
    act(() => menuItem("写专题").click());
    await flushAnswer();
    plus.parentElement!.setAttribute("aria-hidden", "true");
    frames.run();
    expect(document.activeElement).not.toBe(plus);
  });

  it("opens no editor when a Back moved the shell before the draft was created", async () => {
    // The tap's render keeps "discussion": only the live destination fences.
    shellSnapshot.on = true;
    const { plus, rerender } = openMenu();
    const pending = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(pending.promise);
    act(() => menuItem("写专题").click());
    // A system Back moves the shell to Home while the item shows 正在创建….
    shell.activeDestination = "home";
    rerender();
    expect(menu()).toBeNull();
    pending.resolve(created());
    await flushAnswer();
    expect(shell.openEditor).not.toHaveBeenCalled();
    expect(shell.openProfile).not.toHaveBeenCalled();
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      ARTICLE_DRAFT_ORPHAN_NOTICE,
    );

    // Back on 讨论 by the time the answer comes: the editor opens over 讨论.
    shell.activeDestination = "discussion";
    rerender();
    act(() => plus.click());
    const again = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(again.promise);
    act(() => menuItem("写专题").click());
    shell.activeDestination = "home";
    rerender();
    shell.activeDestination = "discussion";
    rerender();
    again.resolve(created());
    await flushAnswer();
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "article-draft", id: ARTICLE_ID },
      plus,
    );
    expect(author.notify).toHaveBeenCalledOnce();
  });

  it("says where the draft is when the dock left before the answer", async () => {
    const { container } = openMenu();
    const pending = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(pending.promise);
    act(() => menuItem("写专题").click());
    container.remove();
    pending.resolve(created());
    await flushAnswer();
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      ARTICLE_DRAFT_ORPHAN_NOTICE,
    );
    expect(shell.openEditor).not.toHaveBeenCalled();
    expect(shell.openProfile).not.toHaveBeenCalled();
  });
});

describe("提出话题 from the dock", () => {
  it("opens the composer, and a published Thread opens on 讨论 in the next frame", () => {
    const { plus } = openMenu();
    act(() => menuItem("提出话题").click());
    expect(menu()).toBeNull();
    expect(composerStub()).not.toBeNull();
    act(() => stubButton("已发布").click());
    expect(composerStub()).toBeNull();
    expect(shell.openTopic).not.toHaveBeenCalled();
    frames.run();
    expect(shell.openTopic).toHaveBeenCalledExactlyOnceWith(THREAD_ID, plus, 0);
    expect(author.notify).not.toHaveBeenCalled();
  });

  it("says where the Thread is when 讨论 or the dock is gone", () => {
    const { rerender } = openMenu();
    act(() => menuItem("提出话题").click());
    shell.activeDestination = "home";
    rerender();
    act(() => stubButton("已发布").click());
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      THREAD_PROPOSAL_ORPHAN_NOTICE,
    );

    shell.activeDestination = "discussion";
    const second = openMenu();
    act(() => menuItem("提出话题").click());
    const report = stubButton("已发布");
    // The dock leaves the page while the composer is still mounted.
    second.container.remove();
    act(() => report.click());
    expect(author.notify).toHaveBeenCalledTimes(2);
    frames.run();
    expect(shell.openTopic).not.toHaveBeenCalled();
  });

  it("gives the focus back to the action after the composer closes", () => {
    const { plus } = openMenu();
    act(() => menuItem("提出话题").click());
    act(() => stubButton("关闭").click());
    expect(composerStub()).toBeNull();
    expect(document.activeElement).not.toBe(plus);
    frames.run();
    expect(document.activeElement).toBe(plus);

    // Not into a hidden dock.
    act(() => plus.blur());
    act(() => plus.click());
    act(() => menuItem("提出话题").click());
    act(() => stubButton("关闭").click());
    plus.parentElement!.setAttribute("aria-hidden", "true");
    frames.run();
    expect(document.activeElement).not.toBe(plus);
  });

  it("keeps the proposal across closing and reopening the composer, and drops it on an account change", () => {
    const { plus, rerender } = openMenu();
    act(() => menuItem("提出话题").click());
    act(() => stubButton("输入").click());
    expect(composerStub()?.getAttribute("data-test-thread-composer")).toBe(
      "临帖",
    );
    act(() => stubButton("关闭").click());
    expect(composerStub()).toBeNull();
    act(() => plus.click());
    act(() => menuItem("提出话题").click());
    // The dock owns the proposal, not the composer (#390 r2 M-3).
    expect(composerStub()?.getAttribute("data-test-thread-composer")).toBe(
      "临帖",
    );

    author.viewer = { id: OTHER };
    rerender();
    expect(composerStub()).toBeNull();
    act(() => plus.click());
    act(() => menuItem("提出话题").click());
    expect(composerStub()?.getAttribute("data-test-thread-composer")).toBe("");
    act(() => stubButton("关闭").click());
    act(() => plus.click());
    author.viewer = { id: OWNER };
    rerender();
    expect(menu()).toBeNull();
  });

  it("publishes from the real composer and opens the new Thread", async () => {
    composer.real = true;
    const { plus } = openMenu();
    act(() => menuItem("提出话题").click());
    const dialog = document.querySelector<HTMLDialogElement>(
      'dialog[aria-label="提出话题"]',
    );
    expect(dialog?.open).toBe(true);
    const title = dialog!.querySelector<HTMLInputElement>(
      '[data-thread-proposal-input="title"]',
    )!;
    act(() => {
      Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
      )!.set!.call(title, "临《张猛龙碑》的起笔");
      title.dispatchEvent(new Event("input", { bubbles: true }));
    });
    client.propose.mockResolvedValueOnce(thread("临《张猛龙碑》的起笔"));
    await act(async () => {
      dialog!
        .querySelector<HTMLButtonElement>("[data-thread-proposal-submit]")!
        .click();
    });
    await settleHistory();
    expect(client.propose).toHaveBeenCalledOnce();
    expect(client.propose.mock.calls[0]![0]).toMatchObject({
      title: "临《张猛龙碑》的起笔",
    });
    expect(document.querySelector('dialog[aria-label="提出话题"]')).toBeNull();
    frames.run();
    expect(shell.openTopic).toHaveBeenCalledExactlyOnceWith(THREAD_ID, plus, 0);
    expect(author.notify).not.toHaveBeenCalled();
  });

  it("keeps an unconfirmed proposal open and locked until an explicit 放弃", async () => {
    composer.real = true;
    const { plus } = openMenu();
    act(() => menuItem("提出话题").click());
    const composerDialog = () =>
      document.querySelector<HTMLDialogElement>(
        'dialog[aria-label="提出话题"]',
      );
    const title = composerDialog()!.querySelector<HTMLInputElement>(
      '[data-thread-proposal-input="title"]',
    )!;
    act(() => {
      Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
      )!.set!.call(title, "临帖");
      title.dispatchEvent(new Event("input", { bubbles: true }));
    });
    client.propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    const submit = () =>
      composerDialog()!.querySelector<HTMLButtonElement>(
        "[data-thread-proposal-submit]",
      )!;
    await act(async () => {
      submit().click();
    });
    expect(submit().textContent).toBe("重试确认发布");
    expect(title.readOnly).toBe(true);
    // Escape (the dialog's cancel) does not drop it.
    act(() => {
      composerDialog()!.dispatchEvent(
        new Event("cancel", { cancelable: true }),
      );
    });
    await settleHistory();
    expect(composerDialog()?.open).toBe(true);

    const confirm = vi.spyOn(window, "confirm").mockReturnValue(true);
    await act(async () => {
      composerDialog()!
        .querySelector<HTMLButtonElement>("[data-thread-proposal-abandon]")!
        .click();
    });
    await settleHistory();
    expect(confirm).toHaveBeenCalledOnce();
    confirm.mockRestore();
    expect(composerDialog()).toBeNull();
    frames.run();
    expect(document.activeElement).toBe(plus);
    expect(shell.openTopic).not.toHaveBeenCalled();

    // Dropped: reopening starts a new proposal.
    act(() => plus.click());
    act(() => menuItem("提出话题").click());
    expect(submit().textContent).toBe("发布");
    expect(
      composerDialog()!.querySelector<HTMLInputElement>(
        '[data-thread-proposal-input="title"]',
      )!.value,
    ).toBe("");
  });

  it("keeps an unconfirmed proposal and its request through a remount of the entry under the provider", async () => {
    composer.real = true;
    // A desktop window on the PC rail.
    shell.platform = "pc";
    const entry = render({ provider: true });
    act(() => entry.plus.click());
    act(() => choice("提出话题").click());
    const composerDialog = () =>
      document.querySelector<HTMLDialogElement>(
        'dialog[aria-label="提出话题"]',
      );
    const title = () =>
      composerDialog()!.querySelector<HTMLInputElement>(
        '[data-thread-proposal-input="title"]',
      )!;
    const submit = () =>
      composerDialog()!.querySelector<HTMLButtonElement>(
        "[data-thread-proposal-submit]",
      )!;
    act(() => {
      Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
      )!.set!.call(title(), "临帖");
      title().dispatchEvent(new Event("input", { bubbles: true }));
    });
    client.propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await act(async () => {
      submit().click();
    });
    expect(submit().textContent).toBe("重试确认发布");

    // The window narrows below the wide layout: the rail becomes the phone
    // dock, which remounts the entry, and the composer goes with it.
    shell.platform = "tablet";
    vi.stubGlobal("innerWidth", 850);
    const plus = entry.remount();
    await settleHistory();
    expect(composerDialog()).toBeNull();
    expect(plus.getAttribute("aria-haspopup")).toBe("menu");

    act(() => plus.click());
    act(() => menuItem("提出话题").click());
    expect(title().value).toBe("临帖");
    expect(title().readOnly).toBe(true);
    expect(submit().textContent).toBe("重试确认发布");

    client.propose.mockResolvedValueOnce(thread("临帖"));
    await act(async () => {
      submit().click();
    });
    await settleHistory();
    const [first, second] = client.propose.mock.calls.map(
      ([command]) => command.requestId,
    );
    expect(second).toBe(first);
    expect(composerDialog()).toBeNull();
    frames.run();
    expect(shell.openTopic).toHaveBeenCalledExactlyOnceWith(THREAD_ID, plus, 0);
    expect(author.notify).not.toHaveBeenCalled();
  });

  it("announces a Thread confirmed after the entry remounted mid-flight and 提出话题 was reopened", async () => {
    composer.real = true;
    // A desktop window on the PC rail.
    shell.platform = "pc";
    const entry = render({ provider: true });
    act(() => entry.plus.click());
    act(() => choice("提出话题").click());
    const composerDialog = () =>
      document.querySelector<HTMLDialogElement>(
        'dialog[aria-label="提出话题"]',
      );
    const title = () =>
      composerDialog()!.querySelector<HTMLInputElement>(
        '[data-thread-proposal-input="title"]',
      )!;
    const submit = () =>
      composerDialog()!.querySelector<HTMLButtonElement>(
        "[data-thread-proposal-submit]",
      )!;
    act(() => {
      Object.getOwnPropertyDescriptor(
        HTMLInputElement.prototype,
        "value",
      )!.set!.call(title(), "临帖");
      title().dispatchEvent(new Event("input", { bubbles: true }));
    });
    const answer = deferred<ThreadSummary>();
    client.propose.mockReturnValueOnce(answer.promise);
    await act(async () => {
      submit().click();
    });
    expect(submit().textContent).toBe("正在发布…");

    // While it publishes, the window narrows below the wide layout: the rail
    // becomes the phone dock, which remounts the entry, and the composer goes
    // with it. 提出话题 is reopened at once, still publishing.
    shell.platform = "tablet";
    vi.stubGlobal("innerWidth", 850);
    const plus = entry.remount();
    await settleHistory();
    expect(composerDialog()).toBeNull();
    act(() => plus.click());
    act(() => menuItem("提出话题").click());
    expect(submit().textContent).toBe("正在发布…");
    expect(title().readOnly).toBe(true);

    await act(async () => answer.resolve(thread("临帖")));
    await settleHistory();
    frames.run();
    // Exactly one of the two: the reopened composer did not send it, so the
    // Thread is announced, not opened, and never neither.
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      THREAD_PROPOSAL_ORPHAN_NOTICE,
    );
    expect(shell.openTopic).not.toHaveBeenCalled();
    expect(client.propose).toHaveBeenCalledOnce();
    // The reopened composer is left empty, and closes without asking.
    expect(title().value).toBe("");
    expect(submit().disabled).toBe(true);
    const confirm = vi.spyOn(window, "confirm");
    act(() => {
      composerDialog()!.dispatchEvent(
        new Event("cancel", { cancelable: true }),
      );
    });
    await settleHistory();
    expect(confirm).not.toHaveBeenCalled();
    confirm.mockRestore();
    expect(composerDialog()).toBeNull();
    frames.run();
    expect(shell.openTopic).not.toHaveBeenCalled();
    expect(author.notify).toHaveBeenCalledOnce();
  });
});

describe("the desktop 发起讨论 dialog", () => {
  beforeEach(() => {
    shell.platform = "pc";
  });

  it("offers 提出话题 · 写专题, and 提出话题 opens the composer", () => {
    const { plus } = render();
    expect(plus.getAttribute("aria-haspopup")).toBe("dialog");
    expect(plus.hasAttribute("aria-expanded")).toBe(false);
    act(() => plus.click());
    expect(menu()).toBeNull();
    const dialog = document.querySelector("dialog");
    expect(dialog?.querySelector("h2")?.textContent).toBe("发起讨论");
    expect(dialog?.getAttribute("data-editor-dialog")).toBe(
      "discussion-create",
    );
    expect(choices()).toEqual(["提出话题", "写专题"]);
    act(() => choice("提出话题").click());
    expect(document.querySelector("dialog")).toBeNull();
    expect(composerStub()).not.toBeNull();
  });

  it("shows 写专题's busy and retry states in the dialog and opens the editor with no profile step", async () => {
    const { plus } = render();
    act(() => plus.click());
    const pending = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(pending.promise);
    act(() => choice("写专题").click());
    expect(choices()).toEqual(["提出话题", "正在创建…"]);
    for (const button of document.querySelectorAll<HTMLButtonElement>(
      "dialog button",
    ))
      expect(button.disabled).toBe(true);
    cancelDialog();
    expect(document.querySelector("dialog")).not.toBeNull();

    pending.reject(new ArticleRequestError(504, null, true));
    await flushAnswer();
    expect(choices()).toEqual(["提出话题", "重试确认创建"]);
    expect(dialogAlert()).toBe(ARTICLE_DRAFT_UNKNOWN_NOTICE);

    client.create.mockResolvedValueOnce(created());
    act(() => choice("重试确认创建").click());
    await flushAnswer();
    const [first, second] = requestIds();
    expect(second).toBe(first);
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "article-draft", id: ARTICLE_ID },
      plus,
    );
    expect(shell.openProfile).not.toHaveBeenCalled();
    expect(author.cache.set).not.toHaveBeenCalled();
    expect(document.querySelector("dialog")).toBeNull();
  });

  it("opens no editor when the browser Back moved the shell while 写专题 was creating", async () => {
    // The tap's render keeps "discussion": only the live destination fences.
    shellSnapshot.on = true;
    const { plus, rerender } = render();
    act(() => plus.click());
    const pending = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(pending.promise);
    act(() => choice("写专题").click());
    shell.activeDestination = "home";
    rerender();
    expect(document.querySelector("dialog")).toBeNull();
    pending.resolve(created());
    await flushAnswer();
    expect(shell.openEditor).not.toHaveBeenCalled();
    expect(shell.openProfile).not.toHaveBeenCalled();
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      ARTICLE_DRAFT_ORPHAN_NOTICE,
    );
  });

  it("keeps Home's 发布内容 dialog with 专题文章 through the profile", async () => {
    shell.activeDestination = "home";
    const { plus } = render();
    act(() => plus.click());
    expect(document.querySelector("dialog h2")?.textContent).toBe("发布内容");
    expect(
      document.querySelector("dialog")?.hasAttribute("data-editor-dialog"),
    ).toBe(false);
    expect(choices()).toEqual(["作品", "专题文章", "草稿箱"]);
    client.create.mockResolvedValueOnce(created());
    act(() => choice("专题文章").click());
    await flushAnswer();
    expect(shell.openProfile).toHaveBeenCalledExactlyOnceWith(null, plus);
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "article-draft", id: ARTICLE_ID },
      plus,
    );
  });
});
