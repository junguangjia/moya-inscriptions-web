import {
  CONNECTION_TOKEN_PREFIX,
  admitGrant,
  admitScopeClaim,
  canonicalCapabilityScopes,
  canonicalScopes,
  isCimdClientId,
  isPreregisteredClientId,
  oauthClientIdSchema,
  connectionOverrideAuth,
  connectionsEnabled,
  verifyConnection,
} from "admin/agent-connections";

import { describe, expect, it, vi } from "vitest";

import type {
  AgentConnection,
  ConnectionRecord,
  ConsentSnapshot,
  VerifiedGrant,
} from "admin/agent-connections";
import type { PayloadRequest } from "payload";

/**
 * Agent Connections V1 (Issue #141 r9): the authentication boundary for a
 * browser-consented connection.
 *
 * These regressions exist because the dangerous failures here are all
 * "succeeds when it should not": a revoked token that still works, a token
 * that widens or narrows its consent, a forged connection token that gets
 * retried as an API key, or an OAuth failure that quietly lands on an Owner
 * session. `operator` is the one preset (amendment 2026-11-29); a row under a
 * retired preset is refused by name.
 */

const ISSUER = "https://auth.artvenn.invalid";
const RESOURCE = "https://admin.artvenn.invalid/api/mcp";
const ENVIRONMENT = "development";
const CLIENT_ID = "artvenn-claude-desktop-01";
/** The canonical scope set an operator token must carry. Nothing more, nothing less. */
const OPERATOR_SCOPES = ["artvenn:admin"];
/** The Backend's internal seven, which a token must never name. */
const INTERNAL_SCOPES = ["comments:read", "content:read", "users:read"];

const connection = (
  overrides: Partial<AgentConnection> = {},
): AgentConnection => ({
  id: "conn-1",
  principalLabel: "agent-phone",
  humanAccountId: "user-owner",
  client: "claude",
  environment: ENVIRONMENT,
  oauthClientId: CLIENT_ID,
  consentedAt: "2026-09-18T00:00:00Z",
  preset: "operator",
  status: "authorized",
  generation: 3,
  revokedAt: null,
  ...overrides,
});

/**
 * The frozen consent snapshot. r14 moved identity here: `admitGrant` reads
 * the subject, the client and the consented preset off this row rather than
 * off the connection, whose own copies stay writable by design.
 *
 * It defaults to AGREEING with the connection, so a test that wants a
 * mismatch has to say which side moved — which is the distinction the change
 * exists to make visible.
 */
const consent = (
  overrides: Partial<ConsentSnapshot> = {},
  from: AgentConnection = connection(),
): ConsentSnapshot => ({
  grantId: "g-1",
  connectionId: from.id,
  generationAtConsent: from.generation,
  oauthClientId: from.oauthClientId,
  humanSubject: from.humanAccountId,
  issuer: ISSUER,
  resource: RESOURCE,
  presetAtConsent: from.preset,
  // Defaults to the canonical set for the preset, so a test wanting an
  // incoherent consent has to say so deliberately.
  capabilityScopes: OPERATOR_SCOPES,
  consentedAt: from.consentedAt ?? "2026-09-18T00:00:00Z",
  ...overrides,
});

/** What the store hands the boundary. */
const record = (
  from: AgentConnection = connection(),
  grantOverrides: Partial<ConsentSnapshot> | null = {},
): ConnectionRecord => ({
  connection: from,
  grant: grantOverrides === null ? null : consent(grantOverrides, from),
});

const grant = (overrides: Partial<VerifiedGrant> = {}): VerifiedGrant => ({
  connectionId: "conn-1",
  subject: "user-owner",
  clientId: CLIENT_ID,
  resource: RESOURCE,
  issuer: ISSUER,
  scopes: OPERATOR_SCOPES,
  generation: 3,
  expiresAt: "2099-01-01T00:00:00Z",
  ...overrides,
});

const expected = {
  issuer: ISSUER,
  resource: RESOURCE,
  environment: ENVIRONMENT,
};

