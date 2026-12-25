import { ifNoneMatchIncludes } from "./entity-tag.js";

import type { IncomingMessage, ServerResponse } from "node:http";

/** One finished JSON answer: its bytes, plain and compressed, and their name. */
export interface EncodedJson {
  readonly etag: string;
  readonly json: Buffer;
  readonly br: Buffer;
  readonly gzip: Buffer;
}

/**
 * The coding an Accept-Encoding (RFC 9110 §12.5.3) gets: Brotli, the smaller
 * one, when it is named with a weight above 0, else gzip when it is, or when `*`
 * covers it. Null for the plain bytes.
 */
export const acceptedCoding = (
  header: string | undefined,
): "br" | "gzip" | null => {
  const weights = new Map<string, number>();
  for (const part of (header ?? "").split(",")) {
    const [coding = "", ...parameters] = part
      .split(";")
      .map((piece) => piece.trim().toLowerCase());
    const weight = parameters.find((parameter) => parameter.startsWith("q="));
    weights.set(coding, weight === undefined ? 1 : Number(weight.slice(2)));
  }
  if ((weights.get("br") ?? 0) > 0) return "br";
  return (weights.get("gzip") ?? weights.get("*") ?? 0) > 0 ? "gzip" : null;
};

/**
 * Sends a finished JSON answer: compressed where the request takes it, and 304
 * with no body to a reader that names its tag.
 */
export const sendEncodedJson = (
  request: IncomingMessage,
  response: ServerResponse,
  answer: EncodedJson,
  cacheControl: string,
): void => {
  const headers = {
    etag: answer.etag,
    "cache-control": cacheControl,
    vary: "Accept-Encoding",
  };
  if (ifNoneMatchIncludes(request.headers["if-none-match"], answer.etag)) {
    response.writeHead(304, headers);
    response.end();
    return;
  }
  const coding = acceptedCoding(request.headers["accept-encoding"]);
  const body = answer[coding ?? "json"];
  response.writeHead(200, {
    ...headers,
    "content-type": "application/json; charset=utf-8",
    "content-length": body.byteLength,
    ...(coding === null ? {} : { "content-encoding": coding }),
  });
  response.end(body);
};
