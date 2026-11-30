import { randomBytes, randomUUID } from "node:crypto";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";

import {
  CommunityConflictError,
  CommunityInputError,
  CommunityNotFoundError,
  CommunityReportingService,
  ThreadService,
} from "@moya/api";
import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import {
  PostgresCommunityReportingAdapter,
  PostgresThreadAdapter,
  PostgresWorkPublishingAdapter,
  runCommunityMigrations,
} from "@moya/community-postgres";
import {
  operatorThreadPageSchema,
  operatorThreadSchema,
} from "@moya/contracts/internal/community-operator";
import {
  threadSummarySchema,
  workPageSchema,
  workSubmissionCommandSchema,
} from "@moya/contracts/schemas";
import { afterAll, beforeAll, describe, expect, it } from "vitest";

import {
  assertSyntheticTestDatabaseUrl,
  requireSyntheticTestDatabaseUrl,
} from "./synthetic-test-database.js";

import type { ProposeThreadCommand, ThreadId } from "@moya/contracts";
import type { UpdateThreadCommand } from "@moya/contracts/internal/community-operator";

/*
 * contextual-publish-entry-v1 (Issue #390 r2, amendment 2026-11-29): Threads a
 * signed-in member proposes, on a dedicated synthetic database with its own
 * NOSUPERUSER App role, so every read and write runs with exactly the named
 * runtime grants and no other suite meets its rows: the proposal command with
 * its receipt, audit row and refusals, the database guard and label check,
 * public reads, a post joining the Thread, operator withdrawal and its limit
 * under a report decision, the proposer's account deletion and suspension,
 * operator edits and closing, the operator origin and proposer filters, and
 * the grants. Each case creates the users and
 * Threads it reads, so it passes alone; the database is created empty and
 * dropped afterwards. Content is synthetic.
 */

type Pool = ReturnType<typeof createPostgresPool>;

const root = fileURLToPath(new URL("../../../", import.meta.url));
const targetUrl = requireSyntheticTestDatabaseUrl();
const guard = (await import(
  new URL("../../../scripts/disposable-test-target.mjs", import.meta.url).href
)) as {
  disposableTestTargetProbeSql: string;
  assertDisposableTestTarget(rows: unknown, database: string): string;
};

const poolFor = (url: string) =>
  createPostgresPool(parsePostgresConfig({ DATABASE_URL: url }));
const administration = poolFor(targetUrl);
const SLOW = 120_000;
const hex = (bytes = 16) => randomBytes(bytes).toString("hex");
const opaque = (prefix: string) =>
  `${prefix}-${randomUUID().replaceAll("-", "")}`;

const suffix = hex(6);
const database = `thread_proposals_${suffix}_synthetic_test`;
const appRole = `th_proposal_app_${suffix}`;
let setup: Pool;
let app: Pool;
let created = { database: false, app: false };

const runtimeGrant = async () =>
  (
    await readFile(
      `${root}/infra/development/work-publishing/grant-runtime.sql`,
      "utf8",
    )
  ).replaceAll(':"app_role"', `"${appRole}"`);

beforeAll(async () => {
  guard.assertDisposableTestTarget(
    (await administration.query(guard.disposableTestTargetProbeSql)).rows,
    assertSyntheticTestDatabaseUrl(targetUrl),
  );
  const appPassword = hex(32);
  await administration.query(
    `CREATE ROLE ${appRole} LOGIN PASSWORD '${appPassword}' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT`,
  );
  created = { ...created, app: true };
  await administration.query(`CREATE DATABASE ${database}`);
  created = { ...created, database: true };
  const url = (login?: {
    readonly role: string;
    readonly password: string;
  }) => {
    const value = new URL(targetUrl);
    value.pathname = `/${database}`;
    if (login !== undefined) {
      value.username = login.role;
      value.password = login.password;
    }
    return value.toString();
  };
  setup = poolFor(url());
  await runCommunityMigrations(setup, `${root}/database/community-migrations`);
  // The published Catalog relations the runtime grants name; stand-ins here.
  await setup.query(
    "CREATE TABLE public.catalog_entries(catalog_id text PRIMARY KEY,province text,province_state text); CREATE TABLE public.catalog_discovery(catalog_id text PRIMARY KEY,kind text,title text,aliases varchar[],first_published_at timestamptz,filter_metadata jsonb); CREATE TABLE public.catalog_media(catalog_id text,media_id text,object_key text,width integer,height integer,is_representative boolean,position integer NOT NULL DEFAULT 0); CREATE TABLE public.article_entries(article_id text PRIMARY KEY,title text)",
  );
  await setup.query(await runtimeGrant());
  app = poolFor(url({ role: appRole, password: appPassword }));
}, SLOW);

