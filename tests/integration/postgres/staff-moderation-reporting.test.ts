import { emptyArticleDocument } from "@moya/contracts/schemas";
import { randomUUID } from "node:crypto";
import { fileURLToPath } from "node:url";
import { CommunityConflictError, CommunityNotFoundError } from "@moya/api";
import type { ModerationEventDraft } from "@moya/api";
import type {
  ArticleId,
  CatalogCommentId,
  PublicUserId,
} from "@moya/contracts";
import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import {
  PostgresCommunityReportingAdapter,
  PostgresCommunityCommentAdapter,
  PostgresCommunityIdentityAdapter,
  PostgresCommunityContentOperatorAdapter,
  PostgresPublishingOperatorAdapter,
  PostgresArticleAuthoringAdapter,
  runCommunityMigrations,
} from "@moya/community-postgres";
import { beforeAll, afterAll, describe, it, expect } from "vitest";
import { requireSyntheticTestDatabaseUrl } from "./synthetic-test-database.js";
const endpoint = requireSyntheticTestDatabaseUrl(),
  name = `staff_reporting_${randomUUID().replaceAll("-", "")}_synthetic_test`,
  admin = createPostgresPool(parsePostgresConfig({ DATABASE_URL: endpoint }));
const url = new URL(endpoint);
url.pathname = `/${name}`;
const pool = createPostgresPool(
  parsePostgresConfig({ DATABASE_URL: url.toString() }),
);
const reports = new PostgresCommunityReportingAdapter(pool),
  comments = new PostgresCommunityCommentAdapter(pool),
  identities = new PostgresCommunityIdentityAdapter(pool),
  works = new PostgresCommunityContentOperatorAdapter(pool),
  publishing = new PostgresPublishingOperatorAdapter(pool),
  articles = new PostgresArticleAuthoringAdapter(pool);
let created = false;
beforeAll(async () => {
  await admin.query(`CREATE DATABASE "${name}"`);
  created = true;
  await runCommunityMigrations(
    pool,
    fileURLToPath(
      new URL("../../../database/community-migrations", import.meta.url),
    ),
  );
}, 60000);
afterAll(async () => {
  await pool.end();
  if (created) await admin.query(`DROP DATABASE "${name}"`);
  await admin.end();
});
const opaque = (p: string) => `${p}-${randomUUID().replaceAll("-", "")}`;
const user = async () => {
  const id = opaque("user") as PublicUserId;
  await pool.query(
    "INSERT INTO community.public_users(id,handle,display_name) VALUES($1,$2,'Synthetic staff account')",
    [id, `staff-${id.slice(-24)}`],
  );
  return id;
};
const work = async (author: string) => {
  const id = opaque("work");
  await pool.query(
    "INSERT INTO community.works(id,author_id,title,text,first_published_at) VALUES($1,$2,'Prior public title','Prior public text',CURRENT_TIMESTAMP)",
    [id, author],
  );
  return id;
};
const comment = async (author: string, state = "visible") => {
  const id = opaque("comment") as CatalogCommentId;
  await pool.query(
    "INSERT INTO community.catalog_comments(id,catalog_id,author_id,text,moderation) VALUES($1,'catalog-synthetic',$2,'Synthetic comment',$3)",
    [id, author, state],
  );
  return id;
};
const audit = (
  action: ModerationEventDraft["action"],
  reason?: string,
): ModerationEventDraft => ({
  id: opaque("moderation"),
  occurredAt: new Date(),
  operatorLabel: "owner",
  action,
  ...(reason === undefined ? {} : { reason }),
});
const own = async (actor: string) =>
  (await reports.decisions(actor, 1, 100)).items;
