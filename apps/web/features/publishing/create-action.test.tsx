// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { author, shell, progress, upload, account, client } = vi.hoisted(() => ({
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
    openTopic: vi.fn(),
    readActiveScrollTop: () => 0,
    platform: "pc" as PresentationPlatform,
    activeDestination: "home" as PrimaryDestination,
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
  },
}));
vi.mock("../authors/author-context", () => ({ useAuthors: () => author }));
vi.mock("../product-shell/product-shell", () => ({
  useProductShell: () => shell,
}));
// The selector's rule is covered with the real runtime in publishing-provider.test.tsx.
vi.mock("./publishing-provider", () => ({
  useGlobalUploadProgress: () => progress.current,
  useUploadSession: () => upload.current,
}));
// The account fence the 专题文章 creation checks: the signed-in viewer.
vi.mock(
  "../../lib/public-api/author-community-client",
  async (importOriginal) => ({
    ...(await importOriginal<
      typeof import("../../lib/public-api/author-community-client")
    >()),
    authorClient: {
      account: () => author.viewer?.id ?? null,
      accountEpoch: () => account.epoch,
    },
  }),
);
vi.mock(
  "../../lib/public-api/article-authoring-client",
  async (importOriginal) => ({
    ...(await importOriginal<
      typeof import("../../lib/public-api/article-authoring-client")
    >()),
    articleAuthoringClient: client,
  }),
);

// The sheet's search and transition have their own tests (timeline-detail);
// here it offers one fixed entry, 不关联词条 and 取消, and closes as the sheet
// does: `onClose` first, then the choice.
vi.mock("../home/timeline/timeline-detail", () => ({
  TimelineEntryPickerSheet: ({
    onChoose,
    onClose,
    selectedId,
  }: {
    onChoose: (entry: unknown) => void;
    onClose: () => void;
    selectedId: string | null;
  }) => (
    <div data-test-entry-picker={selectedId ?? ""} role="dialog">
      <button
        onClick={() => {
          onClose();
          onChoose({
            id: "row-yongping",
            title: "永平碑",
            fullTitle: "北魏虚构永平碑",
          });
        }}
        type="button"
      >
        选永平碑
      </button>
      <button
        onClick={() => {
          onClose();
          onChoose(null);
        }}
        type="button"
      >
        不关联词条
      </button>
      <button onClick={onClose} type="button">
        取消
      </button>
    </div>
  ),
}));
// The composer has its own tests (thread-proposal-composer.test.tsx).
vi.mock("../threads/thread-proposal-composer", () => ({
  ThreadProposalComposer: () => <div data-test-thread-composer="" />,
}));

import { ArticleRequestError } from "../../lib/public-api/article-authoring-client";
import { ArticleAvailability } from "../editorial-content/article-authoring/article-availability";
import { ArticleCreateEntry } from "../editorial-content/article-authoring/article-create-entry";
import {
  ActiveHomeFeedProvider,
  createActiveHomeFeed,
} from "../home/active-home-feed";
import { CreateWorkAction, createActionRing } from "./create-action";
import { PublishingEntryProvider } from "./publishing-entry";

import type { ArticleDraft, CreateArticleDraftCommand } from "@moya/contracts";
import type { ComponentProps } from "react";
import type { Root } from "react-dom/client";
import type { ActiveHomeFeed } from "../home/active-home-feed";
import type { EditorTarget } from "../product-shell/product-history";
import type { PresentationPlatform } from "../shell/device-platform";
import type { PrimaryDestination } from "../shell/primary-shell";
import type { useGlobalUploadProgress } from "./publishing-provider";
import type { EditorSessionView } from "./publishing-runtime";
import type {
  UploadItemPhase,
  UploadItemView,
  UploadManagerSnapshot,
  UploadSummary,
} from "./upload-manager";

type Progress = ReturnType<typeof useGlobalUploadProgress>;

interface UploadSessionDouble {
  readonly session: EditorSessionView | null;
  readonly autosave: { readonly draftId: string | null } | null;
  readonly uploads: UploadManagerSnapshot | null;
}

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

const item = (
  key: string,
  phase: UploadItemPhase,
  byteSize = 100,
  bytesSent = 0,
): UploadItemView => ({
  key,
  kind: "static",
  qualityMode: "standard",
  notCameraOriginal: false,
  phase,
  itemId: null,
  components: [
    {
      role: "still",
      contentType: null,
      byteSize,
      bytesSent,
      standardOutcome: null,
      phase: phase === "ready" ? "received" : "uploading",
      failure: null,
    },
  ],
  failure: null,
  choice: null,
  recoverable: false,
  serverItem: null,
});

const snapshot = (items: UploadItemView[]): UploadManagerSnapshot => ({
  accountId: `user-${"a".repeat(32)}`,
  status: "active",
  pauseReason: null,
  items,
});

