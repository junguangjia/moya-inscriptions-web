import { randomUUID } from "node:crypto";
import type { Server } from "node:http";

import {
  CommunityAuthService,
  CommunityNotFoundError,
  createMemoryCommunityAuthPort,
  type CommunityReportingPort,
} from "@moya/api";
import {
  createBackendApplication,
  createBackendServer,
  startServer,
  stopServer,
} from "@moya/backend-runtime";
import {
  apiErrorSchema,
  authAccountDeletionResultSchema,
  authAppealSignedInResultSchema,
  authChallengeAcceptedSchema,
  authRegisteredResultSchema,
  authVerifyResultSchema,
  communityAppealSessionSchema,
  communityReportingDecisionPageSchema,
  publicUserIdSchema,
} from "@moya/contracts/schemas";
import { afterEach, describe, expect, it } from "vitest";

const controlledAt = new Date();
const servers = new Set<Server>();
afterEach(async () => {
  await Promise.all([...servers].map((server) => stopServer(server)));
  servers.clear();
});

const start = async () => {
  let code = "";
  let currentTime = controlledAt.getTime();
  const admitted = new Set<string>();
  const seenDecisions: string[] = [];
  const port = createMemoryCommunityAuthPort();
  const authService = new CommunityAuthService(port, {
    environment: "development",
    profile: "email-first",
    clock: () => new Date(currentTime),
    keys: {
      version: 1,
      lookupKey: Buffer.alloc(32, 21),
      encryptionKey: Buffer.alloc(32, 22),
      otpKey: Buffer.alloc(32, 23),
    },
    emailMode: "local_capture",
    phoneMode: "disabled",
    delivery: {
      sendEmail: async (input) => {
        code = input.code;
        return { state: "accepted", correlation: "synthetic-appeal-http" };
      },
      sendPhone: async () => ({ state: "failed" }),
      checkPhone: async () => "fail",
    },
  });
  const reportingReads = {
    decisions: async (actor: string, page: number, pageSize: number) => {
      seenDecisions.push(actor);
      return { items: [], total: 0, page, pageSize };
    },
    evidence: async () => {
      throw new CommunityNotFoundError();
    },
  } satisfies Pick<CommunityReportingPort, "decisions" | "evidence">;
  const server = createBackendServer(
    createBackendApplication({
      nodeEnv: "development",
      authService,
      productAccess: {
        mode: "closed_beta",
        admits: async (actor) => admitted.has(actor),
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
      // Only admitted case reads reach this port. The beta gate refuses other operations.
      reportingPort: reportingReads as unknown as CommunityReportingPort,
    }),
  );
  servers.add(server);
  const address = await startServer(server, { host: "127.0.0.1", port: 0 });
  const origin = `http://127.0.0.1:${address.port}`;
  const get = (path: string, token: string, expectedAccount?: string) =>
    fetch(origin + path, {
      headers: {
        authorization: `Bearer ${token}`,
        ...(expectedAccount === undefined
          ? {}
          : { "x-author-account": expectedAccount }),
      },
    });
  const post = (
    path: string,
    body?: unknown,
    token?: string,
    expectedAccount?: string,
  ) =>
    fetch(origin + path, {
      method: "POST",
      headers: {
        ...(body === undefined ? {} : { "content-type": "application/json" }),
        ...(token === undefined ? {} : { authorization: `Bearer ${token}` }),
        ...(expectedAccount === undefined
          ? {}
          : { "x-author-account": expectedAccount }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    });
  const challenge = async (
    request:
      | { identifier: string; purpose: "sign_in" | "register" }
      | { purpose: "reauthenticate" },
    options: { token?: string; appeal?: boolean } = {},
  ) => {
    const prefix = options.appeal
      ? "/v1/community/auth/appeals"
      : "/v1/community/auth";
    const sent = await post(
      `${prefix}/challenges`,
      { ...request, channel: "email", idempotencyKey: randomUUID() },
      options.token,
    );
    expect(sent.status).toBe(200);
    const result = authChallengeAcceptedSchema.parse(await sent.json());
    const body = {
      challengeId: result.challengeId,
      continuationToken: result.continuationToken,
      code,
      idempotencyKey: randomUUID(),
    };
    return () =>
      post(
        `${prefix}/${options.appeal ? "verify" : "challenges/verify"}`,
        body,
      );
  };
  const password = "SYNTHETIC_case_A1";
  const register = async (identifier: string) => {
    const verify = await challenge({ identifier, purpose: "register" });
    const result = await verify();
    expect(result.status).toBe(200);
    const handoff = authVerifyResultSchema.parse(await result.json());
    if (handoff.outcome !== "registration_required")
      throw new Error("Expected a registration handoff");
    const registration = await post("/v1/community/auth/registrations", {
      handoffToken: handoff.handoffToken,
      displayName: "Synthetic account",
      password,
      agreement: true,
      idempotencyKey: randomUUID(),
    });
    expect(registration.status).toBe(201);
    return authRegisteredResultSchema.parse(await registration.json()).session;
  };
  return {
    admitted,
    challenge,
    get,
    password,
    post,
    register,
    seenDecisions,
    suspend: (id: string) => port.setStatus(id, "suspended"),
    setTime: (instant: number) => {
      currentTime = instant;
    },
  };
};

describe("native case and self-service account HTTP", () => {
  it("issues a separate 30-minute appeal credential through password or OTP and enforces the case boundary", async () => {
    const backend = await start();
    const identifier = "synthetic-appeal@example.invalid";
    const account = await backend.register(identifier);
    const other = await backend.register("synthetic-other@example.invalid");
    backend.admitted.add(other.profile.id);
    const restricted = await backend.get(
      "/v1/community/reports",
      account.token,
    );
    expect(restricted.status).toBe(403);
    expect(apiErrorSchema.parse(await restricted.json()).error.code).toBe(
      "ACCESS_RESTRICTED",
    );
    backend.suspend(account.profile.id);
    const signedIn = await backend.post("/v1/community/auth/appeals/login", {
      channel: "email",
      identifier,
      password: backend.password,
      idempotencyKey: randomUUID(),
    });
    expect(signedIn.status).toBe(200);
    expect(signedIn.headers.get("cache-control")).toBe("private, no-store");
    const { session: appeal } = authAppealSignedInResultSchema.parse(
      await signedIn.json(),
    );
    expect(appeal.profile.id).toBe(account.profile.id);
    expect(Date.parse(appeal.expiresAt)).toBe(
      controlledAt.getTime() + 30 * 60 * 1000,
    );
    const metadata = await backend.get(
      "/v1/community/auth/appeals/session",
      appeal.token,
    );
    expect(metadata.status).toBe(200);
    expect(communityAppealSessionSchema.parse(await metadata.json())).toEqual({
      profile: appeal.profile,
      expiresAt: appeal.expiresAt,
    });
    expect(
      (await backend.get("/v1/community/auth/appeals/session", other.token))
        .status,
    ).toBe(401);
    expect((await backend.get("/v1/me", appeal.token)).status).toBe(401);
    for (const path of [
      "/v1/community/reports",
      "/v1/community/reporting-inbox",
    ])
      expect((await backend.get(path, appeal.token)).status).toBe(401);
    expect(
      (await backend.post("/v1/community/reports", {}, appeal.token)).status,
    ).toBe(401);
    expect(
      (await backend.post("/v1/community/feedback", {}, appeal.token)).status,
    ).toBe(401);
    const decisions = await backend.get(
      "/v1/community/decisions",
      appeal.token,
      appeal.profile.id,
    );
    expect(decisions.status).toBe(200);
    expect(
      communityReportingDecisionPageSchema.parse(await decisions.json()),
    ).toEqual({
      items: [],
      total: 0,
      page: 1,
      pageSize: 20,
    });
    expect(backend.seenDecisions).toEqual([account.profile.id]);
    const mismatched = await backend.get(
      "/v1/community/decisions",
      appeal.token,
      other.profile.id,
    );
    expect(mismatched.status).toBe(401);
    expect(apiErrorSchema.parse(await mismatched.json()).error.message).toBe(
      "Account changed",
    );
    expect(backend.seenDecisions).toEqual([account.profile.id]);
    expect(
      (
        await backend.get(
          "/v1/community/reports/foreign/evidence/foreign",
          appeal.token,
        )
      ).status,
    ).toBe(404);
    const verify = await backend.challenge(
      { identifier, purpose: "sign_in" },
      { appeal: true },
    );
    const verified = await verify();
    expect(verified.status).toBe(200);
    const { session: otpAppeal } = authAppealSignedInResultSchema.parse(
      await verified.json(),
    );
    expect(otpAppeal.profile.id).toBe(account.profile.id);
    expect((await verify()).status).toBe(422);
    expect(
      (
        await backend.post(
          "/v1/community/auth/appeals/sign-out",
          undefined,
          other.token,
        )
      ).status,
    ).toBe(204);
    expect((await backend.get("/v1/me", other.token)).status).toBe(200);
    expect(
      (
        await backend.post(
          "/v1/community/auth/appeals/sign-out",
          undefined,
          appeal.token,
        )
      ).status,
    ).toBe(204);
    expect(
      (await backend.get("/v1/community/auth/appeals/session", appeal.token))
        .status,
    ).toBe(401);
    expect(
      (await backend.get("/v1/community/auth/appeals/session", otpAppeal.token))
        .status,
    ).toBe(200);
    backend.setTime(Date.parse(otpAppeal.expiresAt));
    expect(
      (await backend.get("/v1/community/auth/appeals/session", otpAppeal.token))
        .status,
    ).toBe(401);
  });

  it("recovers a deletion receipt after revocation and leaves another account signed in", async () => {
    const backend = await start();
    const account = await backend.register("synthetic-delete@example.invalid");
    const other = await backend.register("synthetic-retain@example.invalid");
    const verify = await backend.challenge(
      { purpose: "reauthenticate" },
      { token: account.token },
    );
    const result = await verify();
    expect(result.status).toBe(200);
    const proof = authVerifyResultSchema.parse(await result.json());
    if (proof.outcome !== "reauthenticated")
      throw new Error("Expected a reauthentication proof");
    const path = "/v1/community/auth/account/deletion";
    const body = {
      reauthToken: proof.reauthToken,
      idempotencyKey: randomUUID(),
    };
    expect(
      (await backend.post(path, body, account.token, other.profile.id)).status,
    ).toBe(401);
    const deletion = await backend.post(
      path,
      body,
      account.token,
      account.profile.id,
    );
    expect(deletion.status).toBe(200);
    const receipt = authAccountDeletionResultSchema.parse(
      await deletion.json(),
    );
    expect((await backend.get("/v1/me", account.token)).status).toBe(401);
    const replay = await backend.post(
      path,
      body,
      account.token,
      account.profile.id,
    );
    expect(replay.status).toBe(200);
    expect(authAccountDeletionResultSchema.parse(await replay.json())).toEqual(
      receipt,
    );
    expect(
      (
        await backend.post(
          path,
          { ...body, idempotencyKey: randomUUID() },
          account.token,
          account.profile.id,
        )
      ).status,
    ).toBe(401);
    expect((await backend.get("/v1/me", other.token)).status).toBe(200);
  });
});
