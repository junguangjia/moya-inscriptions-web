// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import type { Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const { me, setAccount, profile, command, state } = vi.hoisted(() => ({
  me: vi.fn(),
  setAccount: vi.fn(),
  profile: vi.fn(),
  command: vi.fn(),
  state: vi.fn(),
}));
vi.mock("./author-data", () => {
  class AuthorRequestError extends Error {
    constructor(readonly status: number) {
      super(`status ${status}`);
    }
  }
  let account: string | null = null,
    epoch = 0;
  return {
    authorClient: {
      me,
      profile,
      command,
      state,
      setAccount: (id: string | null) => {
        setAccount(id);
        if (id !== account) epoch++;
        account = id;
      },
      accountEpoch: () => epoch,
    },
    AuthorRequestError,
  };
});
vi.mock("./local-library", () => ({
  readGuestFavorites: async () => [],
  pendingGuestBatch: async () => null,
  hasOtherGuestBatch: async () => false,
  contentKey: (target: { id: string }) => target.id,
  acknowledgeGuestBatch: vi.fn(),
  setGuestFavorite: vi.fn(),
}));

vi.mock("../analytics/client", () => ({ trackContentAction: vi.fn() }));
import { useContentActions } from "./content-actions";
import { AuthorProvider, useAuthors } from "./author-context";
import { AuthorRequestError } from "./author-data";
import { carrySessionNotice } from "./session-change";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

// account-switching-v1: synthetic accounts; no session or Backend.
const first = {
  id: `user-${"a".repeat(32)}`,
  handle: "synthetic-first",
  displayName: "甲",
};
const second = {
  id: `user-${"b".repeat(32)}`,
  handle: "synthetic-second",
  displayName: "乙",
};

let root: Root | null = null;
let node: HTMLDivElement;
beforeEach(() => {
  vi.clearAllMocks();
  profile.mockReturnValue(new Promise(() => undefined));
  window.sessionStorage.clear();
});
afterEach(async () => {
  await act(async () => root?.unmount());
  root = null;
  document.body.replaceChildren();
});
const render = async () => {
  node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
  await act(async () =>
    root!.render(
      <AuthorProvider signInHref="/login">
        <span />
      </AuthorProvider>,
    ),
  );
};
const storage = async () =>
  act(async () => {
    window.dispatchEvent(
      new StorageEvent("storage", { key: "yoyi-community-session-change" }),
    );
  });
const notice = () => node.querySelector(".phase4-feedback")?.textContent ?? "";

describe("AuthorProvider across tabs (account-switching-v1)", () => {
  it("says so when another tab made another account current", async () => {
    me.mockResolvedValue(first);
    await render();
    expect(setAccount).toHaveBeenLastCalledWith(first.id);
    expect(notice()).toBe("");
    me.mockResolvedValue(second);
    await storage();
    expect(setAccount).toHaveBeenLastCalledWith(second.id);
    expect(notice()).toContain("当前账户已在其他页面切换为「乙」");
  });

  it("stays quiet for a recheck of the same account and for a first sign-in", async () => {
    me.mockRejectedValue(new AuthorRequestError(401, "请先登录"));
    await render();
    expect(setAccount).toHaveBeenLastCalledWith(null);
    me.mockResolvedValue(first);
    await storage();
    expect(setAccount).toHaveBeenLastCalledWith(first.id);
    expect(notice()).toBe("");
    await storage();
    expect(notice()).toBe("");
  });

  const carried =
    "已退出当前账号；另有 1 个账号未能确认退出：「乙」。请到 设置 → 切换账号 再次退出。";

  it("shows the notice a partial 退出所有账号 left for the reload, once", async () => {
    window.sessionStorage.setItem("yoyi-community-session-notice", carried);
    me.mockRejectedValue(new AuthorRequestError(401, "请先登录"));
    await render();
    expect(setAccount).toHaveBeenLastCalledWith(null);
    expect(notice()).toContain(carried);
    // It is no merge retry.
    expect(node.querySelector(".phase4-feedback button")).toBeNull();
    expect(
      window.sessionStorage.getItem("yoyi-community-session-notice"),
    ).toBeNull();
    // A later recheck does not repeat it, and the next load does not see it.
    await act(async () => root!.unmount());
    await render();
    expect(notice()).toBe("");
  });

  it("keeps the carried notice when this load finds an account signed in", async () => {
    carrySessionNotice(carried);
    me.mockResolvedValue(first);
    await render();
    expect(setAccount).toHaveBeenLastCalledWith(first.id);
    expect(notice()).toContain(carried);
  });

  it("shows nothing when the previous page left no notice or storage is unavailable", async () => {
    me.mockRejectedValue(new AuthorRequestError(401, "请先登录"));
    const getItem = vi
      .spyOn(Storage.prototype, "getItem")
      .mockImplementation(() => {
        throw new DOMException("blocked", "SecurityError");
      });
    try {
      await render();
      expect(notice()).toBe("");
    } finally {
      getItem.mockRestore();
    }
  });
});

it("scopes likes and favorites to their own collections without starting profile revalidation", async () => {
  me.mockResolvedValue(first);
  command.mockResolvedValue({ saved: true });
  let context!: ReturnType<typeof useAuthors>;
  const Probe = () => {
    context = useAuthors();
    return null;
  };
  node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
  await act(async () =>
    root!.render(
      <AuthorProvider signInHref="/login">
        <Probe />
      </AuthorProvider>,
    ),
  );
  const revision = context.revision;
  const reads = profile.mock.calls.length;
  const target = { type: "work", id: `work-${"1".repeat(32)}` } as const;
  await act(async () => {
    await context.like(target, true);
  });
  expect(context.collectionRevisions).toEqual({ likes: 1, favorites: 0 });
  await act(async () => {
    await context.favorite(target, true);
  });
  expect(context.collectionRevisions).toEqual({ likes: 1, favorites: 1 });
  expect(context.revision).toBe(revision);
  expect(profile).toHaveBeenCalledTimes(reads);

  const pages = context.listRevision;
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  expect(context.revision).toBeGreaterThan(revision);
  expect(context.listRevision).toBe(pages);
  await act(async () => {
    await context.refresh();
  });
  expect(context.listRevision).toBeGreaterThan(pages);
});

