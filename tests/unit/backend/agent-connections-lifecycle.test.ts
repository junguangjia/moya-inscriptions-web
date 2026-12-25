import {
  admitGrant,
  admitWrite,
  authorizeConnection,
  openConnection,
  reconnectConnection,
  reconsentConnection,
  revokeConnection,
} from "admin/agent-connections";
import { describe, expect, it } from "vitest";

import type {
  AgentConnection,
  ConnectionRecord,
  VerifiedGrant,
} from "admin/agent-connections";

/**
 * Agent Connections V1 (Issue #141 r9): connect, disconnect, reconnect.
 *
 * Disconnect is the requirement with the most ways to be quietly wrong — an
 * unexpired token that still works, a refresh that restores access, a live
 * session that keeps going, or a reconnect that resurrects what was revoked.
 * Each of those has a regression here.
 */

const ISSUER = "https://auth.artvenn.invalid";
const RESOURCE = "https://admin.artvenn.invalid/api/mcp";
const ENVIRONMENT = "development";
const CLIENT_ID = "artvenn-claude-desktop-01";
const OPERATOR_SCOPES = ["artvenn:admin"];
const AT = "2026-09-18T01:00:00Z";

const expected = {
  issuer: ISSUER,
  resource: RESOURCE,
  environment: ENVIRONMENT,
};

/**
 * What the store hands the boundary (r14 §4). The consent snapshot is derived
 * from the connection at the moment it is taken, which is what makes these
 * cases still mean what they said: a token minted under an older consent is
 * checked against THAT consent, not against whatever the connection says now.
 */
const asRecord = (connection: AgentConnection): ConnectionRecord => ({
  connection,
  grant: {
    grantId: `g-${connection.generation}`,
    connectionId: connection.id,
    generationAtConsent: connection.generation,
    oauthClientId: connection.oauthClientId,
    humanSubject: connection.humanAccountId,
    issuer: ISSUER,
    resource: RESOURCE,
    presetAtConsent: connection.preset,
    capabilityScopes: OPERATOR_SCOPES,
    consentedAt: connection.consentedAt ?? AT,
  },
});

const fresh = () =>
  openConnection({
    id: "conn-1",
    principalLabel: "agent-phone",
    humanAccountId: "user-owner",
    client: "claude",
    oauthClientId: CLIENT_ID,
    environment: ENVIRONMENT,
  });

const consent = (
  over: Partial<{
    humanAccountId: string;
    at: string;
  }> = {},
) => ({
  humanAccountId: over.humanAccountId ?? "user-owner",
  preset: "operator" as const,
  at: over.at ?? AT,
});

/** A token minted for a connection exactly as it stood at that moment. */
const tokenFor = (connection: AgentConnection): VerifiedGrant => ({
  connectionId: connection.id,
  subject: connection.humanAccountId,
  clientId: connection.oauthClientId,
  resource: RESOURCE,
  issuer: ISSUER,
  scopes: OPERATOR_SCOPES,
  generation: connection.generation,
  expiresAt: "2099-01-01T00:00:00Z",
});

describe("opening and consenting", () => {
  it("opens powerless: awaiting consent, at the one preset, and unable to mint anything", () => {
    const connection = fresh();
    expect(connection.status).toBe("awaiting-consent");
    expect(connection.preset).toBe("operator");
    expect(connection.generation).toBe(0);
  });

  it("refuses consent from somebody other than the bound human instead of re-pointing the connection", () => {
    expect(() =>
      authorizeConnection(fresh(), consent({ humanAccountId: "user-other" })),
    ).toThrow("CONNECTION_CONSENT_SUBJECT_MISMATCH");
  });

  it("authorizes into a generation that can mint tokens", () => {
    const authorized = authorizeConnection(fresh(), consent());
    expect(authorized.status).toBe("authorized");
    expect(authorized.generation).toBe(1);
    expect(authorized.revokedAt).toBeNull();
  });
});

describe("a fresh consent is a new consent, not an edit", () => {
  it("bumps the generation so tokens minted before it stop working", () => {
    const first = authorizeConnection(fresh(), consent());
    const earlierToken = tokenFor(first);
    const again = reconsentConnection(first, consent());
    expect(again.generation).toBeGreaterThan(first.generation);
    // The live session does not carry over; it stops.
    expect(() => admitGrant(earlierToken, asRecord(again), expected)).toThrow(
      "CONNECTION_GENERATION_STALE",
    );
  });
});

describe("a preset the 2026-11-29 amendment retired", () => {
  // The database still accepts `read-only` and `management` in rows written before
  // the amendment, so admission names such a grant rather than looking it up. The
  // frozen grant decides: the connection's own column moves nothing.
  it.each(["read-only", "management"] as const)(
    "refuses a %s grant by name, and ignores the same value on the connection",
    (retired) => {
      const authorized = authorizeConnection(fresh(), consent());
      const token = tokenFor(authorized);
      const record = asRecord(authorized);
      expect(
        admitGrant(
          token,
          { ...record, connection: { ...authorized, preset: retired } },
          expected,
        ).connection.id,
      ).toBe("conn-1");
      expect(() =>
        admitGrant(
          token,
          { ...record, grant: { ...record.grant!, presetAtConsent: retired } },
          expected,
        ),
      ).toThrow("CONNECTION_PRESET_RETIRED");
    },
  );
});

