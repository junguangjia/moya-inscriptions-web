import { createHash } from "node:crypto";

import { parseProductionPublishingDirectUploadSwitch } from "@moya/backend-production/internal/publishing-config";
import { CosPublishingDirectStaging } from "@moya/backend-production/internal/publishing-cos-direct";
import {
  PUBLISHING_DIRECT_UPLOAD_PART_BYTES,
  PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES,
} from "@moya/contracts/publishing-direct-upload-protocol";
import { PublishingCosResponseError } from "@moya/backend-production/internal/publishing-media-store";
import { describe, expect, it } from "vitest";

import { cosFixture, cosOptions } from "./publishing-cos-fixture.js";

const taskId = "11111111-1111-4111-8111-111111111111";
const otherId = "22222222-2222-4222-8222-222222222222";
const now = new Date("2026-12-06T12:00:00.000Z");
const expiresAt = new Date("2026-12-06T12:05:00.000Z");
const fullPart = PUBLISHING_DIRECT_UPLOAD_PART_BYTES;
const stageKey = cosOptions.prefix + "direct-multipart/" + taskId + "/original";

async function collectParts(
  source: AsyncIterable<Uint8Array>,
): Promise<Uint8Array[]> {
  const parts: Uint8Array[] = [];
  for await (const part of source) parts.push(part);
  return parts;
}

function fixture() {
  const cos = cosFixture();
  const config = {
    ...cosOptions,
    // These test-only values never leave the offline SDK signer.
    credentials: async () => ({
      secretId: "synthetic-offline-id",
      secretKey: "synthetic-offline-key",
    }),
    requestTimeoutMs: 1000,
  };
  const open = () =>
    new CosPublishingDirectStaging(config, cos.transport, () => now);
  const put = (uploadId: string, part: number, bytes: Buffer) =>
    cos.transport.request("multipartUpload", {
      Key: stageKey,
      UploadId: uploadId,
      PartNumber: part,
      Body: bytes,
      Headers: {
        "Content-MD5": createHash("md5").update(bytes).digest("base64"),
      },
    });
  return { ...cos, open, put };
}