it("keeps listRevision and the own profile read on a passive same-reader check", async () => {
  me.mockResolvedValue(first);
  profile.mockResolvedValue({ id: first.id, avatar: null });
  let context!: ReturnType<typeof useAuthors>;
  const Probe = () => {
    context = useAuthors();
    return null;
  };
  node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
  await act(async () =>
    root!.render(
      <AuthorProvider signInHref="/login">
        <Probe />
      </AuthorProvider>,
    ),
  );
  expect(profile).toHaveBeenCalledTimes(1);
  const { revision, listRevision, viewer } = context;
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  await storage();
  expect(me).toHaveBeenCalledTimes(3);
  expect(context.checking).toBe(false);
  // Other readers (drafts, threads, comments, content state) still refresh.
  expect(context.revision).toBeGreaterThan(revision);
  expect(context.listRevision).toBe(listRevision);
  expect(context.viewer).toBe(viewer);
  expect(profile).toHaveBeenCalledTimes(1);
  // A list mutation bumps listRevision and reads the own profile again.
  await act(async () => context.mutate());
  expect(context.listRevision).toBeGreaterThan(listRevision);
  expect(profile).toHaveBeenCalledTimes(2);
  expect(profile).toHaveBeenLastCalledWith(
    first.id,
    undefined,
    context.profileRevision,
  );
});

it("reads only the own profile again after a follow, without invalidating lists", async () => {
  me.mockResolvedValue(first);
  profile.mockResolvedValue({ id: first.id, avatar: null });
  let context!: ReturnType<typeof useAuthors>;
  const Probe = () => {
    context = useAuthors();
    return null;
  };
  node = document.createElement("div");
  document.body.append(node);
  root = createRoot(node);
  await act(async () =>
    root!.render(
      <AuthorProvider signInHref="/login">
        <Probe />
      </AuthorProvider>,
    ),
  );
  expect(profile).toHaveBeenCalledTimes(1);
  const { revision, listRevision, profileRevision } = context;
  await act(async () => context.refreshOwnProfile());
  expect(context.revision).toBe(revision);
  expect(context.listRevision).toBe(listRevision);
  expect(context.profileRevision).toBeGreaterThan(profileRevision);
  expect(profile).toHaveBeenCalledTimes(2);
  // The same key 我 passes, so both share one request.
  expect(profile).toHaveBeenLastCalledWith(
    first.id,
    undefined,
    context.profileRevision,
  );
});

it.each([
  ["like", "before", first],
  ["like", "after", first],
  ["favorite", "before", first],
  ["favorite", "after", first],
  ["like", "before", second],
  ["favorite", "after", second],
] as const)(
  "handles a saved %s arriving %s a passive check for %o",
  async (action, order, reader) => {
    me.mockResolvedValue(first);
    const target = { type: "work", id: "work-one" } as const;
    const other = { type: "work", id: "work-two" } as const;
    const empty = {
      liked: false,
      favorite: false,
      likeCount: 0,
      favoriteCount: 0,
      commentCount: 0,
    };
    state.mockResolvedValue(empty);
    let context!: ReturnType<typeof useAuthors>;
    let row!: ReturnType<typeof useContentActions>, copy!: typeof row;
    const Probe = () => {
      context = useAuthors();
      row = useContentActions(target, "甲");
      copy = useContentActions(target, "甲");
      useContentActions(other, "乙");
      return null;
    };
    node = document.createElement("div");
    document.body.append(node);
    root = createRoot(node);
    await act(async () =>
      root!.render(
        <AuthorProvider signInHref="/login">
          <Probe />
        </AuthorProvider>,
      ),
    );
    const pages = context.listRevision;
    state.mockClear();
    let save!: () => void, check!: (value: typeof first) => void;
    command.mockReturnValueOnce(
      new Promise<void>((resolve) => {
        save = resolve;
      }),
    );
    me.mockReturnValueOnce(
      new Promise<typeof first>((resolve) => {
        check = resolve;
      }),
    );
    let result!: Promise<boolean> | void;
    await act(async () => {
      result = row.execute(action, {
        kind: target.type,
        id: target.id,
        title: "甲",
      });
    });
    expect(command).toHaveBeenCalledOnce();
    await storage();
    expect(context.checking).toBe(true);
    const updated =
      action === "like"
        ? { liked: true, likeCount: 8 }
        : { favorite: true, favoriteCount: 4 };
    if (reader === first) state.mockResolvedValue({ ...empty, ...updated });
    if (order === "before") await act(async () => save());
    expect(state).not.toHaveBeenCalled();
    await act(async () => check(reader));
    if (order === "after") await act(async () => save());
    expect(await result).toBe(reader === first);
    if (reader === second) {
      expect(context.collectionRevisions).toEqual({ likes: 0, favorites: 0 });
      expect(row.state).toMatchObject({ ...empty, known: true });
      expect(copy.state).toMatchObject({ ...empty, known: true });
      return;
    }
    expect(context.listRevision).toBe(pages);
    expect(
      context.collectionRevisions[action === "like" ? "likes" : "favorites"],
    ).toBe(1);
    expect(row.state).toMatchObject(updated);
    expect(copy.state).toMatchObject(updated);
    expect(state).toHaveBeenCalledExactlyOnceWith(target);
  },
);
