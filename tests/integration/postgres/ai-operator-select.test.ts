import { randomUUID } from "node:crypto";
import { fileURLToPath } from "node:url";

import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import {
  PostgresAiOperatorReader,
  PostgresCommunityContentOperatorAdapter,
  PostgresCommunityReportingAdapter,
  runCommunityMigrations,
} from "@moya/community-postgres";
import { aiSelectQuerySchema } from "@moya/contracts/internal/admin-mcp";
import type { AiSelectResult } from "@moya/contracts/internal/admin-mcp";
import { emptyArticleDocument } from "@moya/contracts/schemas";
import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { requireSyntheticTestDatabaseUrl } from "./synthetic-test-database.js";

/**
 * What a selector freezes (admin-mcp-full-control-v1, slice F2): the rows a list filter
 * matches, block by block, with what only the Owner reads and what the op cannot move
 * left out. The blocks here hold three rows.
 */

const endpoint = requireSyntheticTestDatabaseUrl();
const name = `ai_select_${randomUUID().replaceAll("-", "")}_synthetic_test`;
const admin = createPostgresPool(
  parsePostgresConfig({ DATABASE_URL: endpoint }),
);
const url = new URL(endpoint);
url.pathname = `/${name}`;
const pool = createPostgresPool(
  parsePostgresConfig({ DATABASE_URL: url.toString() }),
);
const BLOCK = 3;
const reader = new PostgresAiOperatorReader(pool, undefined, BLOCK);
const reports = new PostgresCommunityReportingAdapter(pool);
const works = new PostgresCommunityContentOperatorAdapter(pool);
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
}, 60_000);
afterAll(async () => {
  await pool.end();
  if (created) await admin.query(`DROP DATABASE "${name}"`);
  await admin.end();
});

const opaque = (prefix: string) =>
  `${prefix}-${randomUUID().replaceAll("-", "")}`;

/** As the route reads it: every value a string, checked by the contract. */
const select = async (
  query: Record<string, string>,
): Promise<AiSelectResult> => {
  const answer = await reader.select(aiSelectQuerySchema.parse(query));
  if (answer === "timed_out") throw new Error("timed out");
  return answer;
};
/** Every block to the end, and how many rows each held. */
const selectAll = async (
  query: Record<string, string>,
  between: () => Promise<void> = () => Promise.resolve(),
) => {
  const ids: string[] = [];
  const blocks: number[] = [];
  let after: string | undefined;
  do {
    const answer = await select({
      ...query,
      ...(after === undefined ? {} : { after }),
    });
    ids.push(...answer.items.map(({ id }) => id));
    blocks.push(answer.items.length);
    after = answer.next ?? undefined;
    if (after !== undefined) await between();
  } while (after !== undefined);
  return { ids, blocks };
};

