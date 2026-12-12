import { randomUUID } from "node:crypto";
import {
  PUBLISHING_DIRECT_UPLOAD_MAX_PARTS,
  PUBLISHING_DIRECT_UPLOAD_PART_BYTES,
  PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES,
} from "@moya/contracts/publishing-direct-upload-protocol";

import {
  CommunityConflictError,
  CommunityInputError,
  isCommunityConflictError,
  isCommunityNotFoundError,
} from "../errors/community-request-errors.js";
import { CommunityStoreUnavailableError } from "../errors/community-store-unavailable-error.js";

import type {
  CompletePublishingDirectUploadCommand,
  PublishingDirectUploadPartGrant,
  PublishingDirectUploadState,
  SignPublishingDirectUploadPartCommand,
  StartPublishingDirectUploadCommand,
} from "@moya/contracts/publishing-direct-upload-protocol";
import type {
  PublishingDirectPart,
  PublishingDirectStaging,
  PublishingDirectTask,
  PublishingDirectUploadPort,
} from "../ports/publishing-direct-upload-port.js";
import type {
  PublishingMediaStorePort,
  PublishingMediaWriteResult,
} from "../ports/publishing-media-store-port.js";

const PART_URL_MILLISECONDS = 5 * 60 * 1_000;
const MAX_FINALIZATIONS = 2;

const partPlan = (task: PublishingDirectTask): PublishingDirectPart[] => {
  const {
    partBytes,
    fence: { byteSize },
  } = task;
  if (
    (partBytes !== PUBLISHING_DIRECT_UPLOAD_PART_BYTES &&
      partBytes !== PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES) ||
    !Number.isSafeInteger(byteSize) ||
    byteSize < 1 ||
    byteSize > partBytes * PUBLISHING_DIRECT_UPLOAD_MAX_PARTS
  )
    throw new CommunityStoreUnavailableError();
  return Array.from(
    { length: Math.ceil(byteSize / partBytes) },
    (_, index) => ({
      partNumber: index + 1,
      byteSize: Math.min(partBytes, byteSize - index * partBytes),
    }),
  );
};

export class PublishingDirectUploadService {
  private readonly finishing = new Set<string>();

  constructor(
    private readonly port: PublishingDirectUploadPort,
    private readonly staging: PublishingDirectStaging,
    private readonly media: PublishingMediaStorePort,
    private readonly clock: () => Date = () => new Date(),
  ) {}

  async start(
    actor: string,
    component: string,
    command: StartPublishingDirectUploadCommand,
  ): Promise<PublishingDirectUploadState> {
    if (
      !Number.isSafeInteger(command.byteSize) ||
      command.byteSize < 1 ||
      command.byteSize >
        PUBLISHING_DIRECT_UPLOAD_PART_BYTES * PUBLISHING_DIRECT_UPLOAD_MAX_PARTS
    )
      throw new CommunityInputError("component_too_large");
    const task = await this.port.start(actor, component, command, this.clock());
    if (task.state !== "open") return this.state(task);
    const taskId = task.fence.attempt;
    await this.staging.start(taskId);
    try {
      // A reset may settle the fence while the staging directory is created.
      const current = await this.port.access(
        actor,
        component,
        taskId,
        this.clock(),
      );
      if (current.state === "committed") await this.cleanStage(taskId);
      return this.state(current);
    } catch (error) {
      if (isCommunityConflictError(error) || isCommunityNotFoundError(error))
        await this.cleanStage(taskId);
      throw error;
    }
  }

  async sign(
    actor: string,
    component: string,
    command: SignPublishingDirectUploadPartCommand,
  ): Promise<PublishingDirectUploadPartGrant> {
    const now = this.clock();
    const task = await this.port.access(actor, component, command.taskId, now);
    if (task.state !== "open")
      throw new CommunityConflictError("The direct upload is no longer open");
    const part = partPlan(task)[command.partNumber - 1];
    if (part === undefined) throw new CommunityInputError("invalid_input");
    const expiresAt = new Date(now.getTime() + PART_URL_MILLISECONDS);
    return {
      url: await this.staging.partUrl(
        command.taskId,
        part.partNumber,
        part.byteSize,
        expiresAt,
      ),
      expiresAt: expiresAt.toISOString(),
    };
  }

