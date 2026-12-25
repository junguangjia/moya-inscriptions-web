// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Root } from "react-dom/client";
import type { ContentIdentity, ContentState } from "@moya/contracts";

const { author, state, enterAuth, analytics } = vi.hoisted(() => ({
  analytics: vi.fn(),
  enterAuth: vi.fn(),
  author: {
    viewer: { id: "viewer" } as { id: string } | null,
    checking: false,
    revision: 0,
    listRevision: 0,
    guestFavorites: [] as ContentIdentity[],
    notify: vi.fn(),
    favorite: vi.fn(),
    like: vi.fn(),
    signInHref: "/sign-in",
  },
  state: vi.fn(),
}));
vi.mock("./author-context", () => ({
  useAuthors: () => author,
  contentKey: (target: ContentIdentity) => `${target.type}:${target.id}`,
  shareContent: vi.fn(async () => "shared"),
}));
vi.mock("./author-data", () => ({ authorClient: { state } }));
vi.mock("../auth/auth-return", () => ({ useAuthEntry: () => enterAuth }));
vi.mock("../analytics/client", () => ({ trackContentAction: analytics }));
import { ContentActions, useContentActions } from "./content-actions";
import { DetailInteractionsContext } from "../detail/detail-interactions";
(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;
let root: Root;
let container: HTMLDivElement;
const target = { type: "catalog", id: "catalog-test" } as const;
const snapshot = (change: Partial<ContentState> = {}): ContentState => ({
  favorite: false,
  liked: false,
  favoriteCount: 0,
  likeCount: 0,
  commentCount: 0,
  ...change,
});
const mount = async () => {
  container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
  await act(async () =>
    root.render(<ContentActions target={target} title="测试" />),
  );
};
const button = (label: string) =>
  container.querySelector<HTMLButtonElement>(`[aria-label="${label}"]`)!;
const count = (action: string) =>
  container.querySelector(`[data-detail-reaction-count="${action}"]`)
    ?.textContent;
beforeEach(() => {
  vi.clearAllMocks();
  author.viewer = { id: "viewer" };
  author.guestFavorites = [];
  state.mockResolvedValue(snapshot());
  author.favorite.mockResolvedValue(true);
  author.like.mockResolvedValue(true);
});
afterEach(() => {
  act(() => root?.unmount());
  document.body.replaceChildren();
});

describe("Detail reaction totals", () => {
  it("hides zero totals and renders exact server totals beside the symbols", async () => {
    state.mockResolvedValue(snapshot({ favoriteCount: 12, likeCount: 1234 }));
    await mount();
    expect(count("favorite")).toBe("12");
    expect(count("like")).toBe("1234");
    expect(button("分享").querySelector("svg")).not.toBeNull();
  });
  it("updates a successful toggle then confirms the actual aggregate, and hides zero again", async () => {
    await mount();
    expect(count("favorite")).toBeUndefined();
    state.mockResolvedValue(snapshot({ favorite: true, favoriteCount: 2 }));
    await act(async () => button("收藏").click());
    expect(count("favorite")).toBe("2");
    expect(button("收藏").getAttribute("aria-pressed")).toBe("true");
    expect(analytics).toHaveBeenCalledExactlyOnceWith("favorite", target);
    state.mockResolvedValue(snapshot());
    await act(async () => button("收藏").click());
    expect(count("favorite")).toBeUndefined();
    expect(analytics).toHaveBeenCalledOnce();
  });
  it("never invents a total for a failed toggle or an unavailable read-back", async () => {
    await mount();
    author.like.mockResolvedValueOnce(false);
    await act(async () => button("喜欢").click());
    expect(count("like")).toBeUndefined();
    expect(analytics).not.toHaveBeenCalled();
    state.mockRejectedValue(new Error("offline"));
    await act(async () => button("喜欢").click());
    expect(count("like")).toBeUndefined();
    expect(button("喜欢").getAttribute("aria-pressed")).toBe("true");
  });
  it("loads aggregate counts for guests while local favorites do not inflate server totals", async () => {
    author.viewer = null;
    state.mockResolvedValue(snapshot({ favoriteCount: 4, likeCount: 6 }));
    await mount();
    expect(count("favorite")).toBe("4");
    expect(count("like")).toBe("6");
    await act(async () => button("收藏").click());
    expect(count("favorite")).toBe("4");
    expect(button("收藏").getAttribute("aria-pressed")).toBe("true");
  });
});

describe("calligraphy Detail actions", () => {
  const mountCalligraphy = async () => {
    const onComment = vi.fn();
    let doubleTap: (() => void) | undefined;
    const registerLike = vi.fn((like: () => void) => {
      doubleTap = like;
      return () => {
        doubleTap = undefined;
      };
    });
    container = document.createElement("div");
    document.body.append(container);
    root = createRoot(container);
    await act(async () =>
      root.render(
        <DetailInteractionsContext.Provider value={{ onComment, registerLike }}>
          <ContentActions target={target} title="测试" />
        </DetailInteractionsContext.Provider>,
      ),
    );
    return { onComment, doubleTap: () => doubleTap?.() };
  };

  it("uses the same guest sign-in entry for the like button and image double tap", async () => {
    author.viewer = null;
    const controls = await mountCalligraphy();
    await act(async () => button("喜欢").click());
    expect(enterAuth).toHaveBeenCalledWith("/sign-in");
    enterAuth.mockClear();
    act(() => controls.doubleTap());
    expect(enterAuth).toHaveBeenCalledWith("/sign-in");
    expect(author.like).not.toHaveBeenCalled();
    act(() => button("评论").click());
    expect(controls.onComment).toHaveBeenCalledTimes(1);
  });

  it("shares one controller with double tap and never un-likes an already liked work", async () => {
    const controls = await mountCalligraphy();
    expect(state).toHaveBeenCalledTimes(1);
    state.mockResolvedValue(snapshot({ liked: true, likeCount: 1 }));
    await act(async () => controls.doubleTap());
    expect(author.like).toHaveBeenCalledWith(target, true);
    expect(button("喜欢").getAttribute("aria-pressed")).toBe("true");
    await act(async () => controls.doubleTap());
    expect(author.like).toHaveBeenCalledTimes(1);
  });
});

describe("useContentActions like helpers", () => {
  type Actions = ReturnType<typeof useContentActions>;
  let hook: Actions;
  // A distinct target keeps the module-level comment-count bus apart from the view tests.
  const hookTarget = { type: "catalog", id: "catalog-hook" } as const;
  const Probe = () => {
    hook = useContentActions(hookTarget, "测试");
    return null;
  };
  const mountHook = async () => {
    container = document.createElement("div");
    document.body.append(container);
    root = createRoot(container);
    await act(async () => root.render(<Probe />));
  };
  const deferred = <T,>() => {
    let resolve!: (value: T) => void;
    const promise = new Promise<T>((res) => {
      resolve = res;
    });
    return { promise, resolve };
  };
  beforeEach(() => {
    author.checking = false;
  });
  afterEach(() => {
    author.checking = false;
  });

  it("ensureLiked likes an unliked item once with an explicit true", async () => {
    await mountHook();
    expect(hook.state.liked).toBe(false);
    state.mockResolvedValue(snapshot({ liked: true, likeCount: 1 }));
    let result: boolean | undefined;
    await act(async () => {
      result = await hook.ensureLiked();
    });
    expect(result).toBe(true);
    expect(author.like).toHaveBeenCalledTimes(1);
    expect(author.like).toHaveBeenCalledWith(hookTarget, true);
    expect(author.favorite).not.toHaveBeenCalled();
    expect(hook.state.liked).toBe(true);
    expect(hook.environment.likeCount).toBe(1);

    // A second double tap on the now-liked item sends nothing.
    await act(async () => {
      result = await hook.ensureLiked();
    });
    expect(result).toBe(true);
    expect(author.like).toHaveBeenCalledTimes(1);
  });

  it("ensureLiked never un-likes a liked item and sends nothing", async () => {
    state.mockResolvedValue(snapshot({ liked: true, likeCount: 5 }));
    await mountHook();
    expect(hook.state.liked).toBe(true);
    const reads = state.mock.calls.length;
    let result: boolean | undefined;
    await act(async () => {
      result = await hook.ensureLiked();
    });
    expect(result).toBe(true);
    expect(author.like).not.toHaveBeenCalled();
    expect(state.mock.calls.length).toBe(reads);
    expect(hook.state.liked).toBe(true);
    expect(hook.busy).toBe(false);
  });

  it("ensureLiked for a guest ends at the sign-in notice without a read-back", async () => {
    author.viewer = null;
    // Mirrors the author context's guest guard in `like` (author-context.tsx).
    author.like.mockImplementation(async () => {
      author.notify("登录后可以喜欢内容");
      return false;
    });
    await mountHook();
    expect(hook.canLike).toBe(false);
    let result: boolean | undefined;
    await act(async () => {
      result = await hook.ensureLiked();
    });
    expect(result).toBe(false);
    expect(author.like).toHaveBeenCalledTimes(1);
    expect(author.like).toHaveBeenCalledWith(hookTarget, true);
    expect(author.notify).toHaveBeenCalledWith("登录后可以喜欢内容");
    // A guest without guest counts reads no state, before or after the attempt.
    expect(state).not.toHaveBeenCalled();
    expect(hook.state.liked).toBe(false);
  });

  it("canLike is false for a guest even with a known state", async () => {
    author.viewer = null;
    await mountHook();
    expect(hook.state.known).toBe(true);
    expect(hook.canLike).toBe(false);
  });

  it("canLike waits for the signed-in state to be known", async () => {
    const pending = deferred<ContentState>();
    state.mockReturnValueOnce(pending.promise);
    await mountHook();
    expect(hook.state.known).toBe(false);
    expect(hook.canLike).toBe(false);
    expect(hook.environment.ready).toBe(false);
    await act(async () => pending.resolve(snapshot()));
    expect(hook.state.known).toBe(true);
    expect(hook.canLike).toBe(true);
    expect(hook.environment.ready).toBe(true);
  });

  it("canLike is false while the session is still being checked", async () => {
    author.checking = true;
    await mountHook();
    expect(hook.canLike).toBe(false);
    expect(state).not.toHaveBeenCalled();
  });

  it("canLike is false while a like is in flight", async () => {
    await mountHook();
    expect(hook.canLike).toBe(true);
    const saving = deferred<boolean>();
    author.like.mockReturnValueOnce(saving.promise);
    let done: Promise<boolean> | undefined;
    await act(async () => {
      done = hook.ensureLiked();
    });
    expect(hook.busy).toBe(true);
    expect(hook.canLike).toBe(false);
    expect(hook.environment.ready).toBe(false);
    await act(async () => {
      saving.resolve(true);
      await done;
    });
    expect(hook.busy).toBe(false);
    expect(hook.canLike).toBe(true);
  });

  it("exposes the state's aggregates, including the comment total, on the environment", async () => {
    state.mockResolvedValue(
      snapshot({ commentCount: 7, likeCount: 3, favoriteCount: 2 }),
    );
    await mountHook();
    expect(hook.state.commentCount).toBe(7);
    expect(hook.environment.commentCount).toBe(7);
    expect(hook.environment.likeCount).toBe(3);
    expect(hook.environment.favoriteCount).toBe(2);
    expect(hook.environment.ready).toBe(true);
  });
});

// WC-1: a passive same-reader focus check bumps revision (with a checking
// toggle) but not listRevision; a feed row must not read its state again.
describe("Content state reads across session checks", () => {
  const rowTarget = { type: "work", id: "work-row-revision" } as const;
  const Probe = ({ surface }: { surface: "row" | "detail" }) => {
    useContentActions(rowTarget, "合成作品", surface);
    return null;
  };
  const render = (surface: "row" | "detail") =>
    act(async () => root.render(<Probe surface={surface} />));
  const passiveCheck = async (surface: "row" | "detail") => {
    author.checking = true;
    await render(surface);
    author.checking = false;
    author.revision++;
    await render(surface);
  };
  beforeEach(() => {
    container = document.createElement("div");
    document.body.append(container);
    root = createRoot(container);
  });
  afterEach(() => {
    author.checking = false;
  });

  it("keeps a feed row's state through a passive check and reads it again for a list change", async () => {
    await render("row");
    expect(state).toHaveBeenCalledOnce();
    await passiveCheck("row");
    expect(state).toHaveBeenCalledOnce();
    author.listRevision++;
    await render("row");
    expect(state).toHaveBeenCalledTimes(2);
  });

  it("still refreshes a Detail's state on a new revision", async () => {
    await render("detail");
    expect(state).toHaveBeenCalledOnce();
    author.checking = true;
    await render("detail");
    author.checking = false;
    await render("detail");
    // A checking toggle alone is no new answer to wait for.
    expect(state).toHaveBeenCalledOnce();
    await passiveCheck("detail");
    expect(state).toHaveBeenCalledTimes(2);
  });

  it("reads a row once more when a passive check drops its like confirmation", async () => {
    let actions!: ReturnType<typeof useContentActions>;
    const Row = () => {
      actions = useContentActions(rowTarget, "合成作品", "row");
      return null;
    };
    const draw = () => act(async () => root.render(<Row />));
    state.mockResolvedValue(snapshot({ likeCount: 3 }));
    await draw();
    expect(actions.state.likeCount).toBe(3);
    // The read-back after the like is held while a passive check runs.
    let answer!: (value: ContentState) => void;
    state.mockReturnValueOnce(
      new Promise<ContentState>((resolve) => {
        answer = resolve;
      }),
    );
    let liking!: Promise<boolean>;
    await act(async () => {
      liking = actions.ensureLiked();
    });
    expect(state).toHaveBeenCalledTimes(2);
    author.checking = true;
    await draw();
    author.checking = false;
    await draw();
    state.mockResolvedValue(snapshot({ liked: true, likeCount: 4 }));
    await act(async () => {
      answer(snapshot({ liked: true, likeCount: 4 }));
      await liking;
    });
    // The dropped confirmation is made up by one read after the action.
    expect(state).toHaveBeenCalledTimes(3);
    expect(actions.state.liked).toBe(true);
    expect(actions.state.likeCount).toBe(4);
  });

  it("reads a row again after an interrupted read", async () => {
    state.mockReturnValueOnce(new Promise(() => undefined));
    await render("row");
    await passiveCheck("row");
    expect(state).toHaveBeenCalledTimes(2);
  });
});

describe("Hidden quick actions", () => {
  const work = { type: "work", id: "menu-work" } as const;
  const other = { type: "work", id: "another-work" } as const;
  type Actions = ReturnType<typeof useContentActions>;
  let menu: Actions;
  let visible: Actions;
  let unrelated: Actions;
  const Probe = ({ showRows = false }: { showRows?: boolean }) => {
    menu = useContentActions(work, "合成作品", "menu");
    visible = useContentActions(work, "合成作品", showRows ? "row" : "menu");
    unrelated = useContentActions(other, "另一作品", showRows ? "row" : "menu");
    return null;
  };
  const render = async (showRows = false) => {
    container = document.createElement("div");
    document.body.append(container);
    root = createRoot(container);
    await act(async () => root.render(<Probe showRows={showRows} />));
  };

  it("reads one intended target and requires a new confirmation each opening", async () => {
    await render();
    expect(state).not.toHaveBeenCalled();
    expect(menu.environment.ready).toBe(false);
    state.mockResolvedValueOnce(snapshot({ liked: true }));
    await act(async () => {
      menu.environment.onIntent?.();
    });
    expect(state).toHaveBeenCalledExactlyOnceWith(work);
    expect(menu.state.liked).toBe(true);
    expect(menu.environment.ready).toBe(true);
    state.mockRejectedValueOnce(Error("offline"));
    await act(async () => {
      menu.environment.onIntent?.();
    });
    expect(menu.environment.ready).toBe(false);
    await act(async () => {
      await menu.ensureLiked();
    });
    expect(author.like).not.toHaveBeenCalled();
  });

  it("confirms a toggle once and updates only mounted copies of its target", async () => {
    await render(true);
    expect(state).toHaveBeenCalledTimes(2);
    state.mockResolvedValueOnce(snapshot({ liked: true, likeCount: 17 }));
    await act(async () => {
      await visible.ensureLiked();
    });
    expect(state).toHaveBeenCalledTimes(3);
    expect(state).toHaveBeenLastCalledWith(work);
    expect(menu.state.likeCount).toBe(17);
    expect(visible.state.likeCount).toBe(17);
    expect(unrelated.state.likeCount).toBe(0);
  });

  it.each([401, 403, 404, 410])(
    "withdraws the entire target after a %s confirmation, leaving other cards intact",
    async (status) => {
      state.mockResolvedValue(
        snapshot({ favorite: true, favoriteCount: 3, commentCount: 11 }),
      );
      await render(true);
      state.mockRejectedValueOnce({ status });
      await act(async () => {
        await visible.ensureLiked();
      });
      for (const item of [menu, visible]) {
        expect(item.state.known).toBe(false);
        expect(item.state.commentCount).toBeNull();
        expect(item.state.favoriteCount).toBeNull();
        expect(item.environment.ready).toBe(false);
      }
      expect(unrelated.state.known).toBe(true);
      expect(unrelated.state.favoriteCount).toBe(3);
      expect(unrelated.state.commentCount).toBe(11);
    },
  );

  it("does not open another menu during an action or let a previous confirmation undo a newer menu refusal", async () => {
    await render(true);
    let release!: (value: ContentState) => void;
    state.mockReturnValueOnce(
      new Promise((resolve) => {
        release = resolve;
      }),
    );
    let saving!: Promise<boolean>;
    await act(async () => {
      saving = visible.ensureLiked();
    });
    expect(visible.busy).toBe(true);
    state.mockRejectedValueOnce({ status: 403 });
    await act(async () => {
      menu.environment.onIntent?.();
    });
    await act(async () => {
      release(snapshot({ liked: true, likeCount: 8 }));
      await saving;
    });
    expect(menu.environment.ready).toBe(false);
    expect(visible.environment.ready).toBe(false);
    expect(menu.state.likeCount).toBeNull();
  });

  it("keeps a more recent intent response when a previous write confirmation arrives late", async () => {
    await render(true);
    let release!: (value: ContentState) => void;
    state.mockReturnValueOnce(
      new Promise((resolve) => {
        release = resolve;
      }),
    );
    let saving!: Promise<boolean>;
    await act(async () => {
      saving = visible.ensureLiked();
    });
    state.mockResolvedValueOnce(snapshot({ liked: false, likeCount: 9 }));
    await act(async () => {
      menu.environment.onIntent?.();
    });
    await act(async () => {
      release(snapshot({ liked: true, likeCount: 8 }));
      await saving;
    });
    expect(menu.state.liked).toBe(false);
    expect(menu.state.likeCount).toBe(9);
  });

  it("declines an opening during a pending toggle, then requires a fresh intent read", async () => {
    await render();
    await act(async () => {
      menu.environment.onIntent?.();
    });
    let release!: (value: boolean) => void;
    author.like.mockReturnValueOnce(
      new Promise((resolve) => {
        release = resolve;
      }),
    );
    let saving!: Promise<boolean>;
    await act(async () => {
      saving = menu.ensureLiked();
    });
    expect(menu.environment.onIntent?.()).toBe(false);
    expect(state).toHaveBeenCalledTimes(1);
    await act(async () => {
      release(true);
      await saving;
    });
    await act(async () => {
      menu.environment.onIntent?.();
    });
    expect(state).toHaveBeenCalledTimes(3);
  });

  it("keeps guest favorites local and does not look up hidden counters", async () => {
    author.viewer = null;
    author.guestFavorites = [work];
    await render();
    await act(async () => {
      menu.environment.onIntent?.();
    });
    expect(menu.environment.ready).toBe(true);
    expect(menu.state.favorite).toBe(true);
    expect(state).not.toHaveBeenCalled();
  });

  it("drops an intent response after a reader change", async () => {
    await render();
    let release!: (value: ContentState) => void;
    state.mockReturnValueOnce(
      new Promise((resolve) => {
        release = resolve;
      }),
    );
    await act(async () => {
      menu.environment.onIntent?.();
    });
    author.viewer = { id: "other-reader" };
    await act(async () => root.render(<Probe />));
    await act(async () => release(snapshot({ liked: true })));
    expect(menu.environment.ready).toBe(false);
    expect(menu.state.liked).toBe(false);
    expect(state).toHaveBeenCalledTimes(1);
  });
});