const user = async (status = "active") => {
  const id = opaque("user");
  await pool.query(
    "INSERT INTO community.public_users(id,handle,display_name,status) VALUES($1,$2,'Synthetic',$3)",
    [id, `select-${id.slice(-20)}`, status],
  );
  return id;
};
const work = async (author: string, visibility = "public") => {
  const id = opaque("work");
  await pool.query(
    "INSERT INTO community.works(id,author_id,title,text,first_published_at) VALUES($1,$2,'Synthetic work','Synthetic text',CURRENT_TIMESTAMP)",
    [id, author],
  );
  if (visibility !== "public")
    await pool.query("UPDATE community.works SET visibility=$2 WHERE id=$1", [
      id,
      visibility,
    ]);
  return id;
};
const comment = async (
  author: string,
  {
    on = "catalog-synthetic",
    type = "catalog",
    state = "visible",
    at = "now",
    text = "Synthetic comment",
  } = {},
) => {
  const id = opaque("comment");
  await pool.query(
    "INSERT INTO community.catalog_comments(id,catalog_id,target_type,author_id,text,moderation,created_at) VALUES($1,$2,$3,$4,$5,$6,$7::timestamptz)",
    [id, on, type, author, text, state, at],
  );
  return id;
};
const thread = async () => {
  const id = opaque("thread");
  await pool.query(
    "INSERT INTO community.threads(id,title,created_by) VALUES($1,'Synthetic thread','owner')",
    [id],
  );
  return id;
};
const answer = async (
  author: string,
  on: string,
  text = "Synthetic answer",
) => {
  const id = opaque("comment");
  await pool.query(
    "INSERT INTO community.thread_answers(id,thread_id,author_id,text,moderation) VALUES($1,$2,$3,$4,'visible')",
    [id, on, author, text],
  );
  return id;
};
const answerReply = async (
  author: string,
  root: string,
  text = "Synthetic reply",
) => {
  const id = opaque("comment");
  await pool.query(
    "INSERT INTO community.thread_answer_replies(id,root_comment_id,author_id,text,moderation) VALUES($1,$2,$3,$4,'visible')",
    [id, root, author, text],
  );
  return id;
};
const job = async (
  subject: string,
  { kind = "publish_media", state = "failed", payload = null as unknown } = {},
) => {
  const id = opaque("publishing-job");
  await pool.query(
    "INSERT INTO community.publishing_jobs(id,kind,subject_id,state,payload,run_after) VALUES($1,$2,$3,$4,$5::jsonb,CURRENT_TIMESTAMP)",
    [
      id,
      kind,
      subject,
      state,
      payload === null ? null : JSON.stringify(payload),
    ],
  );
  return id;
};
const article = async (
  owner: string,
  state: "published" | "hidden" | "pending",
) => {
  const id = opaque("article");
  const document = JSON.stringify(emptyArticleDocument());
  await pool.query(
    "INSERT INTO community.article_documents(id,owner_id,version,title,document,fingerprint,created_at,updated_at) VALUES($1,$2,1,'Synthetic Article',$3::jsonb,$4,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
    [id, owner, document, "a".repeat(64)],
  );
  await pool.query(
    "INSERT INTO community.article_revisions(article_id,version,owner_id,title,document,fingerprint,submitted_policy,submitted_by_source,created_at) VALUES($1,1,$2,'Synthetic Article',$3::jsonb,$4,'PRE_MODERATION','human',CURRENT_TIMESTAMP)",
    [id, owner, document, "a".repeat(64)],
  );
  await pool.query(
    "UPDATE community.article_documents SET version=2,status='pending',pending_version=1,updated_at=CURRENT_TIMESTAMP WHERE id=$1",
    [id],
  );
  if (state !== "pending")
    await pool.query(
      "UPDATE community.article_documents SET version=3,status='draft',published_version=1,pending_version=NULL,first_published_at=CURRENT_TIMESTAMP,published_at=CURRENT_TIMESTAMP WHERE id=$1",
      [id],
    );
  if (state === "hidden")
    await works.moderateArticle(id, "owner", {
      requestId: randomUUID(),
      expectedVersion: 3,
      state: "hidden",
      reason: "Synthetic hide",
    });
  return id;
};
const reportAndDecide = async (
  target: { type: "work" | "user"; id: string },
  action: "hide" | "suspend",
) => {
  const { id } = await reports.create(await user(), {
    kind: "standard",
    target,
    reason: "other",
    description: "Synthetic report",
    requestId: randomUUID(),
  });
  await reports.decide("owner", id, {
    expectedVersion: (await reports.operatorRead(id)).version,
    action,
    reason: "Synthetic decision",
  });
};

describe("a selector's blocks", () => {
  it("go on in one order without a gap or a repeat, rows of one instant included", async () => {
    const author = await user();
    const at = "2026-05-01T00:00:00.123456Z";
    const seeded = [
      ...(await Promise.all(
        [1, 2, 3, 4, 5].map(() => comment(author, { at })),
      )),
      await comment(author, { at: "2026-05-02T00:00:00Z" }),
      await comment(author, { at: "2026-04-30T00:00:00Z" }),
    ];
    // One that arrives between two blocks joins at the end or not at all.
    let late: string | undefined;
    const { ids, blocks } = await selectAll(
      { source: "comments", authorId: author },
      async () => {
        late ??= await comment(author, { at: "2026-05-03T00:00:00Z" });
      },
    );
    expect(blocks).toEqual([3, 3, 2]);
    expect(new Set(ids).size).toBe(ids.length);
    expect(ids[0]).toBe(seeded[6]);
    expect(ids.at(-1)).toBe(late);
    expect([...ids].sort()).toEqual([...seeded, late!].sort());
    // A last block that is exactly full names no next one.
    const six = await user();
    for (let index = 0; index < 6; index += 1) await work(six);
    expect(
      (await selectAll({ source: "works", authorId: six })).blocks,
    ).toEqual([3, 3]);
  });

  it("refuse a cursor nobody issued", async () => {
    const forged = `k1:${Buffer.from(JSON.stringify({ at: "yesterday", id: "x" })).toString("base64url")}`;
    for (const after of [forged, "k1:e30", "k1:AAAA"])
      await expect(select({ source: "comments", after })).rejects.toMatchObject(
        {
          name: "CommunityInputError",
        },
      );
  });

  it("hold what the list filter of the source matches, and what a write compares", async () => {
    const author = await user();
    const found = await comment(author, { text: "Synthetic needle 100%_x" });
    await comment(author, { text: "Synthetic needle 100 x" });
    expect(
      (await select({ source: "comments", authorId: author, search: "100%_x" }))
        .items,
    ).toEqual([
      {
        id: found,
        stamp: "c0.0",
        state: "visible",
        kind: "comment",
        affected: 1,
      },
    ]);
    const id = await work(author);
    const [row] = (await select({ source: "works", workId: id })).items;
    expect(row).toMatchObject({
      id,
      state: "visible",
      version: expect.any(Number) as number,
    });
    expect(row!.stamp).toBe(`w${row!.version}`);
  });
});