const summary = (overrides: Partial<UploadSummary>): UploadSummary => ({
  total: 0,
  preparing: 0,
  needsChoice: 0,
  queued: 0,
  uploading: 0,
  uploaded: 0,
  processing: 0,
  ready: 0,
  failed: 0,
  paused: 0,
  missingLocal: 0,
  bytesSent: 0,
  bytesTotal: 0,
  active: false,
  unfinished: false,
  blocking: 0,
  ...overrides,
});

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

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;
const roots: Root[] = [];
const render = (
  withProvider = true,
  props: ComponentProps<typeof CreateWorkAction> = {},
) => {
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  roots.push(root);
  act(() =>
    root.render(
      withProvider ? (
        <PublishingEntryProvider>
          <CreateWorkAction {...props} />
        </PublishingEntryProvider>
      ) : (
        <CreateWorkAction {...props} />
      ),
    ),
  );
  const button = container.querySelector<HTMLButtonElement>(
    "[data-create-work-action]",
  );
  if (button === null) throw new Error("Missing create action");
  return button;
};
const rerender = (next: Progress) => {
  progress.current = next;
  const root = roots.at(-1)!;
  act(() =>
    root.render(
      <PublishingEntryProvider>
        <CreateWorkAction />
      </PublishingEntryProvider>,
    ),
  );
};

const noSession: UploadSessionDouble = {
  session: null,
  autosave: null,
  uploads: null,
};

beforeEach(() => {
  author.checking = false;
  author.viewer = null;
  shell.platform = "pc";
  shell.activeDestination = "home";
  shell.activeEditor = null;
  shell.activeTopicId = null;
  shell.activeContent = null;
  shell.activeProfile = null;
  shell.activeFeedViewer = null;
  shell.activeViewerMediaId = null;
  shell.settingsOpen = false;
  // The shell reports whether the editor opened.
  shell.openEditor.mockReturnValue(true);
  progress.current = idle;
  upload.current = noSession;
  account.epoch = 1;
});
afterEach(() => {
  for (const root of roots.splice(0)) act(() => root.unmount());
  document.body.replaceChildren();
  delete document.documentElement.dataset.yoyiBoot;
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

describe("CreateWorkAction", () => {
  it("reopens the pending background publication and keeps a ring during final submission", () => {
    author.viewer = { id: "synthetic-author" };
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
    const button = render();
    expect(button.getAttribute("aria-label")).toBe(
      "查看后台发布进度：正在发布…",
    );
    expect(button.getAttribute("data-create-work-publication")).toBe(
      "submitting",
    );
    expect(
      button
        .querySelector("[data-create-work-ring]")
        ?.getAttribute("data-create-work-ring"),
    ).toBe("indeterminate");
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledWith({ type: "new" }, button);
  });

  it("is one labelled plus action instead of the dock Search trigger", () => {
    const button = render();
    expect(button.getAttribute("aria-label")).toBe("发布作品");
    expect(button.type).toBe("button");
    const icon = button.querySelector("svg[data-create-work-icon]");
    expect(icon?.getAttribute("aria-hidden")).toBe("true");
    expect(icon?.getAttribute("viewBox")).toBe("0 0 24 24");
    expect(icon?.querySelector("path")?.getAttribute("d")).toBe(
      "M12 5v14m-7-7h14",
    );
    // No shared UI icon name is needed, so the frozen icon set is unchanged.
    expect(button.querySelector(".yoyi-icon")).toBeNull();
    expect(button.hasAttribute("data-search-trigger")).toBe(false);
    expect(button.querySelector('[data-icon="search"]')).toBeNull();
  });

  it("opens a new work editor for a signed-in author", () => {
    author.viewer = { id: `user-${"a".repeat(32)}` };
    const button = render();
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "new" },
      button,
    );
    expect(shell.openProfile).not.toHaveBeenCalled();
  });

  it("sends a guest to the existing sign-in center instead of an editor", () => {
    const button = render();
    act(() => button.click());
    expect(shell.openProfile).toHaveBeenCalledExactlyOnceWith(null, button);
    expect(shell.openEditor).not.toHaveBeenCalled();
  });

  it("waits for the session check before acting", () => {
    author.checking = true;
    const button = render();
    expect(button.disabled).toBe(true);
    act(() => button.click());
    expect(shell.openEditor).not.toHaveBeenCalled();
    expect(shell.openProfile).not.toHaveBeenCalled();
  });

  it("exists only inside the publishing composition", () => {
    vi.spyOn(console, "error").mockImplementation(() => undefined);
    expect(() => render(false)).toThrow(
      "Publishing entry requires its provider",
    );
  });
  it("shows no ring or count while no editor session is kept", () => {
    author.viewer = { id: `user-${"a".repeat(32)}` };
    const button = render();
    expect(button.querySelector("[data-create-work-ring]")).toBeNull();
    expect(button.querySelector("[data-create-work-count]")).toBeNull();
    expect(button.hasAttribute("data-create-work-progress")).toBe(false);
    expect(button.getAttribute("aria-label")).toBe("发布作品");
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "new" },
      button,
    );
  });

  it("carries the ring and unfinished count on the same action and returns to that editor", () => {
    author.viewer = { id: `user-${"a".repeat(32)}` };
    const target = { type: "work", id: `work-${"b".repeat(32)}` } as const;
    upload.current = {
      session: sessionView(target, { workId: target.id }),
      autosave: null,
      uploads: snapshot([
        item("a", "uploading", 100, 40),
        item("b", "queued", 100, 0),
        item("c", "ready", 800, 0),
      ]),
    } satisfies UploadSessionDouble;
    progress.current = {
      ...idle,
      target,
      active: true,
      itemCount: 3,
      fraction: 0.9,
      summary: summary({
        total: 3,
        uploading: 1,
        queued: 1,
        ready: 1,
        active: true,
        unfinished: true,
        blocking: 2,
      }),
      readiness: "2 项仍在上传",
    };
    const button = render();
    const container = button.parentElement!;
    // Still exactly one floating action.
    expect(
      container.querySelectorAll("button[data-create-work-action]"),
    ).toHaveLength(1);
    expect(button.getAttribute("data-create-work-progress")).toBe("active");
    // Only the unfinished transfer counts: 40 of 200 bytes, not the ready item.
    const arc = button.querySelector("[data-create-work-ring-fraction]");
    expect(arc?.getAttribute("stroke-dasharray")).toBe("20 100");
    expect(button.querySelector("[data-create-work-count]")?.textContent).toBe(
      "2",
    );
    expect(button.getAttribute("aria-label")).toBe(
      "返回正在编辑的作品：2 项仍在上传",
    );
    expect(
      container.querySelector("[data-create-work-status]")?.textContent,
    ).toBe("2 项仍在上传");
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(target, button);
  });

  it("keeps the entry for unsaved changes without an arc, and still returns once the session settles", () => {
    author.viewer = { id: `user-${"a".repeat(32)}` };
    const target = {
      type: "draft",
      id: `work-draft-${"c".repeat(32)}`,
    } as const;
    upload.current = {
      session: sessionView(target, { draftId: target.id }),
      autosave: { draftId: target.id },
      uploads: snapshot([]),
    } satisfies UploadSessionDouble;
    progress.current = {
      ...idle,
      target,
      active: true,
      hasUnsavedChanges: true,
    };
    const button = render();
    expect(
      button
        .querySelector("[data-create-work-ring]")
        ?.getAttribute("data-create-work-ring"),
    ).toBe("track");
    expect(button.querySelector("[data-create-work-ring-arc]")).toBeNull();
    expect(button.querySelector("[data-create-work-count]")).toBeNull();
    expect(button.getAttribute("aria-label")).toBe(
      "返回正在编辑的作品：有未保存的更改",
    );

    // Uploads finished and autosave settled; the kept session is still open.
    rerender({ ...idle, target });
    expect(button.querySelector("[data-create-work-ring]")).toBeNull();
    expect(button.hasAttribute("data-create-work-progress")).toBe(false);
    expect(button.getAttribute("aria-label")).toBe("返回正在编辑的作品");
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(target, button);
  });

  it("returns a new work that gained a draft to that draft", () => {
    author.viewer = { id: `user-${"a".repeat(32)}` };
    const draftId = `work-draft-${"d".repeat(32)}`;
    upload.current = {
      session: sessionView({ type: "new" }, { draftId: null }),
      autosave: { draftId },
      uploads: snapshot([item("a", "processing")]),
    } satisfies UploadSessionDouble;
    progress.current = {
      ...idle,
      target: { type: "new" },
      active: true,
      summary: summary({ total: 1, processing: 1, blocking: 1 }),
      readiness: "1 项正在处理",
    };
    const button = render();
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "draft", id: draftId },
      button,
    );

    // A no-save session has no draft: it stays a new work.
    shell.openEditor.mockClear();
    upload.current = {
      session: sessionView({ type: "new" }, { saveMode: "unsaved" }),
      autosave: null,
      uploads: snapshot([item("a", "uploading", 100, 10)]),
    } satisfies UploadSessionDouble;
    rerender(progress.current as Progress);
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "new" },
      button,
    );
  });
});