afterAll(async () => {
  await app?.end();
  await setup?.end();
  if (created.database)
    await administration.query(
      `DROP DATABASE IF EXISTS ${database} WITH (FORCE)`,
    );
  if (created.app) await administration.query(`DROP ROLE IF EXISTS ${appRole}`);
  await administration.end();
}, SLOW);

const threads = () => new PostgresThreadAdapter(app);
/** The Backend's service: it normalizes the text before the adapter. */
const service = () => new ThreadService(threads());
const reporting = () =>
  new CommunityReportingService(new PostgresCommunityReportingAdapter(app), {
    operatorLabel: "owner",
  });
const proposal = (
  over: Partial<ProposeThreadCommand> = {},
): ProposeThreadCommand => ({
  requestId: randomUUID(),
  title: "初次访碑，除了拍照还应该记录什么？",
  description: "合成说明：拓片、尺寸和题跋位置。",
  ...over,
});
const propose = (actor: string, command: ProposeThreadCommand = proposal()) =>
  service().propose(actor, command);
const everything = { page: 1, pageSize: 50 } as const;
/** The posts query; a Thread's posts read its page and page size only. */
const postsQuery = { ...everything, search: "", kind: "all" } as const;
const operatorAll = { page: 1, pageSize: 50, includeHidden: true } as const;

/** What a refused call answered: a named code, or the error class. */
const outcome = async (attempt: Promise<unknown>) =>
  attempt.then(
    () => "resolved",
    (error: unknown) =>
      error instanceof CommunityInputError
        ? error.message
        : error instanceof CommunityNotFoundError
          ? "not_found"
          : error instanceof CommunityConflictError
            ? "conflict"
            : String((error as { readonly code?: unknown }).code ?? error),
  );

const user = async (label = "合成发起人") => {
  const id = opaque("user");
  await setup.query(
    "INSERT INTO community.public_users(id,handle,display_name) VALUES($1,$2,$3)",
    [id, `tq-${id.slice(-24)}`, label],
  );
  return id;
};
const setStatus = (id: string, status: "suspended" | "deleted") =>
  setup.query(
    status === "deleted"
      ? "UPDATE community.public_users SET status='deleted',display_name='已注销用户',bio='' WHERE id=$1"
      : "UPDATE community.public_users SET status=$2 WHERE id=$1",
    status === "deleted" ? [id] : [id, status],
  );
/** An operator Thread, as the operator route stores one. */
const operatorThread = async () => {
  const id = opaque("thread");
  await setup.query(
    "INSERT INTO community.threads(id,title,description,created_by) VALUES($1,'合成运营话题','','owner')",
    [id],
  );
  return id as ThreadId;
};
const stored = async (id: string) =>
  (
    await setup.query<{
      title: string;
      description: string;
      tags: string[];
      status: string;
      position: number;
      hidden_at: Date | null;
      created_by: string;
      proposer_id: string | null;
      version: number;
    }>(
      "SELECT title,description,tags,status,position,hidden_at,created_by,proposer_id,version FROM community.threads WHERE id=$1",
      [id],
    )
  ).rows[0];
const countOf = async (sql: string, values: readonly unknown[] = []) =>
  Number(
    (await setup.query<{ total: string }>(sql, [...values])).rows[0]!.total,
  );