const request = (authorization?: string): PayloadRequest =>
  ({
    headers: new Headers(
      authorization === undefined ? {} : { Authorization: authorization },
    ),
  }) as unknown as PayloadRequest;

const token = (suffix = "good") => `${CONNECTION_TOKEN_PREFIX}${suffix}`;
/** Composed rather than written out, so no fixture reads as a credential. */
const header = (value: string) => ["Bearer", value].join(" ");
const notOurs = ["ordinary", "payload", "api", "key"].join("-");

/** The door's rule for one presented token, with a verifier the test chooses. */
const verify = (verified: unknown) =>
  verifyConnection(
    {
      verifyAccessToken: async () => verified as VerifiedGrant,
      readConnection: async () => record(),
      ...expected,
    },
    "presented",
  );

describe("admitGrant", () => {
  it("admits a current grant whose issuer, resource, environment and generation all agree", () => {
    expect(
      admitGrant(grant(), record(connection()), expected).connection.id,
    ).toBe("conn-1");
  });

  it("refuses a token minted by another issuer, so a look-alike authorization server cannot mint access", () => {
    expect(() =>
      admitGrant(
        grant({ issuer: "https://evil.invalid" }),
        record(connection()),
        expected,
      ),
    ).toThrow("CONNECTION_ISSUER_MISMATCH");
  });

  it("refuses a token addressed to another resource, so a token for a different ArtVenn endpoint is not replayable here", () => {
    expect(() =>
      admitGrant(
        grant({ resource: "https://other.invalid/api/mcp" }),
        record(connection()),
        expected,
      ),
    ).toThrow("CONNECTION_RESOURCE_MISMATCH");
  });

  it("refuses a grant for a connection in another environment", () => {
    expect(() =>
      admitGrant(
        grant(),
        record(connection({ environment: "production" })),
        expected,
      ),
    ).toThrow("CONNECTION_ENVIRONMENT_MISMATCH");
  });

  it("refuses a missing connection rather than inventing one", () => {
    expect(() => admitGrant(grant(), null, expected)).toThrow(
      "CONNECTION_NOT_FOUND",
    );
  });

  it("refuses a revoked connection even while its token is unexpired", () => {
    expect(() =>
      admitGrant(
        grant(),
        record(
          connection({ status: "revoked", revokedAt: "2026-09-18T00:00:00" }),
        ),
        expected,
      ),
    ).toThrow("CONNECTION_REVOKED");
  });

  it("refuses a connection still awaiting consent, so a grant cannot precede the human", () => {
    expect(() =>
      admitGrant(
        grant(),
        record(connection({ status: "awaiting-consent" })),
        expected,
      ),
    ).toThrow("CONNECTION_NOT_AUTHORIZED");
  });

  it("refuses a token from a previous generation: disconnect denies an unexpired token without waiting for a clock", () => {
    expect(() =>
      admitGrant(
        grant({ generation: 2 }),
        record(connection({ generation: 3 })),
        expected,
      ),
    ).toThrow("CONNECTION_GENERATION_STALE");
  });

  it("refuses a token whose connection id disagrees with the record it resolved", () => {
    expect(() =>
      admitGrant(grant(), record(connection({ id: "conn-2" })), expected),
    ).toThrow("CONNECTION_MISMATCH");
  });
});

