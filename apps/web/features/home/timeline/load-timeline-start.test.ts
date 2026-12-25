import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  createTimelineFixture,
  cutTimeline,
} from "../../../qa/home/timeline-fixture";
import { timelineStartOf } from "./timeline-model";

const all = createTimelineFixture("http://localhost:3100");
const cut = cutTimeline(all);
const [firstId] = cut.manifest.parts.map(({ id }) => id);
const start = timelineStartOf(cut.manifest, cut.parts.get(firstId!)!.entries);
const SYNTHETIC_SESSION = `synthetic_${"v".repeat(33)}`;
const base = "http://backend.invalid/v1/community/timeline";

type Cut = ReturnType<typeof cutTimeline>;
/** The Backend's answers for one list, by path. */
const serve =
  ({ manifest, parts }: Cut) =>
  async (input: string | URL | Request): Promise<Response> => {
    const path = String(input).slice(base.length);
    if (path === "/manifest") return Response.json(manifest);
    const part = parts.get(path.slice("/parts/".length));
    return part === undefined
      ? new Response(null, { status: 404 })
      : Response.json(part);
  };
const backend = vi.fn<typeof fetch>();
const asked = () =>
  backend.mock.calls.map(([input]) => String(input).slice(base.length));

/** The first part is kept in the module: each case starts a server of its own. */
const load = async () => {
  vi.resetModules();
  return (await import("./load-timeline-start")).loadTimelineStart;
};

beforeEach(() => {
  backend.mockReset();
  backend.mockImplementation(serve(cut));
  vi.stubGlobal("fetch", backend);
  vi.stubEnv("MOYA_PUBLIC_API_BASE_URL", "http://backend.invalid");
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.unstubAllEnvs();
});

describe("loadTimelineStart", () => {
  it("brings the manifest and the rows of the beginning", async () => {
    const loadTimelineStart = await load();
    expect(await loadTimelineStart()).toEqual(start);
    // 战国 and 秦 of the QA list; 西汉 goes on in the next part.
    expect(start.entries).toHaveLength(9);
    expect(asked()).toEqual(["/manifest", `/parts/${firstId}`]);
    for (const [, init] of backend.mock.calls)
      expect(init).toMatchObject({ cache: "no-store", redirect: "error" });
  });

  it("keeps the last first part, so that an ordinary page asks for the manifest alone", async () => {
    const loadTimelineStart = await load();
    await loadTimelineStart();
    backend.mockClear();
    expect(await loadTimelineStart()).toEqual(start);
    expect(asked()).toEqual(["/manifest"]);

    // A list that changed further on has the same first part.
    const later = cutTimeline(
      all.map((entry) =>
        entry.startYear > 1700 ? { ...entry, title: "虚构改题碑" } : entry,
      ),
    );
    backend.mockClear();
    backend.mockImplementation(serve(later));
    expect(await loadTimelineStart()).toEqual({
      manifest: later.manifest,
      entries: start.entries,
    });
    expect(asked()).toEqual(["/manifest"]);

    // One that changed at its beginning does not.
    const early = cutTimeline(all.slice(2));
    backend.mockClear();
    backend.mockImplementation(serve(early));
    expect((await loadTimelineStart())?.entries).toEqual(
      start.entries.slice(2),
    );
    expect(asked()).toEqual([
      "/manifest",
      `/parts/${early.manifest.parts[0]!.id}`,
    ]);
  });

  it("never shows a kept part to a visitor the Backend does not admit", async () => {
    const loadTimelineStart = await load();
    await loadTimelineStart(SYNTHETIC_SESSION);
    backend.mockImplementation(async () => new Response(null, { status: 403 }));
    expect(await loadTimelineStart(SYNTHETIC_SESSION)).toBeNull();
    backend.mockImplementation(async () => new Response(null, { status: 401 }));
    expect(await loadTimelineStart()).toBeNull();
  });

  it("asks with the visitor's session, and once without one the Backend refuses", async () => {
    const loadTimelineStart = await load();
    const answer = serve(cut);
    const sessions: (string | null)[] = [];
    backend.mockImplementation(async (input, init) => {
      const session = new Headers(init?.headers).get("authorization");
      sessions.push(session);
      return session === null
        ? answer(input as string)
        : new Response("{}", { status: 401 });
    });
    expect(await loadTimelineStart(SYNTHETIC_SESSION)).toEqual(start);
    const refused = `Bearer ${SYNTHETIC_SESSION}`;
    expect(sessions).toEqual([refused, null, refused, null]);
  });

  it.each([
    [
      "a Backend without the manifest",
      () => new Response("{}", { status: 404 }),
    ],
    ["a Backend that fails", () => new Response(null, { status: 503 })],
    ["an answer outside the contract", () => Response.json({ parts: [] })],
    ["an answer that is no JSON", () => new Response("<html>")],
  ])("brings nothing from %s", async (_, answer) => {
    backend.mockImplementation(async () => answer());
    const loadTimelineStart = await load();
    expect(await loadTimelineStart()).toBeNull();
    expect(asked()).toEqual(["/manifest"]);
  });

  it("brings nothing when the Backend cannot be reached or is not named", async () => {
    backend.mockRejectedValue(new TypeError("fetch failed"));
    const loadTimelineStart = await load();
    expect(await loadTimelineStart()).toBeNull();
    backend.mockClear();
    vi.stubEnv("MOYA_PUBLIC_API_BASE_URL", "");
    expect(await loadTimelineStart()).toBeNull();
    expect(backend).not.toHaveBeenCalled();
  });

  it("brings the manifest alone when the first part does not come", async () => {
    backend.mockImplementation(async (input) =>
      String(input).endsWith("/manifest")
        ? Response.json(cut.manifest)
        : new Response(null, { status: 404 }),
    );
    const loadTimelineStart = await load();
    expect(await loadTimelineStart()).toEqual({
      manifest: cut.manifest,
      entries: [],
    });
  });

  it("brings no rows of a list that has become empty", async () => {
    const loadTimelineStart = await load();
    await loadTimelineStart();
    const empty = cutTimeline([]);
    backend.mockImplementation(serve(empty));
    expect(await loadTimelineStart()).toEqual({
      manifest: empty.manifest,
      entries: [],
    });
  });

  it("gives up on a silent Backend after its own 400 ms", async () => {
    backend.mockImplementation(
      (_, init) =>
        new Promise((_resolve, reject) => {
          init!.signal!.addEventListener("abort", () =>
            reject(init!.signal!.reason),
          );
        }),
    );
    const loadTimelineStart = await load();
    const began = performance.now();
    expect(await loadTimelineStart()).toBeNull();
    const took = performance.now() - began;
    expect(took).toBeGreaterThan(390);
    expect(took).toBeLessThan(2_000);
  });
});
