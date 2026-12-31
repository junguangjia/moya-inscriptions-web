/**
 * admin-mcp-full-control-v1, slice F2, over real JSON-RPC with the official client, the
 * real Admin and the real Backend: a run drawn from a list's own filter, its undo, and
 * the two deletions no op takes back. What it holds to: no id comes from the caller, the
 * count is what will run, a page is never taken for a filter, a deletion runs only as it
 * was previewed, and past the Owner's threshold nothing runs before the confirmation.
 */
import { randomUUID } from "node:crypto";

import { ADMIN_OP_NAMES } from "@moya/contracts/internal/admin-mcp";
import { sql } from "@payloadcms/db-postgres";
import { createLocalReq } from "payload";
import {
  afterAll,
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";

import { adminOpMeta } from "admin/admin-mcp";
import { saveDraft } from "admin/editorial";

import { syntheticCatalogDraft } from "./admin-mcp-wire.js";
import {
  callTool,
  communitySeeds,
  opaque,
  startRunsHarness,
  type RunsHarness,
} from "./admin-mcp-runs-harness.js";

if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const BLOCK = 40;
const REASON = "Synthetic reason";
let harness: RunsHarness;
let seeds: ReturnType<typeof communitySeeds>;

beforeAll(async () => {
  harness = await startRunsHarness("selector", { selectBlock: BLOCK });
  seeds = communitySeeds(harness);
}, 180_000);
beforeEach(() => harness.stubEnv());
afterEach(() => {
  vi.unstubAllEnvs();
});
afterAll(async () => {
  await harness?.stop();
});

const call = async (
  tool: string,
  args: Json,
  profile: "operate" | "full" = "full",
): Promise<Json> =>
  (await callTool(harness.clients[profile], tool, args)).envelope;
const preview = (args: Json, profile: "operate" | "full" = "full") =>
  call("admin_preview", { requestId: randomUUID(), ...args }, profile);

/** Follows `next` while a selection goes on, as a client does. */
const planned = async (args: Json) => {
  let answer = await preview(args);
  const seen = [answer];
  while (answer.code === "IN_PROGRESS") {
    expect(answer.next.tool).toBe("admin_preview");
    answer = await call("admin_preview", answer.next.args);
    seen.push(answer);
  }
  return { answer, seen };
};
/** Runs a sealed run to its end, each call as the last one's `next` says. */
const executed = async (runId: string, tool = "admin_execute") => {
  const groups: Json = {};
  let answer: Json;
  let calls = 0;
  do {
    answer = await call(tool, { requestId: randomUUID(), runId });
    for (const [name, group] of Object.entries(answer.data ?? {}))
      if (Array.isArray(group))
        groups[name] = [...(groups[name] ?? []), ...group];
    calls += 1;
  } while (
    (answer.code === "IN_PROGRESS" || answer.code === "QUEUED") &&
    calls < 30
  );
  return { answer, groups };
};
const confirm = (runId: string) =>
  harness.cms(sql`
    UPDATE mcp_runs SET state = 'confirmed', confirmed_by = ${harness.owner.id},
      confirmed_at = now(), confirmed_seal_hash = seal_hash
    WHERE run_id = ${runId}::uuid`);
const rows = async (statement: string, values: unknown[]) =>
  (await harness.setup.query(statement, values)).rows as Json[];
const moderationOf = async (author: string) =>
  (
    await rows(
      "SELECT moderation,count(*)::integer AS n FROM community.catalog_comments WHERE author_id=$1 GROUP BY 1 ORDER BY 1",
      [author],
    )
  ).map(({ moderation, n }) => [moderation, n]);
const manyComments = async (count: number) => {
  const author = await seeds.newUser();
  const work = await seeds.newWork(author);
  const ids = await Promise.all(
    Array.from({ length: count }, () => seeds.newComment(work, author)),
  );
  return { author, work, ids };
};
const publicArticle = async (owner: string) => {
  const id = opaque("article");
  const document = JSON.stringify({ version: 1, blocks: [], references: {} });
  await harness.setup.query(
    "INSERT INTO community.article_documents(id,owner_id,version,title,document,fingerprint,created_at,updated_at) VALUES($1,$2,1,'Synthetic Article',$3::jsonb,$4,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
    [id, owner, document, "a".repeat(64)],
  );
  await harness.setup.query(
    "INSERT INTO community.article_revisions(article_id,version,owner_id,title,document,fingerprint,submitted_policy,submitted_by_source,created_at) VALUES($1,1,$2,'Synthetic Article',$3::jsonb,$4,'PRE_MODERATION','human',CURRENT_TIMESTAMP)",
    [id, owner, document, "a".repeat(64)],
  );
  await harness.setup.query(
    "UPDATE community.article_documents SET version=2,published_version=1,first_published_at=CURRENT_TIMESTAMP,published_at=CURRENT_TIMESTAMP WHERE id=$1",
    [id],
  );
  return id;
};

describe("a run drawn from a list's filter", () => {
  it("freezes every matching row block by block, leaves out what it may not touch, and is undone by its inverse", async () => {
    const { author, work, ids } = await manyComments(100);
    await harness.setup.query(
      "UPDATE community.catalog_comments SET moderation='hidden' WHERE id=$1",
      [ids[0]],
    );
    const closed = await seeds.newWork(author);
    await seeds.newComment(closed, author);
    await seeds.makeSelfOnly(closed);

    const { answer, seen } = await planned({
      op: "community.moderate-comment",
      input: { action: "hide", reason: REASON },
      selector: { listOp: "list.comments", filter: { authorId: author } },
    });
    // 99 of the 101: one is hidden already, one stands under a self-only work.
    expect(seen.map(({ data }) => data.count)).toEqual([40, 80, 99]);
    expect(seen.slice(0, -1).map(({ data }) => data.sealed)).toEqual([
      false,
      false,
    ]);
    expect(answer).toMatchObject({
      ok: true,
      state: "previewed",
      data: {
        class: "reversible",
        count: 99,
        conflicts: { count: 0 },
        userNotifications: 99,
        consequences: ["subject_notified"],
        sealed: true,
      },
      meta: { excluded: ["self_only"] },
      next: { tool: "admin_execute" },
    });
    expect(await moderationOf(author)).toEqual([
      ["hidden", 1],
      ["visible", 100],
    ]);

    const hidden = await executed(answer.runId);
    expect(hidden.answer).toMatchObject({ ok: true, state: "succeeded" });
    expect(hidden.groups.applied).toHaveLength(99);
    expect(await moderationOf(author)).toEqual([
      ["hidden", 100],
      ["visible", 1],
    ]);

    // One moves before the undo: a member's report on it is decided, so staff's own
    // restore cannot lift it, and one is back already.
    const [held, back] = [ids[1]!, ids[2]!];
    await harness.setup.query(
      "INSERT INTO community.report_cases(id,reporter_id,target_type,target_id,canonical_path,affected_user_id,snapshot,kind,status) VALUES($1,$2,'comment',$3,'/',$4,'{}'::jsonb,'quick_comment','resolved')",
      [opaque("report"), author, held, author],
    );
    await harness.setup.query(
      "INSERT INTO community.report_decisions(id,case_id,action,reason,operator_label,restriction_key) SELECT $1,id,'hide','Synthetic','owner',$3 FROM community.report_cases WHERE target_id=$2 AND kind='quick_comment'",
      [opaque("report-decision"), held, `comment:${held}`],
    );
    await call("admin_execute", {
      requestId: randomUUID(),
      op: "community.moderate-comment",
      input: { id: back, action: "unhide", reason: REASON },
    });
    const undo = await planned({
      op: "community.moderate-comment",
      input: { action: "unhide", reason: REASON },
      selector: { listOp: "run", runId: answer.runId },
    });
    expect(undo.answer.data).toMatchObject({
      count: 97,
      conflicts: { count: 2 },
    });
    expect(undo.answer.data.conflicts.rows).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ ref: held, code: "STATE_CONFLICT" }),
        expect.objectContaining({ ref: back, code: "STATE_CONFLICT" }),
      ]),
    );
    const restored = await executed(undo.answer.runId);
    expect(restored.groups.applied).toHaveLength(97);
    // Each closed the hide's own case, so none was opened for the restore.
    expect(restored.groups.results[0].closedCases).toHaveLength(1);
    expect(restored.answer.data.moderationCases).toBeUndefined();
    // The one that was hidden before the run stays hidden, and so does the held one.
    expect(await moderationOf(author)).toEqual([
      ["hidden", 2],
      ["visible", 99],
    ]);
    expect(work).toBeDefined();
  });

  it("answers the same call and the same block as what they already froze", async () => {
    const { author } = await manyComments(BLOCK + 1);
    const first = {
      requestId: randomUUID(),
      op: "community.moderate-comment",
      input: { action: "hide", reason: REASON },
      selector: { listOp: "list.comments", filter: { authorId: author } },
    };
    const made = await call("admin_preview", first);
    expect(made).toMatchObject({
      code: "IN_PROGRESS",
      retryable: true,
      done: BLOCK,
    });
    expect(await call("admin_preview", first)).toMatchObject({
      runId: made.runId,
      data: { count: BLOCK },
      meta: { replayed: true },
    });
    expect(
      await call("admin_execute", {
        requestId: randomUUID(),
        previewId: made.runId,
      }),
    ).toMatchObject({ ok: false, code: "IN_PROGRESS" });
    const { args } = made.next;
    expect(args).toEqual({
      requestId: first.requestId,
      previewId: made.runId,
      chunkSeq: 1,
      continuePlanning: true,
    });
    expect(
      await call("admin_preview", {
        ...args,
        continuePlanning: undefined,
        appendTargets: [{ id: opaque("comment") }],
      }),
    ).toMatchObject({
      code: "INPUT_INVALID",
      issues: [{ path: ["appendTargets"], code: "selects_its_own" }],
    });
    const last = await call("admin_preview", args);
    expect(last).toMatchObject({
      ok: true,
      data: { count: BLOCK + 1, sealed: true },
    });
    expect(await call("admin_preview", args)).toMatchObject({
      ok: true,
      data: { count: BLOCK + 1 },
      meta: { replayed: true },
    });
  });

  it("carries a work's and an Article's version, and an account's status, from the list itself", async () => {
    const author = await seeds.newUser();
    const [one, two] = [
      await seeds.newWork(author),
      await seeds.newWork(author),
    ];
    const works = await planned({
      op: "community.moderate-work",
      input: { state: "hidden", reason: REASON },
      selector: { listOp: "list.works", filter: { authorId: author } },
    });
    expect((await executed(works.answer.runId)).groups.applied.sort()).toEqual(
      [one, two].sort(),
    );
    const article = await publicArticle(author);
    const articles = await planned({
      op: "community.moderate-article",
      input: { state: "hidden", reason: REASON },
      selector: { listOp: "list.member_articles", filter: { ownerId: author } },
    });
    expect((await executed(articles.answer.runId)).groups.applied).toEqual([
      article,
    ]);
    const users = await planned({
      op: "community.moderate-user",
      input: { action: "suspend", reason: REASON },
      selector: { listOp: "list.users", filter: { userId: author } },
    });
    expect((await executed(users.answer.runId)).groups.applied).toEqual([
      author,
    ]);
    // Back again, each by undoing its run: one call each, and no case is looked up.
    for (const [run, op, input] of [
      [users, "community.moderate-user", { action: "reinstate" }],
      [articles, "community.moderate-article", { state: "visible" }],
      [works, "community.moderate-work", { state: "visible" }],
    ] as const) {
      const undo = await planned({
        op,
        input: { ...input, reason: REASON },
        selector: { listOp: "run", runId: run.answer.runId },
      });
      const { answer, groups } = await executed(undo.answer.runId);
      expect(answer, JSON.stringify(answer)).toMatchObject({ ok: true });
      expect(groups.applied).toHaveLength(
        op === "community.moderate-work" ? 2 : 1,
      );
    }
    expect(
      await rows(
        "SELECT u.status,(SELECT count(*)::integer FROM community.works w WHERE w.author_id=u.id AND w.operator_state='visible') AS works,(SELECT count(*)::integer FROM community.published_authored_articles a WHERE a.owner_id=u.id) AS articles FROM community.public_users u WHERE u.id=$1",
        [author],
      ),
    ).toEqual([{ status: "active", works: 2, articles: 1 }]);
  });

  it("retries the stopped jobs a list shows, and draws no run from that one", async () => {
    const subject = opaque("media-item");
    const [failed, running] = [
      opaque("publishing-job"),
      opaque("publishing-job"),
    ];
    // Two kinds: an equal job still waiting would rightly stop the retry.
    for (const [id, state, kind] of [
      [failed, "failed", "publish_media"],
      [running, "queued", "withdraw_media"],
    ])
      await harness.setup.query(
        "INSERT INTO community.publishing_jobs(id,kind,subject_id,state,attempts,run_after) VALUES($1,$4,$2,$3,1,CURRENT_TIMESTAMP)",
        [id, subject, state, kind],
      );
    const { answer } = await planned({
      op: "community.retry-publishing-job",
      selector: { listOp: "list.jobs", filter: { subjectId: subject } },
    });
    expect(answer.data).toMatchObject({ count: 1, sample: [{ ref: failed }] });
    await call("admin_execute", {
      requestId: randomUUID(),
      runId: answer.runId,
    });
    expect(
      await rows("SELECT state FROM community.publishing_jobs WHERE id=$1", [
        failed,
      ]),
    ).toEqual([{ state: "queued" }]);
  });

  it("resolves a named range once, shows what it became, and keeps the words of no filter", async () => {
    const { author } = await manyComments(BLOCK + 1);
    await harness.setup.query(
      "UPDATE community.catalog_comments SET created_at=CURRENT_TIMESTAMP-interval '3 days' WHERE author_id=$1",
      [author],
    );
    const made = await preview({
      op: "community.moderate-comment",
      input: { action: "hide", reason: REASON },
      selector: {
        listOp: "list.comments",
        filter: { authorId: author, search: "Comment", range: "last_7_days" },
      },
    });
    const shown = made.data.details.selector;
    expect(shown).toMatchObject({
      listOp: "list.comments",
      filter: {
        authorId: author,
        search: "Comment",
        from: expect.stringMatching(/^\d{4}-/u),
        to: expect.stringMatching(/^\d{4}-/u),
      },
    });
    expect(shown.filter).not.toHaveProperty("range");
    expect(made.untrusted).toContain("/data/details/selector/filter");
    const last = await call("admin_preview", made.next.args);
    expect(last.data).toMatchObject({
      count: BLOCK + 1,
      details: { selector: shown },
    });
    // The row the Owner's page reads holds none of it, and the run drops it at its end.
    const stored = async () =>
      JSON.stringify(
        await harness.cms(sql`
          SELECT preview, selection FROM mcp_runs WHERE run_id = ${made.runId}::uuid`),
      );
    expect(JSON.parse(await stored())[0].preview).not.toHaveProperty("details");
    await call("admin_execute", {
      requestId: randomUUID(),
      op: "run.cancel",
      input: { runId: made.runId },
    });
    expect(await stored()).not.toContain("Comment");
  });

  it("draws Catalogs by the same rows their list shows, at the revision each has now", async () => {
    const saved: Json[] = [];
    const dynasty = `dynasty-${harness.run}`;
    for (let index = 0; index < 3; index += 1)
      saved.push(
        await saveDraft(
          await createLocalReq({ user: harness.owner }, harness.payload),
          {
            idempotencyKey: `${harness.run}:select:${index}`,
            content: {
              ...syntheticCatalogDraft(
                `select-${index}-${harness.run}`,
                `select-source-${index}-${harness.run}`,
              ),
              dynasty: { state: "VALUE", value: dynasty },
            },
          },
        ),
      );
    const filter = { status: "draft", dynasty };
    const listed = await call("admin_read", {
      op: "list.catalogs",
      input: { filter },
    });
    const ids = listed.data.rows.map(({ id }: Json) => id);
    expect(ids).toHaveLength(3);
    // The filter as the list takes it, or as its own keys.
    for (const sent of [filter, { filter }]) {
      const { answer } = await planned({
        op: "catalog.publish",
        selector: { listOp: "list.catalogs", filter: sent },
      });
      expect(answer).toMatchObject({
        ok: true,
        data: { count: 3, class: "reversible" },
      });
      expect(answer.data.sample.map(({ ref }: Json) => ref)).toEqual(ids);
    }
    const { answer } = await planned({
      op: "catalog.publish",
      selector: { listOp: "list.catalogs", filter },
    });
    const published = await executed(answer.runId);
    expect(
      published.groups.applied,
      JSON.stringify(published.answer),
    ).toHaveLength(3);
    // Nothing waits any more, and what is live can be withdrawn by the same filter.
    expect(
      await preview({
        op: "catalog.publish",
        selector: {
          listOp: "list.catalogs",
          filter: { status: "all", dynasty },
        },
      }),
    ).toMatchObject({
      code: "INPUT_INVALID",
      issues: [{ path: ["selector"], code: "matches_nothing" }],
    });
    expect(
      (
        await planned({
          op: "catalog.withdraw",
          selector: {
            listOp: "list.catalogs",
            filter: { status: "all", dynasty },
          },
        })
      ).answer.data.count,
    ).toBe(3);
    // Neither is the other's inverse: a record live before the run would leave with it.
    expect(
      await preview({
        op: "catalog.withdraw",
        selector: { listOp: "run", runId: answer.runId },
      }),
    ).toMatchObject({
      code: "INPUT_INVALID",
      issues: [{ path: ["selector", "runId"], code: "not_for_this_op" }],
    });
    // The list's own default is said, never assumed; and every Catalog is no filter.
    for (const [filter, path, code] of [
      [{ dynasty }, ["selector", "filter", "status"], "required"],
      [{ status: "all" }, ["selector", "filter"], "filter_required"],
    ] as const)
      expect(
        await preview({
          op: "catalog.withdraw",
          selector: { listOp: "list.catalogs", filter },
        }),
      ).toMatchObject({ code: "INPUT_INVALID", issues: [{ path, code }] });
  });
});

