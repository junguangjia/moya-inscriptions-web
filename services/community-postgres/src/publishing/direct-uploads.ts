import {
  CommunityConflictError,
  CommunityIdempotencyConflictError,
  CommunityInputError,
  CommunityNotFoundError,
  isCommunityNotFoundError,
} from "@moya/api";
import {
  PUBLISHING_DIRECT_UPLOAD_MAX_PARTS,
  PUBLISHING_DIRECT_UPLOAD_PART_BYTES,
  PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES,
} from "@moya/contracts/publishing-direct-upload-protocol";
import { publishingUploadResultSchema } from "@moya/contracts/schemas";

import type {
  PublishingDirectPart,
  PublishingDirectTask,
  PublishingDirectUploadPort,
  PublishingMediaWriteResult,
  PublishingUploadCommit,
  PublishingUploadFence,
} from "@moya/api";
import type { StartPublishingDirectUploadCommand } from "@moya/contracts/publishing-direct-upload-protocol";
import type { Pool } from "pg";

import {
  actorTransaction,
  nowParam,
  safeInteger,
  writeTransaction,
} from "./db.js";
import type { PublishingDb } from "./db.js";
import {
  abortComponentUploadIn,
  beginComponentUploadIn,
  commitComponentUploadIn,
  lockUploadComponentIn,
} from "./uploads.js";
import type { LockedUploadComponent } from "./uploads.js";

const taskTtlMs = 24 * 60 * 60 * 1_000;
const claimTtlMs = 5 * 60 * 1_000;
const uuidPattern =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/u;
const hashPattern = /^[0-9a-f]{64}$/u;
const activeStates = "('open','finalizing')";

interface TaskIdentity {
  readonly id: string;
  readonly component_id: string;
  readonly owner_id: string;
}

interface TaskRow extends TaskIdentity {
  readonly item_id: string;
  readonly expected_sha256: string;
  readonly part_bytes: PublishingDirectTask["partBytes"];
  readonly state: PublishingDirectTask["state"] | "ended";
  readonly claim: string | null;
  readonly claim_expires_at: Date | null;
  readonly committed_blob_id: string | null;
  readonly result: unknown;
  readonly expires_at: Date;
}

const taskColumns =
  "id, component_id, owner_id, item_id, expected_sha256, part_bytes, state, claim, claim_expires_at, committed_blob_id, result, expires_at";

const validIdentity = (id: string): string => {
  if (!uuidPattern.test(id)) throw new CommunityInputError();
  return id;
};

const requireEligible = ({ item, component }: LockedUploadComponent): void => {
  if (
    item.kind !== "static" ||
    item.quality_mode !== "original" ||
    item.purpose !== "content" ||
    component.role !== "still" ||
    !component.declared_type.startsWith("image/")
  )
    throw new CommunityConflictError(
      "This component does not use Original multipart upload",
    );
};

const currentAttempt = (row: TaskRow, locked: LockedUploadComponent): boolean =>
  row.item_id === locked.item.id &&
  locked.item.state === "awaiting_upload" &&
  locked.component.state === "receiving" &&
  locked.component.upload_attempt === row.id;

const liveAttempt = (
  row: TaskRow,
  locked: LockedUploadComponent,
  now: Date,
): boolean =>
  (row.state === "open" || row.state === "finalizing") &&
  row.expires_at.getTime() > now.getTime() &&
  locked.held &&
  currentAttempt(row, locked);

const committedAttempt = (
  row: TaskRow,
  locked: LockedUploadComponent,
): boolean =>
  row.state === "committed" &&
  row.committed_blob_id !== null &&
  row.committed_blob_id === locked.component.blob_id &&
  (locked.component.state === "received" ||
    locked.component.state === "verified") &&
  locked.item.state !== "cancelled" &&
  locked.item.state !== "purged";

