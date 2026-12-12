import { createHash, randomUUID } from "node:crypto";
import { once } from "node:events";
import { mkdtemp, rm } from "node:fs/promises";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

import { CommunitySessionService } from "@moya/api";
import { FilesystemPublishingMediaStore } from "@moya/backend-production/internal/publishing-media-store";
import { createBackendApplication } from "@moya/backend-runtime";
import { createDevelopmentPublishingDirectUploads } from "@moya/backend-runtime/internal/publishing-direct-upload";
import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import {
  PostgresAuthorCommunityAdapter,
  PostgresCommunityIdentityAdapter,
  PostgresPublishingDirectUploadAdapter,
  PostgresWorkPublishingAdapter,
  runCommunityMigrations,
} from "@moya/community-postgres";
import {
  PUBLISHING_DIRECT_UPLOAD_MAX_PARTS,
  PUBLISHING_DIRECT_UPLOAD_PART_BYTES,
  PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES,
} from "@moya/contracts/publishing-direct-upload-protocol";
import {
  publishingDirectUploadPartGrantSchema,
  publishingDirectUploadStateSchema,
  publishingMediaItemSchema,
  publishingSessionSchema,
} from "@moya/contracts/schemas";
import {
  afterAll,
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";

import {
  assertSyntheticTestDatabaseUrl,
  requireSyntheticTestDatabaseUrl,
} from "./synthetic-test-database.js";
import { cleanupPublishingData } from "./work-publishing-content-cases.js";

import type { RequestListener, Server } from "node:http";

const target = requireSyntheticTestDatabaseUrl();
const pool = createPostgresPool(parsePostgresConfig({ DATABASE_URL: target }));
const guard = (await import(
  new URL("../../../scripts/disposable-test-target.mjs", import.meta.url).href
)) as {
  disposableTestTargetProbeSql: string;
  assertDisposableTestTarget(rows: unknown, database: string): string;
};
const migrations = fileURLToPath(
  new URL("../../../database/community-migrations/", import.meta.url),
);
const publishing = "/v1/community/publishing";
const storagePartSize = PUBLISHING_DIRECT_UPLOAD_PART_BYTES;
const smallPartSize = PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES;
const digest = (bytes: Uint8Array) =>
  createHash("sha256").update(bytes).digest("hex");

interface Actor {
  readonly id: string;
  readonly token: string;
}

let server: Server | undefined;
let directory: string | undefined;
let origin: string;
let direct: ReturnType<typeof createDevelopmentPublishingDirectUploads>;
let media: FilesystemPublishingMediaStore;
let owner: Actor;
let other: Actor;
const fixtureIds: string[] = [];
const identity = new PostgresCommunityIdentityAdapter(pool);
let application: RequestListener = (_request, response) => {
  response.writeHead(503).end();
};

beforeAll(async () => {
  guard.assertDisposableTestTarget(
    (await pool.query(guard.disposableTestTargetProbeSql)).rows,
    assertSyntheticTestDatabaseUrl(target),
  );
  await runCommunityMigrations(pool, migrations);
  directory = await mkdtemp(join(tmpdir(), "work-publishing-direct-"));
  media = await FilesystemPublishingMediaStore.open(directory, {
    temporaryRoots: [],
  });
  const listener = createServer((request, response) =>
    application(request, response),
  );
  server = listener;
  const listening = once(listener, "listening");
  listener.listen(0, "127.0.0.1");
  await listening;
  const address = listener.address();
  if (address === null || typeof address === "string")
    throw new Error("Synthetic HTTP listener unavailable");
  origin = "http://127.0.0.1:" + address.port;
  createDirectApplication();
});

function createDirectApplication() {
  if (directory === undefined)
    throw new Error("Synthetic media directory unavailable");
  direct = createDevelopmentPublishingDirectUploads({
    port: new PostgresPublishingDirectUploadAdapter(pool),
    media,
    directory,
    origin,
  });
  application = createBackendApplication({
    nodeEnv: "development",
    communityIdentityPort: identity,
    authorCommunityPort: new PostgresAuthorCommunityAdapter(pool),
    workPublishingPort: new PostgresWorkPublishingAdapter(pool),
    publishingMediaStore: media,
    publishingMediaProcessor: {
      process: async () => {
        throw new Error(
          "The upload integration test does not run publishing jobs",
        );
      },
    },
    developmentPublishingDirectUploads: direct,
  });
}

async function fixtureActor(): Promise<Actor> {
  const value = randomUUID().replaceAll("-", "");
  const id = "user-" + value;
  const handle = "direct-" + value.slice(0, 22);
  await pool.query(
    "INSERT INTO community.public_users(id,handle,display_name) VALUES($1,$2,'合成直传验证')",
    [id, handle],
  );
  fixtureIds.push(id);
  await pool.query(
    "INSERT INTO community.development_accounts(user_id,label) VALUES($1,'Synthetic direct upload')",
    [id],
  );
  const grant = await new CommunitySessionService(
    identity,
  ).signInDevelopmentAccount(handle);
  if (grant === null)
    throw new Error("Synthetic publishing session unavailable");
  return { id, token: grant.token };
}

beforeEach(async () => {
  owner = await fixtureActor();
  other = await fixtureActor();
});

afterEach(async () => {
  if (fixtureIds.length === 0) return;
  const ids = [...fixtureIds];
  await pool.query(
    "DELETE FROM community.publishing_direct_upload_tasks WHERE owner_id=ANY($1::text[])",
    [ids],
  );
  await cleanupPublishingData(pool, ids);
  await pool.query(
    "DELETE FROM community.author_command_receipts WHERE actor_id=ANY($1::text[])",
    [ids],
  );
  await pool.query(
    "DELETE FROM community.author_events WHERE actor_id=ANY($1::text[])",
    [ids],
  );
  await pool.query(
    "DELETE FROM community.sessions WHERE user_id=ANY($1::text[])",
    [ids],
  );
  await pool.query(
    "DELETE FROM community.development_accounts WHERE user_id=ANY($1::text[])",
    [ids],
  );
  await pool.query(
    "DELETE FROM community.public_users WHERE id=ANY($1::text[])",
    [ids],
  );
  fixtureIds.length = 0;
  for (const { storageKey } of (await media.listBlobs({ limit: 1000 })).entries)
    await media.remove(storageKey);
});

afterAll(async () => {
  try {
    if (server?.listening) {
      const listener = server;
      await new Promise<void>((resolve, reject) =>
        listener.close((error) => (error ? reject(error) : resolve())),
      ).finally(() => listener.closeAllConnections());
    }
  } finally {
    try {
      if (directory !== undefined)
        await rm(directory, { recursive: true, force: true });
    } finally {
      await pool.end();
    }
  }
});

function api(path: string, actor?: Actor, body?: object, asserted = actor?.id) {
  const headers = new Headers();
  if (actor !== undefined)
    headers.set("Authorization", "Bearer " + actor.token);
  if (body !== undefined) {
    headers.set("Content-Type", "application/json");
    if (asserted !== undefined) headers.set("x-author-account", asserted);
  }
  return fetch(origin + publishing + path, {
    method: body === undefined ? "GET" : "POST",
    headers,
    redirect: "error",
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    signal: AbortSignal.timeout(5000),
  });
}

async function register(byteSize: number) {
  const sessionResponse = await api("/sessions", owner, {
    requestId: randomUUID(),
    workId: null,
  });
  expect(sessionResponse.status).toBe(201);
  const session = publishingSessionSchema.parse(await sessionResponse.json());
  const itemResponse = await api("/items", owner, {
    requestId: randomUUID(),
    holder: { sessionId: session.id },
    kind: "static",
    qualityMode: "original",
    components: [{ role: "still", byteSize, contentType: "image/jpeg" }],
  });
  expect(itemResponse.status).toBe(201);
  const item = publishingMediaItemSchema.parse(await itemResponse.json());
  const component = item.components[0];
  if (component === undefined)
    throw new Error("Synthetic publishing component unavailable");
  return { itemId: item.id, componentId: component.id };
}

function launchCommand(bytes: Uint8Array) {
  return {
    requestId: randomUUID(),
    byteSize: bytes.length,
    sha256: digest(bytes),
  };
}

const directPath = (componentId: string) => "/direct-uploads/" + componentId;

async function readState(response: Response) {
  expect(response.status).toBe(200);
  expect(response.headers.get("cache-control")).toContain("no-store");
  return publishingDirectUploadStateSchema.parse(await response.json());
}

async function part(
  componentId: string,
  taskId: string,
  partNumber: number,
): Promise<string> {
  const response = await api(directPath(componentId) + "/parts", owner, {
    taskId,
    partNumber,
  });
  // Never display the grant, including on a schema or request failure.
  expect(response.status).toBe(200);
  expect(response.headers.get("cache-control")).toContain("no-store");
  const parsed = publishingDirectUploadPartGrantSchema.safeParse(
    await response.json(),
  );
  if (!parsed.success) throw new Error("Invalid synthetic part grant");
  if (new URL(parsed.data.url).origin !== origin)
    throw new Error("Synthetic part grant points outside the test listener");
  return parsed.data.url;
}

async function put(grant: string, bytes: Uint8Array): Promise<number> {
  try {
    const response = await fetch(grant, {
      method: "PUT",
      headers: { "Content-Type": "application/octet-stream" },
      body: Uint8Array.from(bytes),
      redirect: "error",
      signal: AbortSignal.timeout(10_000),
    });
    await response.arrayBuffer();
    return response.status;
  } catch {
    throw new Error("Synthetic part upload failed");
  }
}

async function countOriginals(ownerId: string) {
  const result = await pool.query<{ total: string }>(
    "SELECT count(*)::text AS total FROM community.media_blobs WHERE owner_id=$1 AND purpose='original'",
    [ownerId],
  );
  return Number(result.rows[0]?.total);
}

describe("Development Original direct upload over real HTTP and PostgreSQL", () => {
  it("resumes a small plan without the preference after a restart and accepts only its exact parts", async () => {
    // Match the pilot image length and make each part distinguishable during reassembly.
    const bytes = Buffer.alloc(8_408_043);
    for (let offset = 0; offset < bytes.length; offset += smallPartSize)
      bytes.fill(
        offset / smallPartSize + 1,
        offset,
        Math.min(offset + smallPartSize, bytes.length),
      );
    const start = launchCommand(bytes);
    const taskId = start.requestId;
    const { componentId } = await register(bytes.length);
    const path = directPath(componentId);
    const state = {
      status: "open",
      taskId,
      partBytes: smallPartSize,
      partCount: 9,
      receivedParts: [],
    };
    await expect(
      readState(
        await api(path, owner, {
          ...start,
          preferredPartBytes: smallPartSize,
        }),
      ),
    ).resolves.toEqual(state);
    const publish = vi.fn(async () => {});
    const now = new Date();
    await expect(
      new PostgresPublishingDirectUploadAdapter(pool).acceptPart(
        taskId,
        { partNumber: 1, byteSize: bytes.length },
        new Date(now.getTime() + 60_000),
        publish,
        now,
      ),
    ).resolves.toBe(false);
    expect(publish).not.toHaveBeenCalled();
    const putPart = async (number: number) => {
      const offset = (number - 1) * smallPartSize;
      expect(
        await put(
          await part(componentId, taskId, number),
          bytes.subarray(offset, offset + smallPartSize),
        ),
      ).toBe(204);
    };
    for (const number of [1, 2, 4, 5]) await putPart(number);
    createDirectApplication();
    const resumed = await readState(await api(path, owner, start));
    expect(resumed).toEqual({
      ...state,
      receivedParts: [1, 2, 4, 5],
    });
    if (resumed.status !== "open") throw new Error("Expected an open task");
    for (let number = 1; number <= resumed.partCount; number++)
      if (!resumed.receivedParts.includes(number)) await putPart(number);
    await expect(readState(await api(path, owner, start))).resolves.toEqual({
      ...state,
      receivedParts: [1, 2, 3, 4, 5, 6, 7, 8, 9],
    });
    await readState(await api(path + "/complete", owner, { taskId }));
    await vi.waitFor(async () => {
      await expect(
        readState(await api(path, owner, start)),
      ).resolves.toMatchObject({
        status: "committed",
        result: {
          componentId,
          receivedBytes: bytes.length,
          sha256: start.sha256,
        },
      });
    });
    expect(await countOriginals(owner.id)).toBe(1);
  });

  it("selects the small plan up to exactly 512 parts and uses the legacy plan beyond it", async () => {
    const limit = smallPartSize * PUBLISHING_DIRECT_UPLOAD_MAX_PARTS;
    for (const byteSize of [limit, limit + 1]) {
      // Model a larger site limit on this disposable component only. No global settings change.
      const { componentId } = await register(1);
      await pool.query(
        "UPDATE community.media_components SET declared_bytes=$2 WHERE id=$1 AND owner_id=$3",
        [componentId, byteSize, owner.id],
      );
      const start = {
        requestId: randomUUID(),
        byteSize,
        sha256: "a".repeat(64),
        preferredPartBytes: smallPartSize,
      };
      const partBytes = byteSize === limit ? smallPartSize : storagePartSize;
      await expect(
        readState(await api(directPath(componentId), owner, start)),
      ).resolves.toMatchObject({
        status: "open",
        partBytes,
        partCount: Math.ceil(byteSize / partBytes),
      });
    }
  });

  it("resumes after an interrupted upload and commits one durable original across repeated Complete", async () => {
    const bytes = Buffer.alloc(storagePartSize + 3, 35);
    const start = launchCommand(bytes);
    const { componentId } = await register(bytes.length);
    const path = directPath(componentId);
    expect((await api("/direct-upload-capabilities")).status).toBe(401);
    const capabilities = await api("/direct-upload-capabilities", owner);
    expect(capabilities.status).toBe(200);
    expect(await capabilities.json()).toEqual({
      available: true,
      preferredPartBytes: smallPartSize,
    });
    expect((await api(path, owner, start, other.id)).status).toBe(401);
    expect((await api(path, other, start)).status).toBe(404);

    const taskId = start.requestId;
    const state = {
      status: "open",
      taskId,
      partBytes: storagePartSize,
      partCount: 2,
      receivedParts: [],
    };
    await expect(readState(await api(path, owner, start))).resolves.toEqual(
      state,
    );
    expect(
      (await api(path + "/parts", other, { taskId, partNumber: 1 })).status,
    ).toBe(404);
    expect(
      (await api(path + "/parts", owner, { taskId, partNumber: 3 })).status,
    ).toBe(422);
    const secondPart = await part(componentId, taskId, 2);
    expect(
      await put(
        secondPart,
        bytes.subarray(storagePartSize, storagePartSize + 2),
      ),
    ).toBe(404);
    await expect(
      readState(await api(path + "/complete", owner, { taskId })),
    ).resolves.toEqual(state);
    expect(
      await put(
        await part(componentId, taskId, 1),
        bytes.subarray(0, storagePartSize),
      ),
    ).toBe(204);
    // A new runtime instance uses the same database and staging directory.
    createDirectApplication();
    expect(await put(secondPart, bytes.subarray(storagePartSize))).toBe(404);
    await expect(
      readState(
        await api(path, owner, {
          ...start,
          preferredPartBytes: smallPartSize,
        }),
      ),
    ).resolves.toEqual({
      ...state,
      receivedParts: [1],
    });
    expect(await countOriginals(owner.id)).toBe(0);
    expect(
      await put(
        await part(componentId, taskId, 2),
        bytes.subarray(storagePartSize),
      ),
    ).toBe(204);

    const initial = await Promise.all(
      [1, 2].map(async () =>
        readState(await api(path + "/complete", owner, { taskId })),
      ),
    );
    for (const result of initial)
      expect(["finalizing", "committed"]).toContain(result.status);
    let receipt: unknown;
    await vi.waitFor(async () => {
      const settled = await readState(
        await api(path + "/complete", owner, { taskId }),
      );
      expect(settled).toMatchObject({
        status: "committed",
        result: {
          componentId,
          receivedBytes: bytes.length,
          sha256: start.sha256,
        },
      });
      receipt = settled;
    });
    await expect(readState(await api(path, owner, start))).resolves.toEqual(
      receipt,
    );
    expect(await countOriginals(owner.id)).toBe(1);
    const originals = (await media.listBlobs({ limit: 10 })).entries;
    expect(originals.map((entry) => entry.byteSize)).toEqual([bytes.length]);
  });

  it("refuses an already issued part grant after owner cancellation and sweeps the private stage", async () => {
    const bytes = Buffer.from("synthetic original");
    const { itemId, componentId } = await register(bytes.length);
    const start = launchCommand(bytes);
    const taskId = start.requestId;
    await readState(await api(directPath(componentId), owner, start));
    const grant = await part(componentId, taskId, 1);
    const cancellation = await api("/items/" + itemId + "/cancel", owner, {
      requestId: randomUUID(),
    });
    expect(cancellation.status).toBe(200);
    expect(await put(grant, bytes)).toBe(404);
    expect(await countOriginals(owner.id)).toBe(0);
    await direct.service.cleanup();
    const rows = (
      await pool.query<{ cleaned: boolean }>(
        "SELECT cleaned_at IS NOT NULL AS cleaned FROM community.publishing_direct_upload_tasks WHERE id=$1::uuid",
        [taskId],
      )
    ).rows;
    expect(rows).toEqual([{ cleaned: true }]);
  });

  it("abandons wrong content of the declared size without keeping an immutable blob", async () => {
    const original = Buffer.from("source");
    const wrong = Buffer.from("alter!");
    const { componentId } = await register(original.length);
    const start = launchCommand(original);
    const taskId = start.requestId;
    const path = directPath(componentId);
    await readState(await api(path, owner, start));
    expect(await put(await part(componentId, taskId, 1), wrong)).toBe(204);
    await expect(
      readState(await api(path + "/complete", owner, { taskId })),
    ).resolves.toEqual({
      status: "finalizing",
      taskId,
    });
    await vi.waitFor(async () => {
      const rows = (
        await pool.query<{ state: string }>(
          "SELECT state FROM community.publishing_direct_upload_tasks WHERE id=$1::uuid",
          [taskId],
        )
      ).rows;
      expect(rows).toEqual([{ state: "ended" }]);
    });
    expect((await api(path + "/complete", owner, { taskId })).status).toBe(409);
    expect(await countOriginals(owner.id)).toBe(0);
    expect((await media.listBlobs({ limit: 10 })).entries).toHaveLength(0);
  });
});
