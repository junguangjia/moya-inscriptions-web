// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { ProposeThreadCommand, ThreadSummary } from "@moya/contracts";
import type { Root } from "react-dom/client";

const state = vi.hoisted(() => ({
  viewer: { id: `user-${"1".repeat(32)}` } as { id: string } | null,
  notify: vi.fn<(text: string) => void>(),
}));
const propose = vi.hoisted(() =>
  vi.fn<(command: ProposeThreadCommand) => Promise<ThreadSummary>>(),
);
vi.mock("../authors/author-context", () => ({
  useAuthors: () => ({
    viewer: state.viewer,
    checking: false,
    sessionError: false,
    notify: state.notify,
  }),
}));
// The real text rule and error class; only the transport is replaced.
vi.mock("./thread-data", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./thread-data")>()),
  authorClient: {
    account: () => state.viewer?.id ?? null,
    accountEpoch: () => 1,
    threads: { propose },
  },
}));

import { AuthorRequestError } from "./thread-data";
import {
  THREAD_PROPOSAL_ABANDON_CONFIRM,
  ThreadProposalComposer,
} from "./thread-proposal-composer";
import {
  THREAD_PROPOSAL_UNKNOWN_NOTICE,
  useThreadProposal,
} from "./use-thread-proposal";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const thread = (title: string): ThreadSummary => ({
  id: `thread-${"3".repeat(32)}` as ThreadSummary["id"],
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

const onClose = vi.fn<() => void>();
const onCreated = vi.fn<(thread: ThreadSummary) => void>();
/** The dock's part (article-create-entry.tsx): it owns the proposal. */
const Dock = ({ open }: { open: boolean }) => {
  const proposal = useThreadProposal();
  return open ? (
    <ThreadProposalComposer
      proposal={proposal}
      onClose={onClose}
      onCreated={onCreated}
    />
  ) : null;
};

let root: Root | null = null;
const render = (open = true) => {
  const container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
  act(() => root!.render(<Dock open={open} />));
};
const setOpen = (open: boolean) =>
  act(() => root!.render(<Dock open={open} />));

const dialog = () =>
  document.querySelector<HTMLDialogElement>('dialog[aria-label="提出话题"]');
const field = (name: "title" | "description") => {
  const element = document.querySelector<
    HTMLInputElement | HTMLTextAreaElement
  >(`[data-thread-proposal-input="${name}"]`);
  if (element === null) throw new Error(`Missing ${name}`);
  return element;
};
const submit = () => {
  const element = document.querySelector<HTMLButtonElement>(
    "[data-thread-proposal-submit]",
  );
  if (element === null) throw new Error("Missing 发布");
  return element;
};
const abandonButton = () =>
  document.querySelector<HTMLButtonElement>("[data-thread-proposal-abandon]");
const backButton = () =>
  document.querySelector<HTMLButtonElement>('button[aria-label="返回"]')!;
const type = (name: "title" | "description", value: string) =>
  act(() => {
    const element = field(name);
    const prototype =
      element instanceof HTMLInputElement
        ? HTMLInputElement.prototype
        : HTMLTextAreaElement.prototype;
    Object.getOwnPropertyDescriptor(prototype, "value")!.set!.call(
      element,
      value,
    );
    element.dispatchEvent(new Event("input", { bubbles: true }));
  });
const click = async (element: HTMLElement) => {
  await act(async () => {
    element.click();
  });
};
const escape = () =>
  act(() => {
    dialog()!.dispatchEvent(new Event("cancel", { cancelable: true }));
  });
/**
 * Lets jsdom's history steps finish: a traversal answers with popstate a task
 * or two later, and a refused Back is undone by a forward step after it.
 */
const settleHistory = async () => {
  for (let step = 0; step < 6; step++)
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
};

/** A key press on 标题; true when nothing cancelled it. */
const pressEnter = (init: KeyboardEventInit = {}) =>
  field("title").dispatchEvent(
    new KeyboardEvent("keydown", {
      key: "Enter",
      bubbles: true,
      cancelable: true,
      ...init,
    }),
  );

beforeEach(() => {
  Object.defineProperty(HTMLDialogElement.prototype, "showModal", {
    configurable: true,
    // As a browser's dialog focusing steps do with no autofocus attribute:
    // the first focusable control, here the header's 返回, takes the focus.
    value: vi.fn(function (this: HTMLDialogElement) {
      this.open = true;
      this.querySelector<HTMLElement>(
        "button:not(:disabled), input, textarea",
      )?.focus();
    }),
  });
  Object.defineProperty(HTMLDialogElement.prototype, "close", {
    configurable: true,
    value: vi.fn(function (this: HTMLDialogElement) {
      this.open = false;
    }),
  });
  window.history.replaceState({ screen: "discussion" }, "", "/");
  state.viewer = { id: `user-${"1".repeat(32)}` };
  state.notify.mockReset();
  propose.mockReset();
  onClose.mockReset();
  onCreated.mockReset();
});
afterEach(async () => {
  if (root !== null) act(() => root!.unmount());
  root = null;
  await settleHistory();
  document.body.replaceChildren();
  vi.restoreAllMocks();
  window.history.replaceState({}, "", "/");
});

describe("ThreadProposalComposer", () => {
  it("asks for a 标题 and an optional 说明 and publishes once", async () => {
    render();
    expect(dialog()?.open).toBe(true);
    expect(dialog()!.querySelector("h2")?.textContent).toBe("提出话题");
    const labels = [...dialog()!.querySelectorAll("label")].map(
      (label) => label.textContent,
    );
    expect(labels).toEqual(["标题", "说明（可选）"]);
    expect(field("title").getAttribute("aria-required")).toBe("true");
    expect(field("description").tagName).toBe("TEXTAREA");
    expect(submit().textContent).toBe("发布");
    expect(submit().disabled).toBe(true);
    type("title", "  临《张猛龙碑》的起笔 ");
    type("description", "第一行\r\n第二行");
    expect(submit().disabled).toBe(false);
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    await click(submit());
    await click(submit());
    expect(propose).toHaveBeenCalledOnce();
    expect(propose.mock.calls[0]![0]).toMatchObject({
      title: "临《张猛龙碑》的起笔",
      description: "第一行\n第二行",
    });
    expect(submit().textContent).toBe("正在发布…");
    expect(submit().disabled).toBe(true);
    expect(field("title").readOnly).toBe(true);
    await act(async () => answer.resolve(thread("临《张猛龙碑》的起笔")));
    // onCreated waits until the dialog's own history step is gone.
    expect(onCreated).not.toHaveBeenCalled();
    await settleHistory();
    expect(onCreated).toHaveBeenCalledExactlyOnceWith(
      thread("临《张猛龙碑》的起笔"),
    );
    expect(onClose).not.toHaveBeenCalled();
    expect(window.history.state?.phase4Dialog).toBeUndefined();
  });

  it("ignores Escape, 返回 and browser Back while publishing", async () => {
    render();
    type("title", "临帖打卡");
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    await click(submit());
    const confirm = vi.spyOn(window, "confirm");
    escape();
    expect(backButton().disabled).toBe(true);
    await click(backButton());
    await act(async () => {
      window.history.back();
    });
    await settleHistory();
    expect(confirm).not.toHaveBeenCalled();
    expect(onClose).not.toHaveBeenCalled();
    expect(dialog()?.open).toBe(true);
    expect(window.history.state?.phase4Dialog).toBeDefined();
    await act(async () => answer.reject(new TypeError("Failed to fetch")));
  });

  it("locks the text after an unknown outcome and confirms the same request on retry", async () => {
    render();
    type("title", "临帖打卡");
    propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await click(submit());
    expect(field("title").readOnly).toBe(true);
    expect(field("description").readOnly).toBe(true);
    expect(submit().textContent).toBe("重试确认发布");
    expect(submit().disabled).toBe(false);
    expect(
      document.querySelector('[role="alert"][data-thread-proposal-notice]')
        ?.textContent,
    ).toBe(THREAD_PROPOSAL_UNKNOWN_NOTICE);
    // Not dismissible while retrying: only 放弃 drops the request.
    const confirm = vi.spyOn(window, "confirm");
    escape();
    expect(backButton().disabled).toBe(true);
    await settleHistory();
    expect(confirm).not.toHaveBeenCalled();
    expect(onClose).not.toHaveBeenCalled();
    expect(abandonButton()?.textContent).toBe("放弃");
    propose.mockResolvedValueOnce(thread("临帖打卡"));
    await click(submit());
    expect(propose).toHaveBeenCalledTimes(2);
    expect(propose.mock.calls[1]![0].requestId).toBe(
      propose.mock.calls[0]![0].requestId,
    );
    await settleHistory();
    expect(onCreated).toHaveBeenCalledOnce();
  });

  it("keeps an unconfirmed request when the composer closes and shows it again on reopening", async () => {
    render();
    type("title", "临帖打卡");
    type("description", "每天一张");
    propose.mockRejectedValueOnce(
      new AuthorRequestError(503, "暂时无法完成，请重试"),
    );
    await click(submit());
    expect(submit().textContent).toBe("重试确认发布");
    // The dock closes the composer from outside; the proposal stays with it.
    setOpen(false);
    await settleHistory();
    expect(dialog()).toBeNull();
    setOpen(true);
    expect(field("title").value).toBe("临帖打卡");
    expect(field("description").value).toBe("每天一张");
    expect(field("title").readOnly).toBe(true);
    expect(submit().textContent).toBe("重试确认发布");
    propose.mockResolvedValueOnce(thread("临帖打卡"));
    await click(submit());
    expect(propose).toHaveBeenCalledTimes(2);
    expect(propose.mock.calls[1]![0]).toEqual(propose.mock.calls[0]![0]);
  });

  it("asks before 放弃 drops an unconfirmed request, saying it may already be published", async () => {
    render();
    type("title", "临帖打卡");
    propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await click(submit());
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false);
    await click(abandonButton()!);
    expect(confirm).toHaveBeenCalledExactlyOnceWith(
      THREAD_PROPOSAL_ABANDON_CONFIRM,
    );
    expect(THREAD_PROPOSAL_ABANDON_CONFIRM).toContain("还未确认");
    expect(THREAD_PROPOSAL_ABANDON_CONFIRM).toContain("可能已经发布");
    await settleHistory();
    expect(onClose).not.toHaveBeenCalled();
    expect(submit().textContent).toBe("重试确认发布");
    confirm.mockReturnValueOnce(true);
    await click(abandonButton()!);
    await settleHistory();
    // Only the 放弃 confirm was asked, not the generic unsaved-text one.
    expect(confirm).toHaveBeenCalledTimes(2);
    expect(onClose).toHaveBeenCalledOnce();
    expect(onCreated).not.toHaveBeenCalled();
    setOpen(false);
    setOpen(true);
    expect(field("title").value).toBe("");
    expect(field("title").readOnly).toBe(false);
    expect(submit().textContent).toBe("发布");
    type("title", "临帖打卡");
    propose.mockResolvedValueOnce(thread("临帖打卡"));
    await click(submit());
    expect(propose.mock.calls[1]![0].requestId).not.toBe(
      propose.mock.calls[0]![0].requestId,
    );
  });

  it("asks before discarding typed text, and does not keep it", async () => {
    render();
    type("title", "临帖打卡");
    const confirm = vi.spyOn(window, "confirm").mockReturnValueOnce(false);
    escape();
    await settleHistory();
    expect(confirm).toHaveBeenCalledExactlyOnceWith(
      "更改尚未保存，放弃这些更改？",
    );
    expect(onClose).not.toHaveBeenCalled();
    expect(field("title").value).toBe("临帖打卡");
    confirm.mockReturnValueOnce(true);
    await click(backButton());
    await settleHistory();
    expect(onClose).toHaveBeenCalledOnce();
    setOpen(false);
    setOpen(true);
    expect(field("title").value).toBe("");
    expect(propose).not.toHaveBeenCalled();
  });

  it("closes without asking when nothing was typed", async () => {
    render();
    const confirm = vi.spyOn(window, "confirm");
    escape();
    await settleHistory();
    expect(confirm).not.toHaveBeenCalled();
    expect(onClose).toHaveBeenCalledOnce();
  });

  it("shows the counter from 80% and marks a field over its maximum invalid", () => {
    render();
    const counter = (name: "title" | "description") => {
      const id = field(name).getAttribute("aria-describedby")!.split(" ")[0]!;
      const element = document.getElementById(id)!;
      return {
        element,
        visible: element.querySelector<HTMLElement>('[aria-hidden="true"]')!,
      };
    };
    type("title", "字".repeat(95));
    expect(counter("title").visible.hidden).toBe(true);
    expect(counter("title").element.textContent).toContain(
      "已输入 95 字，最多 120 字",
    );
    type("title", "字".repeat(96));
    expect(counter("title").visible.hidden).toBe(false);
    expect(counter("title").visible.textContent).toBe("96/120");
    expect(field("title").getAttribute("aria-invalid")).toBeNull();
    type("title", "字".repeat(121));
    expect(counter("title").element.dataset.over).toBe("true");
    expect(field("title").getAttribute("aria-invalid")).toBe("true");
    const [, messageId] = field("title")
      .getAttribute("aria-describedby")!
      .split(" ");
    const message = document.getElementById(messageId!)!;
    expect(message.getAttribute("role")).toBe("alert");
    expect(message.textContent).toBe("标题最多 120 字");
    expect(submit().disabled).toBe(true);
    type("title", "话题");
    type("description", "说".repeat(1600));
    expect(counter("description").visible.hidden).toBe(false);
    expect(counter("description").visible.textContent).toBe("1600/2000");
    type("description", "说明\t缩进");
    expect(field("description").getAttribute("aria-invalid")).toBe("true");
    expect(submit().disabled).toBe(true);
  });

  it("puts the first focus on 标题, not on the dialog's 返回", () => {
    render();
    expect(HTMLDialogElement.prototype.showModal).toHaveBeenCalledOnce();
    expect(document.activeElement).toBe(field("title"));
    expect(field("title").hasAttribute("autofocus")).toBe(false);
  });

  it("puts the first focus on the locked 标题 when it reopens to retry", async () => {
    render();
    type("title", "临帖打卡");
    propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await click(submit());
    setOpen(false);
    await settleHistory();
    setOpen(true);
    expect(field("title").readOnly).toBe(true);
    expect(document.activeElement).toBe(field("title"));
  });

  it("leaves the Enter that commits an IME composition in 标题", async () => {
    render();
    type("title", "临帖PDF");
    act(() => field("title").focus());
    // Chrome and Firefox: the Enter arrives while the composition is open.
    let uncancelled = true;
    await act(async () => {
      uncancelled = pressEnter({ isComposing: true, keyCode: 229 });
    });
    expect(uncancelled).toBe(true);
    expect(document.activeElement).toBe(field("title"));
    // WebKit: the Enter arrives after compositionend, no longer composing.
    await act(async () => {
      uncancelled = pressEnter({ keyCode: 229 });
    });
    expect(uncancelled).toBe(false);
    expect(document.activeElement).toBe(field("title"));
    // The same, from a WebKit that does not report keyCode 229.
    await act(async () => {
      field("title").dispatchEvent(
        new CompositionEvent("compositionstart", { bubbles: true }),
      );
      field("title").dispatchEvent(
        new CompositionEvent("compositionend", { bubbles: true, data: "PDF" }),
      );
      uncancelled = pressEnter({ keyCode: 13 });
    });
    expect(uncancelled).toBe(false);
    expect(document.activeElement).toBe(field("title"));
    expect(propose).not.toHaveBeenCalled();
    // The guard lasts only the task of that compositionend.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    await act(async () => {
      uncancelled = pressEnter({ keyCode: 13 });
    });
    expect(uncancelled).toBe(false);
    expect(document.activeElement).toBe(field("description"));
    expect(propose).not.toHaveBeenCalled();
  });

  it("moves from 标题 to 说明 on Enter instead of publishing", async () => {
    render();
    type("title", "临帖打卡");
    await act(async () => {
      field("title").dispatchEvent(
        new KeyboardEvent("keydown", {
          key: "Enter",
          bubbles: true,
          cancelable: true,
        }),
      );
    });
    expect(document.activeElement).toBe(field("description"));
    expect(propose).not.toHaveBeenCalled();
  });

  it("shows a refusal and keeps the text editable for a new 发布", async () => {
    render();
    type("title", "临帖打卡");
    propose.mockRejectedValueOnce(
      new AuthorRequestError(
        422,
        "暂时无法完成，请重试",
        "thread_proposal_restricted",
      ),
    );
    await click(submit());
    expect(
      document.querySelector('[role="alert"][data-thread-proposal-notice]')
        ?.textContent,
    ).toBe("当前账号已被限制评论，暂时不能提出话题。");
    expect(field("title").readOnly).toBe(false);
    expect(field("title").value).toBe("临帖打卡");
    expect(submit().textContent).toBe("发布");
    expect(abandonButton()).toBeNull();
    expect(onClose).not.toHaveBeenCalled();
  });
});
