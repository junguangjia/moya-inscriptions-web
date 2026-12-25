import COS from "cos-nodejs-sdk-v5";

import {
  PUBLISHING_DIRECT_UPLOAD_MAX_PARTS,
  PUBLISHING_DIRECT_UPLOAD_PART_BYTES,
} from "@moya/backend-runtime/internal/publishing-direct-upload";

import {
  PUBLISHING_COS_READ_BYTES,
  assertPublishingCosOptions,
  requireUnversionedPublishingBucket,
} from "./publishing-cos-store.js";
import { PublishingCosResponseError } from "./publishing-cos-transport.js";
import { PublishingMediaStoreError } from "./publishing-media-error.js";

import type {
  PublishingDirectPart,
  PublishingDirectStaging,
} from "@moya/backend-runtime/internal/publishing-direct-upload";
import type { ProductionPublishingStoreConfig } from "../publishing/config.js";
import type { PublishingCosTransport } from "./publishing-cos-transport.js";

const taskPattern =
  /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/u;
const uploadPattern = /^[A-Za-z0-9_.+/=-]{1,1024}$/u;
const stageHeader = "x-cos-meta-publishing-direct-task";
const maxParts = PUBLISHING_DIRECT_UPLOAD_MAX_PARTS;
const partBytes = PUBLISHING_DIRECT_UPLOAD_PART_BYTES;
const grantSeconds = 5 * 60;

const unavailable = () => new PublishingMediaStoreError("unavailable");
const missing = (error: unknown) =>
  error instanceof PublishingCosResponseError && error.statusCode === 404;

type ListedPart = PublishingDirectPart & { readonly etag: string };

function positiveInteger(value: unknown, maximum: number): number {
  if (
    typeof value !== "number" &&
    (typeof value !== "string" || !/^[1-9][0-9]*$/u.test(value))
  )
    throw unavailable();
  const parsed = Number(value);
  if (!Number.isSafeInteger(parsed) || parsed < 1 || parsed > maximum)
    throw unavailable();
  return parsed;
}

/** Runs only in the Backend. COS holds the private staging state across
 * restarts. The DB fence still controls ownership, finalization and attachment.
 */
export class CosPublishingDirectStaging implements PublishingDirectStaging {
  // Production already runs one active Backend per exclusive publishing
  // namespace. Coalesce simultaneous Start calls for the same task there.
  private readonly starting = new Map<string, Promise<void>>();
  private readonly base: { readonly Bucket: string; readonly Region: string };
  private readonly origin: string;

  constructor(
    private readonly options: ProductionPublishingStoreConfig,
    private readonly transport: PublishingCosTransport,
    private readonly clock: () => Date = () => new Date(),
  ) {
    assertPublishingCosOptions(options);
    this.base = { Bucket: options.bucket, Region: options.region };
    this.origin =
      "https://" + options.bucket + ".cos." + options.region + ".myqcloud.com";
  }

  private target(taskId: string) {
    if (!taskPattern.test(taskId))
      throw new PublishingMediaStoreError("invalid_key");
    return {
      ...this.base,
      Key: this.options.prefix + "direct-multipart/" + taskId + "/original",
    };
  }

  private async head(taskId: string) {
    const target = this.target(taskId);
    const result = await this.transport
      .request<COS.HeadObjectResult>("headObject", target)
      .catch((error: unknown) => {
        if (missing(error)) return null;
        throw error;
      });
    if (result === null) return null;
    const { headers } = result;
    const etag = headers?.etag;
    if (
      headers?.[stageHeader] !== taskId ||
      typeof etag !== "string" ||
      !/^"[a-f0-9]{32}(?:-[0-9]+)?"$/iu.test(etag)
    )
      throw unavailable();
    return {
      etag,
      byteSize: positiveInteger(
        headers["content-length"],
        maxParts * partBytes,
      ),
    };
  }

