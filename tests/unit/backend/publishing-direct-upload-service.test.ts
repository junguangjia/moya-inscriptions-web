import { createHash } from "node:crypto";

import { PUBLISHING_DIRECT_UPLOAD_PART_BYTES } from "@moya/contracts/schemas";
import { describe, expect, it, vi } from "vitest";

import { CommunityNotFoundError } from "../../../services/api/src/modules/community/application/errors/community-request-errors.js";
import { PublishingDirectUploadService } from "../../../services/api/src/modules/community/application/services/publishing-direct-upload-service.js";

import type { PublishingUploadResult } from "@moya/contracts";
import type {
  PublishingDirectStaging,
  PublishingDirectTask,
  PublishingDirectUploadPort,
} from "../../../services/api/src/modules/community/application/ports/publishing-direct-upload-port.js";
import type {
  PublishingMediaStorePort,
  PublishingMediaWriteResult,
} from "../../../services/api/src/modules/community/application/ports/publishing-media-store-port.js";

const owner = "user-" + "a".repeat(32);
const other = "user-" + "b".repeat(32);
const componentId = "media-component-" + "c".repeat(32);
const itemId = "media-item-" + "d".repeat(32);
const taskId = "11111111-1111-4111-8111-111111111111";
const now = new Date("2026-12-06T12:00:00Z");
const origin = "https://staging.example.invalid";
const storageKey = "blobs/aa/bb/" + "e".repeat(32);
const partBytes = PUBLISHING_DIRECT_UPLOAD_PART_BYTES;

const sha256 = (bytes: Uint8Array) =>
  createHash("sha256").update(bytes).digest("hex");

const hold = () => {
  let release = () => {};
  const promise = new Promise<void>((resolve) => {
    release = resolve;
  });
  return { promise, release };
};

function fixture(content: Uint8Array, holdWrite?: Promise<void>) {
  const command = {
    requestId: taskId,
    byteSize: content.length,
    sha256: sha256(content),
  };
  const stage = new Map<number, Uint8Array>();
  const blobs = new Map<string, Buffer>();
  let cancelled = false;
  let task: PublishingDirectTask = {
    fence: {
      componentId,
      itemId,
      ownerId: owner,
      attempt: taskId,
      role: "still",
      contentType: "image/jpeg",
      byteSize: command.byteSize,
      purpose: "original",
    },
    sha256: command.sha256,
    state: "open",
    claim: null,
    result: null,
  };

  function forOwner(
    actorId: string,
    expectedComponentId: string,
    expectedTaskId: string,
  ) {
    if (
      actorId !== owner ||
      expectedComponentId !== componentId ||
      expectedTaskId !== taskId ||
      cancelled
    )
      throw new CommunityNotFoundError();
    return task;
  }

  const port = {
    start: vi.fn<PublishingDirectUploadPort["start"]>(
      async (actorId, component, input) =>
        forOwner(actorId, component, input.requestId),
    ),
    access: vi.fn<PublishingDirectUploadPort["access"]>(
      async (actorId, component, id) => forOwner(actorId, component, id),
    ),
    claim: vi.fn<PublishingDirectUploadPort["claim"]>(
      async (actorId, component, id, claim) => {
        const current = forOwner(actorId, component, id);
        task = { ...current, state: "finalizing", claim };
        return task;
      },
    ),
    commit: vi.fn<PublishingDirectUploadPort["commit"]>(
      async (claimed, claim, blob) => {
        expect(claimed.claim).toBe(claim);
        if (cancelled) return { status: "cancelled" };
        const result: PublishingUploadResult = {
          componentId,
          receivedBytes: blob.byteSize,
          sha256: blob.sha256,
          item: {
            id: itemId,
            kind: "static",
            qualityMode: "original",
            state: "processing",
            failureCode: null,
            presentation: null,
            media: null,
            components: [
              {
                id: componentId,
                role: "still",
                state: "verified",
                byteSize: blob.byteSize,
                receivedBytes: blob.byteSize,
              },
            ],
          },
        };
        task = { ...claimed, state: "committed", result };
        return { status: "committed", result };
      },
    ),
    release: vi.fn<PublishingDirectUploadPort["release"]>(async () => {
      task = { ...task, state: "open", claim: null };
    }),
    acceptPart: vi.fn<PublishingDirectUploadPort["acceptPart"]>(),
    cleanupCandidates: vi.fn<PublishingDirectUploadPort["cleanupCandidates"]>(
      async () => (cancelled ? [taskId] : []),
    ),
    noteCleaned: vi
      .fn<PublishingDirectUploadPort["noteCleaned"]>()
      .mockResolvedValue(undefined),
  } satisfies PublishingDirectUploadPort;

  const staging = {
    start: vi
      .fn<PublishingDirectStaging["start"]>()
      .mockResolvedValue(undefined),
    partUrl: vi.fn<PublishingDirectStaging["partUrl"]>(
      (id, part) => new URL(origin + "/" + id + "/" + part).href,
    ),
    listParts: vi.fn<PublishingDirectStaging["listParts"]>(async () =>
      [...stage].map(([partNumber, bytes]) => ({
        partNumber,
        byteSize: bytes.length,
      })),
    ),
    readParts: vi.fn<PublishingDirectStaging["readParts"]>(
      async function* (_, parts) {
        for (const { partNumber } of parts) {
          const bytes = stage.get(partNumber);
          if (bytes === undefined) throw new Error("fixture part disappeared");
          yield bytes;
        }
      },
    ),
    remove: vi.fn<PublishingDirectStaging["remove"]>(async () => {
      stage.clear();
    }),
  } satisfies PublishingDirectStaging;

  const media = {
    writeStream: vi.fn<PublishingMediaStorePort["writeStream"]>(
      async (_actorId, _purpose, _type, exactBytes, source, options) => {
        await holdWrite;
        const parts = [];
        for await (const bytes of source) parts.push(bytes);
        const bytes = Buffer.concat(parts);
        if (options?.requireExactSize !== true || bytes.length !== exactBytes)
          throw new Error("fixture media size mismatch");
        const blob: PublishingMediaWriteResult = {
          storageKey,
          byteSize: bytes.length,
          sha256: sha256(bytes),
        };
        blobs.set(storageKey, bytes);
        return blob;
      },
    ),
    openRead: vi
      .fn<PublishingMediaStorePort["openRead"]>()
      .mockResolvedValue(null),
    remove: vi.fn<PublishingMediaStorePort["remove"]>(async (key) => {
      blobs.delete(key);
    }),
    listBlobs: vi
      .fn<PublishingMediaStorePort["listBlobs"]>()
      .mockResolvedValue({ entries: [], nextAfter: null }),
  } satisfies PublishingMediaStorePort;

  return {
    service: new PublishingDirectUploadService(port, staging, media, () => now),
    command,
    stage,
    blobs,
    port,
    staging,
    media,
    cancel: () => {
      cancelled = true;
    },
  };
}