  async complete(
    actor: string,
    component: string,
    command: CompletePublishingDirectUploadCommand,
  ): Promise<PublishingDirectUploadState> {
    const { taskId } = command;
    const task = await this.port.access(actor, component, taskId, this.clock());
    if (task.state === "committed") return this.state(task);
    const expected = partPlan(task);
    if (
      task.state === "open" &&
      (await this.present(taskId, expected)).length !== expected.length
    )
      return this.state(task);
    if (this.finishing.has(taskId)) return { status: "finalizing", taskId };
    if (this.finishing.size >= MAX_FINALIZATIONS)
      throw new CommunityStoreUnavailableError();
    this.finishing.add(taskId);
    const claim = randomUUID();
    let queued = false;
    try {
      const claimed = await this.port.claim(
        actor,
        component,
        taskId,
        claim,
        this.clock(),
      );
      if (claimed.state !== "finalizing" || claimed.claim !== claim)
        return this.state(claimed);
      queued = true;
      // Verification can outlive the command. Repeated Complete or Start reports its durable result.
      void this.finalize(claimed, claim)
        .finally(() => this.finishing.delete(taskId))
        .catch(() => undefined);
      return { status: "finalizing", taskId };
    } finally {
      if (!queued) this.finishing.delete(taskId);
    }
  }

  acceptPart(
    input: PublishingDirectPart & {
      readonly taskId: string;
      readonly expiresAt: Date;
    },
    publish: () => Promise<void>,
  ): Promise<boolean> {
    return this.port.acceptPart(
      input.taskId,
      input,
      input.expiresAt,
      publish,
      this.clock(),
    );
  }

  async cleanup(): Promise<void> {
    for (const id of await this.port.cleanupCandidates(this.clock(), 16)) {
      if (this.finishing.has(id)) continue;
      await this.cleanStage(id);
    }
  }

  private async cleanStage(taskId: string): Promise<void> {
    await this.staging
      .remove(taskId)
      .then(() => this.port.noteCleaned(taskId, this.clock()))
      .catch(() => undefined);
  }

  private async present(
    taskId: string,
    expected: readonly PublishingDirectPart[],
  ): Promise<number[]> {
    const parts = await this.staging.listParts(taskId, expected);
    const seen = new Map(parts.map((part) => [part.partNumber, part.byteSize]));
    return expected
      .filter((part) => seen.get(part.partNumber) === part.byteSize)
      .map((part) => part.partNumber);
  }

  private async state(
    task: PublishingDirectTask,
  ): Promise<PublishingDirectUploadState> {
    const taskId = task.fence.attempt;
    if (task.state === "committed") {
      if (task.result === null) throw new CommunityStoreUnavailableError();
      return { status: "committed", result: task.result };
    }
    if (task.state === "finalizing") return { status: "finalizing", taskId };
    const parts = partPlan(task);
    return {
      status: "open",
      taskId,
      partBytes: task.partBytes,
      partCount: parts.length,
      receivedParts: await this.present(taskId, parts),
    };
  }

  private async finalize(
    task: PublishingDirectTask,
    claim: string,
  ): Promise<void> {
    const fence = task.fence;
    let written: PublishingMediaWriteResult | undefined;
    let committing = false;
    try {
      // Read a stable private snapshot and validate its bytes before attachment.
      const parts = partPlan(task);
      if ((await this.present(fence.attempt, parts)).length !== parts.length) {
        await this.port.release(task, claim, "retry", this.clock());
        return;
      }
      written = await this.media.writeStream(
        fence.ownerId,
        fence.purpose,
        fence.contentType,
        fence.byteSize,
        this.staging.readParts(fence.attempt, parts),
        { requireExactSize: true },
      );
      if (
        written.byteSize !== fence.byteSize ||
        written.sha256 !== task.sha256
      ) {
        await this.media.remove(written.storageKey).catch(() => undefined);
        await this.port.release(task, claim, "integrity", this.clock());
        return;
      }
      committing = true;
      const settled = await this.port.commit(
        task,
        claim,
        written,
        this.clock(),
      );
      if (settled.status !== "committed") {
        await this.media.remove(written.storageKey).catch(() => undefined);
        return;
      }
      await this.cleanStage(fence.attempt);
    } catch {
      // A lost commit answer may already record the blob. Existing orphan reconciliation checks the DB first.
      if (!committing) {
        if (written !== undefined)
          await this.media.remove(written.storageKey).catch(() => undefined);
        await this.port
          .release(task, claim, "retry", this.clock())
          .catch(() => undefined);
      }
    }
  }
}