  private async uploads(taskId: string): Promise<string[]> {
    const { Key, ...bucket } = this.target(taskId);
    const page = await this.transport.request<COS.MultipartListResult>(
      "multipartList",
      { ...bucket, Prefix: Key, MaxUploads: 16 },
    );
    if (
      !Array.isArray(page.Upload) ||
      page.Upload.length > 16 ||
      page.IsTruncated !== "false"
    )
      throw unavailable();
    // A prefix listing is never authority to touch another key.
    return page.Upload.filter((upload) => upload.Key === Key).map((upload) => {
      if (
        typeof upload.UploadId !== "string" ||
        !uploadPattern.test(upload.UploadId)
      )
        throw unavailable();
      return upload.UploadId;
    });
  }

  private async upload(taskId: string): Promise<string | undefined> {
    const uploads = await this.uploads(taskId);
    // Multiple initiation results are ambiguous. Cleanup can still abort them.
    if (uploads.length > 1) throw unavailable();
    return uploads[0];
  }

  start(taskId: string): Promise<void> {
    const active = this.starting.get(taskId);
    if (active !== undefined) return active;
    const operation = this.ensureStarted(taskId).finally(() =>
      this.starting.delete(taskId),
    );
    this.starting.set(taskId, operation);
    return operation;
  }

  private async ensureStarted(taskId: string): Promise<void> {
    const target = this.target(taskId);
    if ((await this.head(taskId)) || (await this.upload(taskId))) return;
    await requireUnversionedPublishingBucket(this.transport, this.base);
    await this.transport.request<COS.MultipartInitResult>("multipartInit", {
      ...target,
      Headers: {
        "Content-Type": "application/octet-stream",
        [stageHeader]: taskId,
      },
    });
  }

  async partUrl(
    taskId: string,
    partNumber: number,
    byteSize: number,
    expiresAt: Date,
  ): Promise<string> {
    const target = this.target(taskId);
    const uploadId = await this.upload(taskId);
    if (
      uploadId === undefined ||
      !Number.isSafeInteger(partNumber) ||
      partNumber < 1 ||
      partNumber > maxParts ||
      !Number.isSafeInteger(byteSize) ||
      byteSize < 1 ||
      byteSize > partBytes
    )
      throw unavailable();
    try {
      const credentials = await this.options.credentials();
      const now = Math.floor(this.clock().getTime() / 1_000);
      const end = Math.floor(expiresAt.getTime() / 1_000);
      if (
        !Number.isSafeInteger(now) ||
        !Number.isSafeInteger(end) ||
        end <= now ||
        end - now > grantSeconds ||
        !/^[A-Za-z0-9_-]+$/u.test(credentials.secretId) ||
        !credentials.secretKey ||
        /[\r\n]/u.test(credentials.secretKey) ||
        (credentials.securityToken !== undefined &&
          (!credentials.securityToken ||
            /[\r\n]/u.test(credentials.securityToken) ||
            !Number.isSafeInteger(credentials.expiresAt))) ||
        (credentials.expiresAt !== undefined && credentials.expiresAt < end)
      )
        throw unavailable();

      const url = new URL("/" + target.Key, this.origin);
      const query = { partNumber: String(partNumber), uploadId };
      const auth = COS.getAuthorization({
        SecretId: credentials.secretId,
        SecretKey: credentials.secretKey,
        Method: "PUT",
        Pathname: url.pathname,
        Query: query,
        Headers: { host: url.host, "content-length": String(byteSize) },
        KeyTime: String(now - 1) + ";" + String(end),
      });
      url.search = new URLSearchParams(auth).toString();
      for (const [key, value] of Object.entries(query))
        url.searchParams.set(key, value);
      if (credentials.securityToken)
        url.searchParams.set("x-cos-security-token", credentials.securityToken);
      // Public API contract bounds the opaque grant. Never include it in errors.
      if (url.href.length > 8192) throw unavailable();
      return url.href;
    } catch {
      throw unavailable();
    }
  }

