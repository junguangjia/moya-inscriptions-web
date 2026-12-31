import { readFile, readdir, stat } from "node:fs/promises";
import path from "node:path";

import {
  ADMIN_MCP_CONNECTION_LIFETIME_MS,
  ADMIN_MCP_OPERATOR_ROW_EMAIL,
} from "@moya/contracts/internal/admin-mcp";
import { describe, expect, it } from "vitest";

import { repositoryRoot } from "./workspace-scanner.js";

// Identity guard for docs/development/admin-mcp-completion-v1.md section 2.
// isOwner does not change, so any gate not explicitly converted stays closed to
// AI; these inventories fail on a reference nobody has classified.

const adminRoot = path.join(repositoryRoot, "apps/admin");
const ignored = new Set(["node_modules", "dist", ".next", ".turbo"]);

const adminSources = async (directory = ""): Promise<string[]> => {
  const entries = await readdir(path.join(adminRoot, directory), {
    withFileTypes: true,
  });
  const files = await Promise.all(
    entries.map(async (entry) => {
      const relative = path.join(directory, entry.name);
      if (entry.isDirectory())
        return ignored.has(entry.name) ? [] : adminSources(relative);
      return /\.[cm]?[jt]sx?$/u.test(entry.name) ? [relative] : [];
    }),
  );
  return files.flat();
};

const read = (file: string) => readFile(path.join(adminRoot, file), "utf8");
const withoutModuleLists = (source: string) =>
  source.replace(/^(?:import|export) \{[^}]*\} from "[^"]+";$/gmu, "");
const occurrences = (source: string, pattern: RegExp) =>
  (source.match(pattern) ?? []).length;

/**
 * Every `isOwner` reference under apps/admin, by-reference uses and literal role
 * checks included, because each is an Owner gate MCP never passes through. A new
 * one must be classified here or converted below.
 */
const ownerGates: Record<string, { count: number; why: string }> = {
  "app/(payload)/admin/analytics-workspace/[[...path]]/route.ts": {
    count: 2,
    why: "Owner analytics session, cookie only",
  },
  "src/admin-mcp/door.ts": {
    count: 1,
    why: "refuses a key bound to the Owner; grants nothing",
  },
  "src/agent-connections/account-hooks.ts": {
    count: 1,
    why: "notices a person leaving role owner; grants nothing",
  },
  "src/analytics/View.tsx": {
    count: 2,
    why: "human UI; Owner-only device exclusion (views use canViewAdmin, #441)",
  },
  "src/analytics/endpoints.ts": {
    count: 2,
    why: "Owner device exclusion; reads use canViewAdmin (#441); AI reads go through the analytics tools",
  },
  "src/analytics/proxy.ts": { count: 3, why: "Owner analytics proxy" },
  "src/community/DashboardCard.tsx": { count: 1, why: "human UI" },
  "src/community/View.tsx": { count: 3, why: "human UI" },
  "src/community/endpoints.ts": {
    count: 2,
    why: "requireOwner of the HTTP wrapper; AI calls the operations directly",
  },
  "src/editorial/access.ts": {
    count: 5,
    why: "the definition, plus actsAsOwner, isHumanOwner and canViewAdmin (#441)",
  },
  "src/editorial/index.ts": { count: 1, why: "re-export" },
  "src/migration/run.ts": { count: 1, why: "operator CLI identity probe" },
  "src/owner-workflow/OwnerWithdrawButton.tsx": { count: 1, why: "human UI" },
  "src/owner-workflow/View.tsx": { count: 2, why: "human UI" },
  "src/users.ts": {
    count: 3,
    why: "Admin entry, and an Owner credential reading its own row",
  },
  "src/workspace/Navigation.tsx": { count: 3, why: "human UI" },
};

/**
 * The gates converted to `actsAsOwner`, 40 references, import lists aside. The
 * second in owner.ts keeps the automation account list off a reviewer's page (#441).
 */