describe("native Original direct upload orchestration", () => {
  it("signs exact server-computed part lengths and reports missing and wrong-sized parts", async () => {
    const f = fixture(Buffer.alloc(partBytes + 3, 1));
    const state = {
      status: "open",
      taskId,
      partBytes,
      partCount: 2,
      receivedParts: [],
    };
    await expect(
      f.service.start(owner, componentId, f.command),
    ).resolves.toEqual(state);
    await expect(
      f.service.sign(owner, componentId, { taskId, partNumber: 1 }),
    ).resolves.toMatchObject({
      expiresAt: "2026-12-06T12:05:00.000Z",
    });
    await f.service.sign(owner, componentId, { taskId, partNumber: 2 });
    expect(f.staging.partUrl.mock.calls).toEqual([
      [taskId, 1, partBytes, new Date("2026-12-06T12:05:00.000Z")],
      [taskId, 2, 3, new Date("2026-12-06T12:05:00.000Z")],
    ]);
    await expect(
      f.service.sign(owner, componentId, { taskId, partNumber: 3 }),
    ).rejects.toMatchObject({
      name: "CommunityInputError",
    });
    f.stage.set(2, Buffer.alloc(2));
    await expect(
      f.service.complete(owner, componentId, { taskId }),
    ).resolves.toEqual(state);
    f.stage.set(2, Buffer.alloc(3));
    await expect(
      f.service.complete(owner, componentId, { taskId }),
    ).resolves.toEqual({
      ...state,
      receivedParts: [2],
    });
    expect(f.port.claim).not.toHaveBeenCalled();
    expect(f.media.writeStream).not.toHaveBeenCalled();
  });

  it("forwards owner checks and never grants, writes or reads staging after the port refuses", async () => {
    const f = fixture(Buffer.from("image"));
    await expect(
      f.service.start(other, componentId, f.command),
    ).rejects.toBeInstanceOf(CommunityNotFoundError);
    await expect(
      f.service.sign(other, componentId, { taskId, partNumber: 1 }),
    ).rejects.toBeInstanceOf(CommunityNotFoundError);
    await expect(
      f.service.complete(other, componentId, { taskId }),
    ).rejects.toBeInstanceOf(CommunityNotFoundError);
    expect(f.port.start).toHaveBeenCalledWith(
      other,
      componentId,
      f.command,
      now,
    );
    expect(f.port.access).toHaveBeenCalledTimes(2);
    expect(f.staging.start).not.toHaveBeenCalled();
    expect(f.staging.partUrl).not.toHaveBeenCalled();
    expect(f.staging.listParts).not.toHaveBeenCalled();
    expect(f.media.writeStream).not.toHaveBeenCalled();
  });

  it("commits verified bytes only once across simultaneous and repeated Complete", async () => {
    const bytes = Buffer.from("camera source");
    const waiting = hold();
    const f = fixture(bytes, waiting.promise);
    await f.service.start(owner, componentId, f.command);
    f.stage.set(1, bytes);
    try {
      const finalizing = { status: "finalizing", taskId };
      const outcomes = await Promise.all([
        f.service.complete(owner, componentId, { taskId }),
        f.service.complete(owner, componentId, { taskId }),
      ]);
      expect(outcomes).toEqual([finalizing, finalizing]);
      await vi.waitFor(() =>
        expect(f.media.writeStream).toHaveBeenCalledTimes(1),
      );
      expect(f.port.commit).not.toHaveBeenCalled();
    } finally {
      waiting.release();
    }
    await vi.waitFor(() => expect(f.port.noteCleaned).toHaveBeenCalledOnce());
    const receipt = {
      status: "committed",
      result: {
        componentId,
        sha256: sha256(bytes),
        receivedBytes: bytes.length,
      },
    };
    await expect(
      f.service.complete(owner, componentId, { taskId }),
    ).resolves.toMatchObject(receipt);
    await expect(
      f.service.start(owner, componentId, f.command),
    ).resolves.toMatchObject(receipt);
    expect(f.port.claim).toHaveBeenCalledTimes(1);
    expect(f.port.commit).toHaveBeenCalledTimes(1);
    expect(f.media.writeStream).toHaveBeenCalledTimes(1);
    expect(f.staging.remove).toHaveBeenCalledExactlyOnceWith(taskId);
    expect(f.blobs.get(storageKey)).toEqual(bytes);
  });

  it("removes the immutable copy and reports an integrity failure for same-sized wrong bytes", async () => {
    const f = fixture(Buffer.from("real"));
    await f.service.start(owner, componentId, f.command);
    f.stage.set(1, Buffer.from("fake"));
    await expect(
      f.service.complete(owner, componentId, { taskId }),
    ).resolves.toEqual({
      status: "finalizing",
      taskId,
    });
    await vi.waitFor(() =>
      expect(f.port.release).toHaveBeenCalledWith(
        expect.objectContaining({ sha256: f.command.sha256 }),
        expect.any(String),
        "integrity",
        now,
      ),
    );
    expect(f.port.commit).not.toHaveBeenCalled();
    expect(f.media.remove).toHaveBeenCalledExactlyOnceWith(storageKey);
    expect(f.blobs.size).toBe(0);
  });

  it("deletes an uncommitted copy after the transfer fence is cancelled, then sweeps staging", async () => {
    const bytes = Buffer.from("camera source");
    const waiting = hold();
    const f = fixture(bytes, waiting.promise);
    await f.service.start(owner, componentId, f.command);
    f.stage.set(1, bytes);
    try {
      await f.service.complete(owner, componentId, { taskId });
      await vi.waitFor(() =>
        expect(f.media.writeStream).toHaveBeenCalledTimes(1),
      );
      f.cancel();
      await f.service.cleanup();
      expect(f.staging.remove).not.toHaveBeenCalled();
    } finally {
      waiting.release();
    }
    await vi.waitFor(() =>
      expect(f.media.remove).toHaveBeenCalledExactlyOnceWith(storageKey),
    );
    expect(f.blobs.size).toBe(0);
    expect(f.port.commit).toHaveBeenCalledTimes(1);
    await expect(
      f.service.complete(owner, componentId, { taskId }),
    ).rejects.toBeInstanceOf(CommunityNotFoundError);

    await vi.waitFor(async () => {
      await f.service.cleanup();
      expect(f.port.noteCleaned).toHaveBeenCalledExactlyOnceWith(taskId, now);
    });
    expect(f.staging.remove).toHaveBeenCalledExactlyOnceWith(taskId);
    expect(f.stage.size).toBe(0);
  });
});
