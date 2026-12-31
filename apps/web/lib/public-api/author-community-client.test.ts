import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  authorClient,
  authorRequest,
  PRODUCT_ACCESS_REFUSED_EVENT,
} from "./author-community-client";

afterEach(() => {
  authorClient.setAccount(null);
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("shared private author transport", () => {
  it("retires document reads on navigation and permits reads after BFCache restoration", async () => {
    const document = new EventTarget();
    vi.stubGlobal("window", document);
    const fetch = vi.fn(
      (_url: string, options: RequestInit) =>
        new Promise<Response>((_resolve, reject) => {
          options.signal!.addEventListener("abort", () =>
            reject(options.signal!.reason),
          );
        }),
    );
    vi.stubGlobal("fetch", fetch);
    const pending = authorRequest("threads", { parse: (value) => value });
    document.dispatchEvent(new Event("pagehide"));
    await expect(pending).rejects.toMatchObject({ name: "AbortError" });
    await expect(
      authorRequest("threads", { parse: (value) => value }),
    ).rejects.toMatchObject({ name: "AbortError" });
    expect(fetch).toHaveBeenCalledTimes(1);
    document.dispatchEvent(new Event("pageshow"));
    fetch.mockResolvedValue(new Response('{"items":[]}', { status: 200 }));
    await expect(
      authorRequest("threads", { parse: (value) => value }),
    ).resolves.toEqual({ items: [] });
    expect(fetch.mock.calls[1]![1].signal!.aborted).toBe(false);
  });

  it("reads live from a back/forward-cache document as soon as it is visible again, before pageshow", async () => {
    const owner = new EventTarget();
    const visibility = {
      visibilityState: "visible" as DocumentVisibilityState,
    };
    vi.stubGlobal("window", owner);
    vi.stubGlobal("document", visibility);
    const fetch = vi.fn(
      (_url: string, options: RequestInit) =>
        new Promise<Response>((_resolve, reject) => {
          options.signal!.addEventListener("abort", () =>
            reject(options.signal!.reason),
          );
        }),
    );
    vi.stubGlobal("fetch", fetch);
    const pending = authorRequest("access", { parse: (value) => value });
    // Entering the back/forward cache: hidden, then a persisted pagehide.
    visibility.visibilityState = "hidden";
    owner.dispatchEvent(
      Object.assign(new Event("pagehide"), { persisted: true }),
    );
    await expect(pending).rejects.toMatchObject({ name: "AbortError" });
    await expect(
      authorRequest("access", { parse: (value) => value }),
    ).rejects.toMatchObject({ name: "AbortError" });
    expect(fetch).toHaveBeenCalledTimes(1);
    // Restored: the document is visible again before any pageshow listener
    // runs, and an earlier listener (the access watcher) reads at once.
    visibility.visibilityState = "visible";
    fetch.mockResolvedValue(
      new Response('{"mode":"closed_beta","access":"sign_in_required"}', {
        status: 200,
      }),
    );
    await expect(
      authorRequest("access", { parse: (value) => value }),
    ).resolves.toEqual({ mode: "closed_beta", access: "sign_in_required" });
    expect(fetch.mock.calls[1]![1].signal!.aborted).toBe(false);
  });

  it("never reads again from an unloaded document, even if it still reports visible", async () => {
    const owner = new EventTarget();
    vi.stubGlobal("window", owner);
    vi.stubGlobal("document", { visibilityState: "visible" });
    const fetch = vi.fn(
      (_url: string, options: RequestInit) =>
        new Promise<Response>((_resolve, reject) => {
          options.signal!.addEventListener("abort", () =>
            reject(options.signal!.reason),
          );
        }),
    );
    vi.stubGlobal("fetch", fetch);
    const pending = authorRequest("threads", { parse: (value) => value });
    owner.dispatchEvent(
      Object.assign(new Event("pagehide"), { persisted: false }),
    );
    await expect(pending).rejects.toMatchObject({ name: "AbortError" });
    await expect(
      authorRequest("threads", { parse: (value) => value }),
    ).rejects.toMatchObject({ name: "AbortError" });
    expect(fetch).toHaveBeenCalledTimes(1);
  });

  it("keeps commands active and does not retire reads merely on focus loss", async () => {
    authorClient.setAccount("synthetic-owner");
    const document = new EventTarget();
    vi.stubGlobal("window", document);
    let readSignal!: AbortSignal;
    let writeSignal!: AbortSignal;
    let complete!: (response: Response) => void;
    vi.stubGlobal(
      "fetch",
      vi.fn((_url: string, options: RequestInit) => {
        if (options.method === "GET") {
          readSignal = options.signal!;
          return new Promise<Response>((_resolve, reject) =>
            readSignal.addEventListener("abort", () =>
              reject(readSignal.reason),
            ),
          );
        }
        writeSignal = options.signal!;
        return new Promise<Response>((resolve) => {
          complete = resolve;
        });
      }),
    );
    const read = authorRequest("threads", { parse: (value) => value });
    const write = authorRequest(
      "command",
      { parse: (value) => value },
      { method: "POST", body: {} },
    );
    document.dispatchEvent(new Event("blur"));
    expect(readSignal.aborted).toBe(false);
    expect(writeSignal.aborted).toBe(false);
    document.dispatchEvent(new Event("pagehide"));
    await expect(read).rejects.toMatchObject({ name: "AbortError" });
    expect(writeSignal.aborted).toBe(false);
    complete(new Response('{"accepted":true}', { status: 200 }));
    await expect(write).resolves.toEqual({ accepted: true });
  });

  it("handles a successful empty revocation response without JSON parsing", async () => {
    authorClient.setAccount("synthetic-owner");
    const response = new Response(null, { status: 204 });
    const json = vi.spyOn(response, "json");
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(response));
    await expect(
      authorRequest(
        "article-authoring/connections/synthetic",
        {
          parse: (value) => {
            if (value !== null) throw new Error("Expected empty response");
            return null;
          },
        },
        { method: "DELETE" },
      ),
    ).resolves.toBeNull();
    expect(json).not.toHaveBeenCalled();
  });

  it("rejects an old private read if A to B to A occurs while its body is parsing", async () => {
    authorClient.setAccount("synthetic-owner-a");
    let releaseBody!: (value: unknown) => void;
    let started!: () => void;
    const body = new Promise<unknown>((resolve) => {
      releaseBody = resolve;
    });
    const bodyStarted = new Promise<void>((resolve) => {
      started = resolve;
    });
    const response = new Response("{}", { status: 200 });
    vi.spyOn(response, "json").mockImplementation(() => {
      started();
      return body;
    });
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(response));
    const pending = authorRequest(
      "article-authoring/connections",
      { parse: (value) => value },
      { accountScoped: true },
    );
    await bodyStarted;
    authorClient.setAccount("synthetic-owner-b");
    authorClient.setAccount("synthetic-owner-a");
    releaseBody({ items: [] });
    await expect(pending).rejects.toMatchObject({ status: 401 });
  });

  it("reads this session's product access through the existing relay", async () => {
    const fetchMock = vi
      .fn()
      .mockResolvedValue(
        Response.json({ mode: "closed_beta", access: "restricted" }),
      );
    vi.stubGlobal("fetch", fetchMock);
    await expect(authorClient.access()).resolves.toBe("restricted");
    expect(fetchMock.mock.calls[0]![0]).toBe("/api/community/access");
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(Response.json({ access: "granted" })),
    );
    await expect(authorClient.access()).rejects.toThrow();
  });

  it("announces a 403 so the page can ask the Backend again, and only a 403", async () => {
    const dispatched = vi.fn();
    vi.stubGlobal("dispatchEvent", dispatched);
    for (const status of [401, 404, 500]) {
      vi.stubGlobal(
        "fetch",
        vi.fn().mockResolvedValue(new Response(null, { status })),
      );
      await expect(authorClient.me()).rejects.toMatchObject({ status });
    }
    expect(dispatched).not.toHaveBeenCalled();
    vi.stubGlobal(
      "fetch",
      vi.fn().mockResolvedValue(new Response(null, { status: 403 })),
    );
    await expect(authorClient.me()).rejects.toMatchObject({ status: 403 });
    expect(dispatched).toHaveBeenCalledOnce();
    expect((dispatched.mock.calls[0]![0] as Event).type).toBe(
      PRODUCT_ACCESS_REFUSED_EVENT,
    );
  });
});