describe("verifyConnection", () => {
  const OPERATOR_CLIENT = "https://claude.ai/oauth/mcp-oauth-client-metadata";
  const operator = connection({
    preset: "operator",
    client: "claude",
    oauthClientId: OPERATOR_CLIENT,
  });
  const operatorGrant = grant({
    clientId: OPERATOR_CLIENT,
    scopes: ["artvenn:admin"],
  });
  const dependencies = (
    verified: unknown,
    stored: ConnectionRecord | null = record(operator),
  ) => ({
    verifyAccessToken: vi.fn(async () => verified as VerifiedGrant),
    readConnection: vi.fn(async () => stored),
    ...expected,
    recordRefusal: vi.fn(),
    recordVerified: vi.fn(),
  });

  it("admits an operator connection and leaves the observation to its caller", async () => {
    const door = dependencies(operatorGrant);
    const admitted = await verifyConnection(door, "presented");
    expect(door.verifyAccessToken).toHaveBeenCalledWith("presented");
    expect(door.readConnection).toHaveBeenCalledWith("conn-1");
    expect(admitted.connection.id).toBe("conn-1");
    expect(admitted.consent.presetAtConsent).toBe("operator");
    expect(door.recordVerified).not.toHaveBeenCalled();
    expect(door.recordRefusal).not.toHaveBeenCalled();
  });

  it.each([
    ["a token nobody knows", null, undefined, "CONNECTION_TOKEN_INVALID"],
    [
      "a claim that does not parse",
      { ...operatorGrant, extra: true },
      undefined,
      "CONNECTION_GRANT_MALFORMED",
    ],
    [
      "a read-only scope on an operator consent",
      { ...operatorGrant, scopes: ["artvenn:read"] },
      undefined,
      "CONNECTION_SCOPE_MISMATCH",
    ],
    [
      "a stale generation",
      { ...operatorGrant, generation: 2 },
      undefined,
      "CONNECTION_GENERATION_STALE",
    ],
    [
      "a revoked connection",
      operatorGrant,
      record({
        ...operator,
        status: "revoked",
        revokedAt: "2026-09-19T00:00:00Z",
      }),
      "CONNECTION_REVOKED",
    ],
    ["a missing connection", operatorGrant, null, "CONNECTION_NOT_FOUND"],
    [
      "a connection consented under a retired preset",
      operatorGrant,
      record({ ...operator, preset: "read-only" }),
      "CONNECTION_PRESET_RETIRED",
    ],
  ] as const)(
    "refuses %s with its own code",
    async (_, verified, stored, code) => {
      await expect(
        verifyConnection(dependencies(verified, stored), "presented"),
      ).rejects.toMatchObject({ code });
    },
  );

  it("lets a store failure through for its caller to shape", async () => {
    const outage = new Error("store unavailable");
    const door = dependencies(operatorGrant);
    door.readConnection.mockRejectedValueOnce(outage);
    await expect(verifyConnection(door, "presented")).rejects.toBe(outage);
  });
});

describe("the plugin path's closed door", () => {
  it("is off unless BOTH development and the explicit opt-in hold", () => {
    expect(connectionsEnabled({ NODE_ENV: "development" } as never)).toBe(
      false,
    );
    expect(
      connectionsEnabled({ AGENT_CONNECTIONS_ENABLED: "true" } as never),
    ).toBe(false);
    expect(
      connectionsEnabled({
        NODE_ENV: "production",
        AGENT_CONNECTIONS_ENABLED: "true",
      } as never),
    ).toBe(false);
    expect(
      connectionsEnabled({
        NODE_ENV: "development",
        AGENT_CONNECTIONS_ENABLED: "true",
      } as never),
    ).toBe(true);
  });

  // The plugin path admitted connection tokens for the retired `read-only` and
  // `management` presets. It admits none now: a connection token is the login
  // door's, which runs before the plugin.
  it("refuses any connection token outright, instead of quietly trying it as an API key", async () => {
    for (const presented of [token("forged"), token()]) {
      const legacy = vi.fn(async () => ({ user: { id: "legacy" } }) as never);
      await expect(
        connectionOverrideAuth()(request(header(presented)), legacy),
      ).rejects.toMatchObject({ name: "UnauthorizedError" });
      expect(legacy).not.toHaveBeenCalled();
    }
  });

  it("leaves API-key callers working", async () => {
    const legacy = vi.fn(async () => ({ user: { id: "legacy" } }) as never);
    await connectionOverrideAuth()(request(header(notOurs)), legacy);
    expect(legacy).toHaveBeenCalledOnce();
  });

  it("leaves a request with no credential to the API-key resolver's own refusal", async () => {
    const legacy = vi.fn(async () => {
      throw new Error("UNAUTHORIZED");
    });
    await expect(
      connectionOverrideAuth()(request(), legacy as never),
    ).rejects.toThrow("UNAUTHORIZED");
    expect(legacy).toHaveBeenCalledOnce();
  });
});