const OWNER = `user-${"a".repeat(32)}`;
const ARTICLE_ID = `article-${"e".repeat(32)}`;

/**
 * The 发布内容 composition (articles enabled unless said otherwise), under the
 * author composition's Home feed store when one is given.
 */
const renderEntry = (articles = true, homeFeed?: ActiveHomeFeed) => {
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  roots.push(root);
  // A fresh element each time, so a render after a double changed is not
  // skipped as unchanged.
  const tree = () => {
    const entry = (
      <PublishingEntryProvider>
        <ArticleAvailability enabled={articles}>
          <ArticleCreateEntry />
        </ArticleAvailability>
      </PublishingEntryProvider>
    );
    return homeFeed === undefined ? (
      entry
    ) : (
      <ActiveHomeFeedProvider value={homeFeed}>{entry}</ActiveHomeFeedProvider>
    );
  };
  act(() => root.render(tree()));
  const plus = container.querySelector<HTMLButtonElement>(
    "[data-create-work-action]",
  );
  if (plus === null) throw new Error("Missing create action");
  /** Renders again after a double (account, shell, session) changed. */
  const rerenderEntry = () => act(() => root.render(tree()));
  return { container, plus, rerenderEntry };
};
/** The 发布内容 dialog's choices, in order. */
const choices = () =>
  [...document.querySelectorAll<HTMLButtonElement>("dialog button")].map(
    (button) => button.textContent,
  );
/** One of the open 发布内容 dialog's choices, by its label. */
const choice = (label: string) => {
  const found = [
    ...document.querySelectorAll<HTMLButtonElement>("dialog button"),
  ].find((button) => button.textContent === label);
  if (found === undefined) throw new Error(`Missing ${label} choice`);
  return found;
};
/** Lets a create's answer reach the dialog. */
const flushAnswer = () =>
  act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 0));
  });