describe("shared private author transport without AbortSignal.any", () => {
  // Chromium 111-115, Firefox 121-123 and Safari 16.4-17.3 lack it
  // (docs/development/browser-support.md).
  beforeEach(() => {
    vi.spyOn(AbortSignal, "any").mockImplementation(() => {
      throw new TypeError("AbortSignal.any is not a function");
    });
  });
  const hangingFetch = () =>
    vi.fn(
      (_url: string, options: RequestInit) =>
        new Promise<Response>((_resolve, reject) => {
          options.signal!.addEventListener("abort", () =>
            reject(options.signal!.reason),
          );
        }),
    );

  it("still sends reads and commands with their headers", async () => {
    authorClient.setAccount("synthetic-owner");
    vi.stubGlobal("window", new EventTarget());
    const fetch = vi.fn(async () => Response.json({ ok: true }));
    vi.stubGlobal("fetch", fetch);
    const caller = new AbortController();
    await expect(
      authorRequest(
        "threads",
        { parse: (value) => value },
        { signal: caller.signal },
      ),
    ).resolves.toEqual({ ok: true });
    await expect(
      authorRequest(
        "command",
        { parse: (value) => value },
        { method: "POST", body: { kind: "synthetic" } },
      ),
    ).resolves.toEqual({ ok: true });
    const calls = fetch.mock.calls as unknown as [string, RequestInit][];
    for (const [, init] of calls)
      expect(new Headers(init.headers).get("x-yoyi-comment-images")).toBe("1");
    expect(calls.map(([url]) => url)).toEqual([
      "/api/community/threads",
      "/api/community/command",
    ]);
    expect(calls[0]![1]).toMatchObject({
      method: "GET",
      cache: "no-store",
      credentials: "same-origin",
      redirect: "error",
      headers: { accept: "application/json" },
    });
    expect(calls[1]![1]).toMatchObject({
      method: "POST",
      headers: {
        "x-author-account": "synthetic-owner",
        "content-type": "application/json",
      },
      body: '{"kind":"synthetic"}',
    });
    for (const [, init] of calls) expect(init.signal!.aborted).toBe(false);
    // A finished request is no longer linked to the caller's signal.
    caller.abort();
    expect(calls[0]![1].signal!.aborted).toBe(false);
  });

  it("releases the caller's signal after a refused or failed read", async () => {
    vi.stubGlobal("window", new EventTarget());
    const fetch = vi.fn<typeof globalThis.fetch>();
    vi.stubGlobal("fetch", fetch);
    const caller = new AbortController();
    fetch.mockResolvedValueOnce(new Response(null, { status: 409 }));
    await expect(
      authorRequest(
        "threads",
        { parse: (value) => value },
        { signal: caller.signal },
      ),
    ).rejects.toMatchObject({ status: 409 });
    fetch.mockRejectedValueOnce(new TypeError("Failed to fetch"));
    await expect(
      authorRequest(
        "threads",
        { parse: (value) => value },
        { signal: caller.signal },
      ),
    ).rejects.toThrow(TypeError);
    expect(fetch).toHaveBeenCalledTimes(2);
    caller.abort();
    for (const [, init] of fetch.mock.calls)
      expect(init!.signal!.aborted).toBe(false);
  });

  it("rethrows a caller's own abort as is", async () => {
    vi.stubGlobal("window", new EventTarget());
    vi.stubGlobal("fetch", hangingFetch());
    const caller = new AbortController();
    const pending = authorRequest(
      "threads",
      { parse: (value) => value },
      { signal: caller.signal },
    );
    const reason = new DOMException("Synthetic departure", "AbortError");
    caller.abort(reason);
    await expect(pending).rejects.toBe(reason);
  });

  it("still ends a request with the 15-second timeout", async () => {
    vi.stubGlobal("window", new EventTarget());
    vi.stubGlobal("fetch", hangingFetch());
    const expiry = new AbortController();
    const timeout = vi
      .spyOn(AbortSignal, "timeout")
      .mockReturnValue(expiry.signal);
    const pending = authorRequest(
      "threads",
      { parse: (value) => value },
      { signal: new AbortController().signal },
    );
    expiry.abort(new DOMException("The operation timed out.", "TimeoutError"));
    await expect(pending).rejects.toMatchObject({ name: "TimeoutError" });
    expect(timeout).toHaveBeenCalledWith(15000);
  });

  it("retires reads on pagehide without retiring commands", async () => {
    authorClient.setAccount("synthetic-owner");
    const owner = new EventTarget();
    vi.stubGlobal("window", owner);
    let writeSignal!: AbortSignal;
    let complete!: (response: Response) => void;
    const fetch = vi.fn((_url: string, options: RequestInit) => {
      if (options.method === "GET")
        return new Promise<Response>((_resolve, reject) =>
          options.signal!.addEventListener("abort", () =>
            reject(options.signal!.reason),
          ),
        );
      writeSignal = options.signal!;
      return new Promise<Response>((resolve) => {
        complete = resolve;
      });
    });
    vi.stubGlobal("fetch", fetch);
    const read = authorRequest("threads", { parse: (value) => value });
    const write = authorRequest(
      "command",
      { parse: (value) => value },
      { method: "POST", body: {} },
    );
    owner.dispatchEvent(new Event("pagehide"));
    await expect(read).rejects.toMatchObject({ name: "AbortError" });
    await expect(
      authorRequest("threads", { parse: (value) => value }),
    ).rejects.toMatchObject({ name: "AbortError" });
    expect(fetch).toHaveBeenCalledTimes(2);
    expect(writeSignal.aborted).toBe(false);
    complete(Response.json({ accepted: true }));
    await expect(write).resolves.toEqual({ accepted: true });
    owner.dispatchEvent(
      Object.assign(new Event("pageshow"), { persisted: true }),
    );
    fetch.mockResolvedValueOnce(Response.json({ items: [] }));
    await expect(
      authorRequest("threads", { parse: (value) => value }),
    ).resolves.toEqual({ items: [] });
  });

  it("rejects an old read if A to B to A occurs while its body is parsing", async () => {
    authorClient.setAccount("synthetic-owner-a");
    let releaseBody!: (value: unknown) => void;
    let started!: () => void;
    const body = new Promise<unknown>((resolve) => {
      releaseBody = resolve;
    });
    const bodyStarted = new Promise<void>((resolve) => {
      started = resolve;
    });
    const response = new Response("{}", { status: 200 });
    vi.spyOn(response, "json").mockImplementation(() => {
      started();
      return body;
    });
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue(response));
    const pending = authorRequest(
      "article-authoring/connections",
      { parse: (value) => value },
      { accountScoped: true, signal: new AbortController().signal },
    );
    await bodyStarted;
    authorClient.setAccount("synthetic-owner-b");
    authorClient.setAccount("synthetic-owner-a");
    releaseBody({ items: [] });
    await expect(pending).rejects.toMatchObject({ status: 401 });
  });
});