describe("r10 §3.1 — the token subject must be the consenting human", () => {
  it("admits a grant whose subject is the connection's human", () => {
    expect(
      admitGrant(
        grant({ subject: "user-owner" }),
        record(connection()),
        expected,
      ).connection.id,
    ).toBe("conn-1");
  });

  it("refuses a validly signed token issued for a different human", () => {
    expect(() =>
      admitGrant(
        grant({ subject: "user-someone-else" }),
        record(connection()),
        expected,
      ),
    ).toThrow("CONNECTION_SUBJECT_MISMATCH");
  });
});

describe("r10 §3.2 — the exact registered OAuth client, not the vendor family", () => {
  it("admits a grant from the exact authorized client", () => {
    expect(
      admitGrant(grant(), record(connection()), expected).consent.oauthClientId,
    ).toBe(CLIENT_ID);
  });

  it("refuses another registered client even when human, connection, issuer, resource and generation all match", () => {
    expect(() =>
      admitGrant(
        grant({ clientId: "artvenn-claude-desktop-02" }),
        record(connection()),
        expected,
      ),
    ).toThrow("CONNECTION_CLIENT_MISMATCH");
  });

  it("does not accept the descriptive family label as a client identity", () => {
    expect(() =>
      admitGrant(grant({ clientId: "claude" }), record(connection()), expected),
    ).toThrow("CONNECTION_CLIENT_MISMATCH");
  });
});

describe("r10 §3.3 — exact scope agreement", () => {
  const refuse = (scopes: unknown) =>
    expect(() =>
      admitGrant(
        grant({ scopes: scopes as string[] }),
        record(connection()),
        expected,
      ),
    ).toThrow("CONNECTION_SCOPE_MISMATCH");

  it("accepts the canonical set for the preset", () => {
    expect(
      admitGrant(
        grant({ scopes: OPERATOR_SCOPES }),
        record(connection()),
        expected,
      ).connection.id,
    ).toBe("conn-1");
  });

  it("accepts the canonical set in any order, because both sides normalize", () => {
    expect(
      admitGrant(
        grant({ scopes: ["offline_access", "artvenn:admin"] }),
        record(connection()),
        expected,
      ).connection.id,
    ).toBe("conn-1");
  });

  it("refuses an extra capability scope", () => {
    refuse([...OPERATOR_SCOPES, "artvenn:manage"]);
  });

  it("refuses a missing capability scope", () => {
    refuse(["offline_access"]);
  });

  it("refuses a duplicated scope rather than collapsing it", () => {
    refuse([...OPERATOR_SCOPES, "artvenn:admin"]);
  });

  it("refuses an unknown scope", () => {
    refuse([...OPERATOR_SCOPES, "admin:everything"]);
  });

  it("refuses an empty claim: absent scopes never inherit the preset", () => {
    refuse([]);
  });

  it("refuses a malformed claim", () => {
    refuse(undefined);
    refuse("artvenn:admin");
    refuse([" artvenn:admin"]);
    refuse([1, 2, 3]);
  });

  it("refuses the retired read-only and management capability sets", () => {
    refuse(["artvenn:read"]);
    refuse(["artvenn:manage", "artvenn:read"]);
  });
});

describe("r10 review finding 6 — token freshness is checked here", () => {
  it("refuses an expired token even when every other binding agrees", () => {
    expect(() =>
      admitGrant(
        grant({ expiresAt: "2020-01-01T00:00:00Z" }),
        record(connection()),
        expected,
      ),
    ).toThrow("CONNECTION_TOKEN_EXPIRED");
  });

  it("admits a token that has not expired yet", () => {
    expect(
      admitGrant(
        grant({ expiresAt: "2099-01-01T00:00:00Z" }),
        record(connection()),
        expected,
        new Date("2026-09-18T00:00:00Z"),
      ).connection.id,
    ).toBe("conn-1");
  });
});