describe("an undo", () => {
  const hideWorks = {
    op: "community.moderate-work",
    input: { state: "hidden", reason: REASON },
  };
  const showWorks = {
    op: "community.moderate-work",
    input: { state: "visible", reason: REASON },
  };
  const versionOf = async (id: string) =>
    Number(
      (await rows("SELECT version FROM community.works WHERE id=$1", [id]))[0]!
        .version,
    );
  const setWork = async (id: string, state: string) =>
    expect(
      await call("admin_execute", {
        requestId: randomUUID(),
        op: "community.moderate-work",
        input: {
          id,
          state,
          expectedVersion: await versionOf(id),
          reason: REASON,
        },
      }),
    ).toMatchObject({ ok: true });
  const stateOf = async (ids: readonly string[]) =>
    new Map(
      (
        await rows(
          "SELECT id,operator_state AS state FROM community.works WHERE id=ANY($1::text[])",
          [ids],
        )
      ).map(({ id, state }) => [id, state]),
    );

  it("leaves what was decided again since that run, whatever state it is in now", async () => {
    const author = await seeds.newUser();
    const ids = await Promise.all([1, 2, 3].map(() => seeds.newWork(author)));
    const [plain, removed, again] = ids as [string, string, string];
    const made = await planned({
      ...hideWorks,
      selector: { listOp: "list.works", filter: { authorId: author } },
    });
    expect(made.answer.data.impact).toEqual({ were_visible: 3 });
    await executed(made.answer.runId);
    // Removed since, and one brought back and hidden again: both still hidden from view.
    await setWork(removed, "removed");
    await setWork(again, "visible");
    await setWork(again, "hidden");
    const undo = await planned({
      ...showWorks,
      selector: { listOp: "run", runId: made.answer.runId },
    });
    expect(undo.answer.data.count).toBe(1);
    expect(
      undo.answer.data.conflicts.rows
        .map(({ ref, code }: Json) => [ref, code])
        .sort(),
    ).toEqual([removed, again].map((id) => [id, "STATE_CONFLICT"]).sort());
    await executed(undo.answer.runId);
    expect(await stateOf(ids)).toEqual(
      new Map([
        [plain, "visible"],
        [removed, "removed"],
        [again, "hidden"],
      ]),
    );
  });

  it("leaves a hide a review has upheld on appeal, in an undo and in a filter, and one restore by id still lifts it", async () => {
    const author = await seeds.newUser();
    const [plain, upheld] = [
      await seeds.newWork(author),
      await seeds.newWork(author),
    ];
    const made = await planned({
      ...hideWorks,
      selector: { listOp: "list.works", filter: { authorId: author } },
    });
    await executed(made.answer.runId);
    const { items } = await harness.reporting.decisions(author, 1, 50);
    const decided = items.find(({ target }) => target.id === upheld)!;
    await harness.reporting.appeal(author, decided.decision.id, {
      text: "Synthetic appeal",
      requestId: randomUUID(),
    });
    await harness.reporting.review("owner", decided.caseId, {
      expectedVersion: await seeds.versionOfReport(decided.caseId),
      outcome: "uphold",
      reason: REASON,
    });
    const undo = await planned({
      ...showWorks,
      selector: { listOp: "run", runId: made.answer.runId },
    });
    expect(undo.answer.data).toMatchObject({
      count: 1,
      sample: [{ ref: plain }],
      conflicts: { count: 1, rows: [{ ref: upheld, code: "STATE_CONFLICT" }] },
    });
    const filtered = await planned({
      ...showWorks,
      selector: { listOp: "list.works", filter: { authorId: author } },
    });
    expect(filtered.answer.data).toMatchObject({
      count: 1,
      sample: [{ ref: plain }],
    });
    await setWork(upheld, "visible");
    expect(await stateOf([upheld])).toEqual(new Map([[upheld, "visible"]]));
  });

  it("makes nothing public that was not public before that run", async () => {
    const author = await seeds.newUser();
    const work = await seeds.newWork(author);
    const [waiting, shown] = [
      await seeds.newComment(work, author),
      await seeds.newComment(work, author),
    ];
    await harness.setup.query(
      "UPDATE community.catalog_comments SET moderation='pending' WHERE id=$1",
      [waiting],
    );
    const rejected = await planned({
      op: "community.moderate-comment",
      input: { action: "reject", reason: REASON },
      selector: { listOp: "list.comments", filter: { authorId: author } },
    });
    expect(rejected.answer.data.count).toBe(1);
    await executed(rejected.answer.runId);
    const undo = await planned({
      op: "community.moderate-comment",
      input: { action: "unhide", reason: REASON },
      selector: { listOp: "run", runId: rejected.answer.runId },
    });
    expect(undo.answer.data).toMatchObject({
      count: 0,
      conflicts: { count: 1, rows: [{ ref: waiting, code: "STATE_CONFLICT" }] },
    });
    expect(shown).toBeDefined();
    // A hidden work a run removed was not public either.
    const other = await seeds.newUser();
    const [open, hidden] = [
      await seeds.newWork(other),
      await seeds.newWork(other),
    ];
    await setWork(hidden, "hidden");
    const taken = await planned({
      op: "community.moderate-work",
      input: { state: "removed", reason: REASON },
      selector: { listOp: "list.works", filter: { authorId: other } },
    });
    expect(taken.answer.data.impact).toEqual({
      were_hidden: 1,
      were_visible: 1,
    });
    await executed(taken.answer.runId);
    const back = await planned({
      ...showWorks,
      selector: { listOp: "run", runId: taken.answer.runId },
    });
    expect(back.answer.data).toMatchObject({
      count: 1,
      conflicts: { count: 1, rows: [{ ref: hidden }] },
    });
    await executed(back.answer.runId);
    expect(await stateOf([open, hidden])).toEqual(
      new Map([
        [open, "visible"],
        [hidden, "removed"],
      ]),
    );
  });

  it("covers every target that run changed, one whose media work never settled included, and names an unknown one", async () => {
    const author = await seeds.newUser();
    const ids = await Promise.all(
      [1, 2, 3, 4, 5].map(() => seeds.newWork(author)),
    );
    const made = await planned({
      ...hideWorks,
      selector: { listOp: "list.works", filter: { authorId: author } },
    });
    await executed(made.answer.runId);
    // As the executor lands each: committed and waiting, committed and its job stopped,
    // committed and its answer replayed; then one it cannot know, and one done before.
    for (const [index, state, code, result] of [
      [0, "queued", "QUEUED", { committed: true }],
      [1, "failed", "MEDIA_JOB_FAILED", { committed: true }],
      [2, "already_applied", "OK", { committed: true }],
      [3, "unknown", "OUTCOME_UNKNOWN", {}],
      [4, "already_applied", "OK", {}],
    ] as const)
      await harness.cms(sql`
        UPDATE mcp_run_targets SET state = ${state}, code = ${code},
          result = ${JSON.stringify(result)}::jsonb
        WHERE run_id = ${made.answer.runId}::uuid AND idx = ${index}`);
    const [{ ref_key: unsure }] = (await harness.cms(sql`
      SELECT ref_key FROM mcp_run_targets
      WHERE run_id = ${made.answer.runId}::uuid AND idx = 3`)) as [Json];
    const undo = await planned({
      ...showWorks,
      selector: { listOp: "run", runId: made.answer.runId },
    });
    expect(undo.answer.data).toMatchObject({
      count: 3,
      conflicts: {
        count: 1,
        rows: [{ ref: unsure.slice("work:".length), code: "OUTCOME_UNKNOWN" }],
      },
    });
    expect(ids).toHaveLength(5);
  });

  it("goes on from a run in another way than back: what was hidden is erased", async () => {
    const { author, ids } = await manyComments(2);
    const made = await planned({
      op: "community.moderate-comment",
      input: { action: "hide", reason: REASON },
      selector: { listOp: "list.comments", filter: { authorId: author } },
    });
    await executed(made.answer.runId);
    const erase = await planned({
      op: "community.delete-body",
      input: { reason: REASON },
      selector: { listOp: "run", runId: made.answer.runId },
    });
    expect(erase.answer.data).toMatchObject({
      count: 2,
      class: "irreversible",
    });
    expect(ids).toHaveLength(2);
  });
});