const activeClaim = (row: TaskRow, now: Date): boolean =>
  row.state === "finalizing" &&
  row.claim_expires_at !== null &&
  row.claim_expires_at.getTime() > now.getTime();

const fenceFrom = (
  row: TaskRow,
  locked: LockedUploadComponent,
): PublishingUploadFence => ({
  componentId: locked.component.id,
  itemId: locked.item.id,
  ownerId: row.owner_id,
  attempt: row.id,
  role: locked.component.role,
  contentType: locked.component.declared_type,
  byteSize: safeInteger(locked.component.declared_bytes),
  purpose: "original",
});

const visibleTask = (
  row: TaskRow,
  locked: LockedUploadComponent,
  now: Date,
): PublishingDirectTask => {
  const fence = fenceFrom(row, locked);
  if (committedAttempt(row, locked))
    return {
      fence,
      sha256: row.expected_sha256,
      partBytes: row.part_bytes,
      state: "committed",
      claim: null,
      result: publishingUploadResultSchema.parse(row.result),
    };
  if (
    liveAttempt(row, locked, now) &&
    (row.state === "open" || row.state === "finalizing")
  )
    return {
      fence,
      sha256: row.expected_sha256,
      partBytes: row.part_bytes,
      state: row.state,
      claim: row.claim,
      result: null,
    };
  throw new CommunityConflictError("The direct upload attempt has ended");
};

const findTask = async (
  db: PublishingDb,
  actor: string,
  component: string,
  id: string,
): Promise<TaskRow | undefined> =>
  (
    await db.query<TaskRow>(
      `SELECT ${taskColumns} FROM community.publishing_direct_upload_tasks
       WHERE id=$1::uuid AND owner_id=$2 AND component_id=$3 FOR UPDATE`,
      [id, actor, component],
    )
  ).rows[0];

const ownedTask = async (
  db: PublishingDb,
  actor: string,
  component: string,
  id: string,
): Promise<TaskRow> => {
  const row = await findTask(db, actor, component, id);
  if (row === undefined) throw new CommunityNotFoundError();
  return row;
};

const recordedBlobResult = async (
  db: Pick<PublishingDb, "query">,
  fence: PublishingUploadFence,
  storageKey: string,
): Promise<PublishingUploadCommit | null> => {
  const row = (
    await db.query<{ result: unknown }>(
      `SELECT t.result FROM community.publishing_direct_upload_tasks t
     JOIN community.media_blobs b ON b.id=t.committed_blob_id AND b.owner_id=t.owner_id
     WHERE t.id=$1::uuid AND t.owner_id=$2 AND t.component_id=$3 AND
       t.state='committed' AND b.storage_key=$4`,
      [fence.attempt, fence.ownerId, fence.componentId, storageKey],
    )
  ).rows[0];
  return row === undefined
    ? null
    : {
        status: "committed",
        result: publishingUploadResultSchema.parse(row.result),
      };
};

const touch = async (
  db: PublishingDb,
  row: TaskRow,
  now: Date,
): Promise<void> => {
  // Keep the existing unsaved session protection aware of validated part traffic.
  await db.query(
    `UPDATE community.media_components SET updated_at=$3::timestamptz
     WHERE id=$1 AND state='receiving' AND upload_attempt=$2::uuid`,
    [row.component_id, row.id, nowParam(now)],
  );
};

const endTask = async (db: PublishingDb, row: TaskRow): Promise<void> => {
  await db.query(
    `UPDATE community.publishing_direct_upload_tasks SET state='ended', claim=NULL, claim_expires_at=NULL
     WHERE id=$1::uuid AND state IN ${activeStates}`,
    [row.id],
  );
};

const abandon = async (
  db: PublishingDb,
  row: TaskRow,
  locked: LockedUploadComponent,
  now: Date,
): Promise<void> => {
  await endTask(db, row);
  if (currentAttempt(row, locked))
    await abortComponentUploadIn(db, fenceFrom(row, locked), now);
};