// account-switching-v1: direct-message reads are bound to the confirmed account.
describe("direct-message reads", () => {
  it("name the confirmed account and are not sent before one is confirmed", async () => {
    vi.stubGlobal("window", new EventTarget());
    const fetch = vi.fn(async (url: string) =>
      Response.json(
        url.endsWith("/unread")
          ? { unreadConversations: 0 }
          : { items: [], nextCursor: null },
      ),
    );
    vi.stubGlobal("fetch", fetch);
    await expect(authorClient.messages.unread()).rejects.toMatchObject({
      status: 401,
    });
    expect(fetch).not.toHaveBeenCalled();
    const account = `user-${"a".repeat(32)}`;
    authorClient.setAccount(account);
    await authorClient.messages.unread();
    await authorClient.messages.list();
    const calls = fetch.mock.calls as unknown as [string, RequestInit][];
    expect(calls.map(([url]) => url)).toEqual([
      "/api/community/messages/unread",
      "/api/community/messages?pageSize=20",
    ]);
    for (const [, init] of calls)
      expect(init.headers).toMatchObject({ "x-author-account": account });
  });
});

// timeline-posts-v1: the viewer's reads of the posts on timeline rows.
describe("timeline post reads", () => {
  const answering = (body: unknown) => {
    vi.stubGlobal("window", new EventTarget());
    const fetch = vi.fn(async () => Response.json(body));
    vi.stubGlobal("fetch", fetch);
    return fetch as unknown as ReturnType<typeof vi.fn> & {
      mock: { calls: [string, RequestInit][] };
    };
  };

  it("reads the counts privately and parses them strictly", async () => {
    const fetch = answering({ counts: { "row-yongping": 3 } });
    await expect(authorClient.timelinePostCounts()).resolves.toEqual({
      counts: { "row-yongping": 3 },
    });
    expect(fetch.mock.calls[0]![0]).toBe("/api/community/timeline/post-counts");
    expect(fetch.mock.calls[0]![1]).toMatchObject({
      method: "GET",
      cache: "no-store",
      credentials: "same-origin",
    });
    // A count of zero is never sent, and nothing beyond the counts is read.
    answering({ counts: { "row-yongping": 0 } });
    await expect(authorClient.timelinePostCounts()).rejects.toThrow();
    answering({ counts: {}, total: 1 });
    await expect(authorClient.timelinePostCounts()).rejects.toThrow();
  });

  it("pages an entry's posts as a Works page", async () => {
    const fetch = answering({ items: [], total: 0, page: 2, pageSize: 18 });
    await expect(
      authorClient.timelinePosts("row-yongping", { page: 2, pageSize: 18 }),
    ).resolves.toEqual({ items: [], total: 0, page: 2, pageSize: 18 });
    expect(fetch.mock.calls[0]![0]).toBe(
      "/api/community/timeline/row-yongping/posts?page=2&pageSize=18",
    );
  });

  it("reads the entry of a work or a Catalog record, or none", async () => {
    const workId = `work-${"1".repeat(32)}`;
    const fetch = answering({
      entry: {
        id: "row-yongping",
        title: "永平碑",
        fullTitle: "北魏虚构永平碑",
      },
    });
    await expect(
      authorClient.timelineEntryOf({ type: "work", id: workId }),
    ).resolves.toEqual({
      entry: {
        id: "row-yongping",
        title: "永平碑",
        fullTitle: "北魏虚构永平碑",
      },
    });
    expect(fetch.mock.calls[0]![0]).toBe(
      `/api/community/content/work/${workId}/timeline-entry`,
    );
    const none = answering({ entry: null });
    await expect(
      authorClient.timelineEntryOf({ type: "catalog", id: "catalog-1" }),
    ).resolves.toEqual({ entry: null });
    expect(none.mock.calls[0]![0]).toBe(
      "/api/community/content/catalog/catalog-1/timeline-entry",
    );
    answering({ entry: null, entryId: null });
    await expect(
      authorClient.timelineEntryOf({ type: "catalog", id: "catalog-1" }),
    ).rejects.toThrow();
  });
});