const convertedGates: Record<string, number> = {
  "payload.config.ts": 2,
  "src/editorial-content/approvals.ts": 5,
  "src/editorial-content/hooks.ts": 9,
  "src/editorial-content/operations.ts": 1,
  // article-own-pictures-v1 (#553): who changes an Article's own pictures, and who asks
  // for a picture's public copy.
  "src/editorial-content/pictures.ts": 2,
  "src/editorial/catalog-delivery.ts": 4,
  "src/editorial/collections.ts": 6,
  "src/editorial/hooks.ts": 5,
  "src/editorial/operations.ts": 2,
  "src/editorial/owner.ts": 2,
  "src/media/catalog-ingest.ts": 2,
};

describe("Admin MCP identity (admin-mcp-completion-v1, section 2)", () => {
  it("classifies every isOwner reference", async () => {
    const found: Record<string, number> = {};
    for (const file of await adminSources()) {
      const count = occurrences(
        await read(file),
        /\bisOwner\b|\brole\s*[!=]==\s*"owner"/gu,
      );
      if (count) found[file] = count;
    }
    expect(found).toEqual(
      Object.fromEntries(
        Object.entries(ownerGates).map(([file, { count }]) => [file, count]),
      ),
    );
  });

  it("leaves isOwner itself unchanged", async () => {
    expect(await read("src/editorial/access.ts")).toContain(
      'export const isOwner = (req: PayloadRequest): boolean =>\n  req.user?.collection === "users" && req.user.role === "owner";',
    );
  });

  it("converts exactly the listed gates", async () => {
    for (const [file, count] of Object.entries(convertedGates))
      expect([
        file,
        occurrences(withoutModuleLists(await read(file)), /\bactsAsOwner\b/gu),
      ]).toEqual([file, count]);
    const access = await read("src/editorial/access.ts");
    // canEditCatalog, requireActor, catalogScopeAccess and catalogAccess.create.
    const definition = "export const actsAsOwner";
    expect(access).toContain(definition);
    expect(occurrences(access, /\bactsAsOwner\(req\)/gu)).toBe(4);
    expect(access).not.toContain('["owner", "automation"]');
    expect(
      Object.values(convertedGates).reduce((sum, count) => sum + count, 4),
    ).toBe(44);
  });

  it("never lets a reserved surface import actsAsOwner", async () => {
    const sources = await adminSources();
    const reserved = sources.filter(
      (file) =>
        file === "src/users.ts" ||
        file === "src/mcp.ts" ||
        file.startsWith("src/admin-mcp/control/") ||
        file.startsWith("src/admin-mcp/audit"),
    );
    expect(reserved).toEqual(
      expect.arrayContaining(["src/users.ts", "src/mcp.ts"]),
    );
    for (const file of reserved)
      expect([file, await read(file)]).toEqual([
        file,
        expect.not.stringMatching(/\bactsAsOwner\b/u),
      ]);
    for (const file of ["src/users.ts", "src/mcp.ts"]) {
      expect(await read(file)).toContain("isHumanOwner");
      expect(await read(file)).toContain("disableBulkEdit: true");
    }
  });

  it("pins the strategy names the predicates read to payload 3.88.0", async () => {
    const dependency = (package_: string, file: string) =>
      readFile(path.join(adminRoot, "node_modules", package_, file), "utf8");
    for (const package_ of ["payload", "@payloadcms/plugin-mcp"])
      expect(
        (
          JSON.parse(await dependency(package_, "package.json")) as {
            version: string;
          }
        ).version,
      ).toBe("3.88.0");
    expect(await dependency("payload", "dist/index.js")).toContain(
      "name: 'local-jwt'",
    );
    expect(
      await dependency("payload", "dist/auth/strategies/jwt.js"),
    ).toContain("user._strategy = strategyName");
    expect(
      await dependency("payload", "dist/auth/strategies/apiKey.js"),
    ).toContain("user._strategy = 'api-key'");
    expect(
      await dependency(
        "@payloadcms/plugin-mcp",
        "dist/endpoints/resolveAccessSettings.js",
      ),
    ).toContain("user._strategy = 'mcp-api-key'");
    const extractJWT = await dependency("payload", "dist/auth/extractJWT.js");
    expect(extractJWT).toContain("`${payload.config.cookiePrefix}-token`");
    expect(extractJWT).toContain("headers.get('Authorization')");
    expect(
      await dependency("payload", "dist/collections/operations/update.js"),
    ).toContain(
      "args.collection.config.disableBulkEdit && !args.overrideAccess",
    );
  });

  it("lets only the door set the login door's strategy, and only the predicate read it", async () => {
    const found: Record<string, number> = {};
    for (const file of await adminSources()) {
      const count = occurrences(await read(file), /mcp-connection/gu);
      if (count) found[file] = count;
    }
    expect(found["src/editorial/access.ts"]).toBe(1);
    expect(
      Object.keys(found).filter(
        (file) =>
          file !== "src/editorial/access.ts" &&
          file !== "src/admin-mcp/door.ts",
      ),
    ).toEqual([]);
    expect(found["src/admin-mcp/door.ts"]).toBe(1);
    // Not a strategy Payload or the plugin can produce for a caller, the way each
    // of them stamps its own name in the pins above.
    const dependency = (package_: string, file: string) =>
      readFile(path.join(adminRoot, "node_modules", package_, file), "utf8");
    for (const [package_, file] of [
      ["payload", "dist/auth/strategies/jwt.js"],
      ["payload", "dist/auth/strategies/apiKey.js"],
      ["@payloadcms/plugin-mcp", "dist/endpoints/resolveAccessSettings.js"],
    ] as const)
      expect(await dependency(package_, file)).not.toContain("mcp-connection");
    expect(await read("payload.config.ts")).not.toMatch(/\bstrategies\s*:/u);
    expect(await read("src/users.ts")).not.toMatch(/\bstrategies\s*:/u);
  });

  it("reads the person exactly as the consent views stamp them", async () => {
    const stamp = "`payload-user-${String(";
    expect(await read("src/agent-connections/View.tsx")).toContain(stamp);
    expect(await read("src/agent-connections/endpoints.ts")).toContain(stamp);
    expect(await read("src/agent-connections/account-hooks.ts")).toContain(
      stamp,
    );
    expect(await read("src/admin-mcp/door.ts")).toContain(
      "/^payload-user-([1-9][0-9]*)$/u",
    );
  });

  it("holds a connection to the issuer's Grant lifetime", async () => {
    const provider = await readFile(
      path.join(repositoryRoot, "services/agent-authorization/src/provider.ts"),
      "utf8",
    );
    const operatorTtl = /const OPERATOR_TTL = \{[\s\S]*?\n\};/u.exec(provider);
    expect(operatorTtl?.[0]).toContain("Grant: 180 * 24 * 60 * 60,");
    expect(ADMIN_MCP_CONNECTION_LIFETIME_MS).toBe(180 * 24 * 60 * 60 * 1000);
  });

  it("builds a call's audit identity in one place", async () => {
    const found: Record<string, number> = {};
    for (const file of await adminSources()) {
      if (!file.startsWith("src/admin-mcp/")) continue;
      const count = occurrences(await read(file), /\bauditIdentity\(/gu);
      if (count) found[file] = count;
      expect([file, /\bkeyLabel: /u.test(await read(file))]).toEqual([
        file,
        file === "src/admin-mcp/door.ts",
      ]);
    }
    expect(found).toEqual({
      "src/admin-mcp/guard.ts": 1,
      "src/admin-mcp/runs/executor.ts": 1,
      "src/admin-mcp/tools/execute.ts": 1,
    });
  });

  it("lets only auditIdentity read the authorizer's email, and no answer carry it", async () => {
    const found: Record<string, number> = {};
    for (const file of await adminSources()) {
      const count = occurrences(await read(file), /authorizedByEmail/gu);
      if (count) found[file] = count;
    }
    // Its type, where the door sets it, and the one read.
    expect(found).toEqual({ "src/admin-mcp/door.ts": 3 });
    const door = await read("src/admin-mcp/door.ts");
    const identity =
      /export const auditIdentity = [\s\S]*?\n\}\);/u.exec(door)?.[0] ?? "";
    expect(identity).toContain("connection.authorizedByEmail");
    expect(door.match(/\w+\.authorizedByEmail/gu)).toEqual([
      "connection.authorizedByEmail",
    ]);
    expect(door).toContain("authorizedByEmail: person.email,");

    // No answer spreads the key or its connection. Other ways of passing one whole are
    // not caught here; the pin above on who reads the field is what holds.
    for (const file of await adminSources()) {
      if (!file.startsWith("src/admin-mcp/")) continue;
      expect([
        file,
        /\.\.\.\s*(?:\w+\.)?(?:key|connection)\b(?!\s*\.)/u.test(
          await read(file),
        ),
      ]).toEqual([file, false]);
    }
    expect(
      (await read("src/admin-mcp/tools/whoami.ts")).match(
        /\bkey\.connection\.\w+/gu,
      ),
    ).toEqual(["key.connection.authorizedById"]);

    // The audit is where the email lands, and no AI read reaches it.
    for (const file of await adminSources())
      if (/^src\/admin-mcp\/(?:ops|tools)\//u.test(file))
        expect([file, (await read(file)).includes("mcp-audit-events")]).toEqual(
          [file, false],
        );
    expect(await read("src/admin-mcp/audit.ts")).toMatch(
      /read: \(\{ req \}\) => isHumanOwner\(req\)/u,
    );
  });

  it("counts an empty install the same way in the usual spelling: only the seeded row is ignored", async () => {
    const scripts = async (directory: string): Promise<string[]> => {
      const entries = await readdir(path.join(repositoryRoot, directory), {
        withFileTypes: true,
      });
      const files = await Promise.all(
        entries.map(async (entry) => {
          const relative = path.join(directory, entry.name);
          if (entry.isDirectory())
            return ignored.has(entry.name) ? [] : scripts(relative);
          return /\.[cm]?[jt]sx?$/u.test(entry.name) ? [relative] : [];
        }),
      );
      return files.flat();
    };
    const count =
      /\.count\(\{\s*collection: "users",\s*overrideAccess: true,?(?:\s*req,)?(?:\s*\/\/[^\n]*)*\s*(where: \{[\s\S]*?\n\s*\},\n)?/gu;
    const readers: string[] = [];
    for (const file of [
      ...(await scripts("scripts")),
      ...(await adminSources()).map((name) => path.join("apps/admin", name)),
    ]) {
      const source = await readFile(path.join(repositoryRoot, file), "utf8");
      for (const [, where] of source.matchAll(count)) {
        readers.push(file);
        expect([file, where?.replace(/\s+/gu, " ").trim()]).toEqual([
          file,
          'where: { or: [ { email: { not_equals: ADMIN_MCP_OPERATOR_ROW_EMAIL } }, { role: { not_equals: "ai_operator" } }, ], },',
        ]);
      }
    }
    expect(readers.sort()).toEqual([
      "apps/admin/src/editorial/provision-owner.ts",
      "scripts/seed-phase4-acceptance.mjs",
    ]);
  });

  it("adds the role value alone in its own migration", async () => {
    const migration = await read(
      "src/migrations/20261103_143652_ai_operator_role.ts",
    );
    const up = /function up[\s\S]*?\n\}/u.exec(migration)?.[0] ?? "";
    expect(up.match(/;\s*`/gu)).toHaveLength(1);
    expect(up).toContain(
      `ALTER TYPE "public"."enum_users_role" ADD VALUE 'ai_operator';`,
    );
    expect(await read("src/migrations/index.ts")).toContain(
      'name: "20261103_143652_ai_operator_role"',
    );
    expect(
      (
        await stat(
          path.join(
            adminRoot,
            "src/migrations/20261103_143652_ai_operator_role.json",
          ),
        )
      ).isFile(),
    ).toBe(true);
    expect(await read("src/payload-types.ts")).toContain(
      'role: "owner" | "automation" | "ai_operator" | "reviewer";',
    );
  });

  it("carries this slice's schema in the amendment's migrations, in order", async () => {
    const names = [
      "20261103_143652_ai_operator_role",
      "20261103_150451_mcp_key_lifecycle",
      "20261103_153046_mcp_control",
      "20261103_153057_mcp_audit_events",
    ];
    const index = await read("src/migrations/index.ts");
    const positions = names.map((name) => index.indexOf(`name: "${name}"`));
    expect(positions.every((at) => at > 0)).toBe(true);
    expect(positions).toEqual([...positions].sort((a, b) => a - b));

    const keys = await read(`src/migrations/${names[1]}.ts`);
    expect(keys).toContain(
      `UPDATE "payload_mcp_api_keys" SET "expires_at" = now() + interval '30 days';`,
    );
    const control = await read(`src/migrations/${names[2]}.ts`);
    for (const column of ["dm", "evidence", "raw_ip", "self_only"])
      expect(control).toContain(`"${column}" boolean DEFAULT false`);
    expect(control).toContain('"threshold" numeric DEFAULT 20 NOT NULL');
    expect(control).toContain(
      'CREATE UNIQUE INDEX "mcp_control_singleton" ON "mcp_control" ((true));',
    );
    expect(control).toContain(
      'INSERT INTO "mcp_control" ("updated_at", "created_at") VALUES (now(), now());',
    );
    const audit = await read(`src/migrations/${names[3]}.ts`);
    expect(audit).toContain("BEFORE UPDATE OR DELETE ON");
    expect(audit).toContain('BEFORE TRUNCATE ON "mcp_audit_events"');
    expect(audit).toContain("FOR EACH STATEMENT EXECUTE FUNCTION");
    expect(audit).toContain("MCP_AUDIT_APPEND_ONLY");
  });

  it("adds the login door's identity in its own migration, after the role value", async () => {
    const name = "20261105_131739_mcp_connection_identity";
    const index = await read("src/migrations/index.ts");
    expect(index.indexOf(`name: "${name}"`)).toBeGreaterThan(
      index.indexOf('name: "20261103_143652_ai_operator_role"'),
    );
    const migration = await read(`src/migrations/${name}.ts`);
    const up = /function up[\s\S]*?\n\}/u.exec(migration)?.[0] ?? "";
    expect(up.match(/;/gu)).toHaveLength(4);
    expect(up).toContain(
      'ALTER TABLE "mcp_audit_events" ADD COLUMN "connection_id" varchar;',
    );
    expect(up).toContain(
      'ALTER TABLE "mcp_audit_events" ADD COLUMN "authorized_by" varchar;',
    );
    // No password, and a row that already holds the address stays as it is.
    expect(up).toContain(
      `INSERT INTO "users" ("role", "email") VALUES ('ai_operator', '${ADMIN_MCP_OPERATOR_ROW_EMAIL}') ON CONFLICT ("email") DO NOTHING;`,
    );
    expect(up).not.toMatch(/"(?:salt|hash)"/u);
    // The rollback the seeded row asks for, named where someone would look for it.
    expect(
      migration.slice(0, migration.indexOf("export async function down")),
    ).toContain(
      `DELETE FROM "users" WHERE "email" = '${ADMIN_MCP_OPERATOR_ROW_EMAIL}' AND "role" = 'ai_operator';`,
    );
    const snapshot = await read(`src/migrations/${name}.json`);
    expect(snapshot).not.toContain(ADMIN_MCP_OPERATOR_ROW_EMAIL);
    const columns = (
      JSON.parse(snapshot) as {
        tables: Record<string, { columns: Record<string, unknown> }>;
      }
    ).tables["public.mcp_audit_events"]!.columns;
    expect(Object.keys(columns)).toEqual(
      expect.arrayContaining(["connection_id", "authorized_by"]),
    );
    const types = await read("src/payload-types.ts");
    expect(types).toContain("  connectionId?: string | null;");
    expect(types).toContain("  authorizedBy?: string | null;");
  });

  it("keeps the singleton index and the seed out of the Payload snapshot, as the triggers are", async () => {
    // A snapshot holds what the config generates. An index it did not generate
    // listed there would read as drift, and the next migrate:create would drop it.
    const snapshot = await read(
      "src/migrations/20261103_153057_mcp_audit_events.json",
    );
    expect(snapshot).not.toContain("mcp_control_singleton");
    expect(snapshot).not.toContain("mcp_audit_events_no_truncate");
    const parsed = JSON.parse(snapshot) as {
      tables: Record<string, { indexes: Record<string, unknown> }>;
    };
    expect(
      Object.keys(parsed.tables["public.mcp_control"]!.indexes).sort(),
    ).toEqual([
      "mcp_control_dm_opened_by_idx",
      "mcp_control_evidence_opened_by_idx",
      "mcp_control_raw_ip_opened_by_idx",
      "mcp_control_self_only_opened_by_idx",
    ]);
  });
});