describe("what a selector leaves out", () => {
  it("is what only the Owner reads: a self-only work, a comment under it and its jobs", async () => {
    const author = await user();
    const open = await work(author);
    const closed = await work(author, "self");
    const shown = await comment(author, { on: open, type: "work" });
    await comment(author, { on: closed, type: "work" });
    const run = await job(open, { kind: "purge_trashed_work" });
    const withheld = await job(closed, { kind: "purge_trashed_work" });
    const idsOf = async (query: Record<string, string>) => {
      const answer = await select(query);
      expect(answer.excluded).toEqual(["self_only"]);
      return answer.items.map(({ id }) => id);
    };
    expect(await idsOf({ source: "works", authorId: author })).toEqual([open]);
    expect(await idsOf({ source: "comments", authorId: author })).toEqual([
      shown,
    ]);
    expect(await idsOf({ source: "jobs", id: run })).toEqual([run]);
    expect(await idsOf({ source: "jobs", id: withheld })).toEqual([]);
  });

  it("is a row its op would refuse, by the state each op needs", async () => {
    const author = await user();
    const rows = {
      visible: await comment(author),
      hidden: await comment(author, { state: "hidden" }),
      pending: await comment(author, { state: "pending" }),
      erased: await comment(author),
      removed: await comment(author),
    };
    await pool.query(
      "UPDATE community.catalog_comments SET text='Deleted',body_deleted_at=CURRENT_TIMESTAMP WHERE id=$1",
      [rows.erased],
    );
    await pool.query(
      "UPDATE community.catalog_comments SET thread_removed_at=CURRENT_TIMESTAMP WHERE id=$1",
      [rows.removed],
    );
    const reply = opaque("comment");
    await pool.query(
      "INSERT INTO community.catalog_comment_replies(id,root_comment_id,author_id,text,moderation) VALUES($1,$2,$3,'Reply','visible')",
      [reply, rows.visible, author],
    );
    const named = async (movable: string) =>
      (
        await selectAll({ source: "comments", authorId: author, movable })
      ).ids.sort();
    expect(await named("visible")).toEqual([rows.visible, reply].sort());
    expect(await named("hidden")).toEqual([rows.hidden]);
    expect(await named("pending")).toEqual([rows.pending]);
    expect(await named("body_present")).toEqual(
      [rows.visible, rows.hidden, rows.pending, reply].sort(),
    );
    expect(await named("thread_present")).toEqual(
      [rows.visible, rows.hidden, rows.pending, rows.erased].sort(),
    );
  });

  it("is a row a report's decision holds, from every restore, and not one staff alone hid", async () => {
    const author = await user();
    const [mine, held] = [await work(author), await work(author)];
    const command = async (id: string) =>
      works.moderateWork(id, "owner", {
        requestId: randomUUID(),
        expectedVersion: (
          await pool.query("SELECT version FROM community.works WHERE id=$1", [
            id,
          ])
        ).rows[0].version as number,
        state: "hidden",
        reason: "Synthetic hide",
      });
    await command(mine);
    await reportAndDecide({ type: "work", id: held }, "hide");
    expect(
      (
        await select({
          source: "works",
          authorId: author,
          movable: "not_visible",
        })
      ).items.map(({ id }) => id),
    ).toEqual([mine]);
    expect(
      (
        await select({
          source: "works",
          authorId: author,
          movable: "not_removed",
        })
      ).items
        .map(({ id }) => id)
        .sort(),
    ).toEqual([mine, held].sort());

    const suspended = await user();
    await reportAndDecide({ type: "user", id: suspended }, "suspend");
    expect(
      (
        await select({
          source: "users",
          userId: suspended,
          movable: "suspended",
        })
      ).items,
    ).toEqual([]);
    expect(
      (await select({ source: "users", userId: suspended })).items,
    ).toMatchObject([{ state: "suspended" }]);
    expect(
      (await select({ source: "users", userId: author, movable: "active" }))
        .items,
    ).toMatchObject([{ id: author }]);
  });

  it("is a job no operator retries, and an Article in another state", async () => {
    const item = opaque("media-item");
    const failed = await job(item);
    const queued = await job(item, { state: "queued" });
    const abandoned = await job(item, { state: "abandoned" });
    const block = await job(item, {
      kind: "catalog_render",
      payload: { variant: "blocks" },
    }).catch(() => undefined);
    const jobsOf = async (movable: string) =>
      (
        await selectAll({ source: "jobs", subjectId: item, movable })
      ).ids.sort();
    expect(await jobsOf("retryable")).toEqual([failed, abandoned].sort());
    expect(await jobsOf("abandonable")).toEqual([failed, queued].sort());
    expect(
      block === undefined || !(await jobsOf("retryable")).includes(block),
    ).toBe(true);

    const owner = await user();
    const [shown, hidden] = [
      await article(owner, "published"),
      await article(owner, "hidden"),
    ];
    await article(owner, "pending");
    const articlesOf = async (movable: string) =>
      (await select({ source: "articles", ownerId: owner, movable })).items;
    expect(await articlesOf("published")).toMatchObject([
      { id: shown, state: "published", version: 3, stamp: "a3" },
    ]);
    expect(await articlesOf("hidden")).toMatchObject([
      { id: hidden, state: "hidden", version: 4 },
    ]);
  });
});