describe("the dock + by layout (#244 r4)", () => {
  it("opens the editor straight on its start screen on a phone with articles", () => {
    author.viewer = { id: OWNER };
    shell.platform = "phone";
    const click = vi
      .spyOn(HTMLInputElement.prototype, "click")
      .mockImplementation(() => undefined);
    try {
      const { container, plus } = renderEntry();
      expect(plus.getAttribute("aria-label")).toBe("发布内容");
      act(() => plus.click());
      expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
        { type: "new" },
        plus,
      );
      expect(document.querySelector("dialog")).toBeNull();
      // No picker opens from the dock: the start screen's 选择照片 does.
      expect(click).not.toHaveBeenCalled();
      expect(container.querySelector('input[type="file"]')).toBeNull();
    } finally {
      click.mockRestore();
    }
  });

  it("keeps the 发布内容 dialog on the desktop layout, whose 作品 opens a new work", () => {
    author.viewer = { id: OWNER };
    // jsdom's 1024px window makes a tablet the wide, desktop editor.
    for (const platform of ["pc", "tablet"] as const) {
      shell.platform = platform;
      shell.openEditor.mockClear();
      const { plus } = renderEntry();
      act(() => plus.click());
      expect(shell.openEditor).not.toHaveBeenCalled();
      expect(document.querySelector("dialog h2")?.textContent).toBe("发布内容");
      expect(choices()).toEqual(["作品", "专题文章", "草稿箱"]);
      act(() => choice("作品").click());
      expect(document.querySelector("dialog")).toBeNull();
      expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
        { type: "new" },
        plus,
      );
    }
  });

  it("sends a guest to the sign-in center on both layouts", () => {
    for (const platform of ["phone", "pc"] as const) {
      shell.platform = platform;
      shell.openProfile.mockClear();
      const { plus } = renderEntry();
      act(() => plus.click());
      expect(shell.openProfile).toHaveBeenCalledExactlyOnceWith(null, plus);
      expect(document.querySelector("dialog")).toBeNull();
    }
    expect(shell.openEditor).not.toHaveBeenCalled();
  });

  it("waits for the session check on both layouts", () => {
    author.viewer = { id: OWNER };
    author.checking = true;
    for (const platform of ["phone", "pc"] as const) {
      shell.platform = platform;
      const { plus } = renderEntry();
      expect(plus.disabled).toBe(true);
      act(() => plus.click());
    }
    expect(shell.openEditor).not.toHaveBeenCalled();
    expect(shell.openProfile).not.toHaveBeenCalled();
    expect(document.querySelector("dialog")).toBeNull();
  });

  it("returns to a kept session or 参与话题 composer without the dialog on both layouts", () => {
    author.viewer = { id: OWNER };
    const targets: EditorTarget[] = [
      { type: "work", id: `work-${"b".repeat(32)}` },
      { type: "new", threadId: `thread-${"c".repeat(32)}` },
    ];
    for (const platform of ["phone", "pc"] as const)
      for (const target of targets) {
        shell.platform = platform;
        upload.current = {
          session: sessionView(target, { saveMode: "unsaved" }),
          autosave: null,
          uploads: snapshot([]),
        } satisfies UploadSessionDouble;
        const { plus } = renderEntry();
        expect(plus.getAttribute("aria-label")).toBe("返回正在编辑的作品");
        act(() => plus.click());
        expect(shell.openEditor).toHaveBeenLastCalledWith(target, plus);
        expect(document.querySelector("dialog")).toBeNull();
      }
    expect(shell.openEditor).toHaveBeenCalledTimes(4);
  });

  it("opens a new work from the plain plus when articles are off, on both layouts", () => {
    author.viewer = { id: OWNER };
    for (const platform of ["phone", "pc"] as const) {
      shell.platform = platform;
      shell.openEditor.mockClear();
      const { plus } = renderEntry(false);
      expect(plus.getAttribute("aria-label")).toBe("发布作品");
      act(() => plus.click());
      expect(document.querySelector("dialog")).toBeNull();
      expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
        { type: "new" },
        plus,
      );
    }
  });
});

