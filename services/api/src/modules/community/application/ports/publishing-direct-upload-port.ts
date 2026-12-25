import type { PublishingUploadResult } from "@moya/contracts";
import type {
  PublishingDirectUploadState,
  StartPublishingDirectUploadCommand,
} from "@moya/contracts/publishing-direct-upload-protocol";
import type { PublishingMediaWriteResult } from "./publishing-media-store-port.js";
import type {
  PublishingUploadCommit,
  PublishingUploadFence,
} from "./work-publishing-port.js";

export interface PublishingDirectPart {
  readonly partNumber: number;
  readonly byteSize: number;
}

/** Staging cannot attach an upload to a work. Only the fenced publishing port can. */
export interface PublishingDirectStaging {
  start(taskId: string): Promise<void>;
  partUrl(
    taskId: string,
    partNumber: number,
    byteSize: number,
    expiresAt: Date,
  ): string | Promise<string>;
  listParts(
    taskId: string,
    expected: readonly PublishingDirectPart[],
  ): Promise<readonly PublishingDirectPart[]>;
  readParts(
    taskId: string,
    parts: readonly PublishingDirectPart[],
  ): AsyncIterable<Uint8Array>;
  remove(taskId: string): Promise<void>;
}

export interface PublishingDirectTask {
  readonly fence: PublishingUploadFence;
  readonly sha256: string;
  /** Fixed at creation, even if a retry advertises a different preference. */
  readonly partBytes: Extract<
    PublishingDirectUploadState,
    { status: "open" }
  >["partBytes"];
  readonly state: "open" | "finalizing" | "committed";
  readonly claim: string | null;
  readonly result: PublishingUploadResult | null;
}

export interface PublishingDirectUploadPort {
  start(
    actorId: string,
    componentId: string,
    command: StartPublishingDirectUploadCommand,
    now: Date,
  ): Promise<PublishingDirectTask>;
  access(
    actorId: string,
    componentId: string,
    taskId: string,
    now: Date,
  ): Promise<PublishingDirectTask>;
  claim(
    actorId: string,
    componentId: string,
    taskId: string,
    claim: string,
    now: Date,
  ): Promise<PublishingDirectTask>;
  commit(
    task: PublishingDirectTask,
    claim: string,
    blob: PublishingMediaWriteResult,
    now: Date,
  ): Promise<PublishingUploadCommit>;
  release(
    task: PublishingDirectTask,
    claim: string,
    reason: "retry" | "integrity",
    now: Date,
  ): Promise<void>;
  acceptPart(
    taskId: string,
    part: PublishingDirectPart,
    expiresAt: Date,
    publish: () => Promise<void>,
    now: Date,
  ): Promise<boolean>;
  /** A settled or invalid task's private stage is removed before it is forgotten. */
  cleanupCandidates(now: Date, limit: number): Promise<readonly string[]>;
  noteCleaned(taskId: string, now: Date): Promise<void>;
}
