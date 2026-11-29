import { execFileSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import {
  existsSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { createServer } from "node:net";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

import {
  CONNECTION_TOKEN_PREFIX,
  PRESET_CAPABILITY_SCOPES,
  PRESET_SCOPES,
  connectionOverrideAuth,
  connectionPresetSchema,
  connectionsEnabled,
  oauthSurfaceEnabled,
  storedConnectionPresetSchema,
} from "admin/agent-connections";
import {
  createResourceRuntime,
  reportResourceRuntimeRefusal,
  resetResourceRuntime,
  resourceRuntime,
} from "admin/agent-connections-resource";
import { extractModuleReferences } from "../architecture/workspace-scanner.js";
import {
  afterAll,
  afterEach,
  beforeAll,
  describe,
  expect,
  it,
  vi,
} from "vitest";

// The real parser and pool, recorded: this suite opens no connection, and what the
// pool was given is the only place the TLS settings can be read back from.
const pools = vi.hoisted(() => ({ configs: [] as unknown[] }));
vi.mock("@moya/catalog-postgres", async (importOriginal) => {
  const original =
    await importOriginal<typeof import("@moya/catalog-postgres")>();
  return {
    ...original,
    createPostgresPool: (
      ...args: Parameters<typeof original.createPostgresPool>
    ) => {
      pools.configs.push(args[0]);
      return original.createPostgresPool(...args);
    },
  };
});

/**
 * Agent Connections V1 (Issue #141 r9) — F1, the access boundary, checked at
 * the level the evidence actually supports.
 *
 * The Owner's correction is the point of this file. Three claims must not be
 * confused, and only the first is provable by reading the repository:
 *
 *   1. A configured path WOULD proxy to the Admin if the template were
 *      deployed.
 *   2. The path IS reachable on a named deployed host.
 *   3. Unauthenticated or under-scoped callers CAN obtain or mutate data.
 *
 * These regressions assert (1) and pin the conditions under which it matters.
 * They deliberately assert nothing about (2) or (3): no live host was probed,
 * and this task authorizes none. What they DO assert about (3) is the part
 * that is checkable here — that the NEW connection surface fails closed —
 * which is a statement about our code, not about a deployment.
 */

const root = path.resolve(
  path.dirname(fileURLToPath(import.meta.url)),
  "../../..",
);
const read = (relative: string) =>
  readFileSync(path.join(root, relative), "utf8");

describe("F1: what the repository configuration actually says", () => {
  it("routes /api/ to the Admin upstream with named carve-outs, /api/mcp staying on Admin behind its path limit", () => {
    const template = read("infra/production/nginx/yoyi.conf.template");
    // The general rule.
    expect(template).toMatch(
      /location \/api\/ \{[^}]*proxy_pass http:\/\/yoyi_admin;/u,
    );
    // The carve-outs that exist, which is why the absence of one is meaningful
    // rather than an oversight nobody ever makes.
    expect(template).toContain("location = /api/catalog");
    expect(template).toContain("location ^~ /api/community/");
    // The earlier finding was no carve-out at all. The 2026-11-03 amendment
    // authorizes a key-only path with a limit, still on the Admin upstream.
    expect(template).toMatch(
      /location = \/api\/mcp \{[^}]*limit_req zone=yoyi_mcp[^}]*proxy_pass http:\/\/yoyi_admin;/u,
    );
  });

  it("is a CONDITIONAL finding: this assertion is about the template, not about any deployed host", () => {
    // Recorded as an executable statement of scope so a later reader cannot
    // mistake the test above for evidence of a live exposure. No network call
    // is made by this suite, and none is authorized.
    const template = read("infra/production/nginx/yoyi.conf.template");
    expect(template).toContain("catalog.example.invalid");
  });

  it("records that the plugin's editorial_* and artvenn_* tools are gone", () => {
    // The 2026-11-29 Admin MCP consolidation amendment withdrew them: the native
    // admin_* tools are the one Admin MCP surface, and editorial batches keep the
    // REST key. This pins that so bringing them back is deliberate and reviewed.
    const mcp = read("apps/admin/src/mcp.ts");
    expect(mcp).not.toMatch(/editorial_[a-z]/u);
    expect(mcp).not.toMatch(/artvenn_[a-z]/u);
    expect(existsSync(path.join(root, "apps/admin/src/agent-admin"))).toBe(
      false,
    );
  });
});

describe("F1: the NEW connection surface fails closed", () => {
  it("keeps the closed door in the shipped plugin configuration", () => {
    // The plugin path admits no connection token since the retired presets went
    // (amendment 2026-11-29): the door is closed whatever the settings say, and
    // the login door's runtime is built only so a bad setting is named early.
    const mcp = read("apps/admin/src/mcp.ts");
    expect(mcp).toMatch(
      /overrideAuth: withKeyDoor\(connectionOverrideAuth\(\)\)/u,
    );
    expect(mcp).toContain("reportResourceRuntimeRefusal();");
    for (const environment of [
      {},
      { NODE_ENV: "development" },
      { AGENT_CONNECTIONS_ENABLED: "true" },
      { NODE_ENV: "production", AGENT_CONNECTIONS_ENABLED: "true" },
      { NODE_ENV: "test", AGENT_CONNECTIONS_ENABLED: "true" },
    ])
      expect(
        createResourceRuntime(environment as NodeJS.ProcessEnv),
      ).toBeNull();
  });

  it("refuses to compose a resource boundary it cannot configure exactly", async () => {
    // With the gate OPEN, every missing or unsafe setting is a refusal at
    // composition rather than a runtime branch inside a handler: the surface
    // is absent rather than present-and-hoping.
    const base = {
      NODE_ENV: "development",
      AGENT_CONNECTIONS_ENABLED: "true",
      AGENT_AUTHORIZATION_ISSUER: "http://auth.localhost:34620",
      AGENT_AUTHORIZATION_RESOURCE: "http://admin.localhost:3442/api/mcp",
      AGENT_AUTHORIZATION_ENVIRONMENT: "development",
      AGENT_AUTHORIZATION_CLIENTS: JSON.stringify([
        {
          clientId: "synthetic-loopback",
          family: "codex",
          label: "Local synthetic tool",
          redirectUris: ["http://127.0.0.1:44563/callback"],
        },
      ]),
      AGENT_RESOURCE_DATABASE_URL: "postgresql://x@127.0.0.1:5432/synthetic",
      AGENT_CONNECTION_WRAPPER_INDEX_KEY: "A".repeat(43) + "=",
      AGENT_CONNECTION_WRAPPER_SEAL_KEY: "B".repeat(43) + "=",
    };
    // The base composes, so each refusal below is its override's.
    const composed = createResourceRuntime(
      base as unknown as NodeJS.ProcessEnv,
    );
    expect(composed).not.toBeNull();
    await composed?.close();
    for (const override of [
      { AGENT_RESOURCE_DATABASE_URL: undefined },
      // A resource server reaching a database somewhere else is the first
      // step of exactly the exposure this milestone is fenced against.
      {
        AGENT_RESOURCE_DATABASE_URL:
          "postgresql://x@db.example.invalid:5432/synthetic",
      },
      { AGENT_AUTHORIZATION_ISSUER: undefined },
      // An issuer with a path is a DIFFERENT issuer from the one a token
      // claims, and the mismatch surfaces only as a refused valid token.
      { AGENT_AUTHORIZATION_ISSUER: "http://auth.localhost:34620/oauth" },
      { AGENT_AUTHORIZATION_RESOURCE: undefined },
      { AGENT_AUTHORIZATION_RESOURCE: "http://admin.localhost/api/mcp?a=1" },
      // A silently generated key would make every sealed wrapper unreadable,
      // which looks exactly like every connection being revoked at once.
      { AGENT_CONNECTION_WRAPPER_SEAL_KEY: undefined },
      // The closed list is read in Development too, now that it is the door's.
      { AGENT_AUTHORIZATION_CLIENTS: undefined },
      // And the two environment names have to agree.
      { AGENT_AUTHORIZATION_ENVIRONMENT: undefined },
    ])
      expect(() =>
        createResourceRuntime({
          ...base,
          ...override,
        } as unknown as NodeJS.ProcessEnv),
      ).toThrow();
  });

  it("keeps the admission rule free of the web framework, which is the whole point of the split", () => {
    // r14 split `admitGrant` out of `authorization.ts` for a MEASURED reason,
    // not a tidy one: `authorization.ts` imports `payload` at module scope for
    // one `catch`, so importing the admission rule dragged the framework into
    // the PostgreSQL test lane — 5.78s -> 7.52s of module loading, and 3/3
    // green became 1 failure in 3 as load-sensitive hooks tipped.
    //
    // Until this test existed, the only thing preventing that regression was
    // the comment explaining it. The re-review added a live `payload` import
    // back into `admission.ts` and nothing in 130 architecture tests or 401
    // postgres tests noticed.
    // Carry-forward C1: the r14 guard matched ONE SPELLING, and the review
    // measured two bypasses it stayed silent for -- `payload/shared` in this
    // file, and `payload` imported into `contracts.ts`, the second of which
    // restored the full regression (22.7ms -> 153.5ms) with the guard saying
    // nothing. So the closure is walked instead of one file being pattern
    // matched, and the package NAME is what is matched, not an exact string.
    //
    // Stated honestly, and narrower than my first wording, which an
    // independent review had to ask for TWICE because the edit that was
    // supposed to trim it never landed:
    //
    // this is the STATIC RELATIVE closure from the admission entry. Not the
    // loaded module graph — a plain-Node loader hook cannot walk
    // extensionless TypeScript imports — and NOT the first-party closure: a
    // bare workspace specifier such as `@moya/community-postgres` is neither
    // matched by `framework` nor followed, so a workspace package pulling the
    // framework in would leave this silent. `contracts.ts`, which this test
    // asserts it reaches, imports exactly such a specifier.
    //
    // What it does cover is every relative hop from the entry, which is where
    // both bypasses the r14 review measured actually lived.
    const framework =
      /^(?:payload|next|react|react-dom)(?:\/|$)|^@payloadcms\//u;
    const visited = new Set<string>();
    const pending = ["apps/admin/src/agent-connections/admission.ts"];
    const offenders: string[] = [];
    while (pending.length) {
      const relative = pending.pop();
      if (relative === undefined || visited.has(relative)) continue;
      visited.add(relative);
      const source = read(relative);
      for (const reference of extractModuleReferences(source)) {
        if (reference.typeOnly) continue;
        if (framework.test(reference.specifier)) {
          offenders.push(`${relative}: ${reference.specifier}`);
          continue;
        }
        if (!reference.specifier.startsWith(".")) continue;
        const base = path.posix.join(
          path.posix.dirname(relative),
          reference.specifier,
        );
        // `${base}` is tested AFTER the index forms on purpose: a relative
        // import of a directory would otherwise resolve to the directory
        // itself and `read()` would throw EISDIR. No such import exists
        // today, which is exactly why the order is easy to get wrong.
        const next = [
          `${base}.ts`,
          `${base}.tsx`,
          `${base}/index.ts`,
          `${base}/index.tsx`,
          base,
        ].find(
          (candidate) =>
            existsSync(path.join(root, candidate)) &&
            !statSync(path.join(root, candidate)).isDirectory(),
        );
        if (next !== undefined) pending.push(next);
      }
    }
    expect(offenders).toEqual([]);
    // The closure is real: it reaches past the entry file, which is where the
    // second measured bypass lived.
    expect(visited.size).toBeGreaterThan(1);
    expect(visited).toContain("apps/admin/src/agent-connections/contracts.ts");
    // And it must stay reachable without going through the index, which does
    // import the framework.
    const manifest = JSON.parse(read("apps/admin/package.json")) as {
      exports: Record<string, string>;
    };
    expect(manifest.exports["./agent-connections-admission"]).toBe(
      "./src/agent-connections/admission.ts",
    );
  });

  it("requires development AND an explicit opt-in in the composition gate", () => {
    const composition = read("apps/admin/src/agent-connections/composition.ts");
    expect(composition).toContain('environment.NODE_ENV === "development"');
    expect(composition).toContain(
      'environment[CONNECTIONS_ENABLED_SETTING] === "true"',
    );
    // Both, never either.
    expect(composition).toMatch(/development"\s*&&/u);
  });
});

/**
 * Issue #355, the login door (amendment 2026-11-05). One setting per environment
 * composes it. Since the 2026-11-29 Admin MCP consolidation amendment it is the
 * only connection surface: the `read-only` and `management` presets and the
 * plugin's `artvenn_*` tools are retired, and the plugin path admits no token.
 */
describe("the login door's gate", () => {
  const managed =
    "postgresql://x@db.example.invalid:5432/synthetic?sslmode=verify-full";
  const productionDoor: Record<string, string | undefined> = {
    NODE_ENV: "production",
    ADMIN_MCP_OAUTH_ENABLED: "true",
    CMS_ENVIRONMENT: "production",
    AGENT_AUTHORIZATION_ISSUER: "https://auth.artvenn.invalid",
    AGENT_AUTHORIZATION_RESOURCE: "https://admin.artvenn.invalid/api/mcp",
    AGENT_AUTHORIZATION_CLIENTS: JSON.stringify([
      {
        clientId: "https://tool.artvenn.invalid/oauth/client.json",
        family: "synthetic",
        label: "Synthetic tool",
        callbackPolicy: "hosted-https",
        redirectUris: ["https://tool.artvenn.invalid/callback"],
      },
    ]),
    AGENT_RESOURCE_DATABASE_URL: managed,
    AGENT_CONNECTION_WRAPPER_INDEX_KEY: "A".repeat(43) + "=",
    AGENT_CONNECTION_WRAPPER_SEAL_KEY: "B".repeat(43) + "=",
  };
  const developmentDoor = {
    ...productionDoor,
    NODE_ENV: "development",
    ADMIN_MCP_OAUTH_ENABLED: undefined,
    AGENT_CONNECTIONS_ENABLED: "true",
    CMS_ENVIRONMENT: undefined,
    AGENT_AUTHORIZATION_ENVIRONMENT: "development",
    AGENT_RESOURCE_DATABASE_URL: "postgresql://x@127.0.0.1:5432/synthetic",
  };
  const compose = (
    base: Record<string, string | undefined>,
    override: Record<string, string | undefined> = {},
  ) => createResourceRuntime({ ...base, ...override } as NodeJS.ProcessEnv);
  const refusalOf = (
    base: Record<string, string | undefined>,
    override: Record<string, string | undefined>,
  ) => {
    try {
      compose(base, override);
    } catch (error) {
      return (error as { code?: string }).code;
    }
    return "COMPOSED";
  };

  // A CA file Production's door can read, so a refusal below is the one it names.
  let certificates: string;
  let authority: string;

  beforeAll(() => {
    certificates = mkdtempSync(path.join(tmpdir(), "resource-ca-"));
    authority = path.join(certificates, "authority.pem");
    execFileSync(
      "openssl",
      [
        "req",
        "-x509",
        "-newkey",
        "rsa:2048",
        "-nodes",
        "-keyout",
        path.join(certificates, "authority-key.pem"),
        "-out",
        authority,
        "-days",
        "1",
        "-subj",
        "/CN=synthetic-resource-ca",
      ],
      { stdio: "pipe" },
    );
    productionDoor.AGENT_DATABASE_SSL_CA_FILE = authority;
  });

  afterAll(() => {
    rmSync(certificates, { recursive: true, force: true });
  });

  afterEach(() => {
    vi.unstubAllEnvs();
    resetResourceRuntime();
    pools.configs.length = 0;
  });

  const stubAll = (settings: Record<string, string | undefined>) => {
    for (const [name, value] of Object.entries(settings))
      vi.stubEnv(name, value as string);
    resetResourceRuntime();
  };

  it("holds the closed list, hosted entries included, and refuses a bad one by name", async () => {
    const listed = compose(productionDoor)!.clients;
    expect([...listed.keys()]).toEqual([
      "https://tool.artvenn.invalid/oauth/client.json",
    ]);
    expect(
      listed.get("https://tool.artvenn.invalid/oauth/client.json")?.label,
    ).toBe("Synthetic tool");
    for (const [setting, code] of [
      [undefined, "CLIENTS_MALFORMED"],
      ["", "CLIENTS_MALFORMED"],
      ["not json", "CLIENTS_MALFORMED"],
      ["[]", "CLIENTS_REQUIRED"],
    ] as const)
      expect(
        refusalOf(productionDoor, { AGENT_AUTHORIZATION_CLIENTS: setting }),
      ).toBe(code);
    // Development reads the same list: there is no profile without one any more.
    expect(
      refusalOf(developmentDoor, { AGENT_AUTHORIZATION_CLIENTS: undefined }),
    ).toBe("CLIENTS_MALFORMED");
    const development = compose(developmentDoor);
    expect(development!.clients.size).toBe(1);
    await development?.close();
  });

  it("opens each environment on its own setting, and never on the other's", () => {
    const table: readonly [Record<string, string>, boolean][] = [
      [{}, false],
      [{ ADMIN_MCP_OAUTH_ENABLED: "true" }, false],
      [{ AGENT_CONNECTIONS_ENABLED: "true" }, false],
      [{ NODE_ENV: "development" }, false],
      [{ NODE_ENV: "development", ADMIN_MCP_OAUTH_ENABLED: "true" }, false],
      [{ NODE_ENV: "development", AGENT_CONNECTIONS_ENABLED: "true" }, true],
      [{ NODE_ENV: "development", AGENT_CONNECTIONS_ENABLED: "1" }, false],
      [{ NODE_ENV: "production" }, false],
      [{ NODE_ENV: "production", AGENT_CONNECTIONS_ENABLED: "true" }, false],
      [{ NODE_ENV: "production", ADMIN_MCP_OAUTH_ENABLED: "true" }, true],
      [{ NODE_ENV: "production", ADMIN_MCP_OAUTH_ENABLED: "1" }, false],
      [{ NODE_ENV: "production", ADMIN_MCP_OAUTH_ENABLED: "false" }, false],
      [
        {
          NODE_ENV: "test",
          ADMIN_MCP_OAUTH_ENABLED: "true",
          AGENT_CONNECTIONS_ENABLED: "true",
        },
        false,
      ],
    ];
    for (const [settings, open] of table)
      expect([
        settings,
        oauthSurfaceEnabled(settings as NodeJS.ProcessEnv),
      ]).toEqual([settings, open]);
  });

  it("composes the door in Production on its setting alone", async () => {
    const runtime = compose(productionDoor);
    expect(runtime).not.toBeNull();
    expect(runtime?.issuer).toBe("https://auth.artvenn.invalid");
    expect(runtime?.resource).toBe("https://admin.artvenn.invalid/api/mcp");
    expect(runtime?.environment).toBe("production");
    await runtime?.close();
    expect(
      compose(productionDoor, { ADMIN_MCP_OAUTH_ENABLED: "false" }),
    ).toBeNull();
    expect(
      compose(productionDoor, {
        ADMIN_MCP_OAUTH_ENABLED: undefined,
        AGENT_CONNECTIONS_ENABLED: "true",
      }),
    ).toBeNull();
  });

  it("keeps the plugin path closed in Production with the door fully configured", async () => {
    stubAll(productionDoor);
    // The door really is up, so null below is the gate and not a refusal.
    const door = resourceRuntime();
    expect(door).not.toBeNull();
    const report = vi.fn();
    reportResourceRuntimeRefusal(report);
    expect(report).not.toHaveBeenCalled();
    // Refused by the closed door, and never handed on as an API key.
    const legacy = vi.fn(async () => ({}) as never);
    await expect(
      connectionOverrideAuth()(
        {
          headers: new Headers({
            Authorization: ["Bearer", `${CONNECTION_TOKEN_PREFIX}door`].join(
              " ",
            ),
          }),
        } as never,
        legacy,
      ),
    ).rejects.toThrow();
    expect(legacy).not.toHaveBeenCalled();
    await door?.close();
  });

  it("keeps the plugin path null in Production with only AGENT_CONNECTIONS_ENABLED on", () => {
    stubAll({
      ...productionDoor,
      ADMIN_MCP_OAUTH_ENABLED: undefined,
      AGENT_CONNECTIONS_ENABLED: "true",
    });
    expect(connectionsEnabled()).toBe(false);
    expect(oauthSurfaceEnabled()).toBe(false);
    expect(resourceRuntime()).toBeNull();
    const report = vi.fn();
    reportResourceRuntimeRefusal(report);
    expect(report).not.toHaveBeenCalled();
  });

  it("closes the plugin path in Development too: the door alone admits a token", async () => {
    stubAll(developmentDoor);
    const report = vi.fn();
    reportResourceRuntimeRefusal(report);
    expect(report).not.toHaveBeenCalled();
    expect(resourceRuntime()).not.toBeNull();
    const legacy = vi.fn(async () => ({}) as never);
    await expect(
      connectionOverrideAuth()(
        {
          headers: new Headers({
            Authorization: ["Bearer", `${CONNECTION_TOKEN_PREFIX}dev`].join(
              " ",
            ),
          }),
        } as never,
        legacy,
      ),
    ).rejects.toThrow();
    expect(legacy).not.toHaveBeenCalled();
    await resourceRuntime()?.close();
  });

  it("reports a bad setting when the Payload config loads, and leaves the rest of it running", () => {
    stubAll({ ...productionDoor, AGENT_RESOURCE_DATABASE_URL: undefined });
    const report = vi.fn();
    expect(reportResourceRuntimeRefusal(report)).toBeUndefined();
    expect(report.mock.calls).toEqual([["RESOURCE_DATABASE_REQUIRED"]]);
  });

  it("keeps the refusal, so a request never rebuilds the runtime", () => {
    stubAll({ ...productionDoor, AGENT_RESOURCE_DATABASE_URL: undefined });
    let first: unknown;
    try {
      resourceRuntime();
    } catch (error) {
      first = error;
    }
    expect(first).toMatchObject({ code: "RESOURCE_DATABASE_REQUIRED" });
    vi.stubEnv("AGENT_RESOURCE_DATABASE_URL", managed);
    expect(() => resourceRuntime()).toThrow(first as Error);
    let second: unknown;
    try {
      resourceRuntime();
    } catch (error) {
      second = error;
    }
    expect(second).toBe(first);
    expect(pools.configs).toEqual([]);
  });

  it("gives the one preset its own scope, and no Backend scope", () => {
    expect(PRESET_SCOPES.operator).toEqual([]);
    expect(PRESET_CAPABILITY_SCOPES.operator).toEqual(["artvenn:admin"]);
    expect(connectionPresetSchema.options).toEqual(["operator"]);
    // What a row may still say, read and refused, never granted.
    expect(storedConnectionPresetSchema.options).toEqual([
      "read-only",
      "management",
      "operator",
    ]);
  });

  it("drops the loopback refusal in Production and requires verify-full by its exact spelling", async () => {
    const base = "postgresql://x@db.example.invalid:5432/synthetic";
    for (const query of [
      "",
      "?sslmode=disable",
      "?sslmode=require",
      "?sslmode=verify-ca",
      "?sslmode=verify-full&sslmode=disable",
      "?sslmode=disable&sslmode=verify-full",
      "?sslmode=verify-full&host=elsewhere.invalid",
      "?sslrootcert=/tmp/x&sslmode=verify-full",
    ])
      expect([
        query,
        refusalOf(productionDoor, {
          AGENT_RESOURCE_DATABASE_URL: `${base}${query}`,
        }),
      ]).toEqual([query, "RESOURCE_DATABASE_TLS_REQUIRED"]);
    // Loopback is not an exemption from TLS in Production, as it is not a reason
    // to refuse one.
    expect(
      refusalOf(productionDoor, {
        AGENT_RESOURCE_DATABASE_URL: "postgresql://x@127.0.0.1:5432/synthetic",
      }),
    ).toBe("RESOURCE_DATABASE_TLS_REQUIRED");
    const runtime = compose(productionDoor);
    expect(pools.configs.at(-1)).toMatchObject({
      max: 4,
      ssl: { rejectUnauthorized: true, ca: readFileSync(authority, "utf8") },
    });
    expect(
      (pools.configs.at(-1) as { connectionString: string }).connectionString,
    ).not.toContain("sslmode");
    await runtime?.close();
    expect(
      refusalOf(developmentDoor, {
        AGENT_RESOURCE_DATABASE_URL: managed,
      }),
    ).toBe("RESOURCE_DATABASE_NOT_LOOPBACK");
  });

  it("refuses a Production door with no CA file, or one it cannot use, by name", async () => {
    for (const unset of [undefined, ""])
      expect(
        refusalOf(productionDoor, { AGENT_DATABASE_SSL_CA_FILE: unset }),
      ).toBe("RESOURCE_DATABASE_CA_REQUIRED");
    const junk = path.join(certificates, "junk.pem");
    writeFileSync(junk, "not a certificate");
    for (const file of [junk, path.join(certificates, "absent.pem")])
      expect(
        refusalOf(productionDoor, { AGENT_DATABASE_SSL_CA_FILE: file }),
      ).toBe("RESOURCE_DATABASE_REFUSED");

    // Development's loopback database has no TLS, so nothing there reads it.
    for (const file of [junk, undefined]) {
      const local = compose(developmentDoor, {
        AGENT_DATABASE_SSL_CA_FILE: file,
      });
      expect(pools.configs.at(-1)).toMatchObject({ max: 4, ssl: false });
      await local?.close();
    }
  });

  it("names a wrapper key it cannot use, and says nothing of its value", () => {
    const short = randomBytes(16).toString("base64");
    for (const [name, value] of [
      ["AGENT_CONNECTION_WRAPPER_INDEX_KEY", undefined],
      ["AGENT_CONNECTION_WRAPPER_SEAL_KEY", undefined],
      ["AGENT_CONNECTION_WRAPPER_SEAL_KEY", ""],
      ["AGENT_CONNECTION_WRAPPER_INDEX_KEY", short],
    ] as const) {
      expect(refusalOf(productionDoor, { [name]: value })).toBe(
        "WRAPPER_KEY_REFUSED",
      );
      let thrown: unknown;
      try {
        compose(productionDoor, { [name]: value });
      } catch (error) {
        thrown = error;
      }
      expect((thrown as Error).message).toBe(
        "agent resource runtime refused: WRAPPER_KEY_REFUSED",
      );
    }
    stubAll({
      ...productionDoor,
      AGENT_CONNECTION_WRAPPER_INDEX_KEY: short,
    });
    const report = vi.fn();
    reportResourceRuntimeRefusal(report);
    expect(report.mock.calls).toEqual([["WRAPPER_KEY_REFUSED"]]);
  });

  it("gives its pool a query timeout, and gives up on a database that goes silent", async () => {
    // Just enough of the protocol for a connect to finish, then nothing, ever.
    const silent = createServer((socket) => {
      socket.on("error", () => undefined);
      socket.once("data", () => {
        const authenticationOk = [0x52, 0, 0, 0, 8, 0, 0, 0, 0];
        const readyForQuery = [0x5a, 0, 0, 0, 5, 0x49];
        socket.write(Buffer.from([...authenticationOk, ...readyForQuery]));
      });
    });
    await new Promise<void>((resolve) =>
      silent.listen(0, "127.0.0.1", resolve),
    );
    try {
      const { port } = silent.address() as AddressInfo;
      const runtime = compose(developmentDoor, {
        AGENT_RESOURCE_DATABASE_URL: `postgresql://x@127.0.0.1:${port}/synthetic`,
      });
      expect(
        (pools.configs.at(-1) as { connectionString: string }).connectionString,
      ).toContain("query_timeout=5000");
      expect(
        (pools.configs.at(-1) as { connectionString: string }).connectionString,
      ).toContain("statement_timeout=4000");
      await expect(
        runtime?.verifyAccessToken(`${CONNECTION_TOKEN_PREFIX}silent`),
      ).rejects.toThrow("Query read timeout");
      await runtime?.close();
    } finally {
      await new Promise((resolve) => silent.close(resolve));
    }
  }, 15_000);

  it("forces the environment in Production, and compares it with the issuer's in Development", async () => {
    for (const [override, code] of [
      [{ CMS_ENVIRONMENT: undefined }, "ENVIRONMENT_DISAGREES_WITH_NODE_ENV"],
      [{ CMS_ENVIRONMENT: "synthetic" }, "ENVIRONMENT_DISAGREES_WITH_NODE_ENV"],
    ] as const)
      expect([override, refusalOf(productionDoor, override)]).toEqual([
        override,
        code,
      ]);

    // In Production both sides are forced to `production`, so `admin.env` needs no
    // copy of the issuer's setting and a stray one decides nothing.
    for (const copy of [undefined, "production", "development"]) {
      const production = compose(productionDoor, {
        AGENT_AUTHORIZATION_ENVIRONMENT: copy,
      });
      expect(production?.environment).toBe("production");
      await production?.close();
    }

    expect(
      refusalOf(developmentDoor, {
        CMS_ENVIRONMENT: "synthetic",
        AGENT_AUTHORIZATION_ENVIRONMENT: "development",
      }),
    ).toBe("ENVIRONMENT_DISAGREES_WITH_ISSUER");
    expect(
      refusalOf(developmentDoor, {
        CMS_ENVIRONMENT: "synthetic",
        AGENT_AUTHORIZATION_ENVIRONMENT: undefined,
      }),
    ).toBe("ENVIRONMENT_DISAGREES_WITH_ISSUER");
    const agreeing = compose(developmentDoor);
    expect(agreeing?.environment).toBe("development");
    await agreeing?.close();
  });

  it("requires https on the issuer and the resource in Production only", async () => {
    for (const name of [
      "AGENT_AUTHORIZATION_ISSUER",
      "AGENT_AUTHORIZATION_RESOURCE",
    ])
      expect(
        refusalOf(productionDoor, {
          [name]:
            name === "AGENT_AUTHORIZATION_ISSUER"
              ? "http://auth.artvenn.invalid"
              : "http://admin.artvenn.invalid/api/mcp",
        }),
      ).toBe("PRODUCTION_HTTPS_REQUIRED");
    const local = compose(developmentDoor, {
      AGENT_AUTHORIZATION_ISSUER: "http://auth.localhost:34620",
      AGENT_AUTHORIZATION_RESOURCE: "http://admin.localhost:3442/api/mcp",
    });
    expect(local).not.toBeNull();
    await local?.close();
  });
});
