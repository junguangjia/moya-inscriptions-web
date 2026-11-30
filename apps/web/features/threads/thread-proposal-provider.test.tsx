// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { ProposeThreadCommand, ThreadSummary } from "@moya/contracts";
import type { ReactNode } from "react";
import type { Root } from "react-dom/client";

const state = vi.hoisted(() => ({
  viewer: null as { id: string } | null,
  epoch: 1,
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
    accountEpoch: () => state.epoch,
    threads: { propose },
  },
}));

import {
  ThreadProposalProvider,
  useThreadProposalState,
} from "./thread-proposal-provider";
import { THREAD_PROPOSAL_UNKNOWN_NOTICE } from "./use-thread-proposal";

import type { ThreadProposal } from "./use-thread-proposal";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const OWNER = `user-${"1".repeat(32)}`;
const OTHER = `user-${"2".repeat(32)}`;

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

/** What each reader saw on its last render. */
const seen = new Map<string, ThreadProposal | null>();
const Reader = ({ name }: { readonly name: string }) => {
  seen.set(name, useThreadProposalState());
  return <span data-reader={name} />;
};
const read = (name: string) => {
  const proposal = seen.get(name);
  if (proposal === undefined || proposal === null)
    throw new Error(`Missing proposal for ${name}`);
  return proposal;
};

let root: Root | null = null;
const render = (node: ReactNode) => {
  if (root === null) {
    const container = document.createElement("div");
    document.body.append(container);
    root = createRoot(container);
  }
  act(() => root!.render(node));
};

beforeEach(() => {
  state.viewer = { id: OWNER };
  state.epoch = 1;
  seen.clear();
});
afterEach(() => {
  if (root !== null) act(() => root!.unmount());
  root = null;
  document.body.replaceChildren();
  vi.clearAllMocks();
});

describe("ThreadProposalProvider", () => {
  it("is absent outside a provider", () => {
    render(<Reader name="alone" />);
    expect(seen.get("alone")).toBeNull();
  });

  it("renders its children and gives every reader the one proposal", () => {
    render(
      <ThreadProposalProvider>
        <Reader name="rail" />
        <Reader name="dock" />
      </ThreadProposalProvider>,
    );
    expect(document.querySelectorAll("[data-reader]")).toHaveLength(2);
    expect(read("rail").title.value).toBe("");
    act(() => read("rail").setTitle("临帖"));
    expect(read("dock").title.value).toBe("临帖");
    expect(read("dock").dirty).toBe(true);
  });

  it("keeps an unconfirmed proposal, its locked text and its request when the reader remounts", async () => {
    render(
      <ThreadProposalProvider>
        <Reader key="rail" name="rail" />
      </ThreadProposalProvider>,
    );
    act(() => read("rail").setTitle("临帖"));
    propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await act(async () => {
      await read("rail").submit();
    });
    expect(read("rail").retrying).toBe(true);

    // The reader leaves and another mounts in its place (the PC rail becomes
    // the phone dock).
    render(
      <ThreadProposalProvider>
        <Reader key="dock" name="dock" />
      </ThreadProposalProvider>,
    );
    const dock = read("dock");
    expect(dock.retrying).toBe(true);
    expect(dock.title.value).toBe("临帖");
    expect(dock.notice).toBe(THREAD_PROPOSAL_UNKNOWN_NOTICE);
    // Locked: typing does nothing while the outcome is unknown.
    act(() => dock.setTitle("别的标题"));
    expect(read("dock").title.value).toBe("临帖");

    propose.mockResolvedValueOnce(thread("临帖"));
    const attached = read("dock").attach();
    let result: ThreadSummary | null = null;
    await act(async () => {
      result = await read("dock").submit();
    });
    attached();
    const [first, second] = propose.mock.calls.map(
      ([command]) => command.requestId,
    );
    expect(second).toBe(first);
    expect(result).toMatchObject({ title: "临帖" });
    expect(read("dock").retrying).toBe(false);
    expect(read("dock").title.value).toBe("");
  });

  it("drops the proposal on an account change", async () => {
    const tree = () => (
      <ThreadProposalProvider>
        <Reader name="dock" />
      </ThreadProposalProvider>
    );
    render(tree());
    act(() => read("dock").setTitle("临帖"));
    propose.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await act(async () => {
      await read("dock").submit();
    });
    expect(read("dock").retrying).toBe(true);

    state.viewer = { id: OTHER };
    render(tree());
    expect(read("dock").retrying).toBe(false);
    expect(read("dock").title.value).toBe("");
    expect(read("dock").notice).toBeNull();
  });
});