const matchingPart = (
  size: number,
  partBytes: number,
  { partNumber, byteSize }: PublishingDirectPart,
): boolean => {
  if (
    size > partBytes * PUBLISHING_DIRECT_UPLOAD_MAX_PARTS ||
    !Number.isInteger(partNumber) ||
    partNumber < 1 ||
    partNumber > PUBLISHING_DIRECT_UPLOAD_MAX_PARTS
  )
    return false;
  const remaining = size - (partNumber - 1) * partBytes;
  return remaining > 0 && byteSize === Math.min(remaining, partBytes);
};

export class PostgresPublishingDirectUploadAdapter implements PublishingDirectUploadPort {
  constructor(private readonly pool: Pool) {}

  async start(
    actor: string,
    component: string,
    command: StartPublishingDirectUploadCommand,
    now: Date,
  ): Promise<PublishingDirectTask> {
    const id = validIdentity(command.requestId);
    if (
      !hashPattern.test(command.sha256) ||
      (command.preferredPartBytes !== undefined &&
        command.preferredPartBytes !==
          PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES) ||
      !Number.isSafeInteger(command.byteSize) ||
      command.byteSize < 1
    )
      throw new CommunityInputError();
    if (
      command.byteSize >
      PUBLISHING_DIRECT_UPLOAD_PART_BYTES * PUBLISHING_DIRECT_UPLOAD_MAX_PARTS
    )
      throw new CommunityInputError("component_too_large");

    return actorTransaction(this.pool, actor, async (db) => {
      const locked = await lockUploadComponentIn(db, actor, component, now);
      requireEligible(locked);
      const replay = await findTask(db, actor, component, id);
      if (replay !== undefined) {
        if (
          replay.expected_sha256 !== command.sha256 ||
          safeInteger(locked.component.declared_bytes) !== command.byteSize
        )
          throw new CommunityIdempotencyConflictError();
        const task = visibleTask(replay, locked, now);
        if (task.state !== "committed") await touch(db, replay, now);
        return task;
      }

      const previous = (
        await db.query<TaskRow>(
          `SELECT ${taskColumns} FROM community.publishing_direct_upload_tasks
         WHERE component_id=$1 AND state IN ${activeStates} FOR UPDATE`,
          [component],
        )
      ).rows[0];
      let supersede = false;
      if (previous !== undefined) {
        if (liveAttempt(previous, locked, now))
          throw new CommunityConflictError(
            "The component has an active direct upload",
          );
        supersede = currentAttempt(previous, locked);
        await endTask(db, previous);
      }
      const fence = await beginComponentUploadIn(
        db,
        actor,
        { attempt: id, contentLength: command.byteSize, supersede },
        now,
        locked,
      );
      // Choose once, under the component lock. Replays above use the stored plan.
      const partBytes =
        command.preferredPartBytes ===
          PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES &&
        fence.byteSize <=
          PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES *
            PUBLISHING_DIRECT_UPLOAD_MAX_PARTS
          ? PUBLISHING_DIRECT_UPLOAD_SMALL_PART_BYTES
          : PUBLISHING_DIRECT_UPLOAD_PART_BYTES;
      const result = await db.query(
        `INSERT INTO community.publishing_direct_upload_tasks
         (id, component_id, item_id, owner_id, expected_sha256, part_bytes, state, expires_at)
         VALUES($1::uuid,$2,$3,$4,$5,$6,'open',$7::timestamptz) ON CONFLICT(id) DO NOTHING`,
        [
          id,
          component,
          fence.itemId,
          actor,
          command.sha256,
          partBytes,
          nowParam(new Date(now.getTime() + taskTtlMs)),
        ],
      );
      if (result.rowCount !== 1) throw new CommunityIdempotencyConflictError();
      return {
        fence,
        sha256: command.sha256,
        partBytes,
        state: "open",
        claim: null,
        result: null,
      };
    });
  }