describe("a selector that says the wrong thing", () => {
  const hide = {
    op: "community.moderate-comment",
    input: { action: "hide", reason: REASON },
  };

  it("is refused by name, and no run is written", async () => {
    const { author, ids } = await manyComments(2);
    const mine = { authorId: author };
    const ended = await planned({
      ...hide,
      selector: { listOp: "list.comments", filter: { authorId: author } },
    });
    const cases: readonly [Json, readonly (string | number)[], string][] = [
      [
        { ...hide, selector: { listOp: "list.works", filter: mine } },
        ["selector", "listOp"],
        "not_for_this_op",
      ],
      [
        { ...hide, selector: { listOp: "nothing", filter: mine } },
        ["selector", "listOp"],
        "not_for_this_op",
      ],
      [
        {
          ...hide,
          selector: { listOp: "list.comments", filter: { ...mine, page: 1 } },
        },
        ["selector", "filter", "page"],
        "not_for_a_selector",
      ],
      [
        {
          ...hide,
          selector: {
            listOp: "list.comments",
            filter: { ...mine, pageSize: 5 },
          },
        },
        ["selector", "filter", "pageSize"],
        "not_for_a_selector",
      ],
      [
        { ...hide, selector: { listOp: "list.comments" } },
        ["selector", "filter"],
        "filter_required",
      ],
      [
        { ...hide, selector: { listOp: "list.comments", filter: {} } },
        ["selector", "filter"],
        "filter_required",
      ],
      [
        {
          op: "community.moderate-work",
          input: { state: "hidden", reason: REASON },
          selector: { listOp: "list.works", filter: { search: "" } },
        },
        ["selector", "filter"],
        "filter_required",
      ],
      [
        {
          ...hide,
          selector: {
            listOp: "list.comments",
            filter: { authorId: opaque("user") },
          },
        },
        ["selector"],
        "matches_nothing",
      ],
      [
        {
          ...hide,
          input: { action: "erase", reason: REASON },
          selector: { listOp: "list.comments", filter: mine },
        },
        ["input", "action"],
        "invalid_value",
      ],
      [
        {
          op: "catalog.restore",
          selector: { listOp: "list.catalogs", filter: { status: "draft" } },
        },
        ["selector"],
        "not_for_this_op",
      ],
      [
        { ...hide, selector: { listOp: "run", runId: randomUUID() } },
        ["selector", "runId"],
        "unknown_run",
      ],
      [
        { ...hide, selector: { listOp: "run", runId: ended.answer.runId } },
        ["selector", "runId"],
        "run_not_ended",
      ],
    ];
    for (const [args, path, code] of cases) {
      const requestId = randomUUID();
      const answer = await preview({ ...args, requestId });
      expect(answer, JSON.stringify([args, answer])).toMatchObject({
        ok: false,
        code: "INPUT_INVALID",
      });
      expect(answer.issues[0], JSON.stringify(args)).toMatchObject({
        path,
        code,
      });
      expect(
        await harness.cms(
          sql`SELECT 1 FROM mcp_runs WHERE request_id = ${requestId}`,
        ),
      ).toEqual([]);
    }
    // A run of another record type, and one of another key.
    await executed(ended.answer.runId);
    const other = await preview({
      op: "community.moderate-user",
      input: { action: "suspend", reason: REASON },
      selector: { listOp: "run", runId: ended.answer.runId },
    });
    expect(other).toMatchObject({
      issues: [{ path: ["selector", "runId"], code: "not_for_this_op" }],
    });
    const operate = await preview(
      {
        ...hide,
        input: { action: "unhide", reason: REASON },
        selector: { listOp: "run", runId: ended.answer.runId },
      },
      "operate",
    );
    expect(operate).toMatchObject({
      issues: [{ path: ["selector", "runId"], code: "unknown_run" }],
    });
    expect(ids).toHaveLength(2);
  });
});

