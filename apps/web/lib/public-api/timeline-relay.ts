import "server-only";
import { request as httpRequest } from "node:http";
import { request as httpsRequest } from "node:https";
import { Readable } from "node:stream";
import { timelinePartIdSchema } from "@moya/contracts/schemas";
import { readCommunitySessionToken } from "./community-session-cookie";
import { parsePublicApiBaseUrl } from "./server";

import type { IncomingMessage } from "node:http";

/*
 * timeline-fast-load-v1: the timeline's manifest and parts on the Web origin.
 * The browser keeps them under the Backend's own tag, lifetime and encoding,
 * so the Backend's bytes and those headers go on as they are. `fetch` unpacks
 * them on the way, and the community relay stores nothing and varies by cookie:
 * neither can carry these reads.
 */

/** How long the Backend has until its answer begins. */
const ANSWER_WAIT_MS = 15_000;
/** Every answer starts from these; only the Backend's own 200 and 304 differ. */
const NEVER_STORED = {
  "cache-control": "private, no-store",
  "x-content-type-options": "nosniff",
} as const;
/** What a stored copy is kept by; a 304 names it again. */
const CACHING_HEADERS = ["etag", "cache-control", "vary"] as const;
/** What the browser says of the copy it holds and of the codings it reads. */
const ASKING_HEADERS = ["if-none-match", "accept-encoding"] as const;
const BODY_HEADERS = [
  "content-type",
  "content-encoding",
  "content-length",
] as const;

const askBackend = (
  target: URL,
  headers: Readonly<Record<string, string>>,
  signal: AbortSignal,
): Promise<IncomingMessage> =>
  new Promise((resolve, reject) => {
    const open = target.protocol === "https:" ? httpsRequest : httpRequest;
    open(target, { headers, signal })
      .on("response", resolve)
      .on("error", reject)
      .end();
  });

/**
 * One read under `v1/community/timeline/`; null names nothing there. The
 * Backend's access gate decides with the visitor's session; a session it
 * refuses is left out once, so a stale cookie never hides a public list. Any
 * answer but 200 and 304 passes as its status alone, never stored. The
 * Backend's read ends with the browser's.
 */
const relayTimelineRead = async (
  request: Request,
  path: string | null,
): Promise<Response> => {
  const fail = (status: number) =>
    new Response(null, { status, headers: NEVER_STORED });
  if (request.method !== "GET") return fail(405);
  if (path === null) return fail(404);
  // As the Backend refuses a query on the timeline's reads.
  if (new URL(request.url).search !== "") return fail(422);
  if (request.signal.aborted) return fail(400);
  const reading = new AbortController();
  const stop = () => reading.abort();
  request.signal.addEventListener("abort", stop, { once: true });
  const answerWait = setTimeout(stop, ANSWER_WAIT_MS);
  try {
    const target = new URL(
      `v1/community/timeline/${path}`,
      parsePublicApiBaseUrl(process.env.MOYA_PUBLIC_API_BASE_URL),
    );
    const outgoing: Record<string, string> = { accept: "application/json" };
    for (const name of ASKING_HEADERS) {
      const value = request.headers.get(name);
      if (value !== null) outgoing[name] = value;
    }
    const session = readCommunitySessionToken(request.headers.get("cookie"));
    let answer = await askBackend(
      target,
      session === undefined
        ? outgoing
        : { ...outgoing, authorization: `Bearer ${session}` },
      reading.signal,
    );
    if (answer.statusCode === 401 && session !== undefined) {
      answer.resume();
      answer = await askBackend(target, outgoing, reading.signal);
    }
    const status = answer.statusCode ?? 502;
    if (status !== 200 && status !== 304) {
      answer.resume();
      return fail(status);
    }
    const headers = new Headers(NEVER_STORED);
    const passed =
      status === 304 ? CACHING_HEADERS : [...CACHING_HEADERS, ...BODY_HEADERS];
    for (const name of passed) {
      const value = answer.headers[name];
      if (value !== undefined) headers.set(name, value);
    }
    if (status === 304) {
      answer.resume();
      return new Response(null, { status, headers });
    }
    return new Response(Readable.toWeb(answer) as ReadableStream<Uint8Array>, {
      status,
      headers,
    });
  } catch {
    return fail(503);
  } finally {
    clearTimeout(answerWait);
  }
};

export const relayServerTimelineManifest = (
  request: Request,
): Promise<Response> => relayTimelineRead(request, "manifest");

/** An id outside the contract names no part and never becomes a path. */
export const relayServerTimelinePart = (
  request: Request,
  partId: string,
): Promise<Response> =>
  relayTimelineRead(
    request,
    timelinePartIdSchema.safeParse(partId).success ? `parts/${partId}` : null,
  );
