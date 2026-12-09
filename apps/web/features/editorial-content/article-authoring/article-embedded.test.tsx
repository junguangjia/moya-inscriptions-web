// @vitest-environment jsdom
import { act, useEffect } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { ReactNode, RefObject } from "react";
import type { Root } from "react-dom/client";
import type { ArticleEditorTarget } from "../../product-shell/product-history";
import { EmbeddedArticle } from "./article-embedded";
import {
  embeddedArticleBackEvent,
  embeddedArticlePath,
  replaceEmbeddedArticleTarget,
} from "./article-embedded-location";

const articleId = `article-${"1".repeat(32)}`;
const state = vi.hoisted(() => ({
  author: {
    viewer: { id: `user-${"1".repeat(32)}` },
    checking: false,
    sessionError: false,
  },
  create: vi.fn<() => Promise<string | null>>(),
  exitToApp: vi.fn(),
  leaveGuard: vi.fn<() => "allow" | "blocked">(),
}));
vi.mock("../../authors/author-context", () => ({
  AuthorProvider: ({ children }: { children: ReactNode }) => children,
  useAuthors: () => state.author,
}));
vi.mock("../../publishing/ui/editor/editor-layout", () => ({
  useEditorLayoutAtPlatform: () => "phone",
}));
vi.mock("../../publishing/ui/editor/editor-overlay", () => ({
  useVisualViewportFrame: () => undefined,
}));
vi.mock("./article-delegation", () => ({
  ArticleAgentConnections: () => null,
}));
vi.mock("./use-article-draft-creation", () => ({
  useArticleDraftCreation: () => ({
    create: state.create,
    creating: false,
    retrying: false,
    notice: null,
  }),
}));
vi.mock("./article-embedded-location", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./article-embedded-location")>()),
  exitToApp: state.exitToApp,
}));
vi.mock("./article-host", () => ({
  ArticleEditorSurface: ({
    target,
    controls,
  }: {
    target: ArticleEditorTarget;
    controls: {
      backButtonRef: RefObject<HTMLButtonElement | null>;
      close: () => void;
      registerLeaveGuard: (guard: () => "allow" | "blocked") => () => void;
    };
  }) => {
    useEffect(
      () =>
        target.type === "article-draft"
          ? controls.registerLeaveGuard(state.leaveGuard)
          : undefined,
      [target.type, controls.registerLeaveGuard],
    );
    return (
      <section data-test-target={target.type}>
        <button
          type="button"
          ref={controls.backButtonRef}
          onClick={controls.close}
        >
          返回
        </button>
      </section>
    );
  },
}));

let root: Root;
let container: HTMLDivElement;
const createButton = () =>
  Array.from(container.querySelectorAll("button")).find(
    (button) => button.textContent === "新建专题文章",
  );
const createDraft = async () => {
  const button = createButton();
  if (!button) throw new Error("Missing explicit create action");
  await act(async () => button.click());
};
const back = async () => {
  const event = new Event(embeddedArticleBackEvent, { cancelable: true });
  await act(async () => window.dispatchEvent(event));
  expect(event.defaultPrevented).toBe(true);
};

beforeEach(() => {
  vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
  state.create.mockReset();
  state.author.checking = false;
  state.author.sessionError = false;
  state.exitToApp.mockReset();
  state.leaveGuard.mockReset().mockReturnValue("allow");
  container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
});
afterEach(async () => {
  await act(async () => root.unmount());
  container.remove();
  window.history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
});

describe("embedded Article navigation", () => {
  it("creates only after an explicit click and keeps the confirmed draft out of the URL", async () => {
    window.history.replaceState(
      { nextMarker: true },
      "",
      `${embeddedArticlePath}?mode=new`,
    );
    state.create.mockImplementation(async () => {
      expect(location.pathname).toBe(embeddedArticlePath);
      expect(location.search).toBe("");
      return articleId;
    });
    await act(async () =>
      root.render(<EmbeddedArticle mode="new" platform="phone" />),
    );
    expect(state.create).not.toHaveBeenCalled();
    expect(location.search).toBe("?mode=new");
    await act(async () => root.unmount());
    root = createRoot(container);
    await act(async () =>
      root.render(<EmbeddedArticle mode="new" platform="phone" />),
    );
    expect(state.create).not.toHaveBeenCalled();
    await createDraft();
    expect(state.create).toHaveBeenCalledOnce();
    expect(window.history.state).toMatchObject({
      nextMarker: true,
      artvennArticleTarget: { type: "article-draft", id: articleId },
    });
    expect(location.href).not.toContain(articleId);
    expect(
      container.querySelector('[data-test-target="article-draft"]'),
    ).not.toBeNull();
    state.leaveGuard.mockReturnValueOnce("blocked");
    await back();
    expect(state.exitToApp).not.toHaveBeenCalled();
    await back();
    expect(state.exitToApp).toHaveBeenCalledOnce();
  });

  it("keeps creation disabled until the account is confirmed without automatically creating afterwards", async () => {
    state.author.checking = true;
    await act(async () =>
      root.render(<EmbeddedArticle mode="new" platform="phone" />),
    );
    expect(createButton()?.disabled).toBe(true);
    await act(async () => createButton()?.click());
    expect(state.create).not.toHaveBeenCalled();

    state.author.checking = false;
    state.author.sessionError = true;
    await act(async () =>
      root.render(<EmbeddedArticle mode="new" platform="phone" />),
    );
    expect(createButton()?.disabled).toBe(true);
    expect(state.create).not.toHaveBeenCalled();

    state.author.sessionError = false;
    state.create.mockResolvedValue(articleId);
    await act(async () =>
      root.render(<EmbeddedArticle mode="new" platform="phone" />),
    );
    expect(createButton()?.disabled).toBe(false);
    expect(state.create).not.toHaveBeenCalled();
    await createDraft();
    expect(state.create).toHaveBeenCalledOnce();
  });

  it("returns directly to the app if creation fails and the author goes back", async () => {
    state.create.mockResolvedValue(null);
    await act(async () =>
      root.render(<EmbeddedArticle mode="new" platform="phone" />),
    );
    expect(state.create).not.toHaveBeenCalled();
    await createDraft();
    expect(state.create).toHaveBeenCalledOnce();
    await back();
    expect(state.exitToApp).toHaveBeenCalledOnce();
  });

  it("reopens the same draft from private history state and sends Android Back to an open dialog first", async () => {
    replaceEmbeddedArticleTarget({ type: "article-draft", id: articleId });
    await act(async () =>
      root.render(<EmbeddedArticle mode="drafts" platform="phone" />),
    );
    expect(
      container.querySelector('[data-test-target="article-draft"]'),
    ).not.toBeNull();
    const dialog = document.createElement("dialog");
    dialog.setAttribute("open", "");
    const cancel = vi.fn(() => dialog.remove());
    dialog.addEventListener("cancel", cancel);
    container.append(dialog);
    await back();
    expect(cancel).toHaveBeenCalledOnce();
    expect(
      container.querySelector('[data-test-target="article-draft"]'),
    ).not.toBeNull();
    await back();
    expect(
      container.querySelector('[data-test-target="article-list"]'),
    ).not.toBeNull();
    expect(state.create).not.toHaveBeenCalled();
    expect(state.exitToApp).not.toHaveBeenCalled();
  });
});
