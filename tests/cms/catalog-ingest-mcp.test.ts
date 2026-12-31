import { createHash, randomBytes, randomUUID } from "node:crypto";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

import type { Client } from "@modelcontextprotocol/sdk/client/index.js";
import {
  ADMIN_MCP_BYTE_WORK,
  ADMIN_MCP_TEXT_CAP_BYTES,
  adminMcpEnvelopeSchema,
} from "@moya/contracts/internal/admin-mcp";
import { sql, type PostgresAdapter } from "@payloadcms/db-postgres";
import {
  createLocalReq,
  getPayload,
  type Payload,
  type Plugin,
  type SanitizedConfig,
  type TypedUser,
} from "payload";
import sharp from "sharp";
import {
  afterAll,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";

import {
  adminOpMeta,
  issueRunTicket,
  runTarget,
  type AdminOpContext,
} from "admin/admin-mcp";

import { connectClient, serveRoutes } from "./admin-mcp-wire.js";

/*
 * catalog-intake-upload-v1 S3 (#454, amendment 2026-12-02 section 2 item 4): the
 * Catalog ingest path as four Admin MCP ops, through real JSON-RPC over a real
 * socket with the official client, real Payload, the real media hooks and the
 * real S3 commands, with only the object store's HTTP transport replaced by an
 * in-memory COS, as tests/cms/catalog-ingest.test.ts replaces it. Behavior Matrix
 * rows: "Upload op while CMS_CATALOG_INGEST is off", "Relation or upload op as a
 * reviewer or automation account" and "Staging address". Synthetic credentials
 * and .test hosts only; nothing reaches a network but the loopback socket.
 */
if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

type FakeObject = {
  size: number;
  read: (start: number, end: number) => Buffer;
  etag: string;
  crc64: string | null;
  tags: number;
  contentType: string;
  /** Further HEAD headers: what COS stored beside the signed ones. */
  headers?: Record<string, string>;
};
type StorageRequest = {
  kind: "head" | "get" | "copy" | "put" | "delete";
  key: string;
  headers: Record<string, string>;
  transactions: number;
  status: number;
};
type Hook = (
  request: StorageRequest,
  signal: AbortSignal | undefined,
) => Promise<void> | void;

const cos = await vi.hoisted(async () => {
  const { createRequire } = await import("node:module");
  const { Readable } = await import("node:stream");
  const require = createRequire(import.meta.url);
  const admin = createRequire(require.resolve("admin/config"));
  const state = {
    sdk: admin.resolve("@aws-sdk/client-s3"),
    adapter: admin.resolve("@payloadcms/storage-s3"),
    objects: new Map<string, FakeObject>(),
    requests: [] as StorageRequest[],
    before: undefined as Hook | undefined,
    /** Stands in for what COS stores on a copy. */
    copied: (object: FakeObject): FakeObject => object,
    transactions: () => 0,
    handler: undefined as unknown as object,
  };
  const empty = (statusCode: number, headers: Record<string, string> = {}) => ({
    response: { statusCode, headers, body: Readable.from([]) },
  });
  const failure = (statusCode: number, code: string) => ({
    response: {
      statusCode,
      headers: { "content-type": "application/xml" },
      body: Readable.from([
        Buffer.from(
          `<?xml version="1.0" encoding="UTF-8"?><Error><Code>${code}</Code><Message>synthetic</Message></Error>`,
        ),
      ]),
    },
  });
  const aborted = () =>
    Object.assign(new Error("synthetic abort"), { name: "AbortError" });
  state.handler = {
    async handle(
      request: {
        method: string;
        path: string;
        headers: Record<string, string>;
        body?: unknown;
      },
      options?: { abortSignal?: AbortSignal },
    ) {
      const headers = Object.fromEntries(
        Object.entries(request.headers ?? {}).map(([name, value]) => [
          name.toLowerCase(),
          String(value),
        ]),
      );
      const key = decodeURIComponent(request.path.replace(/^\//, ""));
      const source = headers["x-amz-copy-source"];
      const entry: StorageRequest = {
        kind:
          request.method === "HEAD"
            ? "head"
            : request.method === "GET"
              ? "get"
              : request.method === "DELETE"
                ? "delete"
                : source
                  ? "copy"
                  : "put",
        key,
        headers,
        transactions: state.transactions(),
        status: 0,
      };
      state.requests.push(entry);
      await state.before?.(entry, options?.abortSignal);
      if (options?.abortSignal?.aborted) throw aborted();
      const respond = <T extends { response: { statusCode: number } }>(
        result: T,
      ) => {
        entry.status = result.response.statusCode;
        return result;
      };
      const object = state.objects.get(key);
      if (entry.kind === "head")
        return respond(
          object
            ? empty(200, {
                "content-length": String(object.size),
                "content-type": object.contentType,
                etag: object.etag,
                ...(object.crc64
                  ? { "x-cos-hash-crc64ecma": object.crc64 }
                  : {}),
                ...(object.tags
                  ? { "x-cos-tagging-count": String(object.tags) }
                  : {}),
                ...object.headers,
              })
            : empty(404),
        );
      if (entry.kind === "get") {
        if (!object) return respond(failure(404, "NoSuchKey"));
        if (headers["if-match"] && headers["if-match"] !== object.etag)
          return respond(failure(412, "PreconditionFailed"));
        const range = /^bytes=(\d+)-(\d+)$/.exec(headers.range ?? "");
        const start = range ? Number(range[1]) : 0;
        const end = range
          ? Math.min(Number(range[2]), object.size - 1)
          : object.size - 1;
        const bytes = object.read(start, end);
        return respond({
          response: {
            statusCode: range ? 206 : 200,
            headers: {
              "content-length": String(bytes.length),
              "content-range": `bytes ${start}-${end}/${object.size}`,
              etag: object.etag,
            },
            body: Readable.from([bytes]),
          },
        });
      }
      if (entry.kind === "copy") {
        const from = state.objects.get(
          decodeURIComponent(source!.slice(source!.indexOf("/") + 1)),
        );
        if (!from) return respond(failure(404, "NoSuchKey"));
        if (
          headers["x-amz-copy-source-if-match"] &&
          headers["x-amz-copy-source-if-match"] !== from.etag
        )
          return respond(failure(412, "PreconditionFailed"));
        if (headers["x-cos-forbid-overwrite"] === "true" && object)
          return respond(failure(409, "FileAlreadyExists"));
        state.objects.set(
          key,
          state.copied({
            ...from,
            tags:
              headers["x-amz-tagging-directive"] === "REPLACE" ? 0 : from.tags,
          }),
        );
        return respond({
          response: {
            statusCode: 200,
            headers: { "content-type": "application/xml" },
            body: Readable.from([
              Buffer.from(
                `<?xml version="1.0" encoding="UTF-8"?><CopyObjectResult><ETag>${from.etag}</ETag><LastModified>2026-10-23T00:00:00.000Z</LastModified></CopyObjectResult>`,
              ),
            ]),
          },
        });
      }
      if (entry.kind === "put") {
        const chunks: Buffer[] = [];
        if (request.body instanceof Uint8Array)
          chunks.push(Buffer.from(request.body));
        else if (typeof request.body === "string")
          chunks.push(Buffer.from(request.body));
        else if (request.body)
          for await (const chunk of request.body as AsyncIterable<Uint8Array>)
            chunks.push(Buffer.from(chunk));
        const bytes = Buffer.concat(chunks);
        state.objects.set(key, {
          size: bytes.length,
          read: (start, end) => bytes.subarray(start, end + 1),
          etag: '"synthetic-adapter-put"',
          crc64: null,
          tags: 0,
          contentType: headers["content-type"] ?? "application/octet-stream",
        });
        return respond(empty(200, { etag: '"synthetic-adapter-put"' }));
      }
      state.objects.delete(key);
      return respond(empty(204));
    },
  };
  return state;
});

// Keep the real SDK commands, middleware and signing; replace only the
// transport of every client the ingest storage builds.
vi.mock(cos.sdk, async (importOriginal) => {
  const actual = await importOriginal<{
    S3Client: new (config: Record<string, unknown>) => object;
  }>();
  class S3Client extends actual.S3Client {
    constructor(config: Record<string, unknown>) {
      super({ ...config, requestHandler: cos.handler });
    }
  }
  return { ...actual, S3Client };
});
// The media adapter must never write: any PUT it made would show here.
vi.mock(cos.adapter, async (importOriginal) => {
  const actual = await importOriginal<{
    s3Storage: (options: Record<string, unknown>) => Plugin;
  }>();
  return {
    ...actual,
    s3Storage: (options: Record<string, unknown>) =>
      actual.s3Storage({
        ...options,
        config: {
          ...(options.config as Record<string, unknown>),
          requestHandler: cos.handler,
        },
      }),
  };
});

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const run = randomUUID();
const password = randomBytes(24).toString("hex");
const BUCKET = "synthetic-ingest-mcp-1250000000";
const UPLOAD_HOST = "cos.upload.example.test";
const SIGNER_ACCESS = "synthetic-ingest-signer-access-key";
const catalogId = `ingest-mcp-catalog-${run}`;
const hex = (value: string | Uint8Array) =>
  createHash("sha256").update(value).digest("hex");
const md5 = (bytes: Uint8Array) => createHash("md5").update(bytes);

let config: SanitizedConfig;
let payload: Payload;
let server: Awaited<ReturnType<typeof serveRoutes>>;
let client: Client;
let parent: string;
let owner: TypedUser;
let automation: TypedUser;
let reviewer: TypedUser;
let ai: TypedUser;
const logged: string[] = [];
/** Every signed address handed out, to look for everywhere else. */
const handedOut: string[] = [];

const adapter = () => payload.db as unknown as PostgresAdapter;
const rowsOf = async (query: ReturnType<typeof sql>) =>
  (await adapter().drizzle.execute(query)).rows;
const reqFor = (user: TypedUser) => createLocalReq({ user }, payload);

const call = async (name: string, args: Json): Promise<Json> => {
  const result = await client.callTool({ name, arguments: args });
  const text = (result.content as { text: string }[])[0]!.text;
  expect(Buffer.byteLength(text)).toBeLessThanOrEqual(ADMIN_MCP_TEXT_CAP_BYTES);
  const envelope = adminMcpEnvelopeSchema.parse(result.structuredContent);
  expect(result.isError === true).toBe(!envelope.ok);
  return envelope as Json;
};
const execute = (op: string, input: Json) =>
  call("admin_execute", { requestId: randomUUID(), op, input });
const read = (op: string, input: Json) => call("admin_read", { op, input });
const preview = (op: string, targets: readonly Json[]) =>
  call("admin_preview", { requestId: randomUUID(), op, targets });
const executeRun = (previewId: string, requestId = randomUUID()) =>
  call("admin_execute_irreversible", { requestId, previewId });
const rowOf = (answer: Json) => answer.data.results[0] as Json;
const refusalOf = (answer: Json) =>
  [
    ...(answer.data?.failed ?? []),
    ...(answer.data?.conflict ?? []),
    ...(answer.data?.unknown ?? []),
  ][0] as Json;

let images = 0;
/** A distinct small JPEG each time, so each has its own content hash. */
const jpegOf = async () => {
  images += 1;
  return sharp({
    create: {
      width: 48 + images,
      height: 32,
      channels: 3,
      background: { r: (images * 37) % 256, g: 120, b: 40 },
    },
  })
    .jpeg()
    .toBuffer();
};

const intentFor = (label: string, bytes: Buffer) => ({
  transferId: hex(`${run}:${label}`),
  catalogId,
  mediaId: `ingest-mcp-${label}-${run}`,
  sha256: hex(bytes),
  bytes: bytes.length,
  mimeType: "image/jpeg",
  md5Base64: md5(bytes).digest("base64"),
  alt: "Synthetic ingested original",
});

/**
 * The uploader's PUT to the signed address, as COS takes it: the signature binds the
 * listed headers, Content-MD5 must match and forbid-overwrite refuses a second write.
 */
const upload = (ticket: Json, bytes: Buffer) => {
  const url = new URL(ticket.upload.url);
  expect(url.host).toBe(`${BUCKET}.${UPLOAD_HOST}`);
  expect(url.searchParams.get("X-Amz-Signature")).toMatch(/^[0-9a-f]{64}$/u);
  handedOut.push(
    ticket.upload.url,
    url.search,
    url.searchParams.get("X-Amz-Signature")!,
  );
  const headers = ticket.upload.headers as Record<string, string>;
  expect(Number(headers["content-length"])).toBe(bytes.length);
  expect(headers["x-cos-forbid-overwrite"]).toBe("true");
  const key = url.pathname.slice(1);
  expect(cos.objects.has(key)).toBe(false);
  cos.objects.set(key, {
    size: bytes.length,
    read: (start, end) => bytes.subarray(start, end + 1),
    etag: `"${md5(bytes).digest("hex")}"`,
    crc64: String(BigInt(`0x${hex(bytes).slice(0, 15)}`)),
    tags: headers["x-cos-tagging"] ? 1 : 0,
    contentType: headers["content-type"]!,
  });
};

/** Start through admin_execute, then the PUT: what the upload command does. */
const staged = async (label: string) => {
  const bytes = await jpegOf();
  const intent = intentFor(label, bytes);
  const answer = await execute("media.ingest_start", intent);
  expect(answer).toMatchObject({ ok: true });
  const ticket = rowOf(answer);
  expect(ticket.state).toBe("upload");
  upload(ticket, bytes);
  return { intent, bytes, ticket };
};

const mediaRows = async (mediaId: string) =>
  rowsOf(sql`SELECT id, catalog_id FROM media WHERE media_id = ${mediaId}`);

beforeAll(async () => {
  parent = await mkdtemp(path.join(tmpdir(), "moya-cms-ingest-mcp-"));
  vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", "");
  vi.stubEnv("COMMUNITY_OPERATOR_TOKEN", "");
  vi.stubEnv("CMS_STORAGE_MODE", "cos");
  vi.stubEnv("CMS_COS_ENDPOINT", "https://cos.admin.example.test");
  vi.stubEnv("CMS_COS_REGION", "synthetic-region");
  vi.stubEnv("CMS_COS_BUCKET", BUCKET);
  vi.stubEnv("CMS_COS_ACCESS_KEY_ID", "synthetic-access-key");
  vi.stubEnv("CMS_COS_SECRET_ACCESS_KEY", "synthetic-secret-key");
  vi.stubEnv("CMS_CATALOG_INGEST_SIGNER_ACCESS_KEY_ID", SIGNER_ACCESS);
  vi.stubEnv(
    "CMS_CATALOG_INGEST_SIGNER_SECRET_ACCESS_KEY",
    "synthetic-ingest-signer-secret-key",
  );
  vi.stubEnv("CMS_CATALOG_INGEST", "on");
  vi.stubEnv("CMS_CATALOG_INGEST_UPLOAD_ENDPOINT", `https://${UPLOAD_HOST}`);
  config = await (await import("admin/config")).default;
  payload = await getPayload({ config });
  for (const level of [
    "fatal",
    "error",
    "warn",
    "info",
    "debug",
    "trace",
  ] as const)
    vi.spyOn(payload.logger, level).mockImplementation(((
      ...args: unknown[]
    ) => {
      logged.push(JSON.stringify(args));
    }) as never);
  for (const level of ["log", "info", "warn", "error", "debug"] as const)
    vi.spyOn(console, level).mockImplementation((...args: unknown[]) => {
      logged.push(args.map(String).join(" "));
    });
  const account = (name: string, role: string) =>
    payload.create({
      collection: "users",
      overrideAccess: true,
      data: {
        email: `ingest-mcp-${name}-${run}@example.invalid`,
        password,
        role: role as never,
        scopeCatalogIds: [catalogId],
      },
    });
  owner = await account("owner", "owner");
  automation = await account("automation", "automation");
  reviewer = await account("reviewer", "reviewer");
  ai = await account("ai", "ai_operator");
  const secret = randomBytes(32).toString("hex");
  await payload.create({
    collection: "payload-mcp-api-keys",
    overrideAccess: true,
    data: {
      user: ai.id,
      label: "synthetic-ingest-full",
      enableAPIKey: true,
      apiKey: secret,
      toolProfile: "full",
    } as never,
  });
  server = await serveRoutes(config);
  client = (
    await connectClient(server.endpoint, {
      authorization: ["Bearer", secret].join(" "),
    })
  ).client;
}, 60_000);

beforeEach(() => {
  cos.before = undefined;
  cos.copied = (object) => object;
  vi.stubEnv("CMS_CATALOG_INGEST", "on");
});

afterAll(async () => {
  await client?.close();
  await server?.close();
  await payload?.destroy();
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
  if (parent) await rm(parent, { recursive: true, force: true });
});

describe("the byte channel in admin_whoami", () => {
  it("is upload only, and open while CMS_CATALOG_INGEST is on", async () => {
    const rest = ADMIN_MCP_BYTE_WORK.filter((work) => work !== "upload");
    expect((await call("admin_whoami", {})).data.byteChannel).toEqual({
      available: true,
      directions: ["upload"],
      unavailable: rest,
    });
    vi.stubEnv("CMS_CATALOG_INGEST", "off");
    expect((await call("admin_whoami", {})).data.byteChannel).toEqual({
      available: false,
      directions: ["upload"],
      unavailable: rest,
    });
  });
});

describe("while CMS_CATALOG_INGEST is off", () => {
  it("answers NOT_AVAILABLE, naming ingest_off, on every upload op and every tool", async () => {
    const intent = intentFor("gate", await jpegOf());
    vi.stubEnv("CMS_CATALOG_INGEST", "off");
    const off = {
      ok: false,
      code: "NOT_AVAILABLE",
      data: { unavailable: "ingest_off" },
    };
    const mark = cos.requests.length;
    expect(await execute("media.ingest_start", intent)).toMatchObject(off);
    expect(await execute("media.ingest_abandon", intent)).toMatchObject(off);
    expect(await preview("media.ingest_complete", [intent])).toMatchObject(off);
    expect(
      await read("media.ingest_verify", { mediaId: intent.mediaId }),
    ).toMatchObject(off);
    // The index files them under the same reason.
    const index = await call("admin_actions", {});
    const unavailable = (index.data.groups as Json[]).flatMap(
      (group) => group.unavailable?.ingest_off ?? [],
    );
    expect(unavailable.map((row: string) => row.split("(")[0]).sort()).toEqual([
      "media.ingest_abandon",
      "media.ingest_complete",
      "media.ingest_start",
      "media.ingest_verify",
    ]);
    expect(cos.requests.slice(mark)).toEqual([]);
    expect(await mediaRows(intent.mediaId)).toEqual([]);
  });
});

describe("an upload through the four ops", () => {
  it("signs one staging PUT, registers only through a run, then answers registered", async () => {
    const { intent, ticket } = await staged("whole");
    // A row of admin_execute: its index, and the start result itself.
    expect(Object.keys(ticket).sort()).toEqual([
      "index",
      "ingestId",
      "state",
      "upload",
    ]);
    expect(ticket.ingestId).toMatch(/^[0-9a-f]{64}$/u);
    expect(
      new URL(ticket.upload.url).searchParams
        .get("X-Amz-Credential")
        ?.split("/")[0],
    ).toBe(SIGNER_ACCESS);
    expect(Date.parse(ticket.upload.expiresAt)).toBeGreaterThan(Date.now());

    // A plain call cannot complete it, and neither can its own run function.
    const direct = await execute("media.ingest_complete", intent);
    expect(direct).toMatchObject({
      ok: false,
      code: "USE_EXECUTE_IRREVERSIBLE",
    });
    await expect(
      adminOpMeta["media.ingest_complete"].run!(intent, {
        req: await reqFor(ai),
        key: {} as never,
        requestKey: `${run}:direct`,
      }),
    ).rejects.toThrow("RUN_ADMISSION_REQUIRED");
    expect(await mediaRows(intent.mediaId)).toEqual([]);

    const planned = await preview("media.ingest_complete", [intent]);
    expect(planned).toMatchObject({
      ok: true,
      data: {
        op: "media.ingest_complete",
        class: "irreversible",
        count: 1,
        sealed: true,
        consequences: ["identity_bound_permanently"],
      },
    });
    expect(await mediaRows(intent.mediaId)).toEqual([]);
    const done = await executeRun(planned.data.previewId);
    expect(done).toMatchObject({ ok: true, state: "succeeded", done: 1 });
    const echo = rowOf(done);
    expect(echo).toMatchObject({
      reused: false,
      validatedBytes: intent.bytes,
      validatedSha256: intent.sha256,
      media: { mediaId: intent.mediaId, catalogId, sha256: intent.sha256 },
    });
    const [row] = await mediaRows(intent.mediaId);
    expect(echo.id).toBe(row!.id);
    // The staging object is gone once its bytes are registered.
    expect(cos.objects.has(new URL(ticket.upload.url).pathname.slice(1))).toBe(
      false,
    );

    // Start again: the image is there, so nothing is left to upload.
    const again = await execute("media.ingest_start", intent);
    expect(again).toMatchObject({ ok: true, meta: { replayed: true } });
    expect(again.data.already_applied).toHaveLength(1);
    expect(rowOf(again)).toMatchObject({
      state: "registered",
      media: { id: row!.id, mediaId: intent.mediaId },
    });
    expect(rowOf(again)).not.toHaveProperty("upload");

    // The same completion again, as a repeat after a lost answer: already applied.
    const repeat = await preview("media.ingest_complete", [intent]);
    expect(await executeRun(repeat.data.previewId)).toMatchObject({
      ok: true,
      state: "succeeded",
    });
    expect(await mediaRows(intent.mediaId)).toHaveLength(1);

    const verified = await read("media.ingest_verify", {
      mediaId: intent.mediaId,
    });
    expect(verified).toMatchObject({
      ok: true,
      data: {
        intact: true,
        validatedBytes: intent.bytes,
        validatedSha256: intent.sha256,
        media: { mediaId: intent.mediaId },
      },
    });
    expect(verified.untrusted).toEqual(
      expect.arrayContaining(["/data/media/alt", "/data/media/mediaId"]),
    );
    expect(
      (await read("media.ingest_verify", { mediaId: `missing-${run}` })).code,
    ).toBe("NOT_FOUND");
  });

  it("refuses a completion with nothing staged, and registers nothing", async () => {
    const intent = intentFor("unstaged", await jpegOf());
    const planned = await preview("media.ingest_complete", [intent]);
    const answer = await executeRun(planned.data.previewId);
    expect(answer).toMatchObject({ ok: false });
    expect(refusalOf(answer)).toMatchObject({ code: "INGEST_NOT_UPLOADED" });
    expect(await mediaRows(intent.mediaId)).toEqual([]);
  });

  it("abandons the caller's own staged bytes, and says when nothing was there", async () => {
    const { intent, ticket } = await staged("abandon");
    const key = new URL(ticket.upload.url).pathname.slice(1);
    expect(cos.objects.has(key)).toBe(true);
    const abandoned = await execute("media.ingest_abandon", intent);
    expect(abandoned).toMatchObject({ ok: true });
    expect(rowOf(abandoned)).toEqual({
      index: 0,
      ingestId: ticket.ingestId,
      state: "abandoned",
    });
    expect(cos.objects.has(key)).toBe(false);
    expect(rowOf(await execute("media.ingest_abandon", intent))).toEqual({
      index: 0,
      ingestId: ticket.ingestId,
      state: "absent",
    });
    expect(await mediaRows(intent.mediaId)).toEqual([]);
  });
});

/*
 * article-own-pictures-v1 (#553): the same four ops take a picture of an Article's own,
 * which names its use and its rights in place of a Catalog record.
 */
describe("a picture of an Article's own through the four ops", () => {
  const facts = {
    credit: "合成博物馆",
    source: "合成博物馆官网",
    sourceUrl: "https://museum.example.invalid/show",
    rightsState: "official_unconfirmed",
  };
  const pictureIntent = (label: string, bytes: Buffer, picture: Json) => {
    const { catalogId: _record, ...intent } = intentFor(label, bytes);
    void _record;
    return { ...intent, use: "article", picture };
  };

  it("is refused before an address is signed where it does not say whose it is", async () => {
    const bytes = await jpegOf();
    const mark = cos.requests.length;
    const { catalogId: _record, ...nobody } = intentFor("nobody", bytes);
    void _record;
    for (const intent of [
      nobody,
      pictureIntent("no-source", bytes, { ...facts, source: undefined }),
      { ...pictureIntent("two-homes", bytes, facts), catalogId },
    ])
      expect(await execute("media.ingest_start", intent)).toMatchObject({
        ok: false,
        code: "INPUT_INVALID",
      });
    const leaking = await execute(
      "media.ingest_start",
      pictureIntent("leaking", bytes, {
        ...facts,
        sourceUrl: `${facts.sourceUrl}?signature=${"0".repeat(8)}`,
      }),
    );
    expect(refusalOf(leaking)).toMatchObject({
      code: "ARTICLE_PICTURE_LINK_REFUSED",
      fields: ["sourceUrl"],
    });
    expect(cos.requests.slice(mark)).toEqual([]);
  });

  it("is signed, registered through a run, and read back with its facts and no record", async () => {
    const bytes = await jpegOf();
    const intent = pictureIntent("own-picture", bytes, facts);
    const started = await execute("media.ingest_start", intent);
    expect(started).toMatchObject({ ok: true });
    upload(rowOf(started), bytes);
    const planned = await preview("media.ingest_complete", [intent]);
    const done = await executeRun(planned.data.previewId);
    expect(done).toMatchObject({ ok: true, state: "succeeded" });
    const { media } = rowOf(done);
    expect(media).toMatchObject({
      mediaId: intent.mediaId,
      use: "article",
      picture: facts,
      sha256: intent.sha256,
    });
    expect(media).not.toHaveProperty("catalogId");
    const [row] = await rowsOf(
      sql`SELECT use, credit, source, source_url, rights_state, licence_url FROM media WHERE media_id = ${intent.mediaId}`,
    );
    expect(row).toEqual({
      use: "article",
      credit: facts.credit,
      source: facts.source,
      source_url: facts.sourceUrl,
      rights_state: facts.rightsState,
      licence_url: null,
    });
    // The same intent again finds it, and one that says otherwise of it does not.
    expect(rowOf(await execute("media.ingest_start", intent))).toMatchObject({
      state: "registered",
    });
    expect(
      refusalOf(
        await execute("media.ingest_start", {
          ...intent,
          picture: { ...facts, credit: "另一家" },
        }),
      ),
    ).toMatchObject({ code: "MEDIA_IDENTITY_CONFLICT" });
    expect(
      await read("media.ingest_verify", { mediaId: intent.mediaId }),
    ).toMatchObject({ ok: true, data: { intact: true } });
  });

  it("is refused to an automation account, whose scope names records alone", async () => {
    const intent = pictureIntent("automation", await jpegOf(), facts);
    const routes = config.endpoints as {
      path: string;
      custom?: { catalogIngest?: { start: (...args: unknown[]) => unknown } };
    }[];
    const { start } = routes.find(
      ({ path }) => path === "/editorial/media-ingest/start",
    )!.custom!.catalogIngest!;
    await expect(start(await reqFor(automation), intent)).rejects.toMatchObject(
      {
        code: "INGEST_FORBIDDEN",
      },
    );
  });
});

describe("who may upload", () => {
  const contextFor = async (user: TypedUser): Promise<AdminOpContext> => ({
    req: await reqFor(user),
    key: {} as never,
    requestKey: `${run}:${randomUUID()}`,
  });

  it("refuses a reviewer and an automation account before anything is read", async () => {
    const intent = intentFor("refused", await jpegOf());
    const mark = cos.requests.length;
    for (const [role, user] of [
      ["reviewer", reviewer],
      ["automation", automation],
    ] as const) {
      for (const op of ["media.ingest_start", "media.ingest_abandon"] as const)
        expect(
          await runTarget(
            adminOpMeta[op],
            intent,
            0,
            await contextFor(user),
            "reversible",
          ),
          `${op} ${role}`,
        ).toMatchObject({ state: "failed", code: "AUTHORIZATION_REQUIRED" });
      expect(
        await runTarget(
          adminOpMeta["media.ingest_complete"],
          intent,
          0,
          { ...(await contextFor(user)), run: issueRunTicket(randomUUID()) },
          "irreversible",
        ),
        `complete ${role}`,
      ).toMatchObject({ state: "failed", code: "AUTHORIZATION_REQUIRED" });
      expect(
        await adminOpMeta["media.ingest_verify"].run!(
          { mediaId: intent.mediaId },
          await contextFor(user),
        ),
        `verify ${role}`,
      ).toMatchObject({ ok: false, code: "NOT_FOUND" });
    }
    expect(cos.requests.slice(mark)).toEqual([]);
    // The Owner may, as the operator AI does.
    const allowed = await runTarget(
      adminOpMeta["media.ingest_start"],
      intent,
      0,
      await contextFor(owner),
      "reversible",
    );
    expect(allowed).toMatchObject({ state: "applied", code: "OK" });
    handedOut.push(String((allowed.result as Json).upload.url));
  });
});

describe("a run of completions", () => {
  // Each completion can take up to the 45 s ingest deadline, most of a 60 s lease,
  // so one execute call starts at most four, and the rest go on with next.
  it("runs in slices of at most four targets a call, and finishes on the next", async () => {
    const intents: Json[] = [];
    for (let index = 0; index < 6; index += 1)
      intents.push((await staged(`slice-${index}`)).intent);
    const planned = await preview("media.ingest_complete", intents);
    expect(planned).toMatchObject({ ok: true, data: { count: 6 } });
    const first = await executeRun(planned.data.previewId);
    expect(first).toMatchObject({
      ok: false,
      code: "IN_PROGRESS",
      state: "running",
      done: 4,
      total: 6,
      remaining: 2,
    });
    expect(first.data.applied).toHaveLength(4);
    expect(first.next).toMatchObject({
      tool: "admin_execute_irreversible",
      args: { runId: planned.data.previewId },
    });
    const second = await call(first.next.tool, first.next.args);
    expect(second).toMatchObject({ ok: true, state: "succeeded", done: 6 });
    for (const intent of intents)
      expect(await mediaRows(intent.mediaId), intent.mediaId).toHaveLength(1);
  });
});

describe("the signed staging address", () => {
  // Last: by now every op above has run, and each address it handed out is listed.
  it("never reaches an audit row, a run record, a receipt or a log", async () => {
    expect(handedOut.length).toBeGreaterThan(10);
    const needles = [
      ...handedOut,
      "X-Amz-Signature",
      "X-Amz-Credential",
      `${BUCKET}.${UPLOAD_HOST}`,
    ];
    const tables = [
      "mcp_audit_events",
      "mcp_runs",
      "mcp_run_targets",
      "editorial_receipts",
    ];
    for (const table of tables) {
      const rows = await rowsOf(
        sql`SELECT row_to_json(t)::text AS row FROM ${sql.identifier(table)} t`,
      );
      if (table !== "editorial_receipts")
        expect(rows.length, table).toBeGreaterThan(0);
      const text = rows.map(({ row }) => String(row)).join("\n");
      for (const needle of needles)
        expect(text.includes(needle), `${table}: ${needle.slice(0, 40)}`).toBe(
          false,
        );
    }
    // The runs above are among the rows read: what they froze holds no address.
    const runs = await rowsOf(sql`
      SELECT count(*)::int AS n FROM mcp_runs WHERE op = 'media.ingest_complete'`);
    expect(Number(runs[0]!.n)).toBeGreaterThanOrEqual(4);
    const text = logged.join("\n");
    for (const needle of needles)
      expect(text.includes(needle), `log: ${needle.slice(0, 40)}`).toBe(false);
  });
});