describe("the timeline in parts (timeline-fast-load-v1)", () => {
  const partId = "0123456789abcdef".repeat(2);
  const manifest = {
    version: "f".repeat(32),
    parts: [{ id: partId, fromYear: -4096 }],
  };
  const part = {
    entries: [
      {
        id: "row-1",
        title: "虚构南寺碑",
        fullTitle: "唐虚构南寺碑",
        startYear: 700,
        endYear: 700,
        precision: "year",
        dateLabel: null,
        onAxis: true,
        chapter: "唐",
        polity: "唐",
        disputed: false,
        groupId: null,
        groupTitle: null,
        province: null,
        holder: null,
        catalogId: null,
        media: null,
      },
    ],
  };
  const answer = (value: unknown) => {
    const fetch = vi.fn<typeof globalThis.fetch>(async () =>
      Response.json(value),
    );
    vi.stubGlobal("fetch", fetch);
    return fetch;
  };

  it("asks for the manifest every time and leaves the parts to the browser's cache", async () => {
    let fetch = answer(manifest);
    await expect(authorClient.timelineManifest()).resolves.toEqual(manifest);
    expect(fetch.mock.calls[0]).toEqual([
      "/api/community/timeline/manifest",
      expect.objectContaining({
        cache: "no-cache",
        credentials: "same-origin",
        method: "GET",
      }),
    ]);
    fetch = answer(part);
    await expect(authorClient.timelinePart(partId)).resolves.toEqual(part);
    await expect(authorClient.timelinePart(partId, true)).resolves.toEqual(
      part,
    );
    expect(
      fetch.mock.calls.map(([url, init]) => [String(url), init?.cache]),
    ).toEqual([
      [`/api/community/timeline/parts/${partId}`, "default"],
      // Past a stored copy that did not read.
      [`/api/community/timeline/parts/${partId}`, "reload"],
    ]);
    // Everything else still stays out of the cache.
    fetch = answer({ counts: {} });
    await authorClient.timelinePostCounts();
    expect(fetch.mock.calls[0]![1]!.cache).toBe("no-store");
  });

  it("reads both strictly", async () => {
    answer({ ...manifest, parts: [{ ...manifest.parts[0], id: "part-1" }] });
    await expect(authorClient.timelineManifest()).rejects.toThrow();
    answer({ entries: [] });
    await expect(authorClient.timelinePart(partId)).rejects.toThrow();
  });

  it("is the same for every account: a change of it refuses none", async () => {
    for (const [read, value] of [
      [() => authorClient.timeline(), part],
      [() => authorClient.timelineManifest(), manifest],
      [() => authorClient.timelinePart(partId), part],
    ] as const) {
      let respond: (response: Response) => void = () => undefined;
      vi.stubGlobal(
        "fetch",
        vi.fn(
          () =>
            new Promise<Response>((resolve) => {
              respond = resolve;
            }),
        ),
      );
      const reading = read();
      authorClient.setAccount(`user-${crypto.randomUUID()}`);
      respond(Response.json(value));
      await expect(reading).resolves.toEqual(value);
    }
  });

  it("gives the manifest 15 seconds and a part 45", async () => {
    answer(manifest);
    const timeout = vi.spyOn(AbortSignal, "timeout");
    await authorClient.timelineManifest();
    expect(timeout).toHaveBeenLastCalledWith(15000);
    answer(part);
    await authorClient.timelinePart(partId);
    expect(timeout).toHaveBeenLastCalledWith(45000);
  });

  it("tells a part that is gone from one that failed, and announces a 403", async () => {
    const dispatched = vi.fn();
    vi.stubGlobal("dispatchEvent", dispatched);
    for (const status of [404, 503, 403]) {
      vi.stubGlobal(
        "fetch",
        vi.fn().mockResolvedValue(new Response(null, { status })),
      );
      await expect(authorClient.timelinePart(partId)).rejects.toMatchObject({
        status,
      });
    }
    expect(dispatched).toHaveBeenCalledOnce();
  });
});