const proposedBy = (actor: string) =>
  countOf(
    "SELECT count(*) AS total FROM community.threads WHERE proposer_id=$1",
    [actor],
  );
const operatorRow = async (id: string) =>
  operatorThreadPageSchema.parse(
    await threads().operatorListThreads({ ...operatorAll, id }),
  ).items[0];
/** An operator `update-thread` at the Thread's current version. */
const edit = async (
  id: string,
  change: Omit<UpdateThreadCommand, "requestId" | "expectedVersion">,
) =>
  threads().operatorUpdateThread("owner", id, {
    requestId: randomUUID(),
    expectedVersion: (await stored(id))!.version,
    ...change,
  });
const hide = (id: string, hidden: boolean) => edit(id, { hidden });
const publicIds = async () =>
  (await threads().listThreads(null, everything)).items.map(({ id }) => id);

/** A ready legacy still owned by `owner`, so a submission needs no processing. */
const readyItem = async (owner: string) => {
  const mediaId = opaque("user-media");
  const itemId = opaque("media-item");
  await setup.query(
    "INSERT INTO community.user_media(id,owner_id,mime_type,width,height,sha256,bytes) VALUES($1,$2,'image/png',30,40,$3,$4)",
    [mediaId, owner, "b".repeat(64), Buffer.from([0x89, 0x50, 0x4e, 0x47])],
  );
  await setup.query(
    "INSERT INTO community.media_items(id,owner_id,kind,quality_mode,source,legacy_media_id,state,presentation) VALUES($1,$2,'static','legacy','legacy_user_media',$3,'ready','{\"width\":30,\"height\":40}'::jsonb)",
    [itemId, owner, mediaId],
  );
  return itemId;
};
/** A public Thread post: a new Work submitted with `threadId`. */
const post = async (owner: string, threadId: string) => {
  const itemId = await readyItem(owner);
  const sessionId = opaque("publishing-session");
  await setup.query(
    "INSERT INTO community.publishing_sessions(id,owner_id,save_mode,work_id,state,lease_expires_at) VALUES($1,$2,'unsaved',NULL,'active','2100-01-01T00:00:00Z')",
    [sessionId, owner],
  );
  await setup.query(
    "INSERT INTO community.media_item_refs(item_id,holder_kind,holder_id) VALUES($1,'session',$2)",
    [itemId, sessionId],
  );
  const result = await new PostgresWorkPublishingAdapter(app).submit(
    owner,
    workSubmissionCommandSchema.parse({
      requestId: randomUUID(),
      holder: { sessionId },
      baseRevisionId: null,
      threadId,
      content: {
        title: "访碑记录",
        body: "合成正文",
        authorship: { kind: "original" },
        visibility: "public",
        items: [
          {
            key: itemId,
            itemId,
            kind: "static",
            qualityMode: "legacy",
            edit: { rotation: 0, crop: null },
          },
        ],
        coverKey: null,
        coverCrop: null,
      },
    }),
    new Date(),
  );
  if (result.state !== "confirmed") throw new Error("Submission not ready");
  return result.workId;
};