describe("the desktop 发布内容 dialog's 专题文章", () => {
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
  const deferred = <Value,>() => {
    let resolve!: (value: Value) => void;
    let reject!: (reason: unknown) => void;
    const promise = new Promise<Value>((yes, no) => {
      resolve = yes;
      reject = no;
    });
    return { promise, resolve, reject };
  };
  const requestIds = () =>
    client.create.mock.calls.map(([command]) => command.requestId);
  /** The plus with the 发布内容 dialog open on the desktop layout. */
  const openDialog = () => {
    author.viewer = { id: OWNER };
    shell.platform = "pc";
    const entry = renderEntry();
    act(() => entry.plus.click());
    return entry;
  };
  const alert = () =>
    document.querySelector('dialog [role="alert"]')?.textContent ?? null;

  it("opens the profile, then the new draft's editor, and closes", async () => {
    const { plus } = openDialog();
    client.create.mockResolvedValueOnce(created());
    act(() => choice("专题文章").click());
    await flushAnswer();
    expect(author.cache.set).toHaveBeenCalledExactlyOnceWith(
      `drafts-box-return:${OWNER}`,
      "article",
    );
    expect(shell.openProfile).toHaveBeenCalledExactlyOnceWith(null, plus);
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "article-draft", id: ARTICLE_ID },
      plus,
    );
    const [set] = author.cache.set.mock.invocationCallOrder;
    const [profile] = shell.openProfile.mock.invocationCallOrder;
    const [editor] = shell.openEditor.mock.invocationCallOrder;
    expect(set).toBeLessThan(profile!);
    expect(profile).toBeLessThan(editor!);
    expect(document.querySelector("dialog")).toBeNull();
    expect(author.notify).not.toHaveBeenCalled();
    const [command] = client.create.mock.calls[0]!;
    expect(command).toMatchObject({ title: "", coverRefId: null });
  });

  it("points to the draft box when the shell refuses the editor", async () => {
    openDialog();
    client.create.mockResolvedValueOnce(created());
    shell.openEditor.mockReturnValueOnce(false);
    act(() => choice("专题文章").click());
    await flushAnswer();
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      "专题草稿已创建，请从草稿箱继续编辑。",
    );
    expect(document.querySelector("dialog")).toBeNull();
  });

  it("confirms the same creation after an unknown outcome", async () => {
    const { plus } = openDialog();
    client.create.mockRejectedValueOnce(
      new ArticleRequestError(504, null, true),
    );
    act(() => choice("专题文章").click());
    await flushAnswer();
    expect(alert()).toBe("创建结果尚未确认，重试会确认同一次创建。");
    expect(choices()).toEqual(["作品", "重试确认创建", "草稿箱"]);
    expect(shell.openEditor).not.toHaveBeenCalled();

    client.create.mockResolvedValueOnce(created());
    act(() => choice("重试确认创建").click());
    await flushAnswer();
    const [first, second] = requestIds();
    expect(second).toBe(first);
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "article-draft", id: ARTICLE_ID },
      plus,
    );
  });

  it("starts a new creation after a refusal", async () => {
    openDialog();
    client.create.mockRejectedValueOnce(
      new ArticleRequestError(422, "article_invalid", false),
    );
    act(() => choice("专题文章").click());
    await flushAnswer();
    expect(alert()).toBe("暂时无法创建专题文章，请重试。");
    expect(choices()).toEqual(["作品", "专题文章", "草稿箱"]);

    client.create.mockResolvedValueOnce(created());
    act(() => choice("专题文章").click());
    await flushAnswer();
    const [first, second] = requestIds();
    expect(second).not.toBe(first);
  });

  it("holds the dialog and every choice while creating", async () => {
    openDialog();
    const pending = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(pending.promise);
    act(() => choice("专题文章").click());
    expect(choices()).toEqual(["作品", "正在创建…", "草稿箱"]);
    for (const button of document.querySelectorAll<HTMLButtonElement>(
      "dialog button",
    ))
      expect(button.disabled).toBe(true);
    // Escape (the dialog's cancel) keeps it open.
    const dialog = document.querySelector("dialog")!;
    act(() => {
      dialog.dispatchEvent(new Event("cancel", { cancelable: true }));
    });
    expect(document.querySelector("dialog")).toBe(dialog);

    pending.reject(new ArticleRequestError(504, null, true));
    await flushAnswer();
    expect(choices()).toEqual(["作品", "重试确认创建", "草稿箱"]);
    // Cancellable again once the answer is in.
    act(() => {
      dialog.dispatchEvent(new Event("cancel", { cancelable: true }));
    });
    expect(document.querySelector("dialog")).toBeNull();
  });

  it("tells the author where the draft is when the opener left before the answer", async () => {
    const { container } = openDialog();
    const pending = deferred<ArticleDraft>();
    client.create.mockReturnValueOnce(pending.promise);
    act(() => choice("专题文章").click());
    // The dock (and the plus with it) left the page meanwhile.
    container.remove();
    pending.resolve(created());
    await flushAnswer();
    expect(author.notify).toHaveBeenCalledExactlyOnceWith(
      "专题草稿已创建，请从个人页的草稿箱继续编辑。",
    );
    expect(author.cache.set).not.toHaveBeenCalled();
    expect(shell.openProfile).not.toHaveBeenCalled();
    expect(shell.openEditor).not.toHaveBeenCalled();
  });

  it("opens the own profile's draft box from 草稿箱", () => {
    const { plus } = openDialog();
    act(() => choice("草稿箱").click());
    expect(author.cache.set).toHaveBeenCalledExactlyOnceWith(
      `drafts-box-return:${OWNER}`,
      "article",
    );
    expect(shell.openProfile).toHaveBeenCalledExactlyOnceWith(null, plus);
    expect(shell.openEditor).not.toHaveBeenCalled();
    expect(document.querySelector("dialog")).toBeNull();
    expect(client.create).not.toHaveBeenCalled();
  });
});

