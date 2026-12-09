import {
  createHmac,
  randomBytes,
  randomUUID,
  timingSafeEqual,
} from "node:crypto";
import { constants } from "node:fs";
import { lstat, mkdir, open, readdir, rename, rm } from "node:fs/promises";
import { isAbsolute, join } from "node:path";
import {
  PUBLISHING_DIRECT_UPLOAD_MAX_PARTS,
  PUBLISHING_DIRECT_UPLOAD_PART_BYTES,
} from "@moya/contracts/publishing-direct-upload-protocol";

import type { IncomingMessage, ServerResponse } from "node:http";

export const DEVELOPMENT_DIRECT_PART_PATH =
  "/v1/development/direct-upload-parts";
export const LOCAL_DIRECT_PART_BYTES = PUBLISHING_DIRECT_UPLOAD_PART_BYTES;
const maxPartNumber = PUBLISHING_DIRECT_UPLOAD_MAX_PARTS;
const maxTicketAgeMs = 5 * 60 * 1000;
const taskIdPattern =
  /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/u;
const partFilePattern = /^([1-9][0-9]{0,2})\.part$/u;
const partRequestPattern =
  /^\/v1\/development\/direct-upload-parts\/([^/?]+)\/([1-9][0-9]{0,2})\?expires=([1-9][0-9]{0,14})&size=([1-9][0-9]{0,7})&signature=([a-f0-9]{64})$/u;

export interface LocalDirectUploadPart {
  readonly partNumber: number;
  readonly byteSize: number;
}

type LocalDirectPartTicket = LocalDirectUploadPart & {
  readonly taskId: string;
  readonly expiresAt: Date;
};

/** Verify the current attempt and publish within the same ownership check. */
export type LocalDirectPartVerification = (
  input: LocalDirectPartTicket,
  publish: () => Promise<void>,
) => Promise<boolean>;

const partIsValid = ({
  partNumber,
  byteSize,
}: LocalDirectUploadPart): boolean =>
  Number.isSafeInteger(partNumber) &&
  partNumber >= 1 &&
  partNumber <= maxPartNumber &&
  Number.isSafeInteger(byteSize) &&
  byteSize >= 1 &&
  byteSize <= LOCAL_DIRECT_PART_BYTES;

const hasCode = (error: unknown, code: string): boolean =>
  typeof error === "object" &&
  error !== null &&
  "code" in error &&
  error.code === code;

const ensureDirectory = async (directory: string): Promise<void> => {
  try {
    await mkdir(directory, { mode: 0o700 });
  } catch (error) {
    if (!hasCode(error, "EEXIST") || !(await lstat(directory)).isDirectory())
      throw error;
  }
};

const loopbackOrigin = (configured: string): string => {
  const origin = new URL(configured);
  if (
    (origin.protocol !== "http:" && origin.protocol !== "https:") ||
    !["127.0.0.1", "localhost", "[::1]"].includes(origin.hostname) ||
    origin.username !== "" ||
    origin.password !== "" ||
    origin.pathname !== "/" ||
    origin.search !== "" ||
    origin.hash !== ""
  )
    throw new Error("Invalid Development direct upload origin");
  return origin.origin;
};

class DirectPartLengthError extends Error {}

/** Development filesystem staging outside the publishing media blob namespace. */
export class LocalDirectUploadStore {
  private readonly staging: string;
  private readonly ticketKey = randomBytes(32);

  constructor(
    publishingStorageRoot: string,
    private readonly origin: string,
  ) {
    if (!isAbsolute(publishingStorageRoot))
      throw new Error("Invalid publishing store path");
    this.staging = join(publishingStorageRoot, "direct-multipart");
  }

  private taskDirectory(taskId: string): string {
    if (!taskIdPattern.test(taskId))
      throw new Error("Invalid Development direct upload task");
    return join(this.staging, taskId);
  }

  private signature(
    taskId: string,
    part: LocalDirectUploadPart,
    expiresAt: number,
  ): Buffer {
    return createHmac("sha256", this.ticketKey)
      .update(
        `PUT\n${DEVELOPMENT_DIRECT_PART_PATH}/${taskId}/${part.partNumber}\n${expiresAt}\n${part.byteSize}`,
      )
      .digest();
  }

  async start(taskId: string): Promise<void> {
    const directory = this.taskDirectory(taskId);
    await ensureDirectory(this.staging);
    await ensureDirectory(directory);
  }

  partUrl(
    taskId: string,
    partNumber: number,
    byteSize: number,
    expiresAt: Date,
  ): string {
    this.taskDirectory(taskId);
    const part = { partNumber, byteSize };
    const expiration = expiresAt.getTime();
    const now = Date.now();
    if (
      !partIsValid(part) ||
      !Number.isSafeInteger(expiration) ||
      expiration <= now ||
      expiration > now + maxTicketAgeMs
    ) {
      throw new Error("Invalid Development direct upload part");
    }
    const signature = this.signature(taskId, part, expiration).toString("hex");
    return `${loopbackOrigin(this.origin)}${DEVELOPMENT_DIRECT_PART_PATH}/${taskId}/${partNumber}?expires=${expiration}&size=${byteSize}&signature=${signature}`;
  }