describe("a deletion no op takes back", () => {
  const erase = { op: "community.delete-body", input: { reason: REASON } };
  const bodies = async (ids: readonly string[]) =>
    rows(
      "SELECT id,text,body_deleted_at IS NOT NULL AS gone FROM community.discussion_roots WHERE id=ANY($1::text[]) ORDER BY id",
      [ids],
    );

  it("has a test here for every one the community holds", () => {
    expect(
      ADMIN_OP_NAMES.filter(
        (op) =>
          op.startsWith("community.") &&
          adminOpMeta[op].klass === "irreversible" &&
          adminOpMeta[op].run !== undefined,
      ).sort(),
    ).toEqual(["community.delete-body", "community.remove-thread"]);
  });

  it("runs as previewed: it names the loss, leaves out what is gone or withheld, and tells the author once", async () => {
    const { author, ids } = await manyComments(3);
    const closed = await seeds.newWork(author);
    const withheld = await seeds.newComment(closed, author);
    await seeds.makeSelfOnly(closed);
    const [first, second, gone] = ids as [string, string, string];
    await harness.setup.query(
      "UPDATE community.catalog_comments SET text='Deleted',body_deleted_at=CURRENT_TIMESTAMP WHERE id=$1",
      [gone],
    );
    // Neither execute tool runs it on its own, and a key without the tool plans none.
    expect(
      await call("admin_execute", {
        requestId: randomUUID(),
        op: erase.op,
        input: { id: first, reason: REASON },
      }),
    ).toMatchObject({ code: "USE_EXECUTE_IRREVERSIBLE" });
    expect(
      await preview({ ...erase, targets: [{ id: first }] }, "operate"),
    ).toMatchObject({
      code: "NOT_AVAILABLE",
      data: { unavailable: "tool_not_listed" },
    });

    const made = await preview({
      ...erase,
      targets: [first, second, gone, withheld].map((id) => ({ id })),
    });
    expect(made).toMatchObject({
      ok: true,
      data: {
        class: "irreversible",
        count: 2,
        conflicts: {
          count: 2,
          rows: [
            { ref: gone, code: "STATE_CONFLICT" },
            { ref: withheld, code: "SELF_ONLY_OWNER_REVIEW" },
          ],
        },
        consequences: ["body_deleted_permanently", "subject_notified"],
        userNotifications: 2,
        needsOwnerConfirmation: false,
      },
    });
    expect(made.next).toBeUndefined();
    expect((await bodies([first, second])).every((row) => !row.gone)).toBe(
      true,
    );
    // One moves in between: the preview no longer says what would be lost.
    await harness.setup.query(
      "UPDATE community.catalog_comments SET moderation='hidden' WHERE id=$1",
      [second],
    );
    const { answer, groups } = await executed(
      made.runId,
      "admin_execute_irreversible",
    );
    expect(groups.applied).toEqual([first]);
    // What the preview found is named beside it: nothing here ever ran.
    expect(groups.conflict.map(({ id, code }: Json) => [id, code])).toEqual([
      [second, "STATE_CONFLICT"],
      [gone, "STATE_CONFLICT"],
      [withheld, "SELF_ONLY_OWNER_REVIEW"],
    ]);
    expect(answer.data.moderationCases).toBe(1);
    const after = new Map(
      (await bodies([first, second])).map((row) => [row.id, row]),
    );
    expect(after.get(first)!.gone).toBe(true);
    expect(after.get(first)!.text).not.toContain(harness.run);
    expect(after.get(second)!.gone).toBe(false);
    expect(
      await rows(
        "SELECT operator_label,action FROM community.moderation_events WHERE subject_id=$1",
        [first],
      ),
    ).toEqual([{ operator_label: "ai-admin", action: "delete_body" }]);
    const messages = await rows(
      "SELECT m.text FROM community.report_messages m JOIN community.report_cases c ON c.id=m.case_id WHERE c.target_id=$1",
      [first],
    );
    expect(messages).toHaveLength(1);
    // The ended run answers as it ended, and nothing runs twice.
    expect(
      (await executed(made.runId, "admin_execute_irreversible")).groups
        .applied ?? [],
    ).toEqual([]);
  });

  it("by filter past the threshold deletes nothing until the Owner confirms that very run", async () => {
    const { author, ids } = await manyComments(21);
    const { answer } = await planned({
      ...erase,
      selector: { listOp: "list.comments", filter: { authorId: author } },
    });
    expect(answer.data).toMatchObject({
      count: 21,
      needsOwnerConfirmation: true,
      threshold: 20,
    });
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        previewId: answer.runId,
      }),
    ).toMatchObject({
      ok: false,
      code: "AWAITING_OWNER",
      data: { awaiting: { path: "/admin/mcp-control" } },
    });
    expect((await bodies(ids)).filter(({ gone }) => gone)).toHaveLength(0);
    await confirm(answer.runId);
    const { groups } = await executed(
      answer.runId,
      "admin_execute_irreversible",
    );
    expect(groups.applied).toHaveLength(21);
    expect((await bodies(ids)).filter(({ gone }) => gone)).toHaveLength(21);
    // Its undo has no op: the only inverse is refused, since no comment was hidden.
    expect(
      (
        await preview({
          op: "community.moderate-comment",
          input: { action: "unhide", reason: REASON },
          selector: { listOp: "run", runId: answer.runId },
        })
      ).data,
    ).toMatchObject({ count: 0, conflicts: { count: 21 } });
  });

  it("removes a thread at the size its preview read, an answer to a Thread included", async () => {
    const author = await seeds.newUser();
    const replier = await seeds.newUser();
    const thread = opaque("thread");
    const [root, busy, reply] = [
      opaque("comment"),
      opaque("comment"),
      opaque("comment"),
    ];
    await harness.setup.query(
      "INSERT INTO community.threads(id,title,created_by) VALUES($1,'Synthetic thread','owner')",
      [thread],
    );
    for (const id of [root, busy])
      await harness.setup.query(
        "INSERT INTO community.thread_answers(id,thread_id,author_id,text,moderation) VALUES($1,$2,$3,$4,'visible')",
        [id, thread, author, `Answer ${harness.run}`],
      );
    const addReply = (id: string, on: string) =>
      harness.setup.query(
        "INSERT INTO community.thread_answer_replies(id,root_comment_id,author_id,text,moderation) VALUES($1,$2,$3,'Reply','visible')",
        [id, on, replier],
      );
    await addReply(reply, root);
    await addReply(opaque("comment"), busy);
    // Found by its words, as any comment is.
    const found = await call("admin_find", {
      query: `Answer ${harness.run}`,
      type: "comment",
    });
    expect(JSON.stringify(found.data)).toContain(root);

    const remove = { op: "community.remove-thread", input: { reason: REASON } };
    // A size someone read earlier and that is not so any more, and a reply, which heads none.
    const wrong = await preview({
      ...remove,
      targets: [{ id: root, expectedAffectedCount: 9 }, { id: reply }],
    });
    expect(wrong.data).toMatchObject({
      count: 0,
      conflicts: {
        count: 2,
        rows: [
          { ref: root, code: "STATE_CONFLICT" },
          { ref: reply, code: "STATE_CONFLICT" },
        ],
      },
    });
    const made = await preview({
      ...remove,
      targets: [{ id: root }, { id: busy }],
    });
    expect(made.data).toMatchObject({
      count: 2,
      impact: { affectedReplies: 2 },
      consequences: ["thread_removed", "subject_notified"],
    });
    // One more reply than the preview counted: that thread stays.
    await addReply(opaque("comment"), busy);
    const { groups } = await executed(made.runId, "admin_execute_irreversible");
    expect(groups.applied).toEqual([root]);
    expect(groups.results[0]).toMatchObject({
      state: "thread_removed",
      removed: 2,
    });
    expect(groups.conflict).toEqual([
      expect.objectContaining({ id: busy, code: "STATE_CONFLICT" }),
    ]);
    expect(
      await rows(
        "SELECT id,thread_removed_at IS NOT NULL AS removed FROM community.thread_answers WHERE thread_id=$1 ORDER BY removed",
        [thread],
      ),
    ).toEqual([
      { id: busy, removed: false },
      { id: root, removed: true },
    ]);
  });
});