describe("createActionRing", () => {
  it("measures only transfers of unfinished items and draws no empty arc", () => {
    expect(createActionRing(null)).toEqual({ kind: "track" });
    // Ready items alone: nothing to measure.
    expect(createActionRing(snapshot([item("a", "ready", 900, 900)]))).toEqual({
      kind: "track",
    });
    // 100 % transferred but still processing is not shown as done.
    expect(
      createActionRing(
        snapshot([item("a", "uploaded", 100, 100), item("b", "processing")]),
      ),
    ).toEqual({ kind: "indeterminate" });
    expect(createActionRing(snapshot([item("a", "preprocessing")]))).toEqual({
      kind: "indeterminate",
    });
    // A transfer that has not sent anything yet has no arc to draw.
    expect(createActionRing(snapshot([item("a", "queued", 100, 0)]))).toEqual({
      kind: "indeterminate",
    });
    expect(
      createActionRing(
        snapshot([
          item("a", "uploading", 300, 150),
          item("b", "ready", 5000, 5000),
          item("c", "processing"),
        ]),
      ),
    ).toEqual({ kind: "determinate", fraction: 0.5 });
  });
});

it("keeps a complete transfer ring indeterminate while another ready preview has HD pending", () => {
  const background = {
    ...item("background", "ready", 500, 500),
    processing: {
      previewStatus: "ready" as const,
      highResolutionStatus: "queued" as const,
      completedRenditions: 3,
    },
  };
  expect(
    createActionRing(
      snapshot([item("sending", "uploading", 100, 100), background]),
    ),
  ).toEqual({ kind: "indeterminate" });
  expect(
    createActionRing(
      snapshot([item("sending", "uploading", 100, 50), background]),
    ),
  ).toEqual({ kind: "determinate", fraction: 0.5 });
});