  authenticatePart(
    requestTarget: string | undefined,
  ): LocalDirectPartTicket | null {
    const match = partRequestPattern.exec(requestTarget ?? "");
    if (match === null) return null;
    const [, taskId = "", number, expires, size, signature] = match;
    const part = { partNumber: Number(number), byteSize: Number(size) };
    const expiration = Number(expires);
    const now = Date.now();
    if (
      !taskIdPattern.test(taskId) ||
      !partIsValid(part) ||
      expiration <= now ||
      expiration > now + maxTicketAgeMs ||
      !timingSafeEqual(
        this.signature(taskId, part, expiration),
        Buffer.from(signature!, "hex"),
      )
    )
      return null;
    return { taskId, ...part, expiresAt: new Date(expiration) };
  }

  async listParts(taskId: string): Promise<readonly LocalDirectUploadPart[]> {
    const directory = this.taskDirectory(taskId);
    let entries;
    try {
      entries = await readdir(directory, { withFileTypes: true });
    } catch (error) {
      if (hasCode(error, "ENOENT")) return [];
      throw error;
    }
    const parts: LocalDirectUploadPart[] = [];
    for (const entry of entries) {
      const match = partFilePattern.exec(entry.name);
      if (match === null) continue;
      const metadata = await lstat(join(directory, entry.name));
      const part = { partNumber: Number(match[1]), byteSize: metadata.size };
      if (!entry.isFile() || !metadata.isFile() || !partIsValid(part)) {
        throw new Error("Invalid Development staged part");
      }
      parts.push(part);
    }
    return parts.sort((left, right) => left.partNumber - right.partNumber);
  }

  async *readParts(
    taskId: string,
    orderedParts: readonly LocalDirectUploadPart[],
  ): AsyncIterable<Uint8Array> {
    const directory = this.taskDirectory(taskId);
    if (
      orderedParts.length === 0 ||
      orderedParts.length > maxPartNumber ||
      orderedParts.some(
        (part, index) => part.partNumber !== index + 1 || !partIsValid(part),
      )
    ) {
      throw new Error("Invalid Development staged part list");
    }
    for (const part of orderedParts) {
      const file = await open(
        join(directory, `${part.partNumber}.part`),
        constants.O_RDONLY | constants.O_NOFOLLOW,
      );
      try {
        const metadata = await file.stat();
        if (!metadata.isFile() || metadata.size !== part.byteSize)
          throw new DirectPartLengthError();
        let received = 0;
        for await (const chunk of file.createReadStream({
          end: part.byteSize - 1,
          autoClose: false,
        })) {
          received += chunk.byteLength;
          yield chunk;
        }
        if (received !== part.byteSize) throw new DirectPartLengthError();
      } finally {
        await file.close();
      }
    }
  }

  async remove(taskId: string): Promise<void> {
    await rm(this.taskDirectory(taskId), { recursive: true, force: true });
  }

  async receivePart(
    ticket: LocalDirectPartTicket,
    body: AsyncIterable<Uint8Array>,
    verify: LocalDirectPartVerification,
  ): Promise<boolean> {
    const directory = this.taskDirectory(ticket.taskId);
    const temporary = join(directory, `${randomUUID()}.tmp`);
    try {
      const file = await open(temporary, "wx", 0o600);
      try {
        let received = 0;
        const exactBody = async function* () {
          for await (const chunk of body) {
            received += chunk.byteLength;
            if (received > ticket.byteSize) throw new DirectPartLengthError();
            yield chunk;
          }
          if (received !== ticket.byteSize) throw new DirectPartLengthError();
        };
        await file.writeFile(exactBody());
        await file.sync();
      } finally {
        await file.close();
      }
      if (ticket.expiresAt.getTime() <= Date.now()) return false;
      return await verify(ticket, async () => {
        if (ticket.expiresAt.getTime() <= Date.now())
          throw new DirectPartLengthError();
        await rename(temporary, join(directory, `${ticket.partNumber}.part`));
      });
    } finally {
      await rm(temporary, { force: true }).catch(() => undefined);
    }
  }
}

const allowPart: LocalDirectPartVerification = async (_input, publish) => {
  await publish();
  return true;
};

/** Mount only in explicit Development composition. The signed URL needs no session header. */
export const handleDevelopmentDirectUploadPart = async (
  request: IncomingMessage,
  response: ServerResponse,
  store: LocalDirectUploadStore,
  verify: LocalDirectPartVerification = allowPart,
): Promise<void> => {
  const answer = (status: number) => {
    if (response.destroyed) return;
    if (!request.complete) response.shouldKeepAlive = false;
    response.writeHead(status, {
      "cache-control": "private, no-store",
      "x-content-type-options": "nosniff",
    });
    response.end();
  };
  const ticket =
    request.method === "PUT" ? store.authenticatePart(request.url) : null;
  if (
    ticket === null ||
    request.headers.authorization !== undefined ||
    request.headers.cookie !== undefined ||
    request.headers["transfer-encoding"] !== undefined ||
    request.headers["content-type"] !== "application/octet-stream" ||
    request.headers["content-length"] !== String(ticket.byteSize)
  ) {
    answer(404);
    return;
  }

  try {
    const accepted = await store.receivePart(
      ticket,
      request.iterator({ destroyOnReturn: false }),
      verify,
    );
    answer(accepted ? 204 : 404);
  } catch (error) {
    const refused =
      error instanceof DirectPartLengthError || hasCode(error, "ENOENT");
    answer(refused ? 404 : 503);
  }
};