  private async parts(
    taskId: string,
    uploadId: string,
  ): Promise<ListedPart[] | null> {
    const result = await this.transport
      .request<COS.MultipartListPartResult>("multipartListPart", {
        ...this.target(taskId),
        UploadId: uploadId,
        MaxParts: maxParts,
      })
      .catch((error: unknown) => {
        if (missing(error)) return null;
        throw error;
      });
    if (result === null) return null;
    if (
      result.IsTruncated !== "false" ||
      !Array.isArray(result.Part) ||
      result.Part.length > maxParts
    )
      throw unavailable();
    const numbers = new Set<number>();
    return result.Part.map((part) => {
      const partNumber = positiveInteger(part.PartNumber, maxParts);
      if (numbers.has(partNumber) || !/^"[a-f0-9]{32}"$/iu.test(part.ETag))
        throw unavailable();
      numbers.add(partNumber);
      return {
        partNumber,
        byteSize: positiveInteger(part.Size, partBytes),
        etag: part.ETag,
      };
    });
  }

  async listParts(
    taskId: string,
    expected: readonly PublishingDirectPart[],
  ): Promise<readonly PublishingDirectPart[]> {
    const uploadId = await this.upload(taskId);
    if (uploadId !== undefined) {
      const parts = await this.parts(taskId, uploadId);
      if (parts !== null) return parts;
    }
    // A complete response or process may have been lost before attachment.
    const completed = await this.head(taskId);
    const byteSize = expected.reduce((sum, part) => sum + part.byteSize, 0);
    if (completed === null) return [];
    if (completed.byteSize !== byteSize) throw unavailable();
    return expected;
  }

  async *readParts(taskId: string, expected: readonly PublishingDirectPart[]) {
    const target = this.target(taskId);
    const byteSize = expected.reduce((sum, part) => sum + part.byteSize, 0);
    let completed = await this.head(taskId);
    if (completed === null) {
      const uploadId = await this.upload(taskId);
      if (uploadId === undefined) throw unavailable();
      const parts = await this.parts(taskId, uploadId);
      if (parts === null) throw unavailable();
      const byNumber = new Map(parts.map((part) => [part.partNumber, part]));
      const manifest = expected.map(({ partNumber, byteSize }) => {
        const part = byNumber.get(partNumber);
        if (part === undefined || part.byteSize !== byteSize)
          throw unavailable();
        return { PartNumber: partNumber, ETag: part.etag };
      });
      await requireUnversionedPublishingBucket(this.transport, this.base);
      try {
        await this.transport.request<COS.MultipartCompleteResult>(
          "multipartComplete",
          {
            ...target,
            UploadId: uploadId,
            Parts: manifest,
            Headers: { "x-cos-forbid-overwrite": "true" },
          },
        );
      } catch (error) {
        // Another retry or a lost answer can leave a complete, stable snapshot.
        completed = await this.head(taskId);
        if (completed === null) throw error;
      }
      completed ??= await this.head(taskId);
    }
    if (completed === null || completed.byteSize !== byteSize)
      throw unavailable();
    for (let start = 0; start < byteSize; start += PUBLISHING_COS_READ_BYTES) {
      const end = Math.min(byteSize, start + PUBLISHING_COS_READ_BYTES) - 1;
      const length = end - start + 1;
      const result = await this.transport.request<COS.GetObjectResult>(
        "getObject",
        {
          ...target,
          Range: "bytes=" + start + "-" + end,
          IfMatch: completed.etag,
          DataType: "buffer",
        },
        undefined,
        length,
      );
      if (
        result.statusCode !== 206 ||
        result.headers?.["content-range"] !==
          "bytes " + start + "-" + end + "/" + byteSize ||
        result.rawBody.length !== length
      )
        throw unavailable();
      yield result.rawBody;
    }
  }

  async remove(taskId: string): Promise<void> {
    const target = this.target(taskId);
    await this.starting.get(taskId)?.catch(() => undefined);
    for (const uploadId of await this.uploads(taskId)) {
      await this.transport
        .request("multipartAbort", { ...target, UploadId: uploadId })
        .catch((error: unknown) => {
          if (!missing(error)) throw error;
        });
    }
    if (await this.head(taskId)) {
      await requireUnversionedPublishingBucket(this.transport, this.base);
      await this.transport
        .request("deleteObject", target)
        .catch((error: unknown) => {
          if (!missing(error)) throw error;
        });
    }
  }
}
