import { randomBytes, randomUUID } from "node:crypto";

import { sql, type PostgresAdapter } from "@payloadcms/db-postgres";
import {
  getPayload,
  type Payload,
  type SanitizedConfig,
  type TypedUser,
} from "payload";
import { afterAll, beforeAll, describe, expect, it } from "vitest";

import { connectClient, serveRoutes } from "./admin-mcp-wire.js";

// Behavior Matrix row "Automation key or connection token on /api/mcp", on the
// plugin path, over real JSON-RPC on a real socket. Until the 2026-11-29 Admin MCP
// consolidation amendment this file also drove the plugin's connection path for the
// `read-only` and `management` presets and their `artvenn_*` tools. Both are
// retired: the plugin path admits no connection token, a connection token is the
// login door's (tests/cms/admin-mcp-oauth-door*.test.ts and
// scripts/editorial/verify-agent-connections.mjs), and a key on this path reaches
// `admin_whoami` alone.

if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

const run = randomUUID();
const STREAMABLE_ACCEPT = "application/json, text/event-stream";

let config: SanitizedConfig;
let payload: Payload;
let server: Awaited<ReturnType<typeof serveRoutes>>;
let endpoint: string;
let automation: TypedUser;
let owner: TypedUser;

const bearer = (secret: string) => ({ authorization: `Bearer ${secret}` });

const listed = async (secret: string) => {
  const { client } = await connectClient(endpoint, bearer(secret));
  try {
    return (await client.listTools()).tools.map(({ name }) => name).sort();
  } finally {
    await client.close();
  }
};

const post = (
  secret: string,
  method: string,
  params?: unknown,
): Promise<Response> =>
  fetch(endpoint, {
    method: "POST",
    headers: {
      accept: STREAMABLE_ACCEPT,
      "content-type": "application/json",
      ...bearer(secret),
    },
    body: JSON.stringify({
      jsonrpc: "2.0",
      id: 1,
      method,
      ...(params === undefined ? {} : { params }),
    }),
  });

const refusalBody = async (response: Response) => ({
  status: response.status,
  body: (await response.json()) as { errors: { message: string }[] },
});

const makeKey = async (
  user: TypedUser,
  fields: Record<string, unknown> = {},
) => {
  const secret = randomBytes(32).toString("hex");
  await payload.create({
    collection: "payload-mcp-api-keys",
    overrideAccess: true,
    data: {
      user: user.id,
      label: `synthetic-${randomUUID()}`,
      enableAPIKey: true,
      apiKey: secret,
      ...fields,
    } as never,
  });
  return secret;
};

beforeAll(async () => {
  config = await (await import("admin/config")).default;
  payload = await getPayload({ config });
  const account = (name: string, role: "owner" | "automation") =>
    payload.create({
      collection: "users",
      overrideAccess: true,
      data: {
        email: `${name}-${run}@example.invalid`,
        password: randomBytes(24).toString("hex"),
        role,
        scopeCatalogIds: [],
      },
    });
  automation = await account("automation", "automation");
  owner = await account("owner", "owner");
  server = await serveRoutes(config);
  endpoint = server.endpoint;
});

afterAll(async () => {
  await server?.close();
  await payload?.db?.destroy?.();
});

describe("a connection token on the plugin path", () => {
  it("answers the plugin's generic 401, whatever the token, and names no reason", async () => {
    for (const presented of [
      `artvenn_ct_forged-${run}`,
      `artvenn_ct_${randomBytes(32).toString("base64url")}`,
    ]) {
      const refused = await refusalBody(await post(presented, "tools/list"));
      expect(refused.status).toBe(401);
      expect(refused.body.errors[0]?.message).not.toMatch(/KEY_|CONNECTION_/u);
    }
  });

  it("never retries a connection token as an API key", async () => {
    const secret = await makeKey(automation);
    expect((await post(secret, "tools/list")).status).toBe(200);
    expect((await post(`artvenn_ct_${secret}`, "tools/list")).status).toBe(401);
  });
});