describe("what a hide and a restore take of a work", () => {
  it("never lowers a removal to a hide, and leaves an Article using a self-only work's item to the Owner", async () => {
    const author = await user();
    const [open, hidden, removed] = [
      await work(author),
      await work(author),
      await work(author),
    ];
    await pool.query(
      "UPDATE community.works SET operator_state=CASE id WHEN $1 THEN 'hidden' ELSE 'removed' END WHERE id=ANY($2::text[])",
      [hidden, [hidden, removed]],
    );
    const of = async (movable: string) =>
      (
        await selectAll({ source: "works", authorId: author, movable })
      ).ids.sort();
    expect(await of("visible")).toEqual([open]);
    expect(await of("not_removed")).toEqual([open, hidden].sort());
    expect(await of("not_visible")).toEqual([hidden, removed].sort());

    const item = opaque("media-item");
    await pool.query(
      "INSERT INTO community.media_items(id,owner_id,kind,quality_mode,source,state,declared_total_bytes) VALUES($1,$2,'static','standard','upload','awaiting_upload',1000)",
      [item, author],
    );
    const own = await work(author);
    const revision = opaque("work-revision");
    await pool.query(
      "INSERT INTO community.work_revisions(id,work_id,author_id,sequence,origin,title,body,authorship_kind,requested_visibility,content_sha256,disposition,submitted_at) VALUES($1,$2,$3,50,'submission','Synthetic','Synthetic','original','public',$4,'approved',CURRENT_TIMESTAMP)",
      [revision, own, author, "c".repeat(64)],
    );
    await pool.query(
      "INSERT INTO community.work_revision_items(revision_id,item_id,position,edit) VALUES($1,$2,1,'{}'::jsonb)",
      [revision, item],
    );
    await pool.query(
      "UPDATE community.works SET visibility='self' WHERE id=$1",
      [own],
    );
    // Public, and its author's next candidate uses that item.
    const id = await article(author, "published");
    const document = JSON.stringify({
      ...emptyArticleDocument(),
      references: { used: { type: "managed", itemId: item } },
    });
    await pool.query(
      "INSERT INTO community.article_revisions(article_id,version,owner_id,title,document,fingerprint,submitted_policy,submitted_by_source,created_at) VALUES($1,3,$2,'Synthetic Article',$3::jsonb,$4,'PRE_MODERATION','human',CURRENT_TIMESTAMP)",
      [id, author, document, "e".repeat(64)],
    );
    const articles = async () =>
      (
        await select({
          source: "articles",
          ownerId: author,
          movable: "published",
        })
      ).items.map((row) => row.id);
    expect(await articles()).toEqual([id]);
    await pool.query(
      "UPDATE community.article_documents SET version=4,status='pending',pending_version=3 WHERE id=$1",
      [id],
    );
    expect(await articles()).toEqual([]);
    expect((await select({ source: "articles", ids: id })).items).toEqual([
      { id, stamp: "withheld", withheld: "self_only" },
    ]);
  });
});

