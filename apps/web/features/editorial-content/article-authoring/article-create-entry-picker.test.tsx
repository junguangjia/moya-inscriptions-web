// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/*
 * The desktop 发布内容 dialog's 时间轴 on Home's 时间轴 tab (#390 r2 W13): the
 * entry picker opens in the timeline's sheet, mounted in the document body,
 * not inside the dock that holds the ＋. The rail styles every button inside
 * its tools (a hover fill), and the sheet's scrim is a full-screen button, so
 * a sheet left in the dock painted an opaque page over Home while it was
 * open. The choices themselves are covered by create-action.test.tsx.
 */

const { author, shell, progress, upload, account } = vi.hoisted(() => ({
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
}));
vi.mock("../../authors/author-context", () => ({ useAuthors: () => author }));
vi.mock("../../product-shell/product-shell", () => ({
  useProductShell: () => shell,
}));
vi.mock("../../publishing/publishing-provider", () => ({
  useGlobalUploadProgress: () => progress.current,
  useUploadSession: () => upload.current,
}));
vi.mock(
  "../../../lib/public-api/author-community-client",
  async (importOriginal) => ({
    ...(await importOriginal<
      typeof import("../../../lib/public-api/author-community-client")
    >()),
    authorClient: {
      account: () => author.viewer?.id ?? null,
      accountEpoch: () => account.epoch,
    },
  }),
);
/*
 * Shaped like the real sheet (timeline-detail.tsx): the timeline's root, a
 * modal dialog whose scrim is a full-screen button, and the picker's
 * choices; it closes as the sheet does, `onClose` first, then the choice.
 */
vi.mock("../../home/timeline/timeline-detail", () => ({
  TimelineEntryPickerSheet: ({
    onChoose,
    onClose,
    selectedId,
  }: {
    onChoose: (entry: unknown) => void;
    onClose: () => void;
    selectedId: string | null;
  }) => (
    <div data-test-sheet-host="" data-timeline-layout="wide">
      <dialog aria-label="关联词条" data-test-entry-picker={selectedId ?? ""}>
        <div data-timeline-entry-picker-sheet="">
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
          <button onClick={onClose} type="button">
            取消
          </button>
        </div>
        <button aria-label="关闭" data-test-scrim="" type="button" />
      </dialog>
    </div>
  ),
}));
vi.mock("../../threads/thread-proposal-composer", () => ({
  ThreadProposalComposer: () => <div data-test-thread-composer="" />,
}));

import {
  ActiveHomeFeedProvider,
  createActiveHomeFeed,
} from "../../home/active-home-feed";
import { PublishingEntryProvider } from "../../publishing/publishing-entry";
import { ArticleAvailability } from "./article-availability";
import { ArticleCreateEntry } from "./article-create-entry";

import type { Root } from "react-dom/client";
import type { PresentationPlatform } from "../../shell/device-platform";
import type { useGlobalUploadProgress } from "../../publishing/publishing-provider";
import type { PrimaryDestination } from "../../shell/primary-shell";

const OWNER = `user-${"a".repeat(32)}`;

/** No upload and no kept session: the ＋ starts something new. */
const idle: ReturnType<typeof useGlobalUploadProgress> = {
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

/**
 * The entry where the shell mounts it: inside the desktop rail's tools, as
 * the navigation's action. Returns the rail and the ＋.
 */
const renderInRail = (feed = createActiveHomeFeed("timeline")) => {
  const rail = document.createElement("aside");
  rail.setAttribute("data-desktop-navigation", "");
  const tools = document.createElement("div");
  tools.setAttribute("data-test-rail-tools", "");
  rail.append(tools);
  document.body.append(rail);
  const root = createRoot(tools);
  roots.push(root);
  const tree = () => (
    <ActiveHomeFeedProvider value={feed}>
      <PublishingEntryProvider>
        <ArticleAvailability enabled>
          <ArticleCreateEntry />
        </ArticleAvailability>
      </PublishingEntryProvider>
    </ActiveHomeFeedProvider>
  );
  act(() => root.render(tree()));
  const plus = tools.querySelector<HTMLButtonElement>(
    "[data-create-work-action]",
  );
  if (plus === null) throw new Error("Missing create action");
  return { rail, plus, rerender: () => act(() => root.render(tree())) };
};

const choice = (label: string) => {
  const found = [
    ...document.querySelectorAll<HTMLButtonElement>("dialog button"),
  ].find((button) => button.textContent === label);
  if (found === undefined) throw new Error(`Missing ${label}`);
  return found;
};
const picker = () =>
  document.querySelector<HTMLDialogElement>("[data-test-entry-picker]");
const openPicker = (plus: HTMLButtonElement) => {
  act(() => plus.click());
  expect(document.querySelector("dialog h2")?.textContent).toBe("发布内容");
  act(() => choice("时间轴").click());
};

beforeEach(() => {
  author.checking = false;
  author.viewer = { id: OWNER };
  shell.platform = "pc";
  shell.activeDestination = "home";
  shell.openEditor.mockReturnValue(true);
  progress.current = idle;
  upload.current = { session: null, autosave: null, uploads: null };
  account.epoch = 1;
});
afterEach(() => {
  for (const root of roots.splice(0)) act(() => root.unmount());
  document.body.replaceChildren();
  vi.clearAllMocks();
});

describe("the desktop 时间轴 entry picker's mounting (#390 r2 W13)", () => {
  it("opens in the document body, outside the rail that holds the ＋", () => {
    for (const platform of ["pc", "tablet"] as const) {
      shell.platform = platform;
      const { rail, plus } = renderInRail();
      expect(rail.contains(plus)).toBe(true);
      openPicker(plus);
      const dialog = picker()!;
      expect(dialog).not.toBe(null);
      // The dialog that offered 时间轴 is gone; only the sheet is open.
      expect(document.querySelectorAll("dialog")).toHaveLength(1);
      // Neither the sheet nor its full-screen scrim is inside the rail, so
      // the rail's button rules never reach them.
      expect(rail.contains(dialog)).toBe(false);
      expect(dialog.closest("[data-test-rail-tools]")).toBe(null);
      expect(rail.contains(dialog.querySelector("[data-test-scrim]"))).toBe(
        false,
      );
      // The sheet's host is the body's own child.
      expect(dialog.closest("[data-test-sheet-host]")!.parentElement).toBe(
        document.body,
      );
      for (const root of roots.splice(0)) act(() => root.unmount());
      document.body.replaceChildren();
    }
  });

  it("still opens the new work on the chosen entry from the ＋, and leaves nothing in the body", () => {
    const { plus } = renderInRail();
    openPicker(plus);
    act(() => choice("选永平碑").click());
    expect(picker()).toBe(null);
    expect(document.querySelector("[data-test-sheet-host]")).toBe(null);
    expect(shell.openEditor).toHaveBeenCalledExactlyOnceWith(
      { type: "new", timelineEntryId: "row-yongping" },
      plus,
    );
  });

  it("goes from the body on 取消, opening nothing", () => {
    const { plus } = renderInRail();
    openPicker(plus);
    act(() => choice("取消").click());
    expect(document.querySelector("[data-test-sheet-host]")).toBe(null);
    expect(document.querySelector("dialog")).toBe(null);
    expect(shell.openEditor).not.toHaveBeenCalled();
  });

  it("goes from the body when the account changes or the entry unmounts", () => {
    const first = renderInRail();
    openPicker(first.plus);
    expect(picker()).not.toBe(null);
    author.viewer = { id: `user-${"f".repeat(32)}` };
    first.rerender();
    expect(document.querySelector("[data-test-sheet-host]")).toBe(null);

    author.viewer = { id: OWNER };
    const second = renderInRail();
    openPicker(second.plus);
    expect(picker()).not.toBe(null);
    // A layout swap remounts the navigation's action: the sheet goes with it.
    act(() => roots.at(-1)!.unmount());
    roots.pop();
    expect(document.querySelector("[data-test-sheet-host]")).toBe(null);
    expect(shell.openEditor).not.toHaveBeenCalled();
  });
});