describe("an API key on the plugin path", () => {
  it("passes through the key door and lists admin_whoami alone, whatever ticks it carries", async () => {
    // The withdrawn tools' permission columns stay until a later release drops
    // them (amendment 2026-11-29), and the key form no longer has a field for
    // them. So the tick is stored the only way it still can be, in the column,
    // and it must grant nothing.
    const secret = randomBytes(32).toString("hex");
    const created = await payload.create({
      collection: "payload-mcp-api-keys",
      overrideAccess: true,
      data: {
        user: automation.id,
        label: `synthetic-${randomUUID()}`,
        enableAPIKey: true,
        apiKey: secret,
      } as never,
    });
    const db = (payload.db as unknown as Pick<PostgresAdapter, "drizzle">)
      .drizzle;
    await db.execute(sql`
      UPDATE payload_mcp_api_keys
         SET payload_mcp_tool_artvenn_users_find = true,
             payload_mcp_tool_artvenn_operations_execute = true,
             payload_mcp_tool_editorial_query = true,
             payload_mcp_tool_editorial_save_draft = true
       WHERE id = ${created.id}`);
    const { rows } = await db.execute(sql`
      SELECT payload_mcp_tool_artvenn_users_find AS artvenn,
             payload_mcp_tool_editorial_query AS editorial
        FROM payload_mcp_api_keys WHERE id = ${created.id}`);
    expect(rows).toEqual([{ artvenn: true, editorial: true }]);

    expect(await listed(secret)).toEqual(["admin_whoami"]);
    const { client } = await connectClient(endpoint, bearer(secret));
    try {
      const answer = await client.callTool({
        name: "admin_whoami",
        arguments: {},
      });
      const [content] = answer.content as { text: string }[];
      expect(JSON.parse(content!.text)).toMatchObject({
        ok: true,
        data: { path: "plugin", tools: ["admin_whoami"] },
      });
    } finally {
      await client.close();
    }
  });

  it("still names an expired and an Owner-bound key", async () => {
    const expired = await makeKey(automation, {
      expiresAt: new Date(Date.now() - 1000).toISOString(),
    });
    expect(await refusalBody(await post(expired, "ping"))).toMatchObject({
      status: 401,
      body: { errors: [{ message: "KEY_EXPIRED" }] },
    });
    const secret = randomBytes(32).toString("hex");
    const created = await payload.create({
      collection: "payload-mcp-api-keys",
      overrideAccess: true,
      data: {
        user: automation.id,
        label: `synthetic-${randomUUID()}`,
        enableAPIKey: true,
        apiKey: secret,
      } as never,
    });
    await payload.db.updateOne({
      collection: "payload-mcp-api-keys",
      id: created.id,
      data: { user: owner.id },
    });
    expect(await refusalBody(await post(secret, "ping"))).toMatchObject({
      status: 401,
      body: { errors: [{ message: "KEY_OWNER_BOUND" }] },
    });
  });

  it("keeps the plugin's answer to GET", async () => {
    const got = await fetch(endpoint, {
      headers: {
        accept: STREAMABLE_ACCEPT,
        ...bearer(await makeKey(automation)),
      },
    });
    expect(got.status).toBe(405);
    expect(got.headers.get("allow")).not.toBe("POST");
  });

  it("still sends an ai_operator key to the native path", async () => {
    const created = await payload.create({
      collection: "users",
      overrideAccess: true,
      data: {
        email: `ai-${run}@example.invalid`,
        password: randomBytes(24).toString("hex"),
        role: "automation",
        scopeCatalogIds: [],
      },
    });
    const aiOperator = await payload.update({
      collection: "users",
      id: created.id,
      overrideAccess: true,
      data: { role: "ai_operator" },
    });
    const got = await fetch(endpoint, {
      headers: {
        accept: STREAMABLE_ACCEPT,
        ...bearer(await makeKey(aiOperator)),
      },
    });
    expect(got.status).toBe(405);
    expect(got.headers.get("allow")).toBe("POST");
  });
});