describe("by ids, with what the op needs", () => {
  it("marks a row past it, and still names a withheld one by why alone", async () => {
    const author = await user();
    const [open, hidden, closed] = [
      await work(author),
      await work(author),
      await work(author, "self"),
    ];
    await pool.query(
      "UPDATE community.works SET operator_state='hidden' WHERE id=$1",
      [hidden],
    );
    const { items } = await select({
      source: "works",
      ids: [open, hidden, closed].join(","),
      movable: "visible",
    });
    const byId = new Map(items.map((item) => [item.id, item]));
    expect(byId.get(open)!.immovable).toBeUndefined();
    expect(byId.get(hidden)).toMatchObject({
      state: "hidden",
      immovable: true,
    });
    expect(byId.get(closed)).toEqual({
      id: closed,
      stamp: "withheld",
      withheld: "self_only",
    });
  });

  it("stamps an Article, and one never submitted is not there", async () => {
    const owner = await user();
    const id = await article(owner, "published");
    const draft = opaque("article");
    await pool.query(
      "INSERT INTO community.article_documents(id,owner_id,version,title,document,fingerprint,created_at,updated_at) VALUES($1,$2,1,'Private',$3::jsonb,$4,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
      [draft, owner, JSON.stringify(emptyArticleDocument()), "b".repeat(64)],
    );
    const answered = await select({
      source: "articles",
      ids: `${id},${draft}`,
    });
    expect(answered.items).toEqual([
      { id, stamp: "a3", version: 3, state: "published" },
    ]);
    expect(answered.excluded).toEqual(["self_only", "private_draft"]);
  });
});

describe("an answer to a Thread", () => {
  it("is found by its words, resolved by its id, and frozen for a run", async () => {
    const author = await user();
    const on = await thread();
    const word = `needle${randomUUID().replaceAll("-", "")}`;
    const root = await answer(author, on, `An answer with ${word}`);
    const reply = await answerReply(author, root, `A reply with ${word}`);
    const found = await reader.find({
      text: word,
      source: "comments",
      limit: 26,
    });
    expect(found.sources).toEqual({ comments: "ok" });
    const byId = new Map(found.items.map((item) => [item.id, item]));
    expect([...byId.keys()].sort()).toEqual([root, reply].sort());
    expect(byId.get(root)).toMatchObject({
      type: "comment",
      state: "visible",
      disambiguators: {
        kind: "comment",
        targetType: "thread",
        targetId: on,
        authorId: author,
      },
      match: {
        field: "text",
        kind: "raw",
        snippet: expect.stringContaining(word) as string,
      },
    });
    expect(byId.get(reply)).toMatchObject({
      disambiguators: {
        kind: "reply",
        targetType: "thread",
        targetId: on,
        rootId: root,
      },
    });
    for (const id of [root, reply])
      expect((await reader.find({ type: "comment", id })).items).toMatchObject([
        { id, match: { kind: "identity" } },
      ]);

    const named = await select({ source: "comments", ids: `${root},${reply}` });
    expect(new Map(named.items.map((item) => [item.id, item]))).toEqual(
      new Map([
        [
          root,
          {
            id: root,
            stamp: "c0.0",
            state: "visible",
            kind: "comment",
            affected: 2,
          },
        ],
        [reply, { id: reply, stamp: "r0", state: "visible", kind: "reply" }],
      ]),
    );
    expect(
      (
        await selectAll({
          source: "comments",
          authorId: author,
          movable: "visible",
        })
      ).ids.sort(),
    ).toEqual([root, reply].sort());
    await pool.query(
      "UPDATE community.thread_answers SET moderation='hidden' WHERE id=$1",
      [root],
    );
    expect(
      (await select({ source: "comments", ids: root })).items,
    ).toMatchObject([{ stamp: "c1.0", state: "hidden" }]);
  });
});