describe("r10 re-review blocker — an unreadable expiry is an expired token", () => {
  it("refuses a JWT-style numeric exp, which Date.parse answers NaN for", async () => {
    // The value a real verifier is most likely to produce: JWT `exp` is a
    // NumericDate, i.e. a number. Written as a bare `<=`, the check was
    // skipped entirely and the grant admitted.
    await expect(verify({ ...grant(), expiresAt: 1789693200 })).rejects.toThrow(
      "CONNECTION_GRANT_MALFORMED",
    );
  });

  it("refuses an unparseable expiry string", () => {
    expect(() =>
      admitGrant(
        { ...grant(), expiresAt: "not-a-date" } as VerifiedGrant,
        record(),
        expected,
      ),
    ).toThrow("CONNECTION_TOKEN_EXPIRED");
  });

  it("refuses a missing expiry rather than treating it as no constraint", () => {
    const withoutExpiry: Record<string, unknown> = { ...grant() };
    delete withoutExpiry.expiresAt;
    expect(() =>
      admitGrant(withoutExpiry as unknown as VerifiedGrant, record(), expected),
    ).toThrow("CONNECTION_TOKEN_EXPIRED");
  });

  it("refuses a grant whose shape the verifier got wrong, before any comparison", async () => {
    await expect(verify({ connectionId: "conn-1" })).rejects.toThrow(
      "CONNECTION_GRANT_MALFORMED",
    );
  });
});

describe("r14 §4 — identity comes off the frozen consent, never off the connection", () => {
  it("refuses a token whose client matches the connection but not the consent", () => {
    // The attack this closes. `agent_connections.oauth_client_id` is writable
    // by design and no trigger freezes it, so anything that could rewrite the
    // connection row could previously make a foreign client's token admit by
    // simply editing the connection to agree with it. The grant cannot move.
    const rewritten = connection({ oauthClientId: "attacker-client" });
    expect(() =>
      admitGrant(
        grant({ clientId: "attacker-client" }),
        { connection: rewritten, grant: consent({}, connection()) },
        expected,
      ),
    ).toThrow("CONNECTION_CLIENT_MISMATCH");
  });

  it("refuses a token whose subject matches the connection but not the consent", () => {
    const rewritten = connection({ humanAccountId: "user-other" });
    expect(() =>
      admitGrant(
        grant({ subject: "user-other" }),
        { connection: rewritten, grant: consent({}, connection()) },
        expected,
      ),
    ).toThrow("CONNECTION_SUBJECT_MISMATCH");
  });

  it("still admits when the frozen consent is the one that agrees", () => {
    // The same rewrite, with a token minted under the consent that is
    // actually recorded, is admitted — so the refusals above are about the
    // SOURCE of identity, not about rejecting everything.
    const rewritten = connection({ oauthClientId: "attacker-client" });
    expect(
      admitGrant(
        grant(),
        { connection: rewritten, grant: consent({}, connection()) },
        expected,
      ).connection.id,
    ).toBe("conn-1");
  });

  it("refuses a connection with no consent as ungranted, not as missing", () => {
    // A real record behind a misleading code is worse than a refusal: the
    // operator reading diagnostics would go looking for a connection that is
    // sitting right there, awaiting consent.
    expect(() =>
      admitGrant(grant(), { connection: connection(), grant: null }, expected),
    ).toThrow("CONNECTION_CONSENT_MISSING");
  });

  it("refuses a consent whose frozen scopes disagree with its own preset", () => {
    // `capability_scopes` is the one column recording what the human actually
    // approved at the provider, and until r14 authorization never read it —
    // the expected set was derived from the preset alone, so a grant that
    // disagreed with itself would have been admitted without comment.
    expect(() =>
      admitGrant(
        grant(),
        {
          connection: connection(),
          grant: consent({ capabilityScopes: ["artvenn:manage"] }),
        },
        expected,
      ),
    ).toThrow("CONNECTION_CONSENT_INCOHERENT");
  });

  it("refuses a consent snapshot belonging to another connection", () => {
    expect(() =>
      admitGrant(
        grant(),
        {
          connection: connection(),
          grant: consent({ connectionId: "conn-2" }),
        },
        expected,
      ),
    ).toThrow("CONNECTION_CONSENT_MISMATCH");
  });

  it("takes the preset from the consent: an edited connection moves nothing, a retired grant admits nothing", () => {
    // A preset edited on the connection without a new consent neither widens
    // nor stops a token, as with identity; a grant frozen under a retired
    // preset admits nothing at all.
    expect(
      admitGrant(
        grant(),
        {
          connection: connection({ preset: "management" }),
          grant: consent({}, connection()),
        },
        expected,
      ).connection.id,
    ).toBe("conn-1");
    expect(() =>
      admitGrant(
        grant(),
        {
          connection: connection(),
          grant: consent({ presetAtConsent: "read-only" }),
        },
        expected,
      ),
    ).toThrow("CONNECTION_PRESET_RETIRED");
  });
});