describe("a restore staff may not make", () => {
  it("names the report that holds it, and the way to its case", async () => {
    const author = await seeds.newUser();
    const work = await seeds.newWork(author);
    const reporter = await seeds.newUser();
    const { id } = await harness.reporting.create(reporter, {
      kind: "standard",
      target: { type: "work", id: work },
      reason: "other",
      description: "Synthetic report",
      requestId: randomUUID(),
    });
    await harness.reporting.decide("owner", id, {
      expectedVersion: await seeds.versionOfReport(id),
      action: "hide",
      reason: REASON,
    });
    const [{ version }] = (await rows(
      "SELECT version FROM community.works WHERE id=$1",
      [work],
    )) as [Json];
    const answer = await call("admin_execute", {
      requestId: randomUUID(),
      op: "community.moderate-work",
      input: {
        id: work,
        state: "visible",
        expectedVersion: version,
        reason: REASON,
      },
    });
    expect(answer).toMatchObject({ ok: false, code: "HELD_BY_REPORT" });
    expect(answer.hint).toContain("community.review-report");
    expect(answer.retryable).toBeUndefined();
    const reports = await call("admin_read", {
      op: "list.reports",
      input: { targetId: work },
    });
    expect(reports.data.rows).toMatchObject([{ id }]);
    // By filter it is not even a target.
    expect(
      await preview({
        op: "community.moderate-work",
        input: { state: "visible", reason: REASON },
        selector: { listOp: "list.works", filter: { workId: work } },
      }),
    ).toMatchObject({
      issues: [{ path: ["selector"], code: "matches_nothing" }],
    });
  });
});