describe("a member proposes a Thread", () => {
  it("creates one open public Thread with one audit row and an id-only receipt", async () => {
    const proposer = await user();
    // Stored normalized: trimmed, CRLF and CR read as LF.
    const command = proposal({
      title: "  田野记录要点  ",
      description: "\r\n合成说明：拓片、尺寸\r\n题跋位置。\r",
    });
    const summary = threadSummarySchema.parse(await propose(proposer, command));
    expect(summary).toMatchObject({
      title: "田野记录要点",
      description: "合成说明：拓片、尺寸\n题跋位置。",
      tags: [],
      status: "open",
      postCount: 0,
      latestActivityAt: null,
      unread: false,
    });
    expect(await stored(summary.id)).toMatchObject({
      title: "田野记录要点",
      description: "合成说明：拓片、尺寸\n题跋位置。",
      tags: [],
      status: "open",
      position: 0,
      hidden_at: null,
      created_by: "user",
      proposer_id: proposer,
    });
    // Public reads: listed, readable, no proposer anywhere in the answer.
    const page = await threads().listThreads(null, everything);
    expect(page.items.map(({ id }) => id)).toContain(summary.id);
    const read = await threads().readThread(summary.id, null);
    expect(read).toMatchObject({ id: summary.id, unread: null });
    expect(JSON.stringify(read)).not.toContain(proposer);
    // Operators see who proposed it.
    expect(await operatorRow(summary.id)).toMatchObject({
      createdBy: "user",
      proposer: {
        id: proposer,
        handle: `tq-${proposer.slice(-24)}`,
        displayName: "合成发起人",
        status: "active",
      },
    });
    expect(
      (
        await setup.query(
          "SELECT action,subject_id FROM community.author_events WHERE actor_id=$1",
          [proposer],
        )
      ).rows,
    ).toEqual([{ action: "thread.propose", subject_id: summary.id }]);
    // The receipt keeps the id only: no copy of the text lives in receipts.
    expect(
      (
        await setup.query(
          "SELECT result FROM community.author_command_receipts WHERE actor_id=$1 AND request_id=$2",
          [proposer, command.requestId],
        )
      ).rows,
    ).toEqual([{ result: { id: summary.id } }]);
  });

  it("replays one request, whitespace variants and a racing duplicate included, and refuses other text", async () => {
    const proposer = await user();
    const command = proposal();
    const [first, racing] = await Promise.all([
      propose(proposer, command),
      propose(proposer, command),
    ]);
    expect(racing).toEqual(first);
    expect(
      await propose(proposer, {
        ...command,
        title: `\t${command.title}\u3000`,
        description: `${command.description}\r\n`,
      }),
    ).toEqual(first);
    expect(await proposedBy(proposer)).toBe(1);
    expect(
      await outcome(propose(proposer, { ...command, title: "另一个题目" })),
    ).toBe("conflict");
    expect(await proposedBy(proposer)).toBe(1);
    expect(
      await countOf(
        "SELECT count(*) AS total FROM community.author_events WHERE actor_id=$1",
        [proposer],
      ),
    ).toBe(1);
  });

  it("answers the proposer's replay of a since-hidden Thread, which stays hidden to every read", async () => {
    const proposer = await user();
    const command = proposal();
    const first = await propose(proposer, command);
    await hide(first.id, true);
    expect(await propose(proposer, command)).toMatchObject({
      id: first.id,
      title: first.title,
    });
    expect(await outcome(threads().readThread(first.id, proposer))).toBe(
      "not_found",
    );
    expect(await proposedBy(proposer)).toBe(1);
  });

  it("refuses suspended, deleted and comment-restricted accounts and writes nothing", async () => {
    const suspended = await user();
    await setStatus(suspended, "suspended");
    const deleted = await user();
    await setStatus(deleted, "deleted");
    const restricted = await user();
    await setup.query(
      "UPDATE community.public_users SET reporting_comments_restricted=TRUE WHERE id=$1",
      [restricted],
    );
    expect(await outcome(propose(suspended))).toBe("not_found");
    expect(await outcome(propose(deleted))).toBe("not_found");
    expect(await outcome(propose(opaque("user")))).toBe("not_found");
    expect(await outcome(propose(restricted))).toBe(
      "thread_proposal_restricted",
    );
    for (const account of [suspended, deleted, restricted]) {
      expect(await proposedBy(account)).toBe(0);
      expect(
        await countOf(
          "SELECT count(*) AS total FROM community.author_command_receipts WHERE actor_id=$1",
          [account],
        ),
      ).toBe(0);
    }
    // The database guard refuses the same write on its own.
    await expect(
      app.query(
        "INSERT INTO community.threads(id,title,created_by,proposer_id) VALUES($1,'合成话题','user',$2)",
        [opaque("thread"), restricted],
      ),
    ).rejects.toMatchObject({
      code: "23514",
      constraint: "report_thread_proposal_restricted",
    });
    expect(await proposedBy(restricted)).toBe(0);
    // Lifting the restriction admits the account again.
    await setup.query(
      "UPDATE community.public_users SET reporting_comments_restricted=FALSE WHERE id=$1",
      [restricted],
    );
    expect(await outcome(propose(restricted))).toBe("resolved");
  });

  it("takes posts like any Thread: a new Work joins it through thread_works", async () => {
    const proposer = await user();
    const poster = await user("合成作者");
    const thread = await propose(proposer);
    const work = await post(poster, thread.id);
    expect(
      (
        await setup.query(
          "SELECT thread_id FROM community.thread_works WHERE work_id=$1",
          [work],
        )
      ).rows,
    ).toEqual([{ thread_id: thread.id }]);
    const posts = workPageSchema.parse(
      await threads().listThreadPosts(thread.id, null, postsQuery),
    );
    expect(posts.items.map(({ id }) => id)).toEqual([work]);
    expect((await threads().readThread(thread.id, null)).postCount).toBe(1);
  });
});