// contextual-publish-entry-v1 (#390 r2): a member's Thread proposal.
describe("Thread proposals", () => {
  const account = `user-${"a".repeat(32)}`;
  const requestId = "0b0e4c58-7f0a-4c55-9a4b-6f1b3d2a9c11";
  const summary = {
    id: `thread-${"b".repeat(32)}`,
    title: "临《张猛龙碑》的起笔",
    description: "",
    tags: [],
    status: "open",
    heat: 0,
    postCount: 0,
    latestActivityAt: null,
    createdAt: "2026-11-29T00:00:00.000Z",
    unread: false,
  };

  it("proposes as the confirmed account and parses the Thread", async () => {
    vi.stubGlobal("window", new EventTarget());
    const fetch = vi.fn(async () => Response.json(summary, { status: 201 }));
    vi.stubGlobal("fetch", fetch);
    authorClient.setAccount(account);
    await expect(
      authorClient.threads.propose({ requestId, title: summary.title }),
    ).resolves.toEqual(summary);
    const [url, init] = (
      fetch.mock.calls as unknown as [string, RequestInit][]
    )[0]!;
    expect(url).toBe("/api/community/threads");
    expect(init).toMatchObject({
      method: "POST",
      cache: "no-store",
      credentials: "same-origin",
      redirect: "error",
    });
    expect(init.headers).toMatchObject({
      "content-type": "application/json",
      "x-author-account": account,
    });
    expect(JSON.parse(init.body as string)).toEqual({
      requestId,
      title: summary.title,
    });
    // A Thread that does not parse is not reported as published.
    vi.stubGlobal(
      "fetch",
      vi.fn(async () =>
        Response.json({ ...summary, proposer: account }, { status: 201 }),
      ),
    );
    await expect(
      authorClient.threads.propose({ requestId, title: summary.title }),
    ).rejects.toThrow();
  });

  it("is not sent before an account is confirmed", async () => {
    const fetch = vi.fn();
    vi.stubGlobal("fetch", fetch);
    await expect(
      authorClient.threads.propose({ requestId, title: summary.title }),
    ).rejects.toMatchObject({ status: 401 });
    expect(fetch).not.toHaveBeenCalled();
  });

  it("keeps a 422 refusal code, announces a 403 and keeps a 409 for the caller to word", async () => {
    vi.stubGlobal("window", new EventTarget());
    const dispatched = vi.fn();
    vi.stubGlobal("dispatchEvent", dispatched);
    authorClient.setAccount(account);
    const refusing = (status: number, message: string) =>
      vi.stubGlobal(
        "fetch",
        vi.fn(async () =>
          Response.json(
            { error: { code: "INVALID_INPUT", message } },
            { status },
          ),
        ),
      );
    refusing(422, "thread_proposal_restricted");
    await expect(
      authorClient.threads.propose({ requestId, title: summary.title }),
    ).rejects.toMatchObject({
      status: 422,
      reason: "thread_proposal_restricted",
    });
    // Generic input failures carry no machine reason.
    refusing(422, "Invalid community input");
    await expect(
      authorClient.threads.propose({ requestId, title: summary.title }),
    ).rejects.toMatchObject({ status: 422, reason: null });
    expect(dispatched).not.toHaveBeenCalled();
    refusing(403, "Product access required");
    await expect(
      authorClient.threads.propose({ requestId, title: summary.title }),
    ).rejects.toMatchObject({ status: 403 });
    expect(dispatched).toHaveBeenCalledOnce();
    expect((dispatched.mock.calls[0]![0] as Event).type).toBe(
      PRODUCT_ACCESS_REFUSED_EVENT,
    );
    refusing(409, "Request identity was already used for different content");
    await expect(
      authorClient.threads.propose({ requestId, title: summary.title }),
    ).rejects.toMatchObject({ status: 409, reason: null });
  });
});