describe("disconnect", () => {
  it("denies an unexpired access token on its next protected request", () => {
    const authorized = authorizeConnection(fresh(), consent());
    const live = tokenFor(authorized);
    expect(admitGrant(live, asRecord(authorized), expected).connection.id).toBe(
      "conn-1",
    );
    const revoked = revokeConnection(authorized, AT);
    expect(() => admitGrant(live, asRecord(revoked), expected)).toThrow(
      "CONNECTION_REVOKED",
    );
  });

  it("denies anything minted under the pre-disconnect generation, which is what a refresh still carries", () => {
    // Narrower than the r11 version of this test, which was titled as though
    // it proved the refresh token itself is denied. It is not: a refresh is
    // redeemed at the provider, which knows nothing about this generation, and
    // the r12 spike measured the provider still issuing from it (check C2).
    // What this rule gives is that whatever the refresh mints still carries
    // the consent-time generation and is refused here (spike C4). Stopping the
    // refresh itself needs provider-side grant destruction, which is not built.
    const authorized = authorizeConnection(fresh(), consent());
    const consentGeneration = authorized.generation;
    const revoked = revokeConnection(authorized, AT);
    expect(() => admitWrite(revoked, consentGeneration)).toThrow(
      "CONNECTION_REVOKED",
    );
  });

  it("stops a live MCP session admitting any NEW write after revocation", () => {
    const authorized = authorizeConnection(fresh(), consent());
    const sessionGeneration = authorized.generation;
    expect(() => admitWrite(authorized, sessionGeneration)).not.toThrow();
    const revoked = revokeConnection(authorized, AT);
    expect(() => admitWrite(revoked, sessionGeneration)).toThrow(
      "CONNECTION_REVOKED",
    );
  });

  it("is idempotent: a second disconnect neither fails nor churns the generation", () => {
    const revoked = revokeConnection(
      authorizeConnection(fresh(), consent()),
      AT,
    );
    const again = revokeConnection(revoked, "2026-09-18T02:00:00Z");
    expect(again.generation).toBe(revoked.generation);
    expect(again.revokedAt).toBe(revoked.revokedAt);
  });

  it("leaves another connection entirely alone", () => {
    const mine = authorizeConnection(fresh(), consent());
    const theirs = authorizeConnection(
      openConnection({
        id: "conn-2",
        principalLabel: "agent-desk",
        humanAccountId: "user-owner",
        client: "codex",
        oauthClientId: CLIENT_ID,
        environment: ENVIRONMENT,
      }),
      consent(),
    );
    revokeConnection(mine, AT);
    expect(
      admitGrant(tokenFor(theirs), asRecord(theirs), expected).connection.id,
    ).toBe("conn-2");
  });
});

describe("reconnect is a fresh consent, not a restoration", () => {
  it("produces a generation beyond the revocation, so nothing from before the disconnect works again", () => {
    const authorized = authorizeConnection(fresh(), consent());
    const beforeDisconnect = tokenFor(authorized);
    const revoked = revokeConnection(authorized, AT);
    const reconnected = reconnectConnection(revoked, consent());

    expect(reconnected.status).toBe("authorized");
    expect(reconnected.revokedAt).toBeNull();
    expect(reconnected.generation).toBeGreaterThan(revoked.generation);
    // The decisive assertion: reconnecting is not undoing.
    expect(() =>
      admitGrant(beforeDisconnect, asRecord(reconnected), expected),
    ).toThrow("CONNECTION_GENERATION_STALE");
  });

  it("refuses to reconnect a connection that was never disconnected", () => {
    expect(() =>
      reconnectConnection(authorizeConnection(fresh(), consent()), consent()),
    ).toThrow("CONNECTION_NOT_REVOKED");
  });

  it("refuses a reconnect consented to by somebody else", () => {
    const revoked = revokeConnection(
      authorizeConnection(fresh(), consent()),
      AT,
    );
    expect(() =>
      reconnectConnection(revoked, consent({ humanAccountId: "user-other" })),
    ).toThrow("CONNECTION_CONSENT_SUBJECT_MISMATCH");
  });

  it("cannot be reached by re-authorizing a revoked connection through the consent path", () => {
    const revoked = revokeConnection(
      authorizeConnection(fresh(), consent()),
      AT,
    );
    expect(() => authorizeConnection(revoked, consent())).toThrow(
      "CONNECTION_REVOKED",
    );
  });
});

describe("write admission", () => {
  it("admits a write only at the exact generation the token was minted under", () => {
    const authorized = authorizeConnection(fresh(), consent());
    expect(() => admitWrite(authorized, authorized.generation)).not.toThrow();
    expect(() => admitWrite(authorized, authorized.generation - 1)).toThrow(
      "CONNECTION_GENERATION_STALE",
    );
  });

  it("refuses a write under a connection still awaiting consent", () => {
    expect(() => admitWrite(fresh(), 0)).toThrow("CONNECTION_NOT_AUTHORIZED");
  });

  it("governs starting work only: revoke is not undo, so a committed operation keeps its receipt", () => {
    // admitWrite is the whole surface for revocation, and it takes no
    // already-committed operation as input. That is the design, pinned here so
    // a later change cannot quietly make disconnect reach backwards.
    expect(admitWrite.length).toBe(2);
  });
});