  access(
    actor: string,
    component: string,
    id: string,
    now: Date,
  ): Promise<PublishingDirectTask> {
    validIdentity(id);
    return actorTransaction(this.pool, actor, async (db) => {
      const locked = await lockUploadComponentIn(db, actor, component, now);
      const row = await ownedTask(db, actor, component, id);
      const task = visibleTask(row, locked, now);
      if (task.state !== "committed") await touch(db, row, now);
      return task;
    });
  }

  claim(
    actor: string,
    component: string,
    id: string,
    claim: string,
    now: Date,
  ): Promise<PublishingDirectTask> {
    validIdentity(id);
    validIdentity(claim);
    return actorTransaction(this.pool, actor, async (db) => {
      const locked = await lockUploadComponentIn(db, actor, component, now);
      const row = await ownedTask(db, actor, component, id);
      const task = visibleTask(row, locked, now);
      if (task.state === "committed" || activeClaim(row, now)) return task;
      await db.query(
        `UPDATE community.publishing_direct_upload_tasks
         SET state='finalizing', claim=$2::uuid, claim_expires_at=$3::timestamptz WHERE id=$1::uuid`,
        [id, claim, nowParam(new Date(now.getTime() + claimTtlMs))],
      );
      await touch(db, row, now);
      return { ...task, state: "finalizing", claim };
    });
  }

  async commit(
    task: PublishingDirectTask,
    claim: string,
    blob: PublishingMediaWriteResult,
    now: Date,
  ): Promise<PublishingUploadCommit> {
    const { ownerId, componentId, attempt } = task.fence;
    try {
      return await actorTransaction(this.pool, ownerId, async (db) => {
        const locked = await lockUploadComponentIn(
          db,
          ownerId,
          componentId,
          now,
        );
        const row = await ownedTask(db, ownerId, componentId, attempt);
        // Internal retries of a recorded blob must never instruct storage to
        // remove it, even when a later cancellation hides the public receipt.
        if (row.state === "committed")
          return (
            (await recordedBlobResult(db, task.fence, blob.storageKey)) ?? {
              status: "superseded",
            }
          );
        if (row.claim !== claim || !activeClaim(row, now))
          return { status: "superseded" };
        if (!liveAttempt(row, locked, now)) {
          await abandon(db, row, locked, now);
          return { status: "cancelled" };
        }
        const fence = fenceFrom(row, locked);
        if (
          blob.sha256 !== row.expected_sha256 ||
          blob.byteSize !== fence.byteSize
        ) {
          await abandon(db, row, locked, now);
          return { status: "size_mismatch" };
        }
        const result = await commitComponentUploadIn(db, fence, blob, now);
        if (result.status === "committed") {
          await db.query(
            `UPDATE community.publishing_direct_upload_tasks t
             SET state='committed', claim=NULL, claim_expires_at=NULL, result=$2::jsonb,
                 committed_blob_id=c.blob_id
             FROM community.media_components c WHERE t.id=$1::uuid AND c.id=t.component_id`,
            [attempt, JSON.stringify(result.result)],
          );
        } else {
          await endTask(db, row);
        }
        return result;
      });
    } catch (error) {
      if (isCommunityNotFoundError(error))
        return (
          (await recordedBlobResult(
            this.pool,
            task.fence,
            blob.storageKey,
          )) ?? { status: "cancelled" }
        );
      throw error;
    }
  }

  release(
    task: PublishingDirectTask,
    claim: string,
    reason: "retry" | "integrity",
    now: Date,
  ): Promise<void> {
    const { ownerId, componentId, attempt } = task.fence;
    return actorTransaction(this.pool, ownerId, async (db) => {
      const locked = await lockUploadComponentIn(db, ownerId, componentId, now);
      const row = await ownedTask(db, ownerId, componentId, attempt);
      if (row.state !== "finalizing" || row.claim !== claim) return;
      if (reason === "integrity" || !liveAttempt(row, locked, now)) {
        await abandon(db, row, locked, now);
        return;
      }
      await db.query(
        `UPDATE community.publishing_direct_upload_tasks
         SET state='open', claim=NULL, claim_expires_at=NULL WHERE id=$1::uuid`,
        [attempt],
      );
      await touch(db, row, now);
    });
  }

