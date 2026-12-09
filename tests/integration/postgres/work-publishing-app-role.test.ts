import { createHash, randomBytes, randomUUID } from "node:crypto";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";

import {
  CommunityIdempotencyConflictError,
  CommunityNotFoundError,
} from "@moya/api";
import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import {
  PostgresAuthorCommunityAdapter,
  PostgresCommunityCommentAdapter,
  PostgresCommunityContentOperatorAdapter,
  PostgresCommunityDiscoveryAdapter,
  PostgresPublishingDirectUploadAdapter,
  PostgresPublishingOperatorAdapter,
  PostgresWorkPublishingAdapter,
  runCommunityMigrations,
  verifyCommunityMigrationLedger,
} from "@moya/community-postgres";
import { discoveryQuerySchema } from "@moya/contracts/schemas";
import type { WorkDraftContent, WorkSubmissionResult } from "@moya/contracts";
import { afterAll, describe, expect, it } from "vitest";

import {
  assertSyntheticTestDatabaseUrl,
  requireSyntheticTestDatabaseUrl,
} from "./synthetic-test-database.js";

const root = fileURLToPath(new URL("../../../", import.meta.url));
const targetUrl = requireSyntheticTestDatabaseUrl();
const endpoint = new URL(targetUrl);
if (
  !["127.0.0.1", "localhost", "[::1]"].includes(endpoint.hostname) ||
  endpoint.search ||
  endpoint.hash
)
  throw new Error(
    "App-role regression requires a loopback disposable target without overrides",
  );
const guard = (await import(
  new URL("../../../scripts/disposable-test-target.mjs", import.meta.url).href
)) as {
  disposableTestTargetProbeSql: string;
  assertDisposableTestTarget(rows: unknown, database: string): string;
};
type Pool = ReturnType<typeof createPostgresPool>;
const connect = (pool: Pool) => pool.connect();
type Client = Awaited<ReturnType<typeof connect>>;
// Erasure runs inside a content deletion; called directly to run it as the App role.
const { eraseUnreferencedLegacyMedia } = (await import(
  new URL(
    "../../../services/community-postgres/src/publishing/permanent-media.ts",
    import.meta.url,
  ).href
)) as {
  readonly eraseUnreferencedLegacyMedia: (
    db: Client,
    ownerId: string,
    itemIds: readonly string[],
    now: Date,
    legacyMediaIds?: readonly string[],
  ) => Promise<void>;
};
const poolFor = (url: string) =>
  createPostgresPool(parsePostgresConfig({ DATABASE_URL: url }));
const administration = poolFor(targetUrl);
const resources: {
  database: string;
  role: string;
  setup?: Pool;
  app?: Pool;
  createdDatabase: boolean;
  createdRole: boolean;
}[] = [];
const opaque = (prefix: string) =>
  `${prefix}-${randomBytes(16).toString("hex")}`;
const commandId = () => ({ requestId: randomUUID() });
const now = new Date("2026-09-14T12:00:00Z");
const content = (title: string): WorkDraftContent => ({
  title,
  body: "",
  authorship: null,
  visibility: "public",
  items: [],
  coverKey: null,
  coverCrop: null,
});
const receipt = (result: WorkSubmissionResult) => {
  if (result.state !== "confirmed")
    throw new Error("Expected a confirmed submission");
  return result;
};
// Table-level privileges held directly by a role on community tables, read from
// the catalog ACLs (information_schema hides column-only grants but also depends
// on the querying role), so a residue from an earlier broader grant path shows up
// exactly. The runtime plan grants no table-level UPDATE anywhere.
const tableLevelPrivileges = async (
  pool: Pool,
  grantee: string,
  privilege: "UPDATE" | "INSERT" | "DELETE",
) =>
  (
    await pool.query<{ relname: string }>(
      `SELECT c.relname FROM pg_class c
         JOIN pg_namespace n ON n.oid=c.relnamespace,
         aclexplode(c.relacl) a JOIN pg_roles r ON r.oid=a.grantee
        WHERE n.nspname='community' AND c.relkind='r' AND r.rolname=$1
          AND a.privilege_type=$2
        ORDER BY c.relname`,
      [grantee, privilege],
    )
  ).rows.map((row) => row.relname);
// The complete effective privilege set of one role in this database (relation,
// column, schema and function ACL entries), sorted; the database CONNECT entry
// is excluded because only the legacy bootstrap grants it.
const privilegeSet = async (pool: Pool, grantee: string) =>
  (
    await pool.query<{ entry: string }>(
      `WITH r AS (SELECT oid FROM pg_roles WHERE rolname=$1)
       SELECT 'relation|'||n.nspname||'.'||c.relname||'|'||a.privilege_type AS entry
         FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace, aclexplode(c.relacl) a, r
        WHERE a.grantee=r.oid
       UNION ALL
       SELECT 'column|'||n.nspname||'.'||c.relname||'.'||att.attname||'|'||a.privilege_type
         FROM pg_attribute att JOIN pg_class c ON c.oid=att.attrelid
         JOIN pg_namespace n ON n.oid=c.relnamespace, aclexplode(att.attacl) a, r
        WHERE a.grantee=r.oid AND NOT att.attisdropped
       UNION ALL
       SELECT 'schema|'||n.nspname||'|'||a.privilege_type
         FROM pg_namespace n, aclexplode(n.nspacl) a, r WHERE a.grantee=r.oid
       UNION ALL
       SELECT 'function|'||p.oid::regprocedure::text||'|'||a.privilege_type
         FROM pg_proc p, aclexplode(p.proacl) a, r WHERE a.grantee=r.oid
       ORDER BY 1`,
      [grantee],
    )
  ).rows.map((row) => row.entry);

afterAll(async () => {
  for (const resource of resources) {
    await resource.app?.end();
    await resource.setup?.end();
    // Only successfully created, unpredictable resources from this invocation.
    if (resource.createdDatabase)
      await administration.query(`DROP DATABASE ${resource.database}`);
    if (resource.createdRole)
      await administration.query(`DROP ROLE ${resource.role}`);
  }
  await administration.end();
});

