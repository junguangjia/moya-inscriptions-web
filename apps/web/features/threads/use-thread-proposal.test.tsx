// @vitest-environment jsdom
import { act, useEffect } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { ProposeThreadCommand, ThreadSummary } from "@moya/contracts";
import type { Root } from "react-dom/client";

const state = vi.hoisted(() => ({
  viewer: null as { id: string } | null,
  checking: false,
  sessionError: false,
  clientAccount: undefined as string | null | undefined,
  epoch: 1,
  notify: vi.fn<(text: string) => void>(),
}));
const propose = vi.hoisted(() =>
  vi.fn<(command: ProposeThreadCommand) => Promise<ThreadSummary>>(),
);
vi.mock("../authors/author-context", () => ({
  useAuthors: () => ({
    viewer: state.viewer,
    checking: state.checking,
    sessionError: state.sessionError,
    notify: state.notify,
  }),
}));
// The real text rule and error class; only the transport is replaced.
vi.mock("./thread-data", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./thread-data")>()),
  authorClient: {
    account: () =>
      state.clientAccount === undefined
        ? (state.viewer?.id ?? null)
        : state.clientAccount,
    accountEpoch: () => state.epoch,
    threads: { propose },
  },
}));

import { AuthorRequestError } from "./thread-data";
import { THREADS_CHANGED_EVENT } from "./thread-events";
import {
  THREAD_PROPOSAL_ACCOUNT_CHANGED_NOTICE,
  THREAD_PROPOSAL_ACCOUNT_NOTICE,
  THREAD_PROPOSAL_CONFLICT_NOTICE,
  THREAD_PROPOSAL_FAILED_NOTICE,
  THREAD_PROPOSAL_INACTIVE_NOTICE,
  THREAD_PROPOSAL_ORPHAN_NOTICE,
  THREAD_PROPOSAL_REFUSED_NOTICE,
  THREAD_PROPOSAL_UNKNOWN_NOTICE,
  useThreadProposal,
} from "./use-thread-proposal";

import type { ThreadProposal } from "./use-thread-proposal";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const OWNER = `user-${"1".repeat(32)}`;
const OTHER = `user-${"2".repeat(32)}`;
const UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/u;