describe("Production COS direct staging", () => {
  it("is dormant by default and accepts an explicit on switch", () => {
    expect(parseProductionPublishingDirectUploadSwitch({})).toBe(false);
    expect(
      parseProductionPublishingDirectUploadSwitch({
        WORK_MEDIA_COS_DIRECT_UPLOAD: "off",
      }),
    ).toBe(false);
    expect(
      parseProductionPublishingDirectUploadSwitch({
        WORK_MEDIA_COS_DIRECT_UPLOAD: "on",
      }),
    ).toBe(true);
    expect(() =>
      parseProductionPublishingDirectUploadSwitch({
        WORK_MEDIA_COS_DIRECT_UPLOAD: "true",
      }),
    ).toThrow("WORK_MEDIA_COS_DIRECT_UPLOAD");
  });

  it("coalesces Starts, resumes with a new adapter and binds the exact PUT parameters", async () => {
    const f = fixture();
    const first = f.open();
    await Promise.all([first.start(taskId), first.start(taskId)]);
    const restarted = f.open();
    await restarted.start(taskId);
    expect(
      f.calls.filter(({ method }) => method === "multipartInit"),
    ).toHaveLength(1);
    const signed = new URL(await restarted.partUrl(taskId, 1, 3, expiresAt));
    const resized = new URL(await restarted.partUrl(taskId, 1, 4, expiresAt));
    const next = new URL(await restarted.partUrl(taskId, 2, 3, expiresAt));
    expect(signed.host).toBe(
      cosOptions.bucket + ".cos." + cosOptions.region + ".myqcloud.com",
    );
    expect(signed.pathname).toBe("/" + stageKey);
    expect(signed.searchParams.get("partNumber")).toBe("1");
    expect(signed.searchParams.get("uploadId")).toBe("upload-1");
    expect(signed.searchParams.get("q-sign-time")).toBe(
      "1796558399;1796558700",
    );
    expect(signed.searchParams.get("q-header-list")).toBe(
      "content-length;host",
    );
    expect(signed.searchParams.get("q-url-param-list")).toBe(
      "partnumber;uploadid",
    );
    const signature = signed.searchParams.get("q-signature");
    expect(Boolean(signature)).toBe(true);
    expect(signature === resized.searchParams.get("q-signature")).toBe(false);
    expect(signature === next.searchParams.get("q-signature")).toBe(false);
  });

  it("assembles a small-part upload across adapter restarts without padding its tail", async () => {
    const f = fixture();
    await f.open().start(taskId);
    const bytes = Buffer.alloc(PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES, 23);
    const tail = Buffer.from([9, 8, 7]);
    const expected = [
      { partNumber: 1, byteSize: bytes.length },
      { partNumber: 2, byteSize: tail.length },
    ];
    await f.put("upload-1", 1, bytes);
    expect(await f.open().listParts(taskId, expected)).toMatchObject(
      expected.slice(0, 1),
    );
    await f.put("upload-1", 2, tail);
    const staged = await collectParts(f.open().readParts(taskId, expected));
    expect(Buffer.concat(staged).equals(Buffer.concat([bytes, tail]))).toBe(
      true,
    );
  });

  it("recovers from a lost completion reply and reads a size-checked ETag snapshot", async () => {
    const f = fixture();
    const first = f.open();
    await first.start(taskId);
    const tail = Buffer.from([1, 2, 3]);
    const firstPart = Buffer.alloc(fullPart, 9);
    const expected = [
      { partNumber: 1, byteSize: firstPart.length },
      { partNumber: 2, byteSize: tail.length },
    ];
    await f.put("upload-1", 1, firstPart);
    expect(await f.open().listParts(taskId, expected)).toMatchObject(
      expected.slice(0, 1),
    );
    await f.put("upload-1", 2, tail);
    f.state.after = (method) => {
      if (method === "multipartComplete")
        throw new PublishingCosResponseError(502);
    };
    const staged = await collectParts(f.open().readParts(taskId, expected));
    expect(Buffer.concat(staged).equals(Buffer.concat([firstPart, tail]))).toBe(
      true,
    );
    expect(await f.open().listParts(taskId, expected)).toEqual(expected);
    const repeated = await collectParts(f.open().readParts(taskId, expected));
    expect(Buffer.concat(repeated).equals(Buffer.concat(staged))).toBe(true);
    const completed = f.calls.filter(
      ({ method }) => method === "multipartComplete",
    );
    expect(completed).toHaveLength(1);
    expect(completed[0]?.input).toMatchObject({
      Headers: { "x-cos-forbid-overwrite": "true" },
      Parts: [{ PartNumber: 1 }, { PartNumber: 2 }],
    });
    await f.open().remove(taskId);
    expect(f.objects.has(stageKey)).toBe(false);
  });

  it("cleans only its exact incomplete upload and fails closed on versioning", async () => {
    const f = fixture();
    const staging = f.open();
    await staging.start(taskId);
    await staging.start(otherId);
    await staging.remove(taskId);
    await staging.remove(taskId);
    expect([...f.uploads.keys()]).toEqual(["upload-2"]);
    f.state.versioning =
      "<VersioningConfiguration><Status>Enabled</Status></VersioningConfiguration>";
    await expect(staging.start(taskId)).rejects.toThrow();
    expect([...f.uploads.keys()]).toEqual(["upload-2"]);
  });

  it("refuses a missing or incorrectly sized component before finalizing the cloud object", async () => {
    const f = fixture();
    await f.open().start(taskId);
    await f.put("upload-1", 1, Buffer.alloc(4));
    const plan = [{ partNumber: 1, byteSize: 3 }];
    await expect(
      collectParts(f.open().readParts(taskId, plan)),
    ).rejects.toThrow();
    expect(f.calls.some(({ method }) => method === "multipartComplete")).toBe(
      false,
    );
  });
});