describe("r11 §3 — capability scopes, protocol scopes and Backend scopes are three vocabularies", () => {
  const admit = (scopes: unknown) =>
    admitGrant(
      grant({ scopes: scopes as string[] }),
      record(connection()),
      expected,
    );

  it("publishes a small external vocabulary, not the Backend's seven", () => {
    expect(canonicalCapabilityScopes("operator")).toEqual(["artvenn:admin"]);
  });

  it("refuses a token naming an internal Backend scope: those are not the external contract", () => {
    for (const internal of INTERNAL_SCOPES)
      expect(() => admit([internal])).toThrow("CONNECTION_SCOPE_MISMATCH");
    expect(() => admit([...OPERATOR_SCOPES, "operations:execute"])).toThrow(
      "CONNECTION_SCOPE_MISMATCH",
    );
  });

  it("accepts offline_access alongside the capability set, for the refresh lifecycle", () => {
    expect(admit(["artvenn:admin", "offline_access"]).connection.id).toBe(
      "conn-1",
    );
  });

  it("grants nothing for offline_access: it cannot stand in for a capability", () => {
    expect(() => admit(["offline_access"])).toThrow(
      "CONNECTION_SCOPE_MISMATCH",
    );
  });

  it("refuses openid, which is not on the protocol allowlist", () => {
    expect(() => admit(["artvenn:admin", "openid"])).toThrow(
      "CONNECTION_SCOPE_MISMATCH",
    );
    expect(() => admit(["artvenn:admin", "profile"])).toThrow(
      "CONNECTION_SCOPE_MISMATCH",
    );
  });

  it("refuses a duplicated protocol scope on the same terms as a duplicated capability", () => {
    expect(() =>
      admit(["artvenn:admin", "offline_access", "offline_access"]),
    ).toThrow("CONNECTION_SCOPE_MISMATCH");
  });

  it("classifies a claim into its two vocabularies, or refuses it whole", () => {
    expect(admitScopeClaim(["artvenn:admin", "offline_access"])).toEqual({
      capabilities: ["artvenn:admin"],
      protocol: ["offline_access"],
    });
    expect(admitScopeClaim(["artvenn:admin", "users:read"])).toBeNull();
    expect(admitScopeClaim([])).toBeNull();
  });

  it("keeps the Backend scopes derived from the preset, never read off the token", () => {
    // A retired management claim is refused, so there is no path by which a
    // claim could reach the Backend scope derivation; `operator` derives none.
    expect(() => admit(["artvenn:manage", "artvenn:read"])).toThrow(
      "CONNECTION_SCOPE_MISMATCH",
    );
    expect(canonicalScopes("operator")).toEqual([]);
  });
});

describe("r11 §4 — a CIMD client id is an HTTPS URL, not an identifier", () => {
  it("stores and matches a client id far longer than an identifier ceiling", () => {
    const cimd = `https://client.example.invalid/${"a".repeat(400)}/metadata.json`;
    expect(cimd.length).toBeGreaterThan(256);
    expect(
      admitGrant(
        grant({ clientId: cimd }),
        record(connection({ oauthClientId: cimd })),
        expected,
      ).connection.id,
    ).toBe("conn-1");
  });

  it("still refuses a different metadata URL from the same vendor", () => {
    const mine = "https://client.example.invalid/a/metadata.json";
    const theirs = "https://client.example.invalid/b/metadata.json";
    expect(() =>
      admitGrant(
        grant({ clientId: theirs }),
        record(connection({ oauthClientId: mine })),
        expected,
      ),
    ).toThrow("CONNECTION_CLIENT_MISMATCH");
  });
});