describe("opt-in author reads", () => {
  const id = `user-${"4".repeat(32)}`;
  const path = `/api/community/authors/${id}`;
  const badge = {
    id,
    handle: "synthetic",
    displayName: "合成作者",
    avatar: null,
    following: true,
  };
  const cards = {
    page: 2,
    pageSize: 12,
    total: 13,
    items: [
      {
        card: {
          target: { type: "work", id: `work-${"1".repeat(32)}` },
          aliases: [],
          title: "作品",
          kind: null,
          authorId: id,
          firstPublishedAt: null,
          media: null,
        },
        available: false,
        ownerVersion: false,
        mediaCount: 0,
        visibility: "self",
        publiclyVisible: false,
      },
    ],
  };
  it("requests the lean views with the existing browser relay and page size", async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(Response.json(cards))
      .mockResolvedValueOnce(Response.json(badge));
    vi.stubGlobal("fetch", fetch);
    await expect(authorClient.workCards(id, 2)).resolves.toEqual(cards);
    await expect(authorClient.badge(id)).resolves.toEqual(badge);
    expect(fetch).toHaveBeenNthCalledWith(
      1,
      `${path}/works?page=2&pageSize=12&view=cards`,
      expect.objectContaining({
        cache: "no-store",
        credentials: "same-origin",
      }),
    );
    expect(fetch).toHaveBeenNthCalledWith(
      2,
      `${path}?view=badge`,
      expect.objectContaining({ cache: "no-store" }),
    );
  });

  it.each([400, 401, 403, 404, 422, 503])(
    "does not downgrade on an unrelated %s response",
    async (status) => {
      const fetch = vi.fn(async () =>
        Response.json({ error: { code: "OTHER" } }, { status }),
      );
      vi.stubGlobal("fetch", fetch);
      await expect(authorClient.badge(id)).rejects.toMatchObject({ status });
      await expect(authorClient.workCards(id)).rejects.toMatchObject({
        status,
      });
      expect(fetch).toHaveBeenCalledTimes(2);
    },
  );

  it("does not follow an old-account 422 with another reader's request", async () => {
    authorClient.setAccount(id);
    const fetch = vi.fn(async () => {
      authorClient.setAccount(null);
      return Response.json(
        { error: { code: "INVALID_INPUT" } },
        { status: 422 },
      );
    });
    vi.stubGlobal("fetch", fetch);
    await expect(authorClient.badge(id)).rejects.toMatchObject({ status: 422 });
    expect(fetch).toHaveBeenCalledOnce();
  });

  it("shares the provider's simultaneous profile read only within a reader epoch and revision", async () => {
    authorClient.setAccount(id);
    const fetch = vi.fn(async () =>
      Response.json({
        ...badge,
        isOwner: true,
        following: false,
        bio: "",
        privacy: {
          following: "public",
          followers: "public",
          favorites: "public",
          likes: "public",
        },
        totals: {
          works: 1,
          following: 0,
          followers: 1,
          favorites: 0,
          likes: 0,
        },
        nextAvatarChangeAt: null,
      }),
    );
    vi.stubGlobal("fetch", fetch);
    const read = (revision: number) =>
      authorClient.profile(id, undefined, revision);
    const first = read(1);
    expect(read(1)).toBe(first);
    const second = read(2);
    expect(fetch).toHaveBeenCalledTimes(2);
    authorClient.setAccount(null);
    authorClient.setAccount(id);
    const current = read(2);
    expect(fetch).toHaveBeenCalledTimes(3);
    const answers = await Promise.allSettled([first, second, current]);
    expect(answers.map((result) => result.status)).toEqual([
      "rejected",
      "rejected",
      "fulfilled",
    ]);
    await read(2);
    expect(fetch).toHaveBeenCalledTimes(4);
  });

  it("remembers a legacy server's 422 INVALID_INPUT once per view", async () => {
    const full = {
      ...badge,
      isOwner: false,
      bio: "",
      privacy: {
        following: "public",
        followers: "public",
        favorites: "public",
        likes: "public",
      },
      totals: { works: 1, following: 0, followers: 1, favorites: 0, likes: 0 },
      nextAvatarChangeAt: null,
    };
    const fetch = vi.fn(async (url: string) =>
      url.includes("view=")
        ? Response.json(
            {
              error: {
                code: "INVALID_INPUT",
                message: "Invalid community input",
              },
            },
            { status: 422 },
          )
        : Response.json(full),
    );
    vi.stubGlobal("fetch", fetch);
    for (const page of [1, 2]) {
      await expect(authorClient.workCards(id, page)).resolves.toBeNull();
      await expect(authorClient.badge(id)).resolves.toEqual(badge);
    }
    expect(fetch.mock.calls.map(([url]) => url)).toEqual([
      `${path}/works?page=1&pageSize=12&view=cards`,
      `${path}?view=badge`,
      path,
      path,
    ]);
  });
});