describe("withdrawing a member's Thread", () => {
  it("leaves every read on an operator hide and comes back on hidden:false", async () => {
    const proposer = await user();
    const thread = await propose(proposer);
    await hide(thread.id, true);
    expect(
      (await threads().listThreads(null, everything)).items.map(({ id }) => id),
    ).not.toContain(thread.id);
    expect(await outcome(threads().readThread(thread.id, proposer))).toBe(
      "not_found",
    );
    expect(await operatorRow(thread.id)).toMatchObject({
      hidden: true,
      proposer: { id: proposer },
    });
    await hide(thread.id, false);
    expect((await threads().readThread(thread.id, null)).id).toBe(thread.id);
  });

  it("keeps a report decision's hide: an operator hidden:false is a conflict until the case reverses it", async () => {
    const proposer = await user();
    const reporter = await user("合成举报人");
    const thread = await propose(proposer);
    const report = await reporting().create(reporter, {
      kind: "standard",
      target: { type: "thread", id: thread.id },
      reason: "other",
      requestId: randomUUID(),
    });
    const decided = await reporting().decide(report.id, {
      expectedVersion: report.version,
      action: "hide",
      reason: "合成处置理由",
    });
    expect(decided.affectedUserId).toBe(proposer);
    expect((await stored(thread.id))!.hidden_at).not.toBeNull();
    expect(await outcome(hide(thread.id, false))).toBe("conflict");
    expect((await stored(thread.id))!.hidden_at).not.toBeNull();
    expect(await outcome(threads().readThread(thread.id, null))).toBe(
      "not_found",
    );
  });

  it("keeps the Thread, its text and others' posts after the proposer deletes the account", async () => {
    const proposer = await user();
    const poster = await user("合成作者");
    const thread = await propose(proposer);
    const work = await post(poster, thread.id);
    await setStatus(proposer, "deleted");
    const read = await threads().readThread(thread.id, null);
    expect(read).toMatchObject({
      id: thread.id,
      title: thread.title,
      description: thread.description,
      postCount: 1,
    });
    expect(
      (await threads().listThreadPosts(thread.id, null, postsQuery)).items.map(
        ({ id }) => id,
      ),
    ).toEqual([work]);
    expect(await operatorRow(thread.id)).toMatchObject({
      proposer: { id: proposer, displayName: "已注销用户", status: "deleted" },
    });
    expect((await stored(thread.id))!.proposer_id).toBe(proposer);
  });

  it("keeps the Thread and others' posts public while the proposer is suspended", async () => {
    // The comment rule of 2026-09-11 section 5: a suspension hides nothing
    // the account already started.
    const proposer = await user();
    const poster = await user("合成作者");
    const thread = await propose(proposer);
    const work = await post(poster, thread.id);
    await setStatus(proposer, "suspended");
    expect(await threads().readThread(thread.id, null)).toMatchObject({
      id: thread.id,
      title: thread.title,
      description: thread.description,
      status: "open",
      postCount: 1,
    });
    expect(await publicIds()).toContain(thread.id);
    expect(
      (await threads().listThreadPosts(thread.id, null, postsQuery)).items.map(
        ({ id }) => id,
      ),
    ).toEqual([work]);
    expect(await operatorRow(thread.id)).toMatchObject({
      hidden: false,
      proposer: { id: proposer, status: "suspended" },
    });
  });
});