// clean: fresh role, whole migration set. phase4-upgrade: Phase 4 data first,
// then the publishing migrations. legacy-grants-upgrade: the SAME role first
// receives the Mission 2A/2B grant set that `pnpm dev:migrate` applies
// (infra/development/grant-community-app.sql, table-level UPDATE on sessions,
// both comment tables and publication_setting) and must end with exactly the
// runtime plan after grant-runtime.sql, because GRANT alone never narrows.
describe.each(["clean", "phase4-upgrade", "legacy-grants-upgrade"] as const)(
  "publishing App-role %s",
  (kind) => {
    it("runs runtime commands with exact grants while denying ownership, identity and ledger writes", async () => {
      const probe = await administration.query(
        guard.disposableTestTargetProbeSql,
      );
      guard.assertDisposableTestTarget(
        probe.rows,
        assertSyntheticTestDatabaseUrl(targetUrl),
      );
      const suffix = randomBytes(6).toString("hex");
      const database = `wp_app_${suffix}_synthetic_test`;
      const role = `wp_app_${suffix}`;
      const resource = {
        database,
        role,
        createdDatabase: false,
        createdRole: false,
      } as (typeof resources)[number];
      resources.push(resource);
      expect(
        (
          await administration.query(
            "SELECT 1 FROM pg_database WHERE datname=$1 UNION ALL SELECT 1 FROM pg_roles WHERE rolname=$2",
            [database, role],
          )
        ).rows,
      ).toEqual([]);
      // Ephemeral login material exists only in this test process and PostgreSQL.
      const password = randomBytes(32).toString("hex");
      await administration.query(
        `CREATE ROLE ${role} LOGIN PASSWORD '${password}' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT`,
      );
      resource.createdRole = true;
      await administration.query(`CREATE DATABASE ${database}`);
      resource.createdDatabase = true;
      const setupUrl = new URL(targetUrl);
      setupUrl.pathname = `/${database}`;
      resource.setup = poolFor(setupUrl.toString());
      const setup = resource.setup;
      expect(
        (await setup.query("SELECT current_database() AS name")).rows,
      ).toEqual([{ name: database }]);
      const migrationDirectory = `${root}/database/community-migrations`;
      await runCommunityMigrations(
        setup,
        migrationDirectory,
        kind === "phase4-upgrade" ? { through: "20260913120000" } : {},
      );
      const actor = opaque("user"),
        other = opaque("user"),
        legacy = opaque("work");
      await setup.query(
        "INSERT INTO community.public_users(id,handle,display_name) VALUES($1,$2,'合成作者'),($3,$4,'合成访客')",
        [actor, `qa-${suffix}-a`, other, `qa-${suffix}-b`],
      );
      if (kind === "phase4-upgrade") {
        const legacyMedia = opaque("user-media");
        await setup.query(
          "INSERT INTO community.user_media(id,owner_id,mime_type,width,height,sha256,bytes) VALUES($1,$2,'image/png',1,1,$3,$4)",
          [
            legacyMedia,
            actor,
            "b".repeat(64),
            Buffer.from([0x89, 0x50, 0x4e, 0x47]),
          ],
        );
        await setup.query(
          "INSERT INTO community.works(id,author_id,title,text,first_published_at,media_ids) VALUES($1,$2,'升级前作品','旧正文',$3,$4)",
          [legacy, actor, now, [legacyMedia]],
        );
        await setup.query(
          "INSERT INTO community.work_edit_drafts(id,work_id,author_id,version,base_work_version,base_draft_version,title,text,media_ids,conflicted) VALUES($1,$2,$3,1,1,0,'升级前草稿','保留内容','{}',FALSE)",
          [opaque("draft"), legacy, actor],
        );
      }
      const before = (
        await setup.query(
          "SELECT migration_id,filename,checksum,applied_at FROM community.schema_migrations ORDER BY migration_id",
        )
      ).rows;
      await runCommunityMigrations(setup, migrationDirectory);
      expect(await runCommunityMigrations(setup, migrationDirectory)).toEqual(
        [],
      );
      expect(
        (
          await setup.query(
            "SELECT migration_id,filename,checksum,applied_at FROM community.schema_migrations WHERE migration_id=ANY($1::text[]) ORDER BY migration_id",
            [before.map((row) => row.migration_id)],
          )
        ).rows,
      ).toEqual(before);
      // Empty, explicitly synthetic published Catalog projections for discovery.
      await setup.query(
        "CREATE TABLE public.catalog_entries(catalog_id text PRIMARY KEY,province text,province_state text); CREATE TABLE public.catalog_discovery(catalog_id text PRIMARY KEY,kind text,title text,aliases varchar[],first_published_at timestamptz,filter_metadata jsonb); CREATE TABLE public.catalog_media(catalog_id text,media_id text,object_key text,width integer,height integer,is_representative boolean,position integer NOT NULL DEFAULT 0); CREATE TABLE public.article_entries(article_id text PRIMARY KEY,title text)",
      );
      const grantSql = (
        await readFile(
          `${root}/infra/development/work-publishing/grant-runtime.sql`,
          "utf8",
        )
      ).replaceAll(':"app_role"', `"${role}"`);
      let referenceRole: string | null = null;
      if (kind === "legacy-grants-upgrade") {
        // The documented `pnpm dev:migrate` path applies the Mission 2A/2B set
        // first. Apply it to this same role (identifier and database
        // substituted; the role exists, so its CREATE ROLE block is a no-op)
        // and record the table-level residue that grant-runtime.sql must
        // converge. A reference role that only ever receives grant-runtime.sql
        // defines the expected effective set.
        const legacyGrantSql = (
          await readFile(
            `${root}/infra/development/grant-community-app.sql`,
            "utf8",
          )
        )
          .replaceAll("yoyi_dev_app", role)
          .replaceAll("ON DATABASE yoyi_dev", `ON DATABASE ${database}`);
        await setup.query(legacyGrantSql);
        expect(await tableLevelPrivileges(setup, role, "UPDATE")).toEqual([
          "catalog_comment_replies",
          "catalog_comments",
          "publication_setting",
          "sessions",
        ]);
        // Atomicity of the supported invocation: the script revokes the
        // table-level privileges before it grants the column lists, so a
        // failure between the two must leave the previous effective privileges
        // untouched. The Node path sends the file as one multi-statement query
        // (one implicit transaction, like `psql --single-transaction` on the
        // documented path); inject a failure after the REVOKE block and read
        // the ACLs back from a NEW connection.
        const beforeFailure = await privilegeSet(setup, role);
        const revokeEnd = grantSql.indexOf("-- Discovery and the featured");
        expect(revokeEnd).toBeGreaterThan(0);
        // The injection point must follow both REVOKE blocks and precede every
        // GRANT of the plan (only the schema USAGE grant is allowed before it),
        // otherwise a reordered script would make this regression vacuous.
        const revokePrefix = grantSql.slice(0, revokeEnd);
        expect(revokePrefix).toMatch(/REVOKE UPDATE ON TABLE/);
        expect(revokePrefix).toMatch(/REVOKE INSERT ON TABLE/);
        expect(
          revokePrefix
            .split("\n")
            .filter((line) => !line.trim().startsWith("--"))
            .join("\n")
            .replace(/GRANT USAGE ON SCHEMA[^;]*;/, ""),
        ).not.toMatch(/\bGRANT\b/);
        const failingSql = `${grantSql.slice(0, revokeEnd)}SELECT 1/0;\n${grantSql.slice(revokeEnd)}`;
        await expect(setup.query(failingSql)).rejects.toMatchObject({
          code: "22012",
        });
        const fresh = poolFor(setupUrl.toString());
        try {
          expect(await privilegeSet(fresh, role)).toEqual(beforeFailure);
          expect(await tableLevelPrivileges(fresh, role, "UPDATE")).toEqual([
            "catalog_comment_replies",
            "catalog_comments",
            "publication_setting",
            "sessions",
          ]);
        } finally {
          await fresh.end();
        }
        // A broader residue on the offline operator authority table must also
        // converge to SELECT only, including MAINTAIN where the server has it
        // (PostgreSQL 17 and later; 16 has no such privilege).
        const { maintain } = (
          await setup.query<{ maintain: boolean }>(
            "SELECT current_setting('server_version_num')::integer >= 170000 AS maintain",
          )
        ).rows[0]!;
        await setup.query(
          `GRANT INSERT, UPDATE, DELETE, TRUNCATE, REFERENCES, TRIGGER${maintain ? ", MAINTAIN" : ""} ON TABLE community.operator_password_accounts TO "${role}"`,
        );
        referenceRole = `${role}_ref`;
        const reference = {
          database: "",
          role: referenceRole,
          createdDatabase: false,
          createdRole: false,
        } as (typeof resources)[number];
        resources.push(reference);
        await administration.query(
          `CREATE ROLE ${referenceRole} NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT`,
        );
        reference.createdRole = true;
        await setup.query(
          grantSql.replaceAll(`"${role}"`, `"${referenceRole}"`),
        );
      }
      await setup.query(grantSql);
      await setup.query(grantSql); // supported bootstrap is idempotent
      expect(
        (
          await setup.query<{ privilege_type: string }>(
            `SELECT a.privilege_type FROM pg_class c, aclexplode(c.relacl) a
               JOIN pg_roles r ON r.oid=a.grantee
              WHERE c.oid='community.operator_password_accounts'::regclass
                AND r.rolname=$1
              ORDER BY 1`,
            [role],
          )
        ).rows.map((row) => row.privilege_type),
      ).toEqual(["SELECT"]);
      // Effective privileges after the bootstrap: no table-level UPDATE remains
      // on any community table (the plan is column-level everywhere), and an
      // upgraded role holds exactly what a fresh role holds.
      expect(await tableLevelPrivileges(setup, role, "UPDATE")).toEqual([]);
      expect(await tableLevelPrivileges(setup, role, "INSERT")).not.toContain(
        "author_events",
      );
      if (referenceRole !== null)
        expect(await privilegeSet(setup, role)).toEqual(
          await privilegeSet(setup, referenceRole),
        );
      const appUrl = new URL(setupUrl);
      appUrl.username = role;
      appUrl.password = password;
      resource.app = poolFor(appUrl.toString());
      const app = resource.app;
      expect(
        (
          await app.query(
            "SELECT current_database() AS database,current_user,session_user,rolsuper,rolbypassrls,rolcreatedb,rolcreaterole FROM pg_roles WHERE rolname=current_user",
          )
        ).rows,
      ).toEqual([
        {
          database,
          current_user: role,
          session_user: role,
          rolsuper: false,
          rolbypassrls: false,
          rolcreatedb: false,
          rolcreaterole: false,
        },
      ]);
      expect(
        (
          await app.query(
            "SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='community' AND c.relowner=(SELECT oid FROM pg_roles WHERE rolname=current_user)",
          )
        ).rows,
      ).toEqual([]);
      await verifyCommunityMigrationLedger(app);
      const publishing = new PostgresWorkPublishingAdapter(app);
      const operators = new PostgresPublishingOperatorAdapter(app);
      const authors = new PostgresAuthorCommunityAdapter(app);
      const discovery = new PostgresCommunityDiscoveryAdapter(app);
      const comments = new PostgresCommunityCommentAdapter(app);
      const policy = async (value: "DIRECT_PUBLICATION" | "PRE_MODERATION") => {
        const settings = await operators.readSettings();
        await operators.setSettings(
          "qa-operator",
          {
            ...settings,
            ...commandId(),
            expectedVersion: settings.version,
            policy: value,
          },
          now,
        );
      };
      const publish = async (title: string) => {
        const mediaId = opaque("user-media"),
          itemId = opaque("media-item");
        await setup.query(
          "INSERT INTO community.user_media(id,owner_id,mime_type,width,height,sha256,bytes) VALUES($1,$2,'image/png',4,3,$3,$4)",
          [
            mediaId,
            actor,
            "a".repeat(64),
            Buffer.from([0x89, 0x50, 0x4e, 0x47]),
          ],
        );
        await setup.query(
          "INSERT INTO community.media_items(id,owner_id,kind,quality_mode,source,legacy_media_id,state,presentation) VALUES($1,$2,'static','legacy','legacy_user_media',$3,'ready','{\"width\":4,\"height\":3}'::jsonb)",
          [itemId, actor, mediaId],
        );
        const draft = await publishing.createDraft(
          actor,
          {
            ...commandId(),
            content: {
              ...content(title),
              items: [
                {
                  key: itemId,
                  itemId,
                  kind: "static",
                  qualityMode: "legacy",
                  edit: { rotation: 0, crop: null },
                },
              ],
            },
            deviceClass: "desktop",
          },
          now,
        );
        return receipt(
          await publishing.submit(
            actor,
            {
              ...commandId(),
              holder: { draftId: draft.id },
              baseRevisionId: draft.baseRevisionId,
              content: draft.content,
            },
            now,
          ),
        );
      };
      // Both conflict choices execute with the same non-owner App-role pool.
      for (const choice of ["device", "account"] as const) {
        const draft = await publishing.createDraft(
          actor,
          { ...commandId(), content: content("起点"), deviceClass: "desktop" },
          now,
        );
        await publishing.snapshotDraft(
          actor,
          draft.id,
          {
            baseRevision: draft.revision,
            content: content("账号版本"),
            deviceClass: "phone",
          },
          now,
        );
        const conflicted = await publishing.saveDraft(
          actor,
          draft.id,
          {
            baseRevision: draft.revision,
            content: content("设备版本"),
            deviceClass: "desktop",
          },
          new Date(now.getTime() + 1),
        );
        if (conflicted.status !== "conflict")
          throw new Error("Expected a real draft conflict");
        await expect(
          publishing.readDraft(other, draft.id),
        ).rejects.toBeInstanceOf(CommunityNotFoundError);
        if (choice === "device") {
          // Reproduce the retained environment's former narrow snapshot grant.
          // Setup alone changes permissions; the failing command still uses App.
          await setup.query(
            `REVOKE UPDATE (kind, pinned, source_revision, created_at)
             ON community.work_draft_snapshots FROM ${resource.role}`,
          );
          await expect(
            publishing.resolveConflict(
              actor,
              draft.id,
              { ...commandId(), conflictId: conflicted.conflict.id, choice },
              new Date(now.getTime() + 2),
            ),
          ).rejects.toMatchObject({ code: "42501" });
          await setup.query(grantSql);
        }
        const resolved = await publishing.resolveConflict(
          actor,
          draft.id,
          { ...commandId(), conflictId: conflicted.conflict.id, choice },
          new Date(now.getTime() + 2),
        );
        expect(resolved.content.title).toBe(
          choice === "device" ? "设备版本" : "账号版本",
        );
        const history = await publishing.listHistory(actor, draft.id, {
          page: 1,
          pageSize: 50,
        });
        expect(
          history.items.some(
            (snapshot) => snapshot.content.title === "账号版本",
          ),
        ).toBe(true);
        expect(
          history.items.some(
            (snapshot) => snapshot.content.title === "设备版本",
          ),
        ).toBe(true);
        await publishing.deleteDraft(
          actor,
          draft.id,
          { ...commandId(), expectedRevision: resolved.revision },
          now,
        );
        await expect(
          publishing.readDraft(actor, draft.id),
        ).rejects.toBeInstanceOf(CommunityNotFoundError);
      }
      await policy("DIRECT_PUBLICATION");
      const original = await publish("公开 V1");
      expect((await authors.readWork(original.workId, other)).title).toBe(
        "公开 V1",
      );
      await publishing.setVisibility(
        actor,
        original.workId,
        { ...commandId(), visibility: "self" },
        now,
      );
      await policy("PRE_MODERATION");
      await publishing.setVisibility(
        actor,
        original.workId,
        { ...commandId(), visibility: "public" },
        now,
      );
      for (const viewer of [null, other]) {
        await expect(
          authors.readWork(original.workId, viewer),
        ).rejects.toBeInstanceOf(CommunityNotFoundError);
        expect(
          (
            await discovery.browse(viewer, discoveryQuerySchema.parse({}))
          ).items.map((card) => card.target.id),
        ).not.toContain(original.workId);
        await expect(
          comments.readDiscussion(
            { type: "work", id: original.workId },
            viewer,
            { page: 1, pageSize: 10 },
          ),
        ).rejects.toBeInstanceOf(CommunityNotFoundError);
      }
      expect((await authors.readWork(original.workId, actor)).title).toBe(
        "公开 V1",
      );
      const pending = await operators.readSubmission(original.revisionId);
      await operators.moderateSubmission(
        original.revisionId,
        "qa-operator",
        { ...commandId(), action: "approve", expectedVersion: pending.version },
        now,
      );
      expect(
        (await authors.readWork(original.workId, other)).firstPublishedAt,
      ).toBe(now.toISOString());
      const edit = (
        await publishing.openEditDraft(
          actor,
          original.workId,
          { ...commandId(), deviceClass: "desktop" },
          now,
        )
      ).draft;
      const v2 = receipt(
        await publishing.submit(
          actor,
          {
            ...commandId(),
            holder: { draftId: edit.id },
            baseRevisionId: edit.baseRevisionId,
            content: { ...edit.content, title: "待审 V2" },
          },
          now,
        ),
      );
      expect((await authors.readWork(original.workId, other)).title).toBe(
        "公开 V1",
      );
      expect((await authors.readWork(original.workId, actor)).title).toBe(
        "待审 V2",
      );
      await expect(
        operators.moderateSubmission(
          original.revisionId,
          "qa-operator",
          {
            ...commandId(),
            action: "approve",
            expectedVersion: pending.version,
          },
          now,
        ),
      ).rejects.toThrow();
      const managed = await new PostgresCommunityContentOperatorAdapter(
        app,
      ).readWorks({ page: 1, pageSize: 20, search: original.workId });
      expect(managed.items[0]).toMatchObject({
        latestSubmission: { revisionId: v2.revisionId, title: "待审 V2" },
        publicRevisionId: original.revisionId,
        publiclyVisible: true,
      });
      // r4: inherited membership remains subordinate to publication and explicit work choices.
      const contentOperator = new PostgresCommunityContentOperatorAdapter(app);
      const recommend = {
        ...commandId(),
        id: actor,
        enabled: true,
        expectedVersion: 0,
      };
      expect(
        await contentOperator.recommendUser("qa-operator", recommend),
      ).toEqual({ version: 1 });
      expect(
        await contentOperator.recommendUser("qa-operator", recommend),
      ).toEqual({ version: 1 });
      await expect(
        contentOperator.recommendUser("qa-operator", {
          ...recommend,
          ...commandId(),
        }),
      ).rejects.toThrow();
      const users = await contentOperator.readUsers({
        page: 1,
        pageSize: 20,
        search: "",
        userId: actor,
      });
      expect(users.items).toHaveLength(1);
      expect(users.items[0]).toMatchObject({
        id: actor,
        recommended: true,
        recommendationVersion: 1,
      });
      expect(
        (
          await contentOperator.readWorks({
            page: 1,
            pageSize: 50,
            search: "",
            authorId: actor,
          })
        ).items.every((w) => w.authorId === actor),
      ).toBe(true);
      const recommendations = () =>
        contentOperator.readFeatured({
          page: 1,
          pageSize: 50,
          search: "",
          filter: "active",
        });
      expect(
        (await recommendations()).items.some(
          (w) => w.target.id === original.workId,
        ),
      ).toBe(true);
      const future = await publish("推荐用户的新提交");
      expect(
        (await recommendations()).items.some(
          (w) => w.target.id === future.workId,
        ),
      ).toBe(false);
      const futureReview = await operators.readSubmission(future.revisionId);
      await operators.moderateSubmission(
        future.revisionId,
        "qa-operator",
        {
          ...commandId(),
          action: "approve",
          expectedVersion: futureReview.version,
        },
        now,
      );
      expect(
        (await recommendations()).items.some(
          (w) => w.target.id === future.workId,
        ),
      ).toBe(true);
      await contentOperator.setFeatured("qa-operator", {
        ...commandId(),
        target: { type: "work", id: future.workId },
        enabled: false,
        position: 2,
        expectedVersion: 0,
      });
      expect(
        (await recommendations()).items.some(
          (w) => w.target.id === future.workId,
        ),
      ).toBe(false);
      await contentOperator.setFeatured("qa-operator", {
        ...commandId(),
        target: { type: "work", id: original.workId },
        enabled: true,
        position: 0,
        expectedVersion: 0,
      });
      await contentOperator.recommendUser("qa-operator", {
        ...commandId(),
        id: actor,
        enabled: false,
        expectedVersion: 1,
      });
      expect(
        (await recommendations()).items.some(
          (w) => w.target.id === original.workId,
        ),
      ).toBe(true);
      expect(
        (
          await discovery.browse(
            other,
            discoveryQuerySchema.parse({ pageSize: 1 }),
          )
        ).items[0]?.target.id,
      ).toBe(original.workId);
      await expect(
        app.query("DELETE FROM community.featured_users WHERE user_id=$1", [
          actor,
        ]),
      ).rejects.toMatchObject({ code: "42501" });
      await expect(
        app.query(
          "UPDATE community.featured_users SET user_id=$1 WHERE user_id=$1",
          [actor],
        ),
      ).rejects.toMatchObject({ code: "42501" });
      const discussionTarget = { type: "work" as const, id: original.workId };
      const rootComment = await comments.submitDiscussion(
        discussionTarget,
        actor,
        "Public root",
      );
      await comments.submitDiscussion(
        discussionTarget,
        other,
        "Public reply",
        rootComment.id,
      );
      expect(
        (
          await comments.readDiscussion(discussionTarget, other, {
            page: 1,
            pageSize: 1,
          })
        ).visibleTotal,
      ).toBe(2);
      const review = await operators.readSubmission(v2.revisionId);
      await operators.moderateSubmission(
        v2.revisionId,
        "qa-operator",
        { ...commandId(), action: "approve", expectedVersion: review.version },
        now,
      );
      // Narrow column-update grants support author cascade deletion across both
      // root comments and replies while keeping moderation/audit identities.
      await comments.deleteDiscussionBody(actor, rootComment.id, randomUUID());
      expect(
        (
          await setup.query(
            "SELECT text,author_deleted_at IS NOT NULL AS author_deleted FROM community.catalog_comments WHERE id=$1",
            [rootComment.id],
          )
        ).rows,
      ).toEqual([
        { text: "This comment has been deleted", author_deleted: true },
      ]);
      expect(
        (
          await setup.query(
            "SELECT text,author_deleted_at IS NOT NULL AS author_deleted FROM community.catalog_comment_replies WHERE root_comment_id=$1",
            [rootComment.id],
          )
        ).rows,
      ).toEqual([
        { text: "This comment has been deleted", author_deleted: true },
      ]);
      expect(
        (
          await comments.readDiscussion(discussionTarget, other, {
            page: 1,
            pageSize: 1,
          })
        ).visibleTotal,
      ).toBe(0);
      await publishing.deleteWork(actor, original.workId, commandId(), now);
      expect(
        (
          await setup.query(
            "SELECT title,text,deleted_at IS NOT NULL AS deleted FROM community.works WHERE id=$1",
            [original.workId],
          )
        ).rows,
      ).toEqual([{ title: "", text: "", deleted: true }]);
      expect(
        (
          await setup.query(
            "SELECT 1 FROM community.work_revisions WHERE work_id=$1",
            [original.workId],
          )
        ).rowCount,
      ).toBe(0);
      await expect(
        authors.readWork(original.workId, other),
      ).rejects.toBeInstanceOf(CommunityNotFoundError);
      const session = await publishing.createSession(
        actor,
        { ...commandId(), workId: null },
        now,
      );
      await publishing.discardSession(actor, session.id, commandId(), now);
      const queued = await publishing.enqueueJob(
        { kind: "expire_session", subjectId: session.id },
        now,
      );
      const claim = (
        await publishing.claimJobs(
          {
            owner: "qa-worker",
            limit: 1,
            leaseMs: 5000,
            kinds: ["expire_session"],
          },
          now,
        )
      )[0];
      expect(claim?.id).toBe(queued.id);
      if (!claim) throw new Error("Expected worker claim");
      expect(await publishing.renewJobLease(claim, 5000, now)).toBe(true);
      expect(await publishing.completeJob(claim, now)).toBe(true);
      await publishing.scheduleCleanup(now, 10);
      await publishing.reconcileCapacity(actor, now);
      // profile-media-renditions-v1: the profile image store (sweep, plan,
      // bytes, recording, read and the release on erasure) runs as the App
      // role, before any media job could pause the sweep.
      const profileBytes = randomBytes(64);
      const profileSha = createHash("sha256")
        .update(profileBytes)
        .digest("hex");
      const profileImage = opaque("user-media");
      await setup.query(
        "INSERT INTO community.user_media(id,owner_id,mime_type,width,height,sha256,bytes) VALUES($1,$2,'image/png',4,3,$3,$4)",
        [profileImage, actor, profileSha, profileBytes],
      );
      await setup.query(
        "UPDATE community.public_users SET avatar_media_id=$2 WHERE id=$1",
        [actor, profileImage],
      );
      const profileAnchors = [
        { role: "avatar-128", version: 1, digest: "0123456789abcdef" },
        { role: "background-960", version: 1, digest: "0123456789abcdef" },
      ] as const;
      expect(
        await publishing.enqueueProfileRenders(now, {
          limit: 2,
          maxOpen: 2,
          anchors: profileAnchors,
        }),
      ).toEqual({
        missing: 1,
        blocked: 0,
        enqueued: 1,
        requeued: 0,
        paused: false,
      });
      expect(
        await publishing.readProfileRenderPlan(profileImage, profileAnchors),
      ).toEqual({
        userMediaId: profileImage,
        sha256: profileSha,
        width: 4,
        height: 3,
        byteSize: 64,
        families: ["avatar"],
      });
      expect(
        Buffer.from((await publishing.readProfileMediaBytes(profileImage))!),
      ).toEqual(profileBytes);
      const profileKey = randomBytes(16).toString("hex");
      const profileRendition = {
        storageKey: `blobs/${profileKey.slice(0, 2)}/${profileKey.slice(2, 4)}/${profileKey}`,
        byteSize: 10,
        sha256: "e".repeat(64),
        role: "avatar-128",
        recipeVersion: 1,
        recipeDigest: "0123456789abcdef",
        contentType: "image/webp",
        width: 4,
        height: 3,
      } as const;
      expect(
        await publishing.recordProfileRenditions(
          profileImage,
          { sourceSha256: profileSha, renditions: [profileRendition] },
          now,
        ),
      ).toEqual({ status: "recorded" });
      expect(
        await publishing.resolveProfileRenditionRead(
          other,
          profileImage,
          "avatar-128",
        ),
      ).toMatchObject({
        storageKey: profileRendition.storageKey,
        revalidate: true,
      });
      await setup.query(
        "UPDATE community.public_users SET avatar_media_id=NULL WHERE id=$1",
        [actor],
      );
      const eraser = await connect(app);
      try {
        await eraser.query("BEGIN");
        await eraseUnreferencedLegacyMedia(eraser, actor, [], now, [
          profileImage,
        ]);
        await eraser.query("COMMIT");
      } catch (error) {
        await eraser.query("ROLLBACK");
        throw error;
      } finally {
        eraser.release();
      }
      expect(
        (
          await setup.query(
            "SELECT state FROM community.media_renditions WHERE user_media_id=$1",
            [profileImage],
          )
        ).rows,
      ).toEqual([{ state: "released" }]);
      // unified-media-pipeline-v1: item renditions (record, supersede,
      // placeholder colour) and the Catalog asset store run as the App role.
      const renditionKey = () => {
        const key = randomBytes(16).toString("hex");
        return `blobs/${key.slice(0, 2)}/${key.slice(2, 4)}/${key}`;
      };
      const renditionItem = opaque("media-item");
      await setup.query(
        "INSERT INTO community.media_items(id,owner_id,kind,quality_mode,source,state,presentation) VALUES($1,$2,'static','standard','upload','ready','{\"width\":4,\"height\":3}'::jsonb)",
        [renditionItem, actor],
      );
      for (const recipeVersion of [1, 2])
        expect(
          await publishing.recordDerivatives(
            renditionItem,
            {
              status: "derived",
              derivatives: [
                {
                  storageKey: renditionKey(),
                  byteSize: 10,
                  sha256: "e".repeat(64),
                  variant: "viewer",
                  editKey: "base",
                  contentType: "image/webp",
                  width: 4,
                  height: 3,
                  durationMs: null,
                  recipeVersion,
                  recipeDigest: "0123456789abcdef",
                },
              ],
              placeholderColor: "#102030",
            },
            now,
          ),
        ).toEqual({ status: "recorded" });
      const catalogSha = "c".repeat(64);
      const catalogSource = {
        mediaId: `media_${suffix}`,
        objectKey: `display/v1/media_${"d".repeat(32)}/${catalogSha}.webp`,
        width: 4,
        height: 3,
      };
      const otherSource = {
        mediaId: `media_${suffix}_other`,
        objectKey: `display/v1/media_${"d".repeat(32)}/${"f".repeat(64)}.webp`,
        width: 4,
        height: 3,
      };
      expect(
        await publishing.syncCatalogAssets([catalogSource, otherSource], now, {
          limit: 5,
          renditions: [],
        }),
      ).toMatchObject({ created: 2, enqueued: 2 });
      const assetOf = async (mediaId: string) =>
        (
          await app.query<{ id: string }>(
            "SELECT id FROM community.catalog_media_assets WHERE media_id=$1",
            [mediaId],
          )
        ).rows[0]!.id;
      const catalogAsset = await assetOf(catalogSource.mediaId);
      expect(
        await publishing.readCatalogRenderPlan(catalogAsset),
      ).toMatchObject({ sourceSha256: catalogSha, state: "pending" });
      for (const recipeVersion of [1, 2])
        expect(
          await publishing.recordCatalogRenditions(
            catalogAsset,
            {
              masterSha256: catalogSha,
              masterWidth: 4,
              masterHeight: 3,
              placeholderColor: null,
              renditions: [
                {
                  storageKey: renditionKey(),
                  byteSize: 10,
                  sha256: "e".repeat(64),
                  role: "thumb",
                  recipeVersion,
                  recipeDigest: "0123456789abcdef",
                  contentType: "image/webp",
                  width: 4,
                  height: 3,
                },
              ],
            },
            now,
          ),
        ).toEqual({ status: "recorded" });
      await publishing.failCatalogAsset(
        await assetOf(otherSource.mediaId),
        "source_unreadable",
        now,
      );
      expect(
        await publishing.syncCatalogAssets([], now, {
          limit: 5,
          renditions: [],
        }),
      ).toMatchObject({ unreferenced: 2 });
      if (kind === "phase4-upgrade") {
        expect((await authors.readWork(legacy, other)).title).toBe(
          "升级前作品",
        );
        const legacyRevision = (
          await app.query(
            "SELECT public_revision_id AS id FROM community.works WHERE id=$1",
            [legacy],
          )
        ).rows[0].id;
        const legacyItem = (await operators.readSubmission(legacyRevision))
          .items[0]!;
        expect(legacyItem.variants).toContain("display");
        expect(
          await operators.resolveMediaRead(
            legacyRevision,
            legacyItem.itemId,
            "display",
            "base",
          ),
        ).toEqual({
          legacyPng: Buffer.from([0x89, 0x50, 0x4e, 0x47]),
          sha256: "b".repeat(64),
        });
        // The committed legacy backfill preserves old edits as history snapshots,
        // not active drafts. Reopen the work through the App role to read them.
        const legacyDraft = (
          await publishing.openEditDraft(
            actor,
            legacy,
            { ...commandId(), deviceClass: "desktop" },
            now,
          )
        ).draft;
        expect(
          (
            await publishing.listHistory(actor, legacyDraft.id, {
              page: 1,
              pageSize: 50,
            })
          ).items.some(
            (snapshot) =>
              snapshot.kind === "legacy_draft" &&
              snapshot.content.title === "升级前草稿" &&
              snapshot.content.body === "保留内容",
          ),
        ).toBe(true);
      }
      await expect(
        publishing.readDraft(other, opaque("work-draft")),
      ).rejects.toBeInstanceOf(CommunityNotFoundError);
      for (const sql of [
        "CREATE TABLE community.qa_forbidden(id int)",
        "TRUNCATE community.work_drafts",
        "UPDATE community.schema_migrations SET checksum=checksum",
        "DELETE FROM community.schema_migrations",
        "UPDATE community.work_draft_snapshots SET owner_id=owner_id",
        "UPDATE community.author_events SET action=action",
        "DELETE FROM community.author_events",
        "UPDATE community.content_operator_events SET action=action",
        "DELETE FROM community.content_operator_events",
        "UPDATE community.author_command_receipts SET actor_id=actor_id",
        "UPDATE community.public_users SET id=id",
        "DELETE FROM community.public_users",
        // Columns the Mission 2A/2B table-level grants exposed; the converged
        // plan grants only revoked_at / moderation columns / policy columns.
        "UPDATE community.sessions SET user_id=user_id",
        "UPDATE community.sessions SET token_hash=token_hash",
        // `text` left this denied list when main integrated permanent
        // deletion: `grant-runtime.sql` now grants UPDATE on it for both
        // comment tables so content can be ERASED, while identity, action,
        // actor and time stay immutable. main's own copy of this test no
        // longer lists them. Removed here as a merge resolution, not as a
        // relaxation this task chose.
        "UPDATE community.publication_setting SET id=id",
        // Agent connections (Issue #141 r13). The App role authorizes requests
        // with the connection authority; it does not MOVE it. A resource
        // server that could open, consent, revoke or re-point a connection
        // would be able to grant itself the authority it is meant to check.
        "INSERT INTO community.agent_connections(id) VALUES ('conn-x')",
        "UPDATE community.agent_connections SET status=status",
        "UPDATE community.agent_connections SET generation=generation",
        "UPDATE community.agent_connections SET preset=preset",
        "UPDATE community.agent_connections SET principal_label=principal_label",
        "UPDATE community.agent_connections SET current_grant_id=current_grant_id",
        "DELETE FROM community.agent_connections",
        // A grant is an immutable consent snapshot: the frozen generation and
        // everything consented to are unwritable, so an old grant cannot be
        // rewritten to resolve against a newer connection state.
        "INSERT INTO community.agent_connection_grants(grant_id) VALUES ('g-x')",
        "UPDATE community.agent_connection_grants SET generation_at_consent=generation_at_consent",
        "UPDATE community.agent_connection_grants SET connection_id=connection_id",
        "UPDATE community.agent_connection_grants SET capability_scopes=capability_scopes",
        "UPDATE community.agent_connection_grants SET preset_at_consent=preset_at_consent",
        "UPDATE community.agent_connection_grants SET issuer=issuer",
        "DELETE FROM community.agent_connection_grants",
        // Wrappers are written and reaped by the provider path. The App role
        // resolves a presented token and nothing more.
        "INSERT INTO community.agent_connection_wrappers(lookup_digest) VALUES ('d')",
        "UPDATE community.agent_connection_wrappers SET sealed_jti=sealed_jti",
        "UPDATE community.agent_connection_wrappers SET generation=generation",
        "DELETE FROM community.agent_connection_wrappers",
      ])
        await expect(app.query(sql)).rejects.toMatchObject({ code: "42501" });

      // The positive control: the two narrow grants the App role genuinely
      // needs are present, so the denials above prove least privilege rather
      // than a missing grant file.
      for (const sql of [
        "UPDATE community.agent_connections SET last_verified_at=last_verified_at",
        "UPDATE community.agent_connection_grants SET destroy_status=destroy_status",
        "SELECT 1 FROM community.agent_connection_wrappers LIMIT 1",
      ])
        await expect(app.query(sql)).resolves.toBeDefined();

      // upload-timing-instrumentation-v1: begin, abort, commit timing and the
      // refusal note update only their granted component columns.
      const uploadSession = await publishing.createSession(
        actor,
        { ...commandId(), workId: null },
        now,
      );
      const timed = await publishing.registerItem(
        actor,
        {
          ...commandId(),
          holder: { sessionId: uploadSession.id },
          kind: "static",
          qualityMode: "standard",
          processingProfile: "standard-image-v1",
          components: [
            {
              role: "still",
              byteSize: 1024,
              contentType: "image/jpeg",
              standardOutcome: "optimized",
            },
          ],
        },
        now,
      );
      const timedComponent = timed.components[0]!;
      const timedStart = () => ({
        attempt: randomUUID(),
        contentLength: 1024,
        supersede: false,
      });
      await publishing.abortComponentUpload(
        await publishing.beginComponentUpload(
          actor,
          timedComponent.id,
          timedStart(),
          now,
        ),
        now,
      );
      const timedFence = await publishing.beginComponentUpload(
        actor,
        timedComponent.id,
        timedStart(),
        now,
      );
      const timedKey = randomBytes(16).toString("hex");
      expect(
        await publishing.commitComponentUpload(
          timedFence,
          {
            storageKey: `blobs/${timedKey.slice(0, 2)}/${timedKey.slice(2, 4)}/${timedKey}`,
            byteSize: 1024,
            sha256: createHash("sha256").update(timedKey).digest("hex"),
          },
          now,
          { firstByteAt: now, lastByteAt: now },
        ),
      ).toMatchObject({ status: "committed" });
      expect(
        await publishing.noteUploadRefusedAfterCommit(
          actor,
          timedComponent.id,
          now,
        ),
      ).toEqual(now);
      expect(
        (
          await setup.query(
            `SELECT upload_attempts, upload_first_byte_at IS NOT NULL AS first_byte,
                    upload_last_byte_at IS NOT NULL AS last_byte, upload_refusals_after_commit
             FROM community.media_components WHERE id=$1`,
            [timedComponent.id],
          )
        ).rows,
      ).toEqual([
        {
          upload_attempts: 2,
          first_byte: true,
          last_byte: true,
          upload_refusals_after_commit: 1,
        },
      ]);

      // The additive task table runs with the runtime grants, and the
      // ordinary relay and reset still share its decisive component fence.
      const direct = new PostgresPublishingDirectUploadAdapter(app);
      const registerOriginal = () =>
        publishing.registerItem(
          actor,
          {
            ...commandId(),
            holder: { sessionId: uploadSession.id },
            kind: "static",
            qualityMode: "original",
            components: [
              { role: "still", byteSize: 1024, contentType: "image/jpeg" },
            ],
          },
          now,
        );
      const originalItem = await registerOriginal();
      const originalComponent = originalItem.components[0]!;
      const size = originalComponent.byteSize;
      const sourceHash = createHash("sha256")
        .update(Buffer.alloc(1024, 42))
        .digest("hex");
      const command = { ...commandId(), byteSize: size, sha256: sourceHash };
      const task = await direct.start(
        actor,
        originalComponent.id,
        command,
        now,
      );
      expect(
        await direct.start(actor, originalComponent.id, command, now),
      ).toEqual(task);
      await expect(
        direct.start(
          actor,
          originalComponent.id,
          { ...command, sha256: "0".repeat(64) },
          now,
        ),
      ).rejects.toBeInstanceOf(CommunityIdempotencyConflictError);
      await expect(
        direct.access(other, originalComponent.id, command.requestId, now),
      ).rejects.toBeInstanceOf(CommunityNotFoundError);
      await expect(
        publishing.beginComponentUpload(
          actor,
          originalComponent.id,
          {
            attempt: randomUUID(),
            contentLength: size,
            supersede: true,
          },
          now,
        ),
      ).rejects.toMatchObject({ name: "CommunityConflictError" });

      let published = 0;
      const publishPart = async () => {
        published++;
      };
      const ticketExpires = new Date(now.getTime() + 60_000);
      expect(
        await direct.acceptPart(
          command.requestId,
          { partNumber: 2, byteSize: size },
          ticketExpires,
          publishPart,
          now,
        ),
      ).toBe(false);
      expect(
        await direct.acceptPart(
          command.requestId,
          { partNumber: 1, byteSize: size },
          ticketExpires,
          publishPart,
          now,
        ),
      ).toBe(true);
      expect(published).toBe(1);
      const firstClaim = randomUUID();
      const claimed = await direct.claim(
        actor,
        originalComponent.id,
        command.requestId,
        firstClaim,
        now,
      );
      expect(claimed.claim).toBe(firstClaim);
      const leaseExpired = new Date(now.getTime() + 6 * 60_000);
      const secondClaim = randomUUID();
      const adopted = await direct.claim(
        actor,
        originalComponent.id,
        command.requestId,
        secondClaim,
        leaseExpired,
      );
      expect(adopted.claim).toBe(secondClaim);
      const key = randomBytes(16).toString("hex");
      const blob = {
        storageKey: `blobs/${key.slice(0, 2)}/${key.slice(2, 4)}/${key}`,
        byteSize: size,
        sha256: sourceHash,
      };
      expect(
        await direct.commit(claimed, firstClaim, blob, leaseExpired),
      ).toEqual({
        status: "superseded",
      });
      const complete = await direct.commit(
        adopted,
        secondClaim,
        blob,
        leaseExpired,
      );
      expect(complete).toMatchObject({
        status: "committed",
        result: {
          componentId: originalComponent.id,
          sha256: sourceHash,
          receivedBytes: size,
        },
      });
      expect(
        await direct.commit(adopted, secondClaim, blob, leaseExpired),
      ).toEqual(complete);
      expect(
        await direct.access(
          actor,
          originalComponent.id,
          command.requestId,
          leaseExpired,
        ),
      ).toMatchObject({
        state: "committed",
        result: complete.status === "committed" ? complete.result : null,
      });
      expect(
        (
          await setup.query(
            "SELECT id FROM community.publishing_jobs WHERE kind='process_item' AND subject_id=$1",
            [originalItem.id],
          )
        ).rowCount,
      ).toBe(1);
      expect(await direct.cleanupCandidates(leaseExpired, 16)).toContain(
        command.requestId,
      );
      await direct.noteCleaned(command.requestId, leaseExpired);

      const reset = await registerOriginal();
      const resetComponent = reset.components[0]!;
      const resetCommand = { ...command, requestId: randomUUID() };
      await direct.start(actor, resetComponent.id, resetCommand, leaseExpired);
      await publishing.resetComponent(
        actor,
        reset.id,
        "still",
        {
          ...commandId(),
          expectedAttempt: resetCommand.requestId,
        },
        leaseExpired,
      );
      expect(
        await direct.acceptPart(
          resetCommand.requestId,
          { partNumber: 1, byteSize: size },
          new Date(leaseExpired.getTime() + 60_000),
          publishPart,
          leaseExpired,
        ),
      ).toBe(false);
      expect(published).toBe(1);
      await expect(
        direct.start(actor, resetComponent.id, resetCommand, leaseExpired),
      ).rejects.toMatchObject({ name: "CommunityConflictError" });
      expect(await direct.cleanupCandidates(leaseExpired, 16)).toContain(
        resetCommand.requestId,
      );
    });
  },
);