describe("catalog filters", () => {
  it("sends the selected catalog kind for choices and encodes the applied criteria", async () => {
    const empty = { values: [], unknown: 0, unsupplied: 0 };
    const options = {
      dynasty: empty,
      textAuthor: empty,
      calligrapher: empty,
      script: empty,
      originalRegion: empty,
    };
    const fetch = vi
      .fn<typeof globalThis.fetch>()
      .mockResolvedValueOnce(Response.json(options))
      .mockResolvedValueOnce(
        Response.json({
          items: [],
          sequence: "6f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f",
          nextAfter: 0,
          hasMore: false,
        }),
      );
    vi.stubGlobal("fetch", fetch);
    await expect(authorClient.filters("calligraphy")).resolves.toEqual(options);
    expect(fetch.mock.calls[0]?.[0]).toBe(
      "/api/community/filter-options?kind=calligraphy",
    );
    const filters = {
      dynasty: ["宋"],
      script: ["行书"],
      calligrapher: [],
      textAuthor: [],
      originalRegion: [],
    };
    await authorClient.discovery({
      kind: "calligraphy",
      search: "帖 & 册",
      filters,
      pageSize: 24,
      after: 0,
    });
    const url = new URL(
      String(fetch.mock.calls[1]?.[0]),
      "https://example.test",
    );
    expect(url.searchParams.get("search")).toBe("帖 & 册");
    expect(url.searchParams.get("filters")).toBe(JSON.stringify(filters));
    expect(url.searchParams.has("sequence")).toBe(false);
  });
});