describe("an operator editing a member's Thread", () => {
  it("applies title, description, tags and position as on an operator Thread, and public reads follow", async () => {
    const proposer = await user();
    const untouched = await propose(proposer);
    const thread = await propose(proposer);
    const change = {
      title: "运营改定的话题",
      description: "合成说明：运营方补充的范围。",
      tags: ["访碑", "拓片"],
      position: -1,
    };
    expect(operatorThreadSchema.parse(await edit(thread.id, change))).toEqual(
      expect.objectContaining({
        ...change,
        id: thread.id,
        status: "open",
        hidden: false,
        createdBy: "user",
        proposer: expect.objectContaining({ id: proposer, status: "active" }),
      }),
    );
    expect(await stored(thread.id)).toMatchObject({
      ...change,
      created_by: "user",
      proposer_id: proposer,
    });
    expect(await threads().readThread(thread.id, null)).toMatchObject({
      id: thread.id,
      title: change.title,
      description: change.description,
      tags: change.tags,
      status: "open",
    });
    // Position orders Threads of equal heat and activity; neither has a post.
    const ids = await publicIds();
    expect(ids).toContain(untouched.id);
    expect(ids.indexOf(thread.id)).toBeGreaterThanOrEqual(0);
    expect(ids.indexOf(thread.id)).toBeLessThan(ids.indexOf(untouched.id));
  });

  it("keeps a closed member's Thread and its posts readable and refuses a new post", async () => {
    const proposer = await user();
    const poster = await user("合成作者");
    const thread = await propose(proposer);
    const work = await post(poster, thread.id);
    expect(
      operatorThreadSchema.parse(await edit(thread.id, { status: "closed" })),
    ).toMatchObject({
      status: "closed",
      hidden: false,
      proposer: { id: proposer },
    });
    expect(await threads().readThread(thread.id, null)).toMatchObject({
      id: thread.id,
      status: "closed",
      postCount: 1,
    });
    expect(await publicIds()).toContain(thread.id);
    // The submission's commit-time Thread check refuses it; no Work is made.
    expect(await outcome(post(poster, thread.id))).toBe("thread_unavailable");
    expect(
      await countOf(
        "SELECT count(*) AS total FROM community.works WHERE author_id=$1",
        [poster],
      ),
    ).toBe(1);
    expect(
      (await threads().listThreadPosts(thread.id, null, postsQuery)).items.map(
        ({ id }) => id,
      ),
    ).toEqual([work]);
  });
});

describe("operator reads of member Threads", () => {
  it("partitions the list by origin and narrows it to one proposer", async () => {
    const proposer = await user();
    const other = await user();
    const mine = [await propose(proposer), await propose(proposer)];
    await hide(mine[1]!.id, true);
    await propose(other);
    const operatorOwn = await operatorThread();
    const page = async (
      query: Partial<
        Parameters<PostgresThreadAdapter["operatorListThreads"]>[0]
      >,
    ) =>
      operatorThreadPageSchema.parse(
        await threads().operatorListThreads({ ...operatorAll, ...query }),
      );
    const all = await page({});
    const users = await page({ origin: "user" });
    const operators = await page({ origin: "operator" });
    expect(users.total + operators.total).toBe(all.total);
    expect(users.total).toBe(
      await countOf(
        "SELECT count(*) AS total FROM community.threads WHERE created_by='user'",
      ),
    );
    expect(users.items.every((item) => item.proposer !== undefined)).toBe(true);
    expect(users.items.every((item) => item.createdBy === "user")).toBe(true);
    expect(operators.items.every((item) => item.proposer === undefined)).toBe(
      true,
    );
    expect(operators.items.map(({ id }) => id)).toContain(operatorOwn);
    const narrowed = await page({ proposerId: proposer });
    expect(narrowed.total).toBe(2);
    expect(narrowed.items.map(({ id }) => id).sort()).toEqual(
      mine.map(({ id }) => id).sort(),
    );
    expect(
      (await page({ proposerId: proposer, includeHidden: false })).items.map(
        ({ id }) => id,
      ),
    ).toEqual([mine[0]!.id]);
    expect(
      (await page({ proposerId: proposer, origin: "operator" })).total,
    ).toBe(0);
  });
});