  async acceptPart(
    id: string,
    part: PublishingDirectPart,
    expiresAt: Date,
    publish: () => Promise<void>,
    now: Date,
  ): Promise<boolean> {
    if (!uuidPattern.test(id) || !(expiresAt.getTime() > now.getTime()))
      return false;
    const owner = (
      await this.pool.query<TaskIdentity>(
        "SELECT id,component_id,owner_id FROM community.publishing_direct_upload_tasks WHERE id=$1::uuid AND state='open'",
        [id],
      )
    ).rows[0];
    if (owner === undefined) return false;
    try {
      return await actorTransaction(this.pool, owner.owner_id, async (db) => {
        const locked = await lockUploadComponentIn(
          db,
          owner.owner_id,
          owner.component_id,
          now,
        );
        const row = await ownedTask(db, owner.owner_id, owner.component_id, id);
        if (
          row.state !== "open" ||
          !liveAttempt(row, locked, now) ||
          !matchingPart(
            safeInteger(locked.component.declared_bytes),
            row.part_bytes,
            part,
          )
        )
          return false;
        // Only the atomic rename is inside the transaction; the body was already staged.
        await publish();
        await touch(db, row, now);
        return true;
      });
    } catch (error) {
      if (isCommunityNotFoundError(error)) return false;
      throw error;
    }
  }

  async cleanupCandidates(
    now: Date,
    limit: number,
  ): Promise<readonly string[]> {
    if (!Number.isInteger(limit) || limit < 1 || limit > 200)
      throw new CommunityInputError();
    const rows = (
      await this.pool.query<TaskIdentity>(
        `SELECT t.id,t.component_id,t.owner_id FROM community.publishing_direct_upload_tasks t
       JOIN community.media_components c ON c.id=t.component_id
       JOIN community.media_items i ON i.id=t.item_id
       JOIN community.public_users u ON u.id=t.owner_id
       WHERE t.cleaned_at IS NULL AND
         (t.state IN ('committed','ended') OR t.expires_at <= $1::timestamptz OR
          u.status <> 'active' OR i.state <> 'awaiting_upload' OR
          c.state <> 'receiving' OR c.upload_attempt IS DISTINCT FROM t.id)
       ORDER BY t.expires_at,t.id LIMIT $2`,
        [nowParam(now), limit],
      )
    ).rows;
    const ids: string[] = [];
    for (const candidate of rows) {
      const ready = await writeTransaction(this.pool, async (db) => {
        const user = await db.query<{ status: string }>(
          "SELECT status FROM community.public_users WHERE id=$1 FOR NO KEY UPDATE",
          [candidate.owner_id],
        );
        // Include inactive actors because their private staging still needs cleanup.
        const locked = await lockUploadComponentIn(
          db,
          candidate.owner_id,
          candidate.component_id,
          now,
        );
        const row = await ownedTask(
          db,
          candidate.owner_id,
          candidate.component_id,
          candidate.id,
        );
        if (row.state === "committed" || row.state === "ended") return true;
        if (user.rows[0]?.status === "active" && liveAttempt(row, locked, now))
          return false;
        await abandon(db, row, locked, now);
        return true;
      });
      if (ready) ids.push(candidate.id);
    }
    return ids;
  }

  async noteCleaned(id: string, now: Date): Promise<void> {
    validIdentity(id);
    await this.pool.query(
      `UPDATE community.publishing_direct_upload_tasks SET cleaned_at=$2::timestamptz
       WHERE id=$1::uuid AND cleaned_at IS NULL AND state IN ('committed','ended')`,
      [id, nowParam(now)],
    );
  }
}
