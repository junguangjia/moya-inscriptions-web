import { once } from "node:events";
import { createServer } from "node:http";
import { gzipSync } from "node:zlib";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { GET as manifestGet } from "../../../apps/web/app/api/community/timeline/manifest/route";
import { GET as partGet } from "../../../apps/web/app/api/community/timeline/parts/[partId]/route";

import type { IncomingMessage, Server, ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";

// Mock only Web's compile-time server boundary poison in this Node transport test.
vi.mock("../../../apps/web/node_modules/server-only/index.js", () => ({}));

/**
 * timeline-fast-load-v1: the Web's relay of the timeline's manifest and parts
 * over real HTTP. The Backend here is a stand-in that keeps to the wire both
 * sides agreed on: tag, lifetime, encoding and 304.
 */

const origin = "http://web.invalid";
const partId = "0123456789abcdef".repeat(2);
const manifestPath = "/v1/community/timeline/manifest";
const partPath = `/v1/community/timeline/parts/${partId}`;
const SYNTHETIC_SESSION = `synthetic_${"s".repeat(33)}`;
const sessionCookie = `yoyi-session=${SYNTHETIC_SESSION}; other=1`;
const plain = Buffer.from(JSON.stringify({ entries: ["虚构碑".repeat(50)] }));
const packed = gzipSync(plain);
const kept = "private, max-age=2592000, immutable";

type Handler = (request: IncomingMessage, response: ServerResponse) => void;

let backend: Server;
let asked: IncomingMessage[];
let answer: Handler;

/** The agreed 200: the plain bytes, or gzip when the request names it. */
const send: Handler = (request, response) => {
  const gzip = /\bgzip\b/u.test(
    request.headers["accept-encoding"]?.toString() ?? "",
  );
  const body = gzip ? packed : plain;
  response.writeHead(200, {
    "content-type": "application/json; charset=utf-8",
    "content-length": body.length,
    ...(gzip ? { "content-encoding": "gzip" } : {}),
    etag: `"${partId}"`,
    "cache-control": kept,
    vary: "Accept-Encoding",
    "set-cookie": "backend=1",
    "x-backend": "private",
  });
  response.end(body);
};

const ask = (
  path: "manifest" | `parts/${string}`,
  {
    method = "GET",
    search = "",
    ...init
  }: RequestInit & { search?: string } = {},
): Promise<Response> => {
  const request = new Request(
    `${origin}/api/community/timeline/${path}${search}`,
    { method, ...init },
  );
  return path === "manifest"
    ? manifestGet(request)
    : partGet(request, {
        params: Promise.resolve({
          partId: decodeURIComponent(path.slice("parts/".length)),
        }),
      });
};
const headersOf = (response: Response) =>
  Object.fromEntries([...response.headers].sort());
const expectBareRefusal = async (response: Response, status: number) => {
  expect(response.status).toBe(status);
  expect(headersOf(response)).toEqual({
    "cache-control": "private, no-store",
    "x-content-type-options": "nosniff",
  });
  expect(await response.text()).toBe("");
};
const settled = async (check: () => void) =>
  vi.waitFor(check, { timeout: 5_000 });

beforeEach(async () => {
  asked = [];
  answer = send;
  backend = createServer((request, response) => {
    asked.push(request);
    answer(request, response);
  });
  backend.listen(0, "127.0.0.1");
  await once(backend, "listening");
  const { port } = backend.address() as AddressInfo;
  vi.stubEnv("MOYA_PUBLIC_API_BASE_URL", `http://127.0.0.1:${port}`);
});

afterEach(async () => {
  vi.useRealTimers();
  vi.unstubAllEnvs();
  backend.closeAllConnections();
  await new Promise((resolve) => backend.close(resolve));
});

describe("the timeline reads on the Web origin", () => {
  it.each([
    ["manifest", manifestPath],
    [`parts/${partId}`, partPath],
  ] as const)(
    "hands on the Backend's own bytes, tag, lifetime and encoding for %s",
    async (path, backendPath) => {
      const response = await ask(path, {
        headers: {
          "accept-encoding": "gzip, deflate, br, zstd",
          cookie: sessionCookie,
        },
      });
      expect(response.status).toBe(200);
      expect(headersOf(response)).toEqual({
        "cache-control": kept,
        "content-encoding": "gzip",
        "content-length": String(packed.length),
        "content-type": "application/json; charset=utf-8",
        etag: `"${partId}"`,
        vary: "Accept-Encoding",
        "x-content-type-options": "nosniff",
      });
      // Still packed: nothing on the way opened them.
      expect(Buffer.from(await response.arrayBuffer())).toEqual(packed);
      expect(asked).toHaveLength(1);
      expect(asked[0]!.url).toBe(backendPath);
      expect(asked[0]!.headers).toMatchObject({
        // The Backend chooses among the codings the browser itself reads.
        "accept-encoding": "gzip, deflate, br, zstd",
        authorization: `Bearer ${SYNTHETIC_SESSION}`,
      });
      expect(asked[0]!.headers.cookie).toBeUndefined();
      expect(asked[0]!.headers["if-none-match"]).toBeUndefined();
    },
  );

  it.each([undefined, "identity", "br;q=1.0, deflate;q=0.8"])(
    "names no coding the browser did not (%s)",
    async (accepted) => {
      const response = await ask(`parts/${partId}`, {
        headers: accepted === undefined ? {} : { "accept-encoding": accepted },
      });
      expect(asked[0]!.headers["accept-encoding"]).toBe(accepted);
      expect(response.headers.has("content-encoding")).toBe(false);
      expect(response.headers.get("content-length")).toBe(String(plain.length));
      expect(response.headers.get("vary")).toBe("Accept-Encoding");
      expect(Buffer.from(await response.arrayBuffer())).toEqual(plain);
    },
  );

  it("passes the browser's tags on and the 304 back, with what a copy is kept by", async () => {
    const tags = `W/"${"f".repeat(32)}", "${partId}"`;
    answer = (request, response) => {
      expect(request.headers["if-none-match"]).toBe(tags);
      response.writeHead(304, {
        etag: `"${partId}"`,
        "cache-control": "private, no-cache",
        vary: "Accept-Encoding",
      });
      response.end();
    };
    const response = await ask("manifest", {
      headers: { "if-none-match": tags, "accept-encoding": "gzip" },
    });
    expect(response.status).toBe(304);
    expect(headersOf(response)).toEqual({
      "cache-control": "private, no-cache",
      etag: `"${partId}"`,
      vary: "Accept-Encoding",
      "x-content-type-options": "nosniff",
    });
    expect(response.body).toBeNull();
  });

  it.each([400, 401, 403, 404, 500, 503])(
    "passes %i as its status alone, never stored",
    async (status) => {
      answer = (_, response) => {
        response.writeHead(status, {
          "content-type": "application/json",
          "cache-control": kept,
          etag: `"${partId}"`,
        });
        response.end(JSON.stringify({ error: { code: "SYNTHETIC" } }));
      };
      await expectBareRefusal(await ask(`parts/${partId}`), status);
      expect(asked).toHaveLength(1);
    },
  );

  it("asks the Backend for nothing it would not read", async () => {
    for (const id of [
      "",
      partId.toUpperCase(),
      partId.slice(1),
      `${partId}0`,
      `../${partId}`,
      `..%2Fposts`,
      `${partId}?all=1`,
      `${partId}\n`,
    ])
      await expectBareRefusal(
        await ask(`parts/${encodeURIComponent(id)}`),
        404,
      );
    // As the timeline read refuses a query today.
    await expectBareRefusal(await ask("manifest", { search: "?v=1" }), 422);
    await expectBareRefusal(
      await ask(`parts/${partId}`, { search: "?v=1" }),
      422,
    );
    for (const method of ["HEAD", "POST", "PUT", "DELETE"])
      await expectBareRefusal(await ask("manifest", { method }), 405);
    expect(asked).toHaveLength(0);
  });

  it("leaves the posts of a row named `parts` to the community relay", async () => {
    answer = (_, response) => {
      response.writeHead(200, { "content-type": "application/json" });
      response.end('{"items":[]}');
    };
    const response = await ask("parts/posts", {
      search: "?page=1&pageSize=6",
      headers: { cookie: sessionCookie },
    });
    expect(response.status).toBe(200);
    expect(await response.json()).toEqual({ items: [] });
    // As that relay answers: never stored, another answer for each visitor.
    expect(headersOf(response)).toEqual({
      "cache-control": "private, no-store",
      "content-type": "application/json",
      vary: "Cookie",
      "x-content-type-options": "nosniff",
    });
    expect(asked).toHaveLength(1);
    expect(asked[0]!.url).toBe(
      "/v1/community/timeline/parts/posts?page=1&pageSize=6",
    );
    expect(asked[0]!.headers.authorization).toBe(`Bearer ${SYNTHETIC_SESSION}`);
  });

  it("leaves out a session the Backend refuses, and reads once more", async () => {
    answer = (request, response) => {
      if (request.headers.authorization === undefined) {
        send(request, response);
        return;
      }
      response.writeHead(401, { "content-type": "application/json" });
      response.end("{}");
    };
    const response = await ask(`parts/${partId}`, {
      headers: { cookie: sessionCookie, "if-none-match": '"other"' },
    });
    expect(response.status).toBe(200);
    expect(response.headers.get("cache-control")).toBe(kept);
    expect(Buffer.from(await response.arrayBuffer())).toEqual(plain);
    expect(asked.map(({ headers }) => headers.authorization)).toEqual([
      `Bearer ${SYNTHETIC_SESSION}`,
      undefined,
    ]);
    expect(asked[1]!.headers["if-none-match"]).toBe('"other"');
    // The cookie is another relay's to clear.
    expect(response.headers.has("set-cookie")).toBe(false);
  });

  it("answers 401 when the Backend refuses the visitor without a session too", async () => {
    answer = (_, response) => {
      response.writeHead(401);
      response.end();
    };
    await expectBareRefusal(
      await ask("manifest", { headers: { cookie: sessionCookie } }),
      401,
    );
    expect(asked).toHaveLength(2);
    await expectBareRefusal(await ask("manifest"), 401);
    expect(asked).toHaveLength(3);
  });

  it("ends the Backend's read when the browser goes before the answer", async () => {
    let closed = false;
    answer = (_, response) => {
      response.on("close", () => {
        closed = true;
      });
    };
    const browser = new AbortController();
    const reading = ask("manifest", { signal: browser.signal });
    await settled(() => expect(asked).toHaveLength(1));
    browser.abort();
    expect((await reading).status).toBe(503);
    await settled(() => expect(closed).toBe(true));
  });

  it("ends the Backend's read when the browser goes in the middle of it", async () => {
    let closed = false;
    answer = (_, response) => {
      response.on("close", () => {
        closed = true;
      });
      response.writeHead(200, { "content-type": "application/json" });
      response.write("[");
    };
    // The browser leaves, as Next reports it on the request.
    const browser = new AbortController();
    const left = await ask("manifest", { signal: browser.signal });
    const reader = left.body!.getReader();
    await reader.read();
    browser.abort();
    await expect(reader.read()).rejects.toThrow();
    await settled(() => expect(closed).toBe(true));
    // Or the body is let go of.
    closed = false;
    const dropped = await ask("manifest");
    await dropped.body!.cancel();
    await settled(() => expect(closed).toBe(true));
  });

  it("waits 15 s for the first byte, and for no longer than that byte", async () => {
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
    let closed = false;
    let finish: () => void = () => undefined;
    answer = (_, response) => {
      response.on("close", () => {
        closed = true;
      });
    };
    let done = false;
    const silent = ask("manifest").then((response) => {
      done = true;
      return response;
    });
    await settledWithRealTime(() => asked.length === 1);
    await vi.advanceTimersByTimeAsync(14_999);
    expect(done).toBe(false);
    await vi.advanceTimersByTimeAsync(1);
    await expectBareRefusal(await silent, 503);
    await settledWithRealTime(() => closed);

    // A body on its way has the browser's own limit, not this one.
    answer = (_, response) => {
      response.writeHead(200, { "content-type": "application/json" });
      response.write("[");
      finish = () => response.end("]");
    };
    const slow = await ask("manifest");
    await vi.advanceTimersByTimeAsync(60_000);
    finish();
    expect(await slow.text()).toBe("[]");
  });

  it("answers 503 for a Backend it cannot reach or was not told of", async () => {
    vi.stubEnv("MOYA_PUBLIC_API_BASE_URL", "http://127.0.0.1:1");
    await expectBareRefusal(await ask("manifest"), 503);
    vi.stubEnv("MOYA_PUBLIC_API_BASE_URL", "");
    await expectBareRefusal(await ask(`parts/${partId}`), 503);
    expect(asked).toHaveLength(0);
  });

  it("keeps the Backend's path prefix", async () => {
    vi.stubEnv(
      "MOYA_PUBLIC_API_BASE_URL",
      `${process.env.MOYA_PUBLIC_API_BASE_URL}/prefix/`,
    );
    await (await ask("manifest")).arrayBuffer();
    expect(asked[0]!.url).toBe(`/prefix${manifestPath}`);
  });
});

/** Socket events need real turns of the loop while `setTimeout` is faked. */
const settledWithRealTime = async (check: () => boolean) => {
  for (let turn = 0; turn < 10_000 && !check(); turn += 1)
    await new Promise((resolve) => setImmediate(resolve));
  expect(check()).toBe(true);
};