describe("the proposer column, its guard and the App role's grants", () => {
  it("lets the App role insert a labelled user row and never rewrite the proposer", async () => {
    const proposer = await user();
    const other = await user();
    const id = opaque("thread");
    await app.query(
      "INSERT INTO community.threads(id,title,created_by,proposer_id) VALUES($1,'合成话题','user',$2)",
      [id, proposer],
    );
    await expect(
      app.query("UPDATE community.threads SET proposer_id=$2 WHERE id=$1", [
        id,
        other,
      ]),
    ).rejects.toMatchObject({ code: "42501" });
    // proposer_id is set exactly on user rows.
    await expect(
      app.query(
        "INSERT INTO community.threads(id,title,created_by) VALUES($1,'合成话题','user')",
        [opaque("thread")],
      ),
    ).rejects.toMatchObject({
      code: "23514",
      constraint: "threads_proposer_labelled",
    });
    await expect(
      app.query(
        "INSERT INTO community.threads(id,title,created_by,proposer_id) VALUES($1,'合成话题','owner',$2)",
        [opaque("thread"), proposer],
      ),
    ).rejects.toMatchObject({
      code: "23514",
      constraint: "threads_proposer_labelled",
    });
    // An operator Thread needs no proposer, and the guard leaves it alone.
    await app.query(
      "INSERT INTO community.threads(id,title,created_by) VALUES($1,'合成运营话题','ai-admin')",
      [opaque("thread")],
    );
    expect((await stored(id))!.proposer_id).toBe(proposer);
  });

  it("keeps the grants as they were, also when grant-runtime.sql is applied again", async () => {
    const acl = async () =>
      (
        await setup.query<{ name: string; acl: string | null }>(
          `SELECT '' AS name, relacl::text AS acl FROM pg_class WHERE oid='community.threads'::regclass
           UNION ALL
           SELECT attname::text, attacl::text FROM pg_attribute
             WHERE attrelid='community.threads'::regclass AND attacl IS NOT NULL
           ORDER BY 1`,
        )
      ).rows;
    const can = async () =>
      (
        await setup.query<{
          insert: boolean;
          update: boolean;
          remove: boolean;
        }>(
          `SELECT has_column_privilege($1,'community.threads','proposer_id','INSERT') AS insert,
             has_column_privilege($1,'community.threads','proposer_id','UPDATE') AS update,
             has_table_privilege($1,'community.threads','DELETE') AS remove`,
          [appRole],
        )
      ).rows[0];
    // Table-level INSERT covers the column; the column UPDATE list omits it.
    expect(await can()).toEqual({ insert: true, update: false, remove: false });
    const before = await acl();
    await setup.query(await runtimeGrant());
    expect(await acl()).toEqual(before);
    expect(await can()).toEqual({ insert: true, update: false, remove: false });
  });

  it("indexes proposals per proposer and guards inserts in the database", async () => {
    expect(
      (
        await setup.query<{ indexdef: string }>(
          "SELECT indexdef FROM pg_indexes WHERE schemaname='community' AND indexname='threads_proposer_idx'",
        )
      ).rows.map(({ indexdef }) => indexdef),
    ).toEqual([
      "CREATE INDEX threads_proposer_idx ON community.threads USING btree (proposer_id, created_at DESC) WHERE (proposer_id IS NOT NULL)",
    ]);
    expect(
      (
        await setup.query<{ tgname: string }>(
          "SELECT tgname FROM pg_trigger WHERE tgrelid='community.threads'::regclass AND NOT tgisinternal ORDER BY tgname",
        )
      ).rows.map(({ tgname }) => tgname),
    ).toContain("reporting_thread_proposal_write");
  });
});