const thread = (title = "临《张猛龙碑》的起笔"): ThreadSummary => ({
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

const probe: { current: ThreadProposal | null } = { current: null };
/** The dock's part: it owns the hook; `attached` stands in for a mounted composer. */
const Probe = ({ attached }: { attached: boolean }) => {
  const proposal = useThreadProposal();
  probe.current = proposal;
  const { attach } = proposal;
  useEffect(() => (attached ? attach() : undefined), [attach, attached]);
  return null;
};

let root: Root | null = null;
const render = (attached = true) => {
  const container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
  act(() => root!.render(<Probe attached={attached} />));
  return {
    rerender: (next = attached) =>
      act(() => root!.render(<Probe attached={next} />)),
    unmount: () => {
      act(() => root!.unmount());
      root = null;
    },
  };
};
const hook = () => {
  if (probe.current === null) throw new Error("Missing hook");
  return probe.current;
};
const type = (title: string, description = "") =>
  act(() => {
    hook().setTitle(title);
    hook().setDescription(description);
  });
/** Starts a submit and returns its result promise, inside act. */
const start = () => {
  let result!: Promise<ThreadSummary | null>;
  act(() => {
    result = hook().submit();
  });
  return result;
};
const settle = async <Value,>(promise: Promise<Value>) => {
  let value!: Value;
  await act(async () => {
    value = await promise;
  });
  return value;
};
const sent = (call: number) => propose.mock.calls[call]![0];

let changes = 0;
const countChange = () => {
  changes++;
};

beforeEach(() => {
  state.viewer = { id: OWNER };
  state.checking = false;
  state.sessionError = false;
  state.clientAccount = undefined;
  state.epoch = 1;
  state.notify.mockReset();
  propose.mockReset();
  changes = 0;
  window.addEventListener(THREADS_CHANGED_EVENT, countChange);
});
afterEach(() => {
  window.removeEventListener(THREADS_CHANGED_EVENT, countChange);
  if (root !== null) act(() => root!.unmount());
  root = null;
  probe.current = null;
  document.body.replaceChildren();
});

describe("useThreadProposal", () => {
  it("sends one command with a UUID requestId and the normalized text", async () => {
    propose.mockResolvedValue(thread());
    render();
    type("  临《张猛龙碑》的起笔  ", "  第一行\r\n第二行  ");
    expect(hook().dirty).toBe(true);
    const created = await settle(start());
    expect(created).toEqual(thread());
    expect(propose).toHaveBeenCalledOnce();
    expect(sent(0)).toEqual({
      requestId: expect.stringMatching(UUID),
      title: "临《张猛龙碑》的起笔",
      description: "第一行\n第二行",
    });
    // A confirmed Thread is announced once and the text is cleared.
    expect(changes).toBe(1);
    expect(hook()).toMatchObject({
      dirty: false,
      submitting: false,
      retrying: false,
      notice: null,
    });
    expect(hook().title.value).toBe("");
    expect(state.notify).not.toHaveBeenCalled();
    // An empty 说明 is not sent at all, and the next Thread is a new command.
    propose.mockResolvedValue(thread("第二个话题"));
    type("第二个话题");
    await settle(start());
    expect(sent(1)).toEqual({
      requestId: expect.stringMatching(UUID),
      title: "第二个话题",
    });
    expect(sent(1).requestId).not.toBe(sent(0).requestId);
  });

  it("refuses empty, over-long and unstorable text before sending, as the contract does", async () => {
    render();
    // An untouched empty 标题 says nothing until 发布 is tried.
    expect(hook().title).toMatchObject({
      message: null,
      valid: false,
      length: 0,
      maximum: 120,
    });
    expect(hook().description).toMatchObject({
      message: null,
      valid: true,
      maximum: 2000,
    });
    await settle(start());
    expect(hook().title.message).toBe("请填写标题");
    const cases: [string, string, "title" | "description", string][] = [
      ["   ", "", "title", "请填写标题"],
      // Joiners alone are not a title; trim() does not remove them.
      ["‍‌", "", "title", "请填写标题"],
      ["字".repeat(121), "", "title", "标题最多 120 字"],
      // 61 surrogate pairs are 122 UTF-16 units.
      ["😀".repeat(61), "", "title", "标题最多 120 字"],
      ["标题​", "", "title", "标题含有制表符或不可见字符，请删除后再发布"],
      ["‮标题", "", "title", "标题含有制表符或不可见字符，请删除后再发布"],
      ["标\t题", "", "title", "标题含有制表符或不可见字符，请删除后再发布"],
      ["话题", "说".repeat(2001), "description", "说明最多 2000 字"],
      [
        "话题",
        "第一行\t缩进",
        "description",
        "说明含有制表符或不可见字符，请删除后再发布",
      ],
      [
        "话题",
        "段落 段落",
        "description",
        "说明含有制表符或不可见字符，请删除后再发布",
      ],
      [
        "话题",
        "控制\u0085字符",
        "description",
        "说明含有制表符或不可见字符，请删除后再发布",
      ],
    ];
    for (const [title, description, field, message] of cases) {
      type(title, description);
      expect(hook()[field]).toMatchObject({ message, valid: false });
      await settle(start());
    }
    expect(propose).not.toHaveBeenCalled();
    // The counter unit is UTF-16 after normalization, as the contract counts.
    type(`  ${"😀".repeat(60)}  `, "第一行\r\n\r\n第二行");
    expect(hook().title).toMatchObject({
      length: 120,
      valid: true,
      message: null,
    });
    // CRLF counts as one LF: 3 + 2 + 3 units.
    expect(hook().description).toMatchObject({ length: 8, valid: true });
    // A 2000-unit 说明 with line breaks is still storable.
    type("话题", `${"说".repeat(999)}\r\n${"明".repeat(1000)}`);
    expect(hook().description).toMatchObject({ length: 2000, valid: true });
  });

  it("re-sends the same requestId after a network loss, a timeout or a 5xx, with the text locked", async () => {
    render();
    type("临帖打卡", "每天一张");
    propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await settle(start());
    expect(hook()).toMatchObject({
      retrying: true,
      submitting: false,
      notice: THREAD_PROPOSAL_UNKNOWN_NOTICE,
    });
    // The text is locked while the outcome is unknown.
    act(() => hook().setTitle("另一个标题"));
    expect(hook().title.value).toBe("临帖打卡");
    propose.mockRejectedValueOnce(
      new DOMException("The operation timed out.", "TimeoutError"),
    );
    await settle(start());
    propose.mockRejectedValueOnce(
      new AuthorRequestError(503, "暂时无法完成，请重试"),
    );
    await settle(start());
    expect(hook().retrying).toBe(true);
    propose.mockResolvedValueOnce(thread("临帖打卡"));
    await settle(start());
    expect(propose).toHaveBeenCalledTimes(4);
    expect(new Set(propose.mock.calls.map(([c]) => c.requestId)).size).toBe(1);
    expect(sent(3)).toEqual(sent(0));
    expect(hook()).toMatchObject({ retrying: false, notice: null });
  });

  it("drops the command after 401, 403, 404, 409 and 422 with a Chinese notice, keeping the text", async () => {
    render();
    type("临帖打卡");
    const cases: [AuthorRequestError, string][] = [
      [new AuthorRequestError(401, "请先登录"), THREAD_PROPOSAL_ACCOUNT_NOTICE],
      [
        new AuthorRequestError(403, "暂时无法完成，请重试"),
        THREAD_PROPOSAL_REFUSED_NOTICE,
      ],
      [
        new AuthorRequestError(404, "内容不可用或此列表未公开"),
        THREAD_PROPOSAL_INACTIVE_NOTICE,
      ],
      [
        new AuthorRequestError(
          409,
          "Request identity was already used for different content",
        ),
        THREAD_PROPOSAL_CONFLICT_NOTICE,
      ],
      [
        new AuthorRequestError(
          422,
          "暂时无法完成，请重试",
          "thread_text_invalid",
        ),
        "标题或说明含有无法保存的字符，请修改后再发布。",
      ],
      [
        new AuthorRequestError(
          422,
          "暂时无法完成，请重试",
          "thread_proposal_restricted",
        ),
        "当前账号已被限制评论，暂时不能提出话题。",
      ],
      [
        new AuthorRequestError(422, "暂时无法完成，请重试", null),
        THREAD_PROPOSAL_FAILED_NOTICE,
      ],
      [
        new AuthorRequestError(
          422,
          "暂时无法完成，请重试",
          "thread_daily_limit",
        ),
        THREAD_PROPOSAL_FAILED_NOTICE,
      ],
      [
        new AuthorRequestError(405, "暂时无法完成，请重试"),
        THREAD_PROPOSAL_FAILED_NOTICE,
      ],
    ];
    for (const [error, notice] of cases) {
      propose.mockRejectedValueOnce(error);
      await settle(start());
      expect(hook()).toMatchObject({ retrying: false, notice });
      expect(hook().notice).not.toMatch(/[A-Za-z]/u);
      expect(hook().title.value).toBe("临帖打卡");
    }
    // Every 发布 after a known refusal is a new command.
    expect(new Set(propose.mock.calls.map(([c]) => c.requestId)).size).toBe(
      cases.length,
    );
    // Editing clears the notice; the text is not locked after a refusal.
    act(() => hook().setTitle("临帖打卡（二）"));
    expect(hook()).toMatchObject({ notice: null });
    expect(hook().title.value).toBe("临帖打卡（二）");
  });

  it("reports an account change mid-request as unconfirmed and keeps the same command for the retry", async () => {
    render();
    type("临帖打卡");
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    const pending = start();
    expect(hook().submitting).toBe(true);
    // Another tab switched A → B → A: same viewer, new epoch.
    state.epoch = 2;
    answer.resolve(thread("临帖打卡"));
    expect(await settle(pending)).toBeNull();
    expect(hook()).toMatchObject({
      retrying: true,
      notice: THREAD_PROPOSAL_ACCOUNT_CHANGED_NOTICE,
    });
    expect(changes).toBe(0);
    // The request layer turns a moved epoch into a 401: still unconfirmed.
    propose.mockImplementationOnce(async () => {
      state.epoch = 3;
      throw new AuthorRequestError(401, "账户状态已变化，请重试读取");
    });
    await settle(start());
    expect(hook()).toMatchObject({
      retrying: true,
      notice: THREAD_PROPOSAL_ACCOUNT_CHANGED_NOTICE,
    });
    propose.mockResolvedValueOnce(thread("临帖打卡"));
    expect(await settle(start())).toEqual(thread("临帖打卡"));
    expect(sent(2).requestId).toBe(sent(0).requestId);
  });

  it("ignores a late answer after the viewer changes and clears the text", async () => {
    const view = render();
    type("临帖打卡");
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    const pending = start();
    state.viewer = { id: OTHER };
    view.rerender();
    expect(hook()).toMatchObject({
      submitting: false,
      retrying: false,
      notice: null,
      dirty: false,
    });
    answer.resolve(thread("临帖打卡"));
    expect(await settle(pending)).toBeNull();
    expect(hook()).toMatchObject({ retrying: false, notice: null });
    expect(changes).toBe(0);
    expect(state.notify).not.toHaveBeenCalled();
    // The next proposal belongs to the new account and is a new command.
    type("新账号的话题");
    propose.mockResolvedValueOnce(thread("新账号的话题"));
    await settle(start());
    expect(sent(1).requestId).not.toBe(sent(0).requestId);
  });

  it("refuses while the account is checked, after a failed check, without a viewer or on a mismatch", async () => {
    const view = render();
    type("临帖打卡");
    const refusals: (() => void)[] = [
      () => {
        state.checking = true;
      },
      () => {
        state.sessionError = true;
      },
      () => {
        state.clientAccount = OTHER;
      },
      () => {
        state.clientAccount = null;
      },
    ];
    for (const refuse of refusals) {
      state.checking = false;
      state.sessionError = false;
      state.clientAccount = undefined;
      refuse();
      view.rerender();
      await settle(start());
      expect(hook().notice).toBe(THREAD_PROPOSAL_ACCOUNT_NOTICE);
    }
    state.clientAccount = undefined;
    state.viewer = null;
    view.rerender();
    await settle(start());
    expect(hook().notice).toBe(THREAD_PROPOSAL_ACCOUNT_NOTICE);
    expect(propose).not.toHaveBeenCalled();
  });

  it("tells the author where the Thread is when it is confirmed after unmounting", async () => {
    const view = render();
    type("临帖打卡");
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    const pending = start();
    view.unmount();
    answer.resolve(thread("临帖打卡"));
    expect(await settle(pending)).toBeNull();
    expect(state.notify).toHaveBeenCalledExactlyOnceWith(
      THREAD_PROPOSAL_ORPHAN_NOTICE,
    );
    expect(changes).toBe(1);
  });

  it("tells the author where the Thread is when no composer is attached to open it", async () => {
    const view = render(true);
    type("临帖打卡");
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    const pending = start();
    // The composer went away while the dock (and the hook) stayed.
    view.rerender(false);
    answer.resolve(thread("临帖打卡"));
    expect(await settle(pending)).toBeNull();
    expect(state.notify).toHaveBeenCalledExactlyOnceWith(
      THREAD_PROPOSAL_ORPHAN_NOTICE,
    );
    expect(hook()).toMatchObject({ dirty: false, retrying: false });
  });

  it("gives a Thread only to the composer that sent it, else announces it once", async () => {
    // No Probe registration: each composer below registers itself.
    render(false);
    type("临帖打卡");
    let releaseSender!: () => void;
    act(() => {
      releaseSender = hook().attach();
    });
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    const pending = start();
    // The sender leaves (the dock entry remounts) and another composer is
    // attached before the answer comes.
    act(() => releaseSender());
    let releaseOther!: () => void;
    act(() => {
      releaseOther = hook().attach();
    });
    // A stale release does not detach the composer attached now.
    act(() => releaseSender());
    answer.resolve(thread("临帖打卡"));
    expect(await settle(pending)).toBeNull();
    expect(state.notify).toHaveBeenCalledExactlyOnceWith(
      THREAD_PROPOSAL_ORPHAN_NOTICE,
    );
    expect(hook()).toMatchObject({ dirty: false, submitting: false });

    // The composer attached now sends the next one and opens it.
    type("临帖第二天");
    propose.mockResolvedValueOnce(thread("临帖第二天"));
    expect(await settle(start())).toMatchObject({ title: "临帖第二天" });
    expect(state.notify).toHaveBeenCalledOnce();
    act(() => releaseOther());
  });

  it("discards the text and a pending command, but not while one is in flight", async () => {
    render();
    type("临帖打卡", "说明");
    propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await settle(start());
    expect(hook().retrying).toBe(true);
    const answer = deferred<ThreadSummary>();
    propose.mockReturnValueOnce(answer.promise);
    const pending = start();
    act(() => hook().discard());
    expect(hook()).toMatchObject({ submitting: true, dirty: true });
    answer.reject(new TypeError("Failed to fetch"));
    await settle(pending);
    expect(hook().retrying).toBe(true);
    act(() => hook().discard());
    expect(hook()).toMatchObject({
      dirty: false,
      retrying: false,
      notice: null,
    });
    // After 放弃 the same text is a new command.
    type("临帖打卡", "说明");
    propose.mockResolvedValueOnce(thread("临帖打卡"));
    await settle(start());
    expect(sent(2).requestId).not.toBe(sent(0).requestId);
  });
});