const staffCase = async (actor: string, target: string) => {
  const item = (await own(actor)).find((item) => item.target.id === target)!;
  return reports.operatorRead(item.caseId);
};
const appealAndOverturn = async (actor: string, id: string) => {
  let row = await reports.operatorRead(id);
  await reports.appeal(actor, row.decision!.id, {
    text: "Synthetic appeal",
    requestId: randomUUID(),
  });
  row = await reports.operatorRead(id);
  return reports.review("owner", id, {
    expectedVersion: row.version,
    outcome: "overturn",
    reason: "Synthetic correction",
  });
};
const pendingWork = async (author: string) => {
  const id = await work(author),
    revision = opaque("work-revision");
  await pool.query(
    "INSERT INTO community.work_revisions(id,work_id,author_id,sequence,origin,title,body,authorship_kind,requested_visibility,content_sha256,disposition,submitted_at) VALUES($1,$2,$3,2,'submission','Pending exact candidate','Pending body','original','public',$4,'pending',CURRENT_TIMESTAMP)",
    [revision, id, author, "c".repeat(64)],
  );
  await pool.query(
    "UPDATE community.works SET author_revision_id=$2,version=version+1 WHERE id=$1",
    [id, revision],
  );
  return { id, revision };
};
/** Public at revision 1, with a working title its author has not submitted. */
const publicArticle = async (author: string) => {
  const { id, fingerprint } = await pendingArticle(author);
  await pool.query(
    "UPDATE community.article_documents SET version=3,status='draft',title='Private working title',published_version=1,pending_version=NULL,first_published_at=CURRENT_TIMESTAMP,published_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP WHERE id=$1",
    [id],
  );
  return { id, fingerprint };
};
const pendingArticle = async (author: string) => {
  const id = opaque("article") as ArticleId,
    document = JSON.stringify(emptyArticleDocument()),
    fingerprint = "a".repeat(64);
  await pool.query(
    "INSERT INTO community.article_documents(id,owner_id,version,title,document,fingerprint,created_at,updated_at) VALUES($1,$2,1,'Pending Article',$3::jsonb,$4,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
    [id, author, document, fingerprint],
  );
  await pool.query(
    "INSERT INTO community.article_revisions(article_id,version,owner_id,title,document,fingerprint,submitted_policy,submitted_by_source,created_at) VALUES($1,1,$2,'Pending Article',$3::jsonb,$4,'PRE_MODERATION','human',CURRENT_TIMESTAMP)",
    [id, author, document, fingerprint],
  );
  await pool.query(
    "UPDATE community.article_documents SET version=2,status='pending',pending_version=1,updated_at=CURRENT_TIMESTAMP WHERE id=$1",
    [id],
  );
  return { id, fingerprint };
};
describe("current human moderation creates private appealable staff cases", () => {
  it("records each native comment transition, preserves receipt replay, and rejects later-state restoration", async () => {
    const author = await user(),
      id = await comment(author),
      event = audit("hide", "Human comment reason"),
      receipt = { requestId: randomUUID(), fingerprint: "b".repeat(64) };
    await comments.applyCommentModeration(
      id,
      "hidden",
      ["visible"],
      "owner",
      new Date(),
      event,
      receipt,
    );
    await comments.applyCommentModeration(
      id,
      "hidden",
      ["visible"],
      "owner",
      new Date(),
      event,
      receipt,
    );
    let row = await staffCase(author, id);
    expect(row.kind).toBe("moderation");
    expect(row.reporterId).toBeNull();
    expect(row.decision?.reason).toBe("Human comment reason");
    expect(
      (await own(author)).filter((item) => item.target.id === id),
    ).toHaveLength(1);
    await expect(reports.readOwn(author, row.id)).rejects.toBeInstanceOf(
      CommunityNotFoundError,
    );
    await pool.query(
      "UPDATE community.catalog_comments SET body_deleted_at=CURRENT_TIMESTAMP,text='This comment has been deleted' WHERE id=$1",
      [id],
    );
    await appealAndOverturn(author, row.id);
    expect(
      (
        await pool.query(
          "SELECT moderation,body_deleted_at FROM community.catalog_comments WHERE id=$1",
          [id],
        )
      ).rows[0].moderation,
    ).toBe("hidden");
    const pending = await comment(author, "pending");
    await comments.applyCommentModeration(
      pending,
      "hidden",
      ["pending"],
      "owner",
      new Date(),
      audit("reject", "Human rejection"),
    );
    row = await staffCase(author, pending);
    await appealAndOverturn(author, row.id);
    expect(
      (
        await pool.query(
          "SELECT moderation FROM community.catalog_comments WHERE id=$1",
          [pending],
        )
      ).rows[0].moderation,
    ).toBe("pending");
    const approved = await comment(author, "pending");
    await comments.applyCommentModeration(
      approved,
      "visible",
      ["pending"],
      "owner",
      new Date(),
      audit("approve", "Human approval"),
    );
    row = await staffCase(author, approved);
    await reports.appeal(author, row.decision!.id, {
      text: "Synthetic approval appeal",
      requestId: randomUUID(),
    });
    row = await reports.operatorRead(row.id);
    await expect(
      reports.review("owner", row.id, {
        expectedVersion: row.version,
        outcome: "overturn",
        reason: "No destructive rollback",
      }),
    ).rejects.toBeInstanceOf(CommunityConflictError);
    await reports.review("owner", row.id, {
      expectedVersion: row.version,
      outcome: "uphold",
      reason: "Approval confirmed",
    });
    expect(
      (
        await pool.query(
          "SELECT moderation FROM community.catalog_comments WHERE id=$1",
          [approved],
        )
      ).rows[0].moderation,
    ).toBe("visible");
  });
  it("records user status reasons and private notices while optional automated calls remain unchanged", async () => {
    const author = await user();
    await identities.setUserStatus(
      author,
      "suspended",
      new Date(),
      audit("suspend", "Human suspension"),
    );
    let row = await staffCase(author, author);
    expect(row.reporterId).toBeNull();
    expect((await reports.inbox(author)).items).toHaveLength(1);
    await appealAndOverturn(author, row.id);
    expect(
      (
        await pool.query(
          "SELECT status FROM community.public_users WHERE id=$1",
          [author],
        )
      ).rows[0].status,
    ).toBe("active");
    await identities.setUserStatus(
      author,
      "suspended",
      new Date(),
      audit("suspend"),
    );
    expect(await own(author)).toHaveLength(1);
    await identities.setUserStatus(
      author,
      "active",
      new Date(),
      audit("reinstate", "Human reinstatement"),
    );
    expect(await own(author)).toHaveLength(2);
    row = (await reports.operatorList({ page: 1, pageSize: 100 })).items.find(
      (item) =>
        item.target.id === author && item.decision?.action === "restore",
    )!;
    expect(row.decision?.reason).toBe("Human reinstatement");
  });
  it("records Work moderation atomically and restores only its own operator restriction", async () => {
    const author = await user(),
      media = opaque("user-media"),
      id = opaque("work");
    await pool.query(
      "INSERT INTO community.user_media(id,owner_id,mime_type,width,height,sha256,bytes) VALUES($1,$2,'image/png',64,64,$3,$4)",
      [media, author, "f".repeat(64), Buffer.from([137, 80, 78, 71])],
    );
    await pool.query(
      "INSERT INTO community.works(id,author_id,title,text,media_ids,first_published_at) VALUES($1,$2,'Media Work','Media body',ARRAY[$3],CURRENT_TIMESTAMP)",
      [id, author, media],
    );
    const version = (
      await pool.query("SELECT version FROM community.works WHERE id=$1", [id])
    ).rows[0].version;
    const command = {
      requestId: randomUUID(),
      expectedVersion: version,
      state: "removed" as const,
      reason: "Human Work removal",
    };
    await works.moderateWork(id, "owner", command);
    await works.moderateWork(id, "owner", command);
    expect(
      (
        await pool.query(
          "SELECT count(*)::integer n FROM community.media_item_holds WHERE work_id=$1 AND released_at IS NULL",
          [id],
        )
      ).rows[0].n,
    ).toBe(1);
    const row = await staffCase(author, id);
    expect(
      (await own(author)).filter((item) => item.target.id === id),
    ).toHaveLength(1);
    await appealAndOverturn(author, row.id);
    expect(
      (
        await pool.query(
          "SELECT operator_state FROM community.works WHERE id=$1",
          [id],
        )
      ).rows[0].operator_state,
    ).toBe("visible");
    expect(
      (
        await pool.query(
          "SELECT count(*)::integer n FROM community.media_item_holds WHERE work_id=$1 AND released_at IS NOT NULL",
          [id],
        )
      ).rows[0].n,
    ).toBe(1);
    expect(
      (
        await pool.query(
          "SELECT encode(bytes,'hex') AS bytes FROM community.user_media WHERE id=$1",
          [media],
        )
      ).rows[0].bytes,
    ).toBe("89504e47");
  });
  it("requeues only the unchanged exact rejected Work candidate without publishing it", async () => {
    const author = await user(),
      candidate = await pendingWork(author);
    await publishing.moderateSubmission(
      candidate.revision,
      "owner",
      {
        requestId: randomUUID(),
        expectedVersion: 1,
        action: "reject",
        reason: "Human pending Work rejection",
      },
      new Date(),
    );
    const row = await staffCase(author, candidate.id);
    const before = (
      await pool.query(
        "SELECT to_jsonb(w) AS row FROM community.works w WHERE id=$1",
        [candidate.id],
      )
    ).rows[0].row;
    await appealAndOverturn(author, row.id);
    expect(
      (
        await pool.query(
          "SELECT disposition,version,decided_at,decided_by FROM community.work_revisions WHERE id=$1",
          [candidate.revision],
        )
      ).rows[0],
    ).toEqual({
      disposition: "pending",
      version: 3,
      decided_at: null,
      decided_by: null,
    });
    expect(
      (
        await pool.query(
          "SELECT to_jsonb(w) AS row FROM community.works w WHERE id=$1",
          [candidate.id],
        )
      ).rows[0].row,
    ).toEqual(before);
    const drift = await pendingWork(author);
    await publishing.moderateSubmission(
      drift.revision,
      "owner",
      {
        requestId: randomUUID(),
        expectedVersion: 1,
        action: "reject",
        reason: "Another pending rejection",
      },
      new Date(),
    );
    const held = await staffCase(author, drift.id);
    await pool.query(
      "UPDATE community.works SET visibility='self',version=version+1 WHERE id=$1",
      [drift.id],
    );
    await expect(appealAndOverturn(author, held.id)).rejects.toBeInstanceOf(
      CommunityConflictError,
    );
    expect(
      (
        await pool.query(
          "SELECT disposition FROM community.work_revisions WHERE id=$1",
          [drift.revision],
        )
      ).rows[0].disposition,
    ).toBe("rejected");
  });
  it("requeues only the unchanged immutable rejected Article candidate and preserves every public pointer", async () => {
    const author = await user(),
      candidate = await pendingArticle(author);
    await articles.moderatePending(
      "owner",
      candidate.id,
      {
        requestId: randomUUID(),
        expectedVersion: 2,
        candidateVersion: 1,
        fingerprint: candidate.fingerprint,
        action: "reject",
        reason: "Human Article rejection",
      },
      new Date(),
    );
    const row = await staffCase(author, candidate.id);
    const before = (
      await pool.query(
        "SELECT document,fingerprint,title,published_version FROM community.article_documents WHERE id=$1",
        [candidate.id],
      )
    ).rows[0];
    await appealAndOverturn(author, row.id);
    expect(
      (
        await pool.query(
          "SELECT version,status,pending_version,published_version FROM community.article_documents WHERE id=$1",
          [candidate.id],
        )
      ).rows[0],
    ).toEqual({
      version: 4,
      status: "pending",
      pending_version: 1,
      published_version: null,
    });
    expect(
      (
        await pool.query(
          "SELECT document,fingerprint,title,published_version FROM community.article_documents WHERE id=$1",
          [candidate.id],
        )
      ).rows[0],
    ).toEqual(before);
    const drift = await pendingArticle(author);
    await articles.moderatePending(
      "owner",
      drift.id,
      {
        requestId: randomUUID(),
        expectedVersion: 2,
        candidateVersion: 1,
        fingerprint: drift.fingerprint,
        action: "reject",
        reason: "Another Article rejection",
      },
      new Date(),
    );
    const held = await staffCase(author, drift.id);
    await pool.query(
      "UPDATE community.article_documents SET version=version+1,title='Intervening save',updated_at=CURRENT_TIMESTAMP WHERE id=$1",
      [drift.id],
    );
    await expect(appealAndOverturn(author, held.id)).rejects.toBeInstanceOf(
      CommunityConflictError,
    );
    expect(
      (
        await pool.query(
          "SELECT status,pending_version FROM community.article_documents WHERE id=$1",
          [drift.id],
        )
      ).rows[0],
    ).toEqual({ status: "draft", pending_version: null });
  });
  it("corrects an irreversible body-deletion decision without storing or restoring the erased text", async () => {
    const author = await user(),
      id = await comment(author);
    await pool.query(
      "UPDATE community.catalog_comments SET text='Synthetic erased-body-marker' WHERE id=$1",
      [id],
    );
    const request = randomUUID();
    await comments.operatorDeleteBody(
      "owner",
      id,
      request,
      "Human body removal",
    );
    await comments.operatorDeleteBody(
      "owner",
      id,
      request,
      "Human body removal",
    );
    const row = await staffCase(author, id);
    expect(JSON.stringify(row)).not.toContain("Synthetic erased-body-marker");
    expect(row.snapshot["irreversible"]).toBe(true);
    const corrected = await appealAndOverturn(author, row.id);
    expect(corrected.decision?.reviewReason).toContain("无法恢复");
    const stored = (
      await pool.query(
        "SELECT text,body_deleted_at FROM community.catalog_comments WHERE id=$1",
        [id],
      )
    ).rows[0];
    expect(stored.text).toBe("This comment has been deleted");
    expect(stored.body_deleted_at).not.toBeNull();
  });
  it("notifies every distinct thread author privately and restores only after the last effective decision", async () => {
    const a = await user(),
      b = await user(),
      c = await user(),
      root = await comment(a, "hidden");
    for (const [index, author] of [b, b, c].entries())
      await pool.query(
        "INSERT INTO community.catalog_comment_replies(id,root_comment_id,author_id,text,moderation,body_deleted_at) VALUES($1,$2,$3,$4,'visible',$5)",
        [
          opaque("comment"),
          root,
          author,
          index === 2 ? "This comment has been deleted" : "Synthetic reply",
          index === 2 ? new Date() : null,
        ],
      );
    const request = randomUUID();
    await comments.removeDiscussionThread(
      "owner",
      root,
      request,
      4,
      "Human thread removal",
    );
    await comments.removeDiscussionThread(
      "owner",
      root,
      request,
      4,
      "Human thread removal",
    );
    const rows = await Promise.all(
      [a, b, c].map((author) => staffCase(author, root)),
    );
    expect(new Set(rows.map((row) => row.id)).size).toBe(3);
    expect(rows.every((row) => row.reporterId === null)).toBe(true);
    await reports.appeal(b, rows[1]!.decision!.id, {
      text: "Private b appeal",
      requestId: randomUUID(),
    });
    expect(JSON.stringify(await own(c))).not.toContain("Private b appeal");
    const pending = await reports.operatorRead(rows[1]!.id);
    await reports.review("owner", pending.id, {
      expectedVersion: pending.version,
      outcome: "overturn",
      reason: "Correction for b",
    });
    expect(
      (
        await pool.query(
          "SELECT thread_removed_at FROM community.catalog_comments WHERE id=$1",
          [root],
        )
      ).rows[0].thread_removed_at,
    ).not.toBeNull();
    await appealAndOverturn(a, rows[0]!.id);
    await appealAndOverturn(c, rows[2]!.id);
    const restored = (
      await pool.query(
        "SELECT thread_removed_at,moderation FROM community.catalog_comments WHERE id=$1",
        [root],
      )
    ).rows[0];
    expect(restored).toEqual({ thread_removed_at: null, moderation: "hidden" });
    expect(
      (
        await pool.query(
          "SELECT count(*)::integer n FROM community.catalog_comment_replies WHERE root_comment_id=$1 AND body_deleted_at IS NOT NULL AND text='This comment has been deleted'",
          [root],
        )
      ).rows[0].n,
    ).toBe(1);
  });
  it("rolls back a native action and legacy audit if its durable private notice cannot commit", async () => {
    const author = await user(),
      id = await comment(author),
      event = audit("hide", "Synthetic atomic action");
    await pool.query(
      "CREATE FUNCTION community.synthetic_staff_notice_failure() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic notice failure'; END $$; CREATE TRIGGER synthetic_staff_notice_failure BEFORE INSERT ON community.report_messages FOR EACH ROW EXECUTE FUNCTION community.synthetic_staff_notice_failure()",
    );
    try {
      await expect(
        comments.applyCommentModeration(
          id,
          "hidden",
          ["visible"],
          "owner",
          new Date(),
          event,
        ),
      ).rejects.toThrow("synthetic notice failure");
    } finally {
      await pool.query(
        "DROP TRIGGER synthetic_staff_notice_failure ON community.report_messages; DROP FUNCTION community.synthetic_staff_notice_failure()",
      );
    }
    expect(
      (
        await pool.query(
          "SELECT moderation FROM community.catalog_comments WHERE id=$1",
          [id],
        )
      ).rows[0].moderation,
    ).toBe("visible");
    expect(
      (
        await pool.query(
          "SELECT count(*)::integer n FROM community.moderation_events WHERE id=$1",
          [event.id],
        )
      ).rows[0].n,
    ).toBe(0);
    expect(await own(author)).toHaveLength(0);
  });
  it("restores surviving replies after post-removal root-body erasure without resurrecting that body", async () => {
    const a = await user(),
      b = await user(),
      post = await work(a),
      root = opaque("comment") as CatalogCommentId,
      reply = opaque("comment");
    await pool.query(
      "INSERT INTO community.catalog_comments(id,catalog_id,target_type,author_id,text,moderation) VALUES($1,$2,'work',$3,'Synthetic post-removal erased marker','visible')",
      [root, post, a],
    );
    await pool.query(
      "INSERT INTO community.catalog_comment_replies(id,root_comment_id,author_id,text,moderation) VALUES($1,$2,$3,'Surviving reply','visible')",
      [reply, root, b],
    );
    await comments.removeDiscussionThread(
      "owner",
      root,
      randomUUID(),
      2,
      "Human thread removal",
    );
    const removals = await Promise.all(
      [a, b].map((author) => staffCase(author, root)),
    );
    const before = (
      await pool.query(
        "SELECT reporting_revision,reporting_thread_revision FROM community.catalog_comments WHERE id=$1",
        [root],
      )
    ).rows[0];
    // Simulate an independently authorized tombstone without widening the
    // native operator endpoint, which intentionally refuses removed threads.
    await pool.query(
      "UPDATE community.catalog_comments SET text='This comment has been deleted',body_deleted_at=CURRENT_TIMESTAMP WHERE id=$1",
      [root],
    );
    const erased = (
      await pool.query(
        "SELECT reporting_revision,reporting_thread_revision,text,body_deleted_at FROM community.catalog_comments WHERE id=$1",
        [root],
      )
    ).rows[0];
    expect(BigInt(erased.reporting_revision)).toBeGreaterThan(
      BigInt(before.reporting_revision),
    );
    expect(erased.reporting_thread_revision).toBe(
      before.reporting_thread_revision,
    );
    expect(erased.body_deleted_at).not.toBeNull();
    await appealAndOverturn(a, removals[0]!.id);
    await appealAndOverturn(b, removals[1]!.id);
    const restored = (
      await pool.query(
        "SELECT thread_removed_at,text,body_deleted_at,moderation FROM community.catalog_comments WHERE id=$1",
        [root],
      )
    ).rows[0];
    expect(restored.thread_removed_at).toBeNull();
    expect(restored.text).toBe("This comment has been deleted");
    expect(restored.body_deleted_at).toEqual(erased.body_deleted_at);
    expect(restored.moderation).toBe("visible");
    const replies = await comments.readDiscussionReplies(
      { type: "work", id: post },
      root,
      null,
      { page: 1, pageSize: 20 },
    );
    expect(
      replies.items.some(
        (item) => item.id === reply && item.text === "Surviving reply",
      ),
    ).toBe(true);
    expect(
      (await reports.operatorRead(removals[0]!.id)).decision?.reversedAt,
    ).not.toBeNull();
  });
  it("retains full reasons only in staff cases while preserving exact retry fingerprints for all three content audits", async () => {
    const author = await user(),
      id = await work(author),
      version = (
        await pool.query("SELECT version FROM community.works WHERE id=$1", [
          id,
        ])
      ).rows[0].version;
    const wc = {
      requestId: randomUUID(),
      expectedVersion: version,
      state: "hidden" as const,
      reason: "private-staff-reason Work",
    };
    const changed = await works.moderateWork(id, "owner", wc);
    expect(await works.moderateWork(id, "owner", wc)).toEqual(changed);
    await expect(
      works.moderateWork(id, "owner", { ...wc, reason: "Changed Work reason" }),
    ).rejects.toBeInstanceOf(CommunityConflictError);
    const pending = await pendingWork(author),
      pc = {
        requestId: randomUUID(),
        expectedVersion: 1,
        action: "reject" as const,
        reason: "private-staff-reason pending Work",
      };
    const rejected = await publishing.moderateSubmission(
      pending.revision,
      "owner",
      pc,
      new Date(),
    );
    expect(
      await publishing.moderateSubmission(
        pending.revision,
        "owner",
        pc,
        new Date(),
      ),
    ).toEqual(rejected);
    await expect(
      publishing.moderateSubmission(
        pending.revision,
        "owner",
        { ...pc, reason: "Changed pending reason" },
        new Date(),
      ),
    ).rejects.toBeInstanceOf(CommunityConflictError);
    const article = await pendingArticle(author),
      ac = {
        requestId: randomUUID(),
        expectedVersion: 2,
        candidateVersion: 1,
        fingerprint: article.fingerprint,
        action: "reject" as const,
        reason: "private-staff-reason Article",
      };
    const declined = await articles.moderatePending(
      "owner",
      article.id,
      ac,
      new Date(),
    );
    expect(
      await articles.moderatePending("owner", article.id, ac, new Date()),
    ).toEqual(declined);
    await expect(
      articles.moderatePending(
        "owner",
        article.id,
        { ...ac, reason: "Changed Article reason" },
        new Date(),
      ),
    ).rejects.toBeInstanceOf(CommunityConflictError);
    const events = (
      await pool.query(
        "SELECT action,detail FROM community.content_operator_events WHERE content_id=ANY($1::text[]) ORDER BY action",
        [[id, pending.revision, article.id]],
      )
    ).rows;
    expect(events).toHaveLength(3);
    expect(JSON.stringify(events)).not.toContain("private-staff-reason");
    expect(
      events.every((event) => !Object.hasOwn(event.detail.command, "reason")),
    ).toBe(true);
    const cases = await own(author);
    expect(cases).toHaveLength(3);
    expect(
      cases.every((item) =>
        item.decision.reason.startsWith("private-staff-reason"),
      ),
    ).toBe(true);
  });

  describe("a member's public Article", () => {
    const publicCount = async (id: string) =>
      (
        await pool.query(
          "SELECT count(*)::integer n FROM community.published_authored_articles WHERE article_id=$1",
          [id],
        )
      ).rows[0].n as number;
    const stored = async (id: string) =>
      (
        await pool.query(
          "SELECT version,status,title,published_version,pending_version,reporting_hidden,deleted_at FROM community.article_documents WHERE id=$1",
          [id],
        )
      ).rows[0];
    const command = (
      state: "visible" | "hidden",
      expectedVersion: number,
      reason = "Synthetic Article reason",
    ) => ({ requestId: randomUUID(), state, expectedVersion, reason });
    const everything = { page: 1, pageSize: 50, search: "" };

    it("is hidden in one receipted command, tells its author, and touches no draft", async () => {
      const author = await user(),
        { id } = await publicArticle(author);
      const hide = command("hidden", 3);
      const hidden = await works.moderateArticle(id, "owner", hide);
      // Whole: no title and no name, since the receipt and the audit row keep it.
      expect(hidden).toEqual({
        id,
        state: "hidden",
        publiclyVisible: false,
        version: 4,
        closedCases: [],
      });
      expect(await works.readArticle(id)).toMatchObject({
        title: "Pending Article",
        publicVersion: 1,
        heldByReport: false,
      });
      expect(await publicCount(id)).toBe(0);
      expect(await stored(id)).toMatchObject({
        version: 4,
        status: "draft",
        title: "Private working title",
        published_version: 1,
        reporting_hidden: true,
      });
      // The same request answers its receipt, and opens no second case.
      expect(await works.moderateArticle(id, "owner", hide)).toEqual(hidden);
      expect(await own(author)).toHaveLength(1);
      const row = await staffCase(author, id);
      expect(row).toMatchObject({
        kind: "moderation",
        decision: { action: "hide", reason: "Synthetic Article reason" },
        snapshot: { title: "Pending Article", source: "community" },
      });
      expect((await reports.inbox(author)).items).toHaveLength(1);
      const event = (
        await pool.query(
          "SELECT operator_label,detail FROM community.content_operator_events WHERE content_id=$1 AND action='article.moderate'",
          [id],
        )
      ).rows;
      expect(event).toHaveLength(1);
      expect(event[0].operator_label).toBe("owner");
      // The reason lives in its case alone, as it does for a work.
      expect(JSON.stringify(event[0].detail)).not.toContain(
        "Synthetic Article reason",
      );
      await expect(
        works.moderateArticle(id, "owner", {
          ...hide,
          reason: "Another command",
        }),
      ).rejects.toThrow("Request identity already used");
    });

    it("comes back in one command, which closes the staff case and says so", async () => {
      const author = await user(),
        { id } = await publicArticle(author);
      await works.moderateArticle(id, "ai-admin", command("hidden", 3));
      const { id: caseId } = await staffCase(author, id);
      const restored = await works.moderateArticle(
        id,
        "ai-admin",
        command("visible", 4, "Synthetic correction"),
      );
      expect(restored).toMatchObject({
        state: "published",
        publiclyVisible: true,
        version: 5,
        closedCases: [caseId],
      });
      expect(await publicCount(id)).toBe(1);
      expect(await stored(id)).toMatchObject({
        title: "Private working title",
        reporting_hidden: false,
      });
      const row = await reports.operatorRead(caseId);
      expect(row.decision).toMatchObject({
        action: "hide",
        reviewReason: "Synthetic correction",
      });
      expect(row.decision?.reversedAt).not.toBeNull();
      expect(
        row.history.map(({ action, operator }) => [action, operator]),
      ).toEqual([
        ["hide", "ai-admin"],
        ["overturn", "ai-admin"],
      ]);
      // One case for the whole matter, and one message for each step of it.
      expect(await own(author)).toHaveLength(1);
      expect(
        (
          await pool.query(
            "SELECT count(*)::integer n FROM community.report_messages WHERE case_id=$1 AND recipient_id=$2",
            [caseId, author],
          )
        ).rows[0].n,
      ).toBe(2);
      expect(
        (
          await pool.query(
            "SELECT count(*)::integer n FROM community.report_restriction_heads WHERE subject_id=$1",
            [id],
          )
        ).rows[0].n,
      ).toBe(0);
    });

    it("comes back through an appeal, whatever its author has submitted since", async () => {
      for (const resubmitted of [false, true]) {
        const author = await user(),
          { id } = await publicArticle(author);
        await works.moderateArticle(id, "owner", command("hidden", 3));
        // A submission writes the public pointer as it stands, which moves the counter.
        if (resubmitted)
          await pool.query(
            "UPDATE community.article_documents SET status='pending',pending_version=1,published_version=published_version,version=version+1 WHERE id=$1",
            [id],
          );
        await appealAndOverturn(author, (await staffCase(author, id)).id);
        expect(await publicCount(id), String(resubmitted)).toBe(1);
        expect((await works.readArticle(id)).restrictions).toEqual([]);
      }
    });

    it("stays hidden until the last decision on it is overturned, a report's and a staff one alike", async () => {
      const author = await user(),
        reporter = await user(),
        { id } = await publicArticle(author);
      // Reported while it is up, hidden by staff, and then hidden by that report too.
      const report = await reports.create(reporter, {
        kind: "standard",
        target: { type: "article", id },
        reason: "other",
        requestId: randomUUID(),
      });
      await works.moderateArticle(id, "owner", command("hidden", 3));
      const staff = await staffCase(author, id);
      await reports.decide("owner", report.id, {
        expectedVersion: report.version,
        action: "hide",
        reason: "Synthetic decision",
      });
      await pool.query(
        "UPDATE community.article_documents SET status='pending',pending_version=1,published_version=published_version,version=version+1 WHERE id=$1",
        [id],
      );
      expect((await works.readArticle(id)).restrictions).toHaveLength(2);
      await appealAndOverturn(author, staff.id);
      expect(await publicCount(id)).toBe(0);
      expect(await works.readArticle(id)).toMatchObject({
        state: "hidden",
        heldByReport: true,
        restrictions: [{ caseId: report.id, kind: "standard" }],
      });
      await appealAndOverturn(author, report.id);
      expect(await publicCount(id)).toBe(1);
      expect((await works.readArticle(id)).restrictions).toEqual([]);
    });

    it("reads a waiting candidate beside the public text, each under its own name", async () => {
      const author = await user(),
        { id, fingerprint } = await publicArticle(author);
      const candidate = {
        ...emptyArticleDocument(),
        blocks: emptyArticleDocument().blocks.map((block) => ({
          ...block,
          id: "candidate",
        })),
      };
      await pool.query(
        "INSERT INTO community.article_revisions(article_id,version,owner_id,title,document,fingerprint,submitted_policy,submitted_by_source,created_at) VALUES($1,3,$2,'Second submission',$3::jsonb,$4,'PRE_MODERATION','human',CURRENT_TIMESTAMP)",
        [id, author, JSON.stringify(candidate), "e".repeat(64)],
      );
      await pool.query(
        "UPDATE community.article_documents SET status='pending',pending_version=3,version=version+1 WHERE id=$1",
        [id],
      );
      expect(await works.readArticle(id)).toMatchObject({
        state: "published",
        title: "Pending Article",
        documentOf: "public",
        fingerprint,
        document: emptyArticleDocument(),
        candidateVersion: 3,
        candidateFingerprint: "e".repeat(64),
        candidateTitle: "Second submission",
        candidateDocument: candidate,
      });
      // The queue holds a suspended author's candidate back, so it waits for no one here.
      await pool.query(
        "UPDATE community.public_users SET status='suspended' WHERE id=$1",
        [author],
      );
      expect(await works.readArticle(id)).toMatchObject({
        state: "published",
        publiclyVisible: false,
        candidateVersion: null,
        candidateFingerprint: null,
        candidateDocument: null,
      });
    });

    it("can still be erased with its account while it is hidden", async () => {
      const author = await user(),
        { id } = await publicArticle(author);
      await works.moderateArticle(id, "owner", command("hidden", 3));
      await pool.query(
        "UPDATE community.article_documents SET deleted_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=$1",
        [id],
      );
      await pool.query(
        "UPDATE community.public_users SET status='deleted' WHERE id=$1",
        [author],
      );
      // What the account purge writes (eraseEndedArticleDraft), and all it may.
      await pool.query(
        "UPDATE community.article_documents SET version=version+1,title='',cover_ref_id=NULL,document=$2::jsonb,fingerprint=$3 WHERE id=$1",
        [
          id,
          JSON.stringify(emptyArticleDocument()),
          "754b50734ee6819405393bb58aeae93bd2dca523d7b9cbd4b5c7ef4ecf5b7648",
        ],
      );
      expect(await stored(id)).toMatchObject({
        title: "",
        reporting_hidden: true,
      });
      await expect(
        works.moderateArticle(id, "owner", command("visible", 6)),
      ).rejects.toBeInstanceOf(CommunityNotFoundError);
    });

    it("never lifts what a member's report decided", async () => {
      const author = await user(),
        reporter = await user(),
        { id } = await publicArticle(author);
      const report = await reports.create(reporter, {
        kind: "standard",
        target: { type: "article", id },
        reason: "other",
        description: "Synthetic report",
        requestId: randomUUID(),
      } as never);
      const decided = await reports.decide("owner", report.id, {
        expectedVersion: report.version,
        action: "hide",
        reason: "Synthetic decision",
      });
      const { version } = await stored(id);
      const held = await works.readArticle(id);
      expect(held).toMatchObject({ state: "hidden", heldByReport: true });
      expect(held.restrictions).toEqual([
        {
          caseId: report.id,
          kind: "standard",
          createdAt: expect.any(String),
        },
      ]);
      await expect(
        works.moderateArticle(id, "owner", command("visible", version)),
      ).rejects.toBeInstanceOf(CommunityConflictError);
      expect(await publicCount(id)).toBe(0);
      expect((await reports.operatorRead(report.id)).version).toBe(
        decided.version,
      );
      expect((await stored(id)).version).toBe(version);
    });

    it("refuses a moved version, finds nothing to do twice, and changes nothing then", async () => {
      const author = await user(),
        { id } = await publicArticle(author);
      await expect(
        works.moderateArticle(id, "owner", command("hidden", 2)),
      ).rejects.toBeInstanceOf(CommunityConflictError);
      expect(await stored(id)).toMatchObject({
        version: 3,
        reporting_hidden: false,
      });
      expect(
        await works.moderateArticle(id, "ai-admin", command("visible", 3)),
      ).toMatchObject({ version: 3, alreadyInPlace: true });
      expect(await own(author)).toHaveLength(0);
      expect((await stored(id)).version).toBe(3);
    });

    it("takes down a page whose draft its author deleted, and gives it back, and nothing else", async () => {
      const author = await user(),
        { id } = await publicArticle(author);
      await pool.query(
        "UPDATE community.article_documents SET deleted_at=CURRENT_TIMESTAMP,version=version+1 WHERE id=$1",
        [id],
      );
      expect(await works.readArticle(id)).toMatchObject({
        state: "published",
        draftDeleted: true,
        documentOf: "public",
      });
      await works.moderateArticle(id, "owner", command("hidden", 4));
      expect(await publicCount(id)).toBe(0);
      await works.moderateArticle(id, "owner", command("visible", 5));
      expect(await publicCount(id)).toBe(1);
      // The ended draft itself stays ended.
      for (const change of [
        "title='Back again'",
        "deleted_at=NULL",
        "published_version=NULL",
        "reporting_hidden=true,title='Back again'",
        "reporting_hidden=true,deleted_at=NULL",
      ])
        await expect(
          pool.query(
            `UPDATE community.article_documents SET ${change},version=version+1 WHERE id=$1`,
            [id],
          ),
          change,
        ).rejects.toThrow("Deleted Article drafts cannot be changed");
    });

    it("stays hidden while its author publishes again", async () => {
      const author = await user(),
        { id } = await publicArticle(author);
      await works.moderateArticle(id, "owner", command("hidden", 3));
      await pool.query(
        "UPDATE community.article_documents SET status='published',published_version=1,version=version+1 WHERE id=$1",
        [id],
      );
      expect(await publicCount(id)).toBe(0);
      expect((await works.readArticle(id)).state).toBe("hidden");
      // Its own hide's lease is past, and a restore by name still works.
      await works.moderateArticle(id, "owner", command("visible", 5));
      expect(await publicCount(id)).toBe(1);
    });

    it("lists what was submitted by state, author, id and title, and never a working copy", async () => {
      const author = await user(),
        shown = await publicArticle(author),
        waiting = await pendingArticle(author),
        gone = await publicArticle(author),
        never = opaque("article");
      await pool.query(
        "UPDATE community.article_documents SET status='withdrawn',published_version=NULL,version=version+1 WHERE id=$1",
        [gone.id],
      );
      await pool.query(
        "INSERT INTO community.article_documents(id,owner_id,version,title,document,fingerprint,created_at,updated_at) VALUES($1,$2,1,'Never submitted',$3::jsonb,$4,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
        [never, author, JSON.stringify(emptyArticleDocument()), "b".repeat(64)],
      );
      const all = await works.readArticles({ ...everything, ownerId: author });
      expect(all.total).toBe(3);
      expect(
        Object.fromEntries(all.items.map(({ id, state }) => [id, state])),
      ).toEqual({
        [shown.id]: "published",
        [waiting.id]: "pending",
        [gone.id]: "withdrawn",
      });
      expect(JSON.stringify(all)).not.toContain("Private working title");
      expect(JSON.stringify(all)).not.toContain("Never submitted");
      for (const [filter, id] of [
        [{ state: "published" }, shown.id],
        [{ state: "pending" }, waiting.id],
        [{ state: "withdrawn" }, gone.id],
        [{ id: shown.id }, shown.id],
      ] as const)
        expect(
          (
            await works.readArticles({
              ...everything,
              ownerId: author,
              ...filter,
            } as never)
          ).items.map((item) => item.id),
        ).toEqual([id]);
      expect(
        (
          await works.readArticles({
            ...everything,
            ownerId: author,
            search: "private working",
          })
        ).total,
      ).toBe(0);
      expect(
        (
          await works.readArticles({
            ...everything,
            ownerId: author,
            search: "pending ARTICLE",
          })
        ).total,
      ).toBe(3);
      expect(await works.readArticle(waiting.id)).toMatchObject({
        documentOf: "candidate",
        candidateVersion: 1,
        candidateFingerprint: waiting.fingerprint,
      });
      expect(await works.readArticle(gone.id)).toMatchObject({
        documentOf: null,
        document: null,
        fingerprint: null,
      });
      await expect(works.readArticle(never)).rejects.toBeInstanceOf(
        CommunityNotFoundError,
      );
      // Each at its own version, so it is its state that refuses.
      for (const [id, version, refusal] of [
        [never, 1, CommunityNotFoundError],
        [waiting.id, 2, CommunityConflictError],
        [gone.id, 4, CommunityConflictError],
      ] as const) {
        expect((await stored(id)).version).toBe(version);
        for (const state of ["hidden", "visible"] as const)
          await expect(
            works.moderateArticle(id, "owner", command(state, version)),
          ).rejects.toBeInstanceOf(refusal);
        expect(await stored(id)).toMatchObject({
          version,
          reporting_hidden: false,
        });
      }
      // Nothing of a deleted account is listed, read or acted on.
      await pool.query(
        "UPDATE community.public_users SET status='deleted' WHERE id=$1",
        [author],
      );
      expect(
        (await works.readArticles({ ...everything, ownerId: author })).total,
      ).toBe(0);
    });
  });

  // admin-mcp-full-control-v1, slice F2.
  describe("a restore of what staff alone took down", () => {
    const answerOf = async (author: string) => {
      const thread = opaque("thread"),
        id = opaque("comment") as CatalogCommentId,
        reply = opaque("comment") as CatalogCommentId;
      await pool.query(
        "INSERT INTO community.threads(id,title,created_by) VALUES($1,'Synthetic thread','owner')",
        [thread],
      );
      await pool.query(
        "INSERT INTO community.thread_answers(id,thread_id,author_id,text,moderation) VALUES($1,$2,$3,'Synthetic answer','visible')",
        [id, thread, author],
      );
      await pool.query(
        "INSERT INTO community.thread_answer_replies(id,root_comment_id,author_id,text,moderation) VALUES($1,$2,$3,'Synthetic reply','visible')",
        [reply, id, author],
      );
      return { id, reply };
    };
    const setComment = (id: CatalogCommentId, action: "hide" | "unhide") =>
      comments.applyCommentModeration(
        id,
        action === "hide" ? "hidden" : "visible",
        [action === "hide" ? "visible" : "hidden"],
        "owner",
        new Date(),
        audit(action, `Synthetic ${action}`),
      );
    const setUser = (id: PublicUserId, action: "suspend" | "reinstate") =>
      identities.setUserStatus(
        id,
        action === "suspend" ? "suspended" : "active",
        new Date(),
        audit(action, `Synthetic ${action}`),
      );
    const versionOf = async (id: string) =>
      (
        await pool.query("SELECT version FROM community.works WHERE id=$1", [
          id,
        ])
      ).rows[0].version as number;
    const setWork = async (
      id: string,
      state: "hidden" | "removed" | "visible",
    ) =>
      works.moderateWork(id, "owner", {
        requestId: randomUUID(),
        expectedVersion: await versionOf(id),
        state,
        reason: `Synthetic ${state}`,
      });
    const restrictionsOf = async (key: string) =>
      (
        await pool.query(
          "SELECT (SELECT count(*)::integer FROM community.report_decisions WHERE restriction_key=$1 AND reversed_at IS NULL) AS standing,(SELECT count(*)::integer FROM community.report_restriction_heads WHERE restriction_key=$1) AS heads",
          [key],
        )
      ).rows[0];
    type Reportable =
      | { type: "work" | "user"; id: string }
      | { type: "comment"; id: CatalogCommentId };
    /** A member's report on it, made while it was public. */
    const report = async (target: Reportable) =>
      (
        await reports.create(
          await user(),
          target.type === "comment"
            ? { kind: "quick_comment", target, requestId: randomUUID() }
            : {
                kind: "standard",
                target,
                reason: "other",
                description: "Synthetic report",
                requestId: randomUUID(),
              },
        )
      ).id;
    /** Decided by staff: the case that alone may lift it. */
    const decide = async (id: string, action: "hide" | "suspend") =>
      reports.decide("owner", id, {
        expectedVersion: (await reports.operatorRead(id)).version,
        action,
        reason: "Synthetic decision on a report",
      });

    it("brings a work back in one command, whatever number of staff hides stood", async () => {
      const author = await user(),
        id = await work(author);
      await setWork(id, "hidden");
      await setWork(id, "removed");
      expect(await restrictionsOf(`work:${id}`)).toEqual({
        standing: 2,
        heads: 1,
      });
      const before = (await own(author)).length;
      const command = {
        requestId: randomUUID(),
        expectedVersion: await versionOf(id),
        state: "visible" as const,
        reason: "Synthetic restore",
      };
      const back = await works.moderateWork(id, "ai-admin", command);
      expect(back).toMatchObject({ id, state: "visible" });
      expect(back.closedCases).toHaveLength(2);
      expect(await restrictionsOf(`work:${id}`)).toEqual({
        standing: 0,
        heads: 0,
      });
      // Each closed as a review that overturns it would, and no case for the restore.
      expect(await own(author)).toHaveLength(before);
      for (const caseId of back.closedCases!) {
        const row = await reports.operatorRead(caseId);
        expect(row).toMatchObject({ status: "resolved", kind: "moderation" });
        expect(row.decision!.reversedAt).not.toBeNull();
        expect(row.history.at(-1)).toMatchObject({
          operator: "ai-admin",
          action: "overturn",
          reason: "Synthetic restore",
        });
      }
      expect(
        (await reports.inbox(author)).items.filter(({ text }) =>
          text.includes("内容恢复公开"),
        ),
      ).toHaveLength(2);
      // The stored receipt answers the same command, and nothing runs twice.
      expect(await works.moderateWork(id, "ai-admin", command)).toEqual({
        ...back,
        replayed: true,
      });
      // Nothing stood, so a restore of it opens its own informational case as before.
      const plain = await work(author);
      await pool.query(
        "UPDATE community.works SET operator_state='hidden' WHERE id=$1",
        [plain],
      );
      expect((await setWork(plain, "visible")).closedCases).toBeUndefined();
      expect((await staffCase(author, plain)).decision!.action).toBe("restore");
    });

    it("brings a comment, a reply and an answer to a Thread back in one command", async () => {
      const author = await user(),
        root = await comment(author),
        answer = await answerOf(author);
      for (const [id, key] of [
        [root, `comment:${root}`],
        [answer.id, `comment:${answer.id}`],
        [answer.reply, `reply:${answer.reply}`],
      ] as const) {
        await setComment(id, "hide");
        expect(await restrictionsOf(key)).toEqual({ standing: 1, heads: 1 });
        const back = await setComment(id, "unhide");
        expect(back).toMatchObject({ id, moderation: "visible" });
        expect(back!.closedCases).toHaveLength(1);
        expect(await restrictionsOf(key)).toEqual({ standing: 0, heads: 0 });
      }
    });

    it("reinstates an account in one command, and its author is told so", async () => {
      const author = await user();
      await setUser(author, "suspend");
      const back = await setUser(author, "reinstate");
      expect(back).toMatchObject({ user: { status: "active" } });
      expect(back!.closedCases).toHaveLength(1);
      expect(await restrictionsOf(`user_status:${author}`)).toEqual({
        standing: 0,
        heads: 0,
      });
      expect(
        (await reports.inbox(author)).items.map(({ text }) => text),
      ).toEqual(
        expect.arrayContaining([expect.stringContaining("账号恢复使用")]),
      );
    });

    it("never lifts what a member's report decided, by name, and writes nothing", async () => {
      const author = await user(),
        id = await work(author),
        root = await comment(author),
        suspended = await user();
      // A report names a comment its reporter can read, so this one is under a work.
      await pool.query(
        "UPDATE community.catalog_comments SET target_type='work',catalog_id=$2 WHERE id=$1",
        [root, await work(author)],
      );
      const cases = [
        {
          target: { type: "work", id },
          key: `work:${id}`,
          action: "hide",
          takeDown: () => setWork(id, "hidden"),
          restore: () => setWork(id, "visible"),
        },
        {
          target: { type: "comment", id: root },
          key: `comment:${root}`,
          action: "hide",
          takeDown: () => setComment(root, "hide"),
          restore: () => setComment(root, "unhide"),
        },
        {
          target: { type: "user", id: suspended },
          key: `user_status:${suspended}`,
          action: "suspend",
          takeDown: () => setUser(suspended, "suspend"),
          restore: () => setUser(suspended, "reinstate"),
        },
      ] as const;
      for (const { target, key, action, takeDown, restore } of cases) {
        const reported = await report(target);
        await takeDown();
        const decided = await decide(reported, action);
        expect(await restrictionsOf(key)).toEqual({ standing: 2, heads: 1 });
        await expect(restore()).rejects.toMatchObject({
          refusal: "HELD_BY_REPORT",
        });
        expect(await restrictionsOf(key)).toEqual({ standing: 2, heads: 1 });
        // Its own review lifts the report's, and then the staff one is all that stands.
        await reports.review("owner", decided.id, {
          expectedVersion: decided.version,
          outcome: "overturn",
          reason: "Synthetic review",
        });
        await restore();
        expect(await restrictionsOf(key)).toEqual({ standing: 0, heads: 0 });
      }
    });

    it("keeps the cases of a restore that did not happen", async () => {
      const author = await user(),
        id = await work(author);
      await setWork(id, "hidden");
      await expect(
        works.moderateWork(id, "owner", {
          requestId: randomUUID(),
          expectedVersion: 99,
          state: "visible",
          reason: "Synthetic stale restore",
        }),
      ).rejects.toBeInstanceOf(CommunityConflictError);
      expect(await restrictionsOf(`work:${id}`)).toEqual({
        standing: 1,
        heads: 1,
      });
      // A reply whose whole thread was removed is not one an unhide can leave.
      const { id: answer, reply } = await answerOf(author);
      await setComment(reply, "hide");
      await comments.removeDiscussionThread(
        "owner",
        answer,
        randomUUID(),
        2,
        "Synthetic removal",
      );
      await expect(setComment(reply, "unhide")).rejects.toBeInstanceOf(
        CommunityConflictError,
      );
      expect(await restrictionsOf(`reply:${reply}`)).toEqual({
        standing: 1,
        heads: 1,
      });
    });
  });

  it("says of an AI deletion whether it ran, replayed, or found nothing to delete", async () => {
    const author = await user(),
      id = await comment(author),
      other = await comment(author),
      request = randomUUID(),
      removal = randomUUID();
    const drop = (key: string) =>
      comments.operatorDeleteBody("ai-admin", id, key, "Synthetic erasure");
    expect(await drop(request)).toBe("deleted");
    expect(await drop(request)).toBe("replayed");
    expect(await drop(randomUUID())).toBe("already_deleted");
    const remove = () =>
      comments.removeDiscussionThread(
        "ai-admin",
        other,
        removal,
        1,
        "Synthetic removal",
      );
    expect(await remove()).toEqual({ removed: 1 });
    expect(await remove()).toEqual({ removed: 1, replayed: true });
  });
});