describe("the create action's glyph (#390 r2 D3)", () => {
  type ActionProps = ComponentProps<typeof CreateWorkAction>;
  /** The action alone, with a way to render it again with other props. */
  const mount = (props: ActionProps = {}) => {
    const button = render(true, props);
    const root = roots.at(-1)!;
    const update = (next: ActionProps) =>
      act(() =>
        root.render(
          <PublishingEntryProvider>
            <CreateWorkAction {...next} />
          </PublishingEntryProvider>,
        ),
      );
    return { button, root, update };
  };
  /** Animation frames held until a test runs them. */
  const frameQueue = () => {
    const queue = new Map<number, FrameRequestCallback>();
    let next = 0;
    vi.stubGlobal("requestAnimationFrame", (callback: FrameRequestCallback) => {
      next += 1;
      queue.set(next, callback);
      return next;
    });
    vi.stubGlobal("cancelAnimationFrame", (frame: number) => {
      queue.delete(frame);
    });
    return {
      size: () => queue.size,
      run: () =>
        act(() => {
          const due = [...queue.values()];
          queue.clear();
          for (const callback of due) callback(0);
        }),
    };
  };
  const kept = (target: EditorTarget): UploadSessionDouble => ({
    session: sessionView(target, { saveMode: "unsaved" }),
    autosave: null,
    uploads: snapshot([]),
  });

  it("draws the + first and unchanged, and the 讨论 glyph stacked after it", () => {
    const { button, update } = mount();
    const svgs = [...button.querySelectorAll(":scope > svg")];
    expect(svgs).toHaveLength(2);
    const [plus, discussion] = svgs as [SVGSVGElement, SVGSVGElement];
    expect(button.querySelector("svg")).toBe(plus);
    expect(plus.hasAttribute("data-create-work-icon")).toBe(true);
    expect(plus.querySelectorAll("path")).toHaveLength(1);
    const plusPath = plus.querySelector("path")!;
    expect(plusPath.getAttribute("d")).toBe("M12 5v14m-7-7h14");
    // The morph moves the path (m-2); the svg keeps only the icon class.
    expect(plusPath.getAttribute("class")).toBeTruthy();
    expect(plus.getAttribute("class")).toBe(discussion.getAttribute("class"));
    expect(plus.getAttribute("class")).not.toContain(
      plusPath.getAttribute("class"),
    );
    expect(discussion.getAttribute("data-create-work-glyph-art")).toBe(
      "discussion",
    );
    expect(discussion.hasAttribute("data-create-work-icon")).toBe(false);
    for (const svg of svgs) {
      expect(svg.getAttribute("aria-hidden")).toBe("true");
      expect(svg.getAttribute("focusable")).toBe("false");
      expect(svg.getAttribute("viewBox")).toBe("0 0 24 24");
    }
    const bubble = discussion.querySelector(
      '[data-create-work-glyph-part="bubble"]',
    );
    expect(bubble?.getAttribute("pathLength")).toBe("1");
    expect(
      discussion
        .querySelector('[data-create-work-glyph-part="inner-plus"]')
        ?.getAttribute("d"),
    ).toBe("M12 8v5m-2.5-2.5h5");
    expect(button.getAttribute("data-create-work-glyph")).toBe("plus");
    update({ glyph: "discussion" });
    expect(button.getAttribute("data-create-work-glyph")).toBe("discussion");
    expect(button.querySelector("svg")).toBe(plus);
  });

  it("announces the menu it opens, and a kept session as a dialog that resumes", () => {
    author.viewer = { id: `user-${"a".repeat(32)}` };
    const onNew = vi.fn<(opener: HTMLElement) => void>();
    const menu: ActionProps = {
      popup: "menu",
      expanded: false,
      onNew,
      glyph: "discussion",
      newLabel: "发起讨论",
    };
    const { button, update } = mount(menu);
    expect(button.getAttribute("aria-haspopup")).toBe("menu");
    expect(button.getAttribute("aria-expanded")).toBe("false");
    expect(button.getAttribute("aria-label")).toBe("发起讨论");
    update({ ...menu, expanded: true });
    expect(button.getAttribute("aria-expanded")).toBe("true");
    act(() => button.click());
    expect(onNew).toHaveBeenCalledExactlyOnceWith(button);

    // A dialog popup never claims to be expanded.
    update({ ...menu, popup: "dialog" });
    expect(button.getAttribute("aria-haspopup")).toBe("dialog");
    expect(button.hasAttribute("aria-expanded")).toBe(false);

    const target = { type: "work", id: `work-${"b".repeat(32)}` } as const;
    upload.current = kept(target);
    update(menu);
    expect(button.getAttribute("aria-haspopup")).toBe("dialog");
    expect(button.hasAttribute("aria-expanded")).toBe(false);
    expect(button.getAttribute("aria-label")).toBe("返回正在编辑的作品");
    expect(button.getAttribute("data-create-work-glyph")).toBe("discussion");
    act(() => button.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(target, button);
    expect(onNew).toHaveBeenCalledOnce();
  });

  it("draws the ring and the count over the 讨论 glyph", () => {
    author.viewer = { id: `user-${"a".repeat(32)}` };
    const target = { type: "work", id: `work-${"b".repeat(32)}` } as const;
    upload.current = {
      session: sessionView(target, { workId: target.id }),
      autosave: null,
      uploads: snapshot([item("a", "uploading", 100, 40)]),
    } satisfies UploadSessionDouble;
    progress.current = {
      ...idle,
      target,
      active: true,
      summary: summary({ total: 1, uploading: 1, blocking: 1 }),
      readiness: "1 项仍在上传",
    };
    const { button } = mount({ glyph: "discussion", popup: "menu" });
    expect(button.getAttribute("data-create-work-glyph")).toBe("discussion");
    const order = [...button.children].map((child) =>
      child.hasAttribute("data-create-work-icon")
        ? "plus"
        : child.hasAttribute("data-create-work-glyph-art")
          ? "discussion"
          : child.hasAttribute("data-create-work-ring")
            ? "ring"
            : child.hasAttribute("data-create-work-count")
              ? "count"
              : child.tagName,
    );
    expect(order).toEqual(["plus", "discussion", "ring", "count"]);
    expect(button.querySelector("[data-create-work-count]")?.textContent).toBe(
      "1",
    );
    expect(button.getAttribute("aria-label")).toBe(
      "返回正在编辑的作品：1 项仍在上传",
    );
  });

  it("arms the morph only two frames after the boot is ready", async () => {
    const frames = frameQueue();
    document.documentElement.dataset.yoyiBoot = "pending";
    const { button, update } = mount();
    expect(button.hasAttribute("data-create-work-morph")).toBe(false);
    // A destination restored before the boot is ready swaps without motion.
    update({ glyph: "discussion" });
    expect(button.getAttribute("data-create-work-glyph")).toBe("discussion");
    expect(button.hasAttribute("data-create-work-morph")).toBe(false);
    expect(frames.size()).toBe(0);

    await act(async () => {
      document.documentElement.dataset.yoyiBoot = "ready";
      await Promise.resolve();
    });
    expect(frames.size()).toBe(1);
    frames.run();
    expect(button.hasAttribute("data-create-work-morph")).toBe(false);
    expect(frames.size()).toBe(1);
    frames.run();
    expect(button.getAttribute("data-create-work-morph")).toBe("ready");
    update({ glyph: "plus" });
    expect(button.getAttribute("data-create-work-morph")).toBe("ready");
    expect(frames.size()).toBe(0);
  });

  it("waits two frames after a mount once the boot is ready, and cancels them on unmount", () => {
    const frames = frameQueue();
    document.documentElement.dataset.yoyiBoot = "ready";
    const { button } = mount({ glyph: "discussion" });
    expect(button.hasAttribute("data-create-work-morph")).toBe(false);
    frames.run();
    expect(button.hasAttribute("data-create-work-morph")).toBe(false);
    frames.run();
    expect(button.getAttribute("data-create-work-morph")).toBe("ready");

    const second = mount();
    expect(frames.size()).toBe(1);
    act(() => second.root.unmount());
    roots.splice(roots.indexOf(second.root), 1);
    expect(frames.size()).toBe(0);
  });

  it("never arms without the boot marker", async () => {
    const frames = frameQueue();
    const { button } = mount({ glyph: "discussion" });
    await act(async () => {
      document.documentElement.dataset.yoyiBootStarted = "1";
      await Promise.resolve();
    });
    delete document.documentElement.dataset.yoyiBootStarted;
    expect(frames.size()).toBe(0);
    expect(button.hasAttribute("data-create-work-morph")).toBe(false);
  });
});

describe("the desktop 发布内容 dialog on Home's 时间轴 (#390 r2 D2)", () => {
  const timeline = () => createActiveHomeFeed("timeline");
  const cancel = () =>
    act(() => {
      document
        .querySelector("dialog")
        ?.dispatchEvent(new Event("cancel", { cancelable: true }));
    });
  const picker = () => document.querySelector("[data-test-entry-picker]");
  const pick = (label: string) => {
    const found = [
      ...document.querySelectorAll<HTMLButtonElement>(
        "[data-test-entry-picker] button",
      ),
    ].find((button) => button.textContent === label);
    if (found === undefined) throw new Error(`Missing ${label} in the picker`);
    act(() => found.click());
  };

  it("offers 作品 · 时间轴 · 草稿箱 on a PC and a wide tablet", () => {
    author.viewer = { id: OWNER };
    for (const platform of ["pc", "tablet"] as const) {
      shell.platform = platform;
      const { plus } = renderEntry(true, timeline());
      expect(plus.getAttribute("aria-label")).toBe("发布内容");
      expect(plus.getAttribute("data-create-work-glyph")).toBe("plus");
      act(() => plus.click());
      expect(document.querySelector("dialog h2")?.textContent).toBe("发布内容");
      expect(choices()).toEqual(["作品", "时间轴", "草稿箱"]);
      expect(choice("时间轴").getAttribute("aria-haspopup")).toBe("dialog");
      cancel();
      expect(document.querySelector("dialog")).toBeNull();
    }
    expect(shell.openEditor).not.toHaveBeenCalled();
  });

  it("keeps 专题文章 on 发现, 碑刻 and 书帖, on 用户, and without the store", () => {
    author.viewer = { id: OWNER };
    const cases: readonly (readonly [
      PrimaryDestination,
      ActiveHomeFeed | undefined,
    ])[] = [
      ["home", createActiveHomeFeed("discover")],
      ["home", createActiveHomeFeed("inscriptions")],
      ["home", createActiveHomeFeed("calligraphy")],
      ["user", timeline()],
      ["home", undefined],
    ];
    for (const [destination, feed] of cases) {
      shell.activeDestination = destination;
      const { plus } = renderEntry(true, feed);
      act(() => plus.click());
      expect(choices()).toEqual(["作品", "专题文章", "草稿箱"]);
      cancel();
    }
  });

  it("opens a new work with the entry chosen in 时间轴's picker", () => {
    author.viewer = { id: OWNER };
    const { plus } = renderEntry(true, timeline());
    act(() => plus.click());
    act(() => choice("时间轴").click());
    expect(document.querySelector("dialog")).toBeNull();
    // Nothing is chosen yet.
    expect(picker()?.getAttribute("data-test-entry-picker")).toBe("");
    expect(shell.openEditor).not.toHaveBeenCalled();
    pick("选永平碑");
    expect(picker()).toBeNull();
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "new", timelineEntryId: "row-yongping" },
      plus,
    );
  });

  it("opens nothing when the picker is cancelled or clears the entry", () => {
    author.viewer = { id: OWNER };
    for (const label of ["取消", "不关联词条"]) {
      const { plus } = renderEntry(true, timeline());
      act(() => plus.click());
      act(() => choice("时间轴").click());
      pick(label);
      expect(picker()).toBeNull();
      expect(document.querySelector("dialog")).toBeNull();
    }
    expect(shell.openEditor).not.toHaveBeenCalled();
  });

  it("follows the Home feed between openings", () => {
    author.viewer = { id: OWNER };
    const feed = timeline();
    const { plus } = renderEntry(true, feed);
    act(() => plus.click());
    expect(choices()).toEqual(["作品", "时间轴", "草稿箱"]);
    cancel();
    act(() => feed.set("discover"));
    act(() => plus.click());
    expect(choices()).toEqual(["作品", "专题文章", "草稿箱"]);
    cancel();
    act(() => feed.set("timeline"));
    act(() => plus.click());
    expect(choices()).toEqual(["作品", "时间轴", "草稿箱"]);
  });

  it("still opens the start screen on a phone on the 时间轴 tab", () => {
    author.viewer = { id: OWNER };
    shell.platform = "phone";
    const { plus } = renderEntry(true, timeline());
    act(() => plus.click());
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "new" },
      plus,
    );
    expect(document.querySelector("dialog")).toBeNull();
    expect(picker()).toBeNull();
  });

  it("sends a guest to sign-in and resumes a kept session, with no dialog or picker", () => {
    for (const platform of ["phone", "pc"] as const) {
      shell.platform = platform;
      const { plus } = renderEntry(true, timeline());
      act(() => plus.click());
      expect(shell.openProfile).toHaveBeenLastCalledWith(null, plus);
    }
    expect(shell.openEditor).not.toHaveBeenCalled();

    author.viewer = { id: OWNER };
    const target = { type: "work", id: `work-${"b".repeat(32)}` } as const;
    upload.current = {
      session: sessionView(target, { saveMode: "unsaved" }),
      autosave: null,
      uploads: snapshot([]),
    } satisfies UploadSessionDouble;
    for (const platform of ["phone", "pc"] as const) {
      shell.platform = platform;
      const { plus } = renderEntry(true, timeline());
      act(() => plus.click());
      expect(shell.openEditor).toHaveBeenLastCalledWith(target, plus);
    }
    expect(document.querySelector("dialog")).toBeNull();
    expect(picker()).toBeNull();
  });

  it("closes the picker when the account changes", () => {
    author.viewer = { id: OWNER };
    const { plus, rerenderEntry } = renderEntry(true, timeline());
    act(() => plus.click());
    act(() => choice("时间轴").click());
    expect(picker()).not.toBeNull();
    author.viewer = { id: `user-${"f".repeat(32)}` };
    rerenderEntry();
    expect(picker()).toBeNull();
    expect(shell.openEditor).not.toHaveBeenCalled();
  });
});