describe("r12 §4.1 — client identity in two explicit forms, bounded by real bytes", () => {
  it("measures the ceiling in UTF-8 bytes, not UTF-16 units", () => {
    // The r11 claim of a "1024-byte" ceiling was false in the permissive
    // direction: `.max(1024)` accepts 1024 accented characters, which are
    // 2048 bytes. This is the case that used to pass and must not.
    const twoThousandBytes = "\u00e9".repeat(1024);
    expect(twoThousandBytes.length).toBe(1024);
    expect(new TextEncoder().encode(twoThousandBytes).length).toBe(2048);
    expect(isPreregisteredClientId(twoThousandBytes)).toBe(false);
    expect(oauthClientIdSchema.safeParse(twoThousandBytes).success).toBe(false);
  });

  it("accepts a bounded opaque preregistered identifier", () => {
    expect(isPreregisteredClientId("artvenn-claude-desktop-01")).toBe(true);
    expect(
      oauthClientIdSchema.safeParse("artvenn-claude-desktop-01").success,
    ).toBe(true);
  });

  it("refuses control characters, padding and emptiness in an opaque identifier", () => {
    for (const bad of [
      "",
      " padded",
      "trailing ",
      `with${String.fromCharCode(0)}null`,
      `bell${String.fromCharCode(7)}`,
    ])
      expect(isPreregisteredClientId(bad), JSON.stringify(bad)).toBe(false);
  });

  it("accepts a canonical HTTPS CIMD metadata URL", () => {
    const cimd = "https://client.example.invalid/metadata.json";
    expect(isCimdClientId(cimd)).toBe(true);
    expect(oauthClientIdSchema.safeParse(cimd).success).toBe(true);
  });

  it("refuses a CIMD URL carrying userinfo, because that is a credential in an identifier", () => {
    // Composed rather than written out: a literal credentialed URL is worth
    // blocking even in a test, and the credential check is right to say so.
    const userinfo = ["someone", "opaque-value"].join(":");
    expect(
      isCimdClientId(
        `https://${userinfo}@client.example.invalid/metadata.json`,
      ),
    ).toBe(false);
  });

  it("refuses a fragment, which is not part of the identity the provider recognizes", () => {
    expect(isCimdClientId("https://client.example.invalid/m.json#frag")).toBe(
      false,
    );
  });

  it("refuses a non-HTTPS metadata URL", () => {
    expect(isCimdClientId("http://client.example.invalid/m.json")).toBe(false);
    expect(isCimdClientId("file:///etc/passwd")).toBe(false);
  });

  it("refuses a non-canonical spelling rather than normalizing two spellings into one identity", () => {
    // `new URL` would happily canonicalise these; accepting them would make two
    // different presented strings match one stored identity.
    for (const nonCanonical of [
      "https://client.example.invalid/a/../metadata.json",
      "https://CLIENT.example.invalid/metadata.json",
      "https://client.example.invalid:443/metadata.json",
    ])
      expect(isCimdClientId(nonCanonical), nonCanonical).toBe(false);
  });

  it("bounds a CIMD URL by bytes too", () => {
    const long = `https://client.example.invalid/${"\u00e9".repeat(600)}`;
    expect(new TextEncoder().encode(long).length).toBeGreaterThan(1024);
    expect(isCimdClientId(long)).toBe(false);
  });

  it("rejects rather than truncates: a prefix of an identity is a different identity", () => {
    const full = `https://client.example.invalid/${"a".repeat(1100)}`;
    const parsed = oauthClientIdSchema.safeParse(full);
    expect(parsed.success).toBe(false);
    expect(parsed.success ? parsed.data : undefined).toBeUndefined();
  });

  it("still binds exactly: a CIMD id is matched whole against the connection", () => {
    const cimd = "https://client.example.invalid/metadata.json";
    expect(
      admitGrant(
        grant({ clientId: cimd }),
        record(connection({ oauthClientId: cimd })),
        expected,
      ).connection.id,
    ).toBe("conn-1");
  });
});
