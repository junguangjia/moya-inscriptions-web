import { randomUUID } from "node:crypto";
import type { Server } from "node:http";
import { CommunityAuthService, createMemoryCommunityAuthPort } from "@moya/api";
import {
  createBackendApplication,
  createBackendServer,
  startServer,
  stopServer,
} from "@moya/backend-runtime";
import {
  authChallengeAcceptedSchema,
  authFactorUpdatedResultSchema,
  authRegisteredResultSchema,
  authSignedInResultSchema,
  authVerifyResultSchema,
  publicUserIdSchema,
} from "@moya/contracts/schemas";
import { serializeOpenApiDocument } from "@moya/public-api";
import { afterEach, describe, expect, it } from "vitest";

describe("Development password HTTP and OpenAPI", () => {
  const servers = new Set<Server>();
  afterEach(async () => {
    await Promise.all([...servers].map((server) => stopServer(server)));
    servers.clear();
  });
  it("serves the native authentication lifecycle directly while keeping access distinct from identity", async () => {
    let code = "";
    let admitted = false;
    const port = createMemoryCommunityAuthPort();
    const service = new CommunityAuthService(port, {
      environment: "development",
      profile: "full-local",
      keys: {
        version: 1,
        lookupKey: Buffer.alloc(32, 21),
        encryptionKey: Buffer.alloc(32, 22),
        otpKey: Buffer.alloc(32, 23),
      },
      emailMode: "local_capture",
      phoneMode: "simulated",
      delivery: {
        sendEmail: async (input) => {
          code = input.code;
          return { state: "accepted", correlation: "synthetic-http" };
        },
        sendPhone: async (input) => {
          code = input.code ?? "";
          return { state: "accepted", correlation: "synthetic-http" };
        },
        checkPhone: async () => "fail",
      },
    });
    const server = createBackendServer(
      createBackendApplication({
        nodeEnv: "development",
        authService: service,
        productAccess: {
          mode: "closed_beta",
          admits: async () => admitted,
        },
        communityIdentityPort: {
          findDevelopmentAccountByHandle: async () => null,
          createSession: async () => undefined,
          findSessionUser: async (hash, now) =>
            port.transaction(async (tx) => {
              const user = await tx.findSessionUser(hash, now.toISOString());
              return user === null
                ? null
                : { ...user, id: publicUserIdSchema.parse(user.id) };
            }),
          revokeSession: async () => false,
          setUserStatus: async () => null,
        },
      }),
    );
    servers.add(server);
    const address = await startServer(server, { host: "127.0.0.1", port: 0 });
    const origin = `http://127.0.0.1:${address.port}`;
    const bearer = (token: string) => ({ authorization: `Bearer ${token}` });
    const post = (
      path: string,
      body?: unknown,
      headers?: Record<string, string>,
    ) =>
      fetch(`${origin}/v1/community/auth/${path}`, {
        method: "POST",
        headers: {
          ...headers,
          ...(body === undefined ? {} : { "content-type": "application/json" }),
        },
        ...(body === undefined ? {} : { body: JSON.stringify(body) }),
      });
    const me = (token: string) =>
      fetch(`${origin}/v1/me`, { headers: bearer(token) });
    const verify = async (challenge: Response) => {
      expect(challenge.status).toBe(200);
      const accepted = authChallengeAcceptedSchema.parse(
        await challenge.json(),
      );
      const verified = await post("challenges/verify", {
        challengeId: accepted.challengeId,
        continuationToken: accepted.continuationToken,
        code,
        idempotencyKey: randomUUID(),
      });
      expect(verified.status).toBe(200);
      return authVerifyResultSchema.parse(await verified.json());
    };
    const identifier = "synthetic-http@example.invalid";
    // Challenge response fields are selected explicitly, never logged.
    const sent = await post("challenges", {
      channel: "email",
      purpose: "register",
      identifier,
      idempotencyKey: randomUUID(),
    });
    const handoff = await verify(sent);
    if (handoff.outcome !== "registration_required")
      throw new Error("Expected a registration handoff");
    const unicodeSample = "SYNTHETIC_A1雪";
    const replacementSample = "SYNTHETIC_B2雪";
    const registered = await post("registrations", {
      handoffToken: handoff.handoffToken,
      displayName: "HTTP owner",
      studioName: "接口斋",
      password: unicodeSample,
      agreement: true,
      idempotencyKey: randomUUID(),
    });
    expect(registered.status).toBe(201);
    expect(registered.headers.get("cache-control")).toBe("private, no-store");
    const { session: initial } = authRegisteredResultSchema.parse(
      await registered.json(),
    );
    const profile = await me(initial.token);
    expect(profile.status).toBe(200);
    expect(await profile.json()).toEqual(initial.profile);
    const access = await fetch(`${origin}/v1/community/access`, {
      headers: bearer(initial.token),
    });
    expect(await access.json()).toEqual({
      mode: "closed_beta",
      access: "restricted",
    });
    const security = await fetch(`${origin}/v1/community/auth/account`, {
      headers: bearer(initial.token),
    });
    expect(security.status).toBe(403);
    expect((await security.json()).error.code).toBe("ACCESS_RESTRICTED");
    expect((await me(initial.token)).status).toBe(200);
    admitted = true;
    const otpSignIn = await verify(
      await post("challenges", {
        channel: "email",
        purpose: "sign_in",
        identifier,
        idempotencyKey: randomUUID(),
      }),
    );
    if (otpSignIn.outcome !== "signed_in")
      throw new Error("Expected an OTP session");
    expect((await me(otpSignIn.session.token)).status).toBe(200);
    const missing = await post("passwords/login", {
      channel: "email",
      identifier: "missing-http@example.invalid",
      password: unicodeSample,
      idempotencyKey: randomUUID(),
    });
    expect(missing.status).toBe(401);
    const passwordSignIn = (password: string) =>
      post("passwords/login", {
        channel: "email",
        identifier,
        password,
        idempotencyKey: randomUUID(),
      });
    const aboutToSignIn = Date.now();
    const signed = await passwordSignIn(unicodeSample);
    expect(signed.status).toBe(200);
    const { session } = authSignedInResultSchema.parse(await signed.json());
    const expiresAt = Date.parse(session.expiresAt);
    const sevenDays = 7 * 24 * 60 * 60 * 1000;
    expect(expiresAt).toBeGreaterThanOrEqual(aboutToSignIn + sevenDays);
    expect(expiresAt).toBeLessThanOrEqual(Date.now() + sevenDays);
    expect((await me(session.token)).status).toBe(200);
    const resetSent = await post("challenges", {
      channel: "email",
      purpose: "password_reset",
      identifier,
      idempotencyKey: randomUUID(),
    });
    const resetProof = await verify(resetSent);
    if (resetProof.outcome !== "password_reset_required")
      throw new Error("Expected a password reset handoff");
    const malformed = await post("passwords/reset", {
      handoffToken: resetProof.handoffToken,
      password: "TEST_ONLY",
      idempotencyKey: randomUUID(),
    });
    expect(malformed.status).toBe(422);
    const reset = await post("passwords/reset", {
      handoffToken: resetProof.handoffToken,
      password: replacementSample,
      idempotencyKey: randomUUID(),
    });
    expect(reset.status).toBe(200);
    expect(await reset.json()).toEqual({ reset: true });
    for (const stale of [initial, session, otpSignIn.session])
      expect((await me(stale.token)).status).toBe(401);
    const renewed = await passwordSignIn(replacementSample);
    expect(renewed.status).toBe(200);
    const active = authSignedInResultSchema.parse(await renewed.json()).session;

    const reauthenticate = async (token: string) => {
      const proof = await verify(
        await post(
          "challenges",
          {
            channel: "email",
            purpose: "reauthenticate",
            idempotencyKey: randomUUID(),
          },
          bearer(token),
        ),
      );
      if (proof.outcome !== "reauthenticated")
        throw new Error("Expected a reauthentication proof");
      return proof.reauthToken;
    };
    const reauthToken = await reauthenticate(active.token);
    const phone = await post(
      "challenges",
      {
        channel: "phone",
        purpose: "link",
        identifier: "+86 138 0013 8000",
        reauthToken,
        idempotencyKey: randomUUID(),
      },
      bearer(active.token),
    );
    expect(phone.status).toBe(200);
    const contact = authChallengeAcceptedSchema.parse(await phone.json());
    const completeBody = {
      challengeId: contact.challengeId,
      continuationToken: contact.continuationToken,
      code,
      reauthToken,
      expectedVersion: 0,
      idempotencyKey: randomUUID(),
    };
    admitted = false;
    expect(
      (await post("factors/complete", completeBody, bearer(active.token)))
        .status,
    ).toBe(403);
    admitted = true;
    const completed = await post(
      "factors/complete",
      completeBody,
      bearer(active.token),
    );
    expect(completed.status).toBe(200);
    const linked = authFactorUpdatedResultSchema.parse(await completed.json());
    expect(linked.account.phone.state).toBe("verified");
    // Closed beta rechecks the old session before dispatching an exact retry.
    expect(
      (await post("factors/complete", completeBody, bearer(active.token)))
        .status,
    ).toBe(401);
    expect((await me(linked.session.token)).status).toBe(200);
    const unlinked = await post(
      "factors/unlink",
      {
        channel: "phone",
        reauthToken: await reauthenticate(linked.session.token),
        expectedVersion: linked.account.phone.version,
        idempotencyKey: randomUUID(),
      },
      bearer(linked.session.token),
    );
    expect(unlinked.status).toBe(200);
    const remaining = authFactorUpdatedResultSchema.parse(
      await unlinked.json(),
    );
    expect(remaining.account.phone.state).toBe("unbound");
    expect((await me(linked.session.token)).status).toBe(401);
    expect((await me(remaining.session.token)).status).toBe(200);
    const ended = await post("sign-out", undefined, {
      ...bearer(remaining.session.token),
      "x-author-account": remaining.session.profile.id,
    });
    expect(ended.status).toBe(204);
    expect((await me(remaining.session.token)).status).toBe(401);
  });
  it("documents reset's actual validation status and write-only Unicode password policy", () => {
    const document = JSON.parse(serializeOpenApiDocument());
    const reset = document.paths["/v1/community/auth/passwords/reset"].post;
    expect(reset.responses["422"] !== undefined).toBe(true);
    const policy =
      document.components.schemas.AuthPasswordResetRequest.properties.password;
    expect(policy.writeOnly).toBe(true);
    expect(policy.description.includes("Unicode code points")).toBe(true);
  });
});