describe("an Article with who made its pictures (article-own-pictures-v1)", () => {
  const plain = {
    id: `article-${"a".repeat(32)}`,
    presentation: "news",
    title: "合成近闻",
    subtitle: null,
    summary: null,
    section: null,
    issue: null,
    byline: "合成编辑部",
    cover: null,
    firstPublishedAt: "2026-12-31T00:00:00.000Z",
    publishedAt: "2026-12-31T00:00:00.000Z",
    updatedAt: "2026-12-31T00:00:00.000Z",
    intro: null,
    sections: [
      { heading: null, paragraphs: ["正文"], image: null, imageCaption: null },
    ],
    citations: [],
  };
  const answer = (body: unknown) => {
    const fetch = vi.fn<
      (url: string, options: RequestInit) => Promise<Response>
    >(async () => Response.json(body));
    vi.stubGlobal("fetch", fetch);
    return fetch;
  };

  it("asks for credits and exhibitions on the detail alone, and reads a Backend that has none", async () => {
    const credited = {
      ...plain,
      coverCredit: null,
      sections: [{ ...plain.sections[0], imageCredit: null }],
    };
    const first = answer(credited);
    await expect(authorClient.editorial.article(plain.id)).resolves.toEqual(
      credited,
    );
    const header = (fetch: ReturnType<typeof answer>) => {
      const sent = new Headers(fetch.mock.calls[0]![1].headers);
      expect(sent.get("x-yoyi-article-exhibition")).toBe(
        sent.get("x-yoyi-article-credits"),
      );
      return sent.get("x-yoyi-article-credits");
    };
    expect(header(first)).toBe("1");
    const exhibited = {
      ...credited,
      exhibition: null,
      sections: [{ ...credited.sections[0], work: null }],
    };
    answer(exhibited);
    await expect(authorClient.editorial.article(plain.id)).resolves.toEqual(
      exhibited,
    );
    answer(plain);
    await expect(authorClient.editorial.article(plain.id)).resolves.toEqual(
      plain,
    );
    const list = answer({
      items: [],
      total: 0,
      page: 1,
      pageSize: 12,
      totalPages: 0,
    });
    await authorClient.editorial.articles();
    expect(header(list)).toBeNull();
  });
});
