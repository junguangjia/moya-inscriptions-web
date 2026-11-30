import {
  CommunityConflictError,
  CommunityInputError,
  CommunityNotFoundError,
  CommunitySessionService,
  CommunityStoreUnavailableError,
} from "@moya/api";
import { InMemoryCommunityCommentPort } from "./community-comment-fixture.js";
import {
  createBackendApplication,
  createBackendServer,
  startServer,
  stopServer,
} from "@moya/backend-runtime";
import {
  apiErrorSchema,
  threadPageSchema,
  threadReadResultSchema,
  threadSummarySchema,
} from "@moya/contracts/schemas";
import { MappedStorageUrlResolver } from "@moya/image";
import { afterEach, describe, expect, it } from "vitest";

import {
  fixtureUsers,
  InMemoryCommunityIdentityPort,
} from "./community-identity-fixture.js";

import type { AuthorCommunityPort, ThreadPort } from "@moya/api";
import type { ThreadId, ThreadSummary } from "@moya/contracts";
import type { Server } from "node:http";

const servers = new Set<Server>();
const threadId = `thread-${"a".repeat(32)}` as ThreadId;
const summary = (unread: boolean | null): ThreadSummary => ({
  id: threadId,
  title: "初次访碑，除了拍照还应该记录什么？",
  description: "",
  tags: ["田野观察"],
  status: "open",
  heat: 6,
  postCount: 1,
  latestActivityAt: "2026-09-22T00:00:00.000Z",
  createdAt: "2026-09-21T00:00:00.000Z",
  unread,
});

/** Synthetic operator credential for this unit test only. */
const operatorCredential = "synthetic-operator-credential-0123456789";

interface Proposal {
  readonly actor: string;
  readonly command: { requestId: string; title: string; description: string };
}

class FixturePort implements ThreadPort {
  readonly marked: string[] = [];
  readonly anchors: (string | undefined)[] = [];
  readonly proposals: Proposal[] = [];
  /** The next proposal throws this instead of answering. */
  refusal: Error | null = null;
  async listThreads(
    viewer: string | null,
    query: { page: number; pageSize: number; anchor?: string },
  ) {
    this.anchors.push(query.anchor);
    return {
      items: [summary(viewer === null ? null : true)],
      total: 1,
      page: query.page,
      pageSize: query.pageSize,
      totalPages: 1,
      anchor: query.anchor ?? "2026-09-22T01:00:00.000Z",
    };
  }
  async readThread(id: ThreadId, viewer: string | null) {
    if (id !== threadId)
      throw new (await import("@moya/api")).CommunityNotFoundError();
    return summary(viewer === null ? null : true);
  }
  async listThreadPosts(
    _id: ThreadId,
    _viewer: string | null,
    query: { page: number; pageSize: number },
  ) {
    return { items: [], total: 0, page: query.page, pageSize: query.pageSize };
  }
  async markThreadRead(id: ThreadId, actor: string) {
    this.marked.push(`${actor}:${id}`);
    return { observedActivityAt: "2026-09-22T00:00:00.000Z" };
  }
  async threadOfWork() {
    return null;
  }
  async proposeThread(actor: string, command: Proposal["command"]) {
    this.proposals.push({ actor, command });
    const refusal = this.refusal;
    this.refusal = null;
    if (refusal !== null) throw refusal;
    return summary(false);
  }
  async operatorListThreads(query: { page: number; pageSize: number }) {
    return { items: [], total: 0, page: query.page, pageSize: query.pageSize };
  }
  async operatorCreateThread(): Promise<never> {
    throw new Error("not exercised");
  }
  async operatorUpdateThread(): Promise<never> {
    throw new Error("not exercised");
  }
}

const start = async (
  nodeEnv: "development" | "production",
  port?: ThreadPort,
) => {
  const identity = new InMemoryCommunityIdentityPort();
  const sessions = new CommunitySessionService(identity);
  const server = createBackendServer(
    createBackendApplication({
      nodeEnv,
      communityIdentityPort: identity,
      communityCommentPort: new InMemoryCommunityCommentPort(),
      authorCommunityPort: {} as unknown as AuthorCommunityPort,
      storageUrlResolver: new MappedStorageUrlResolver(new Map()),
      ...(port ? { threadPort: port } : {}),
      ...(nodeEnv === "production"
        ? {
            catalogQueryPort: {
              list: async () => ({
                items: [],
                total: 0,
                page: 1,
                pageSize: 1,
                totalPages: 0,
              }),
              getById: async () => null,
            },
          }
        : {}),
      communityOperatorCredential: operatorCredential,
    }),
  );
  servers.add(server);
  const address = await startServer(server, { host: "127.0.0.1", port: 0 });
  return { base: `http://${address.address}:${address.port}`, sessions };
};

afterEach(async () => {
  await Promise.all(
    [...servers].map(async (server) => {
      await stopServer(server);
      servers.delete(server);
    }),
  );
});

describe("Thread HTTP surface (content-community-completion-v1)", () => {
  it.each(["development", "production"] as const)(
    "lists anchored Threads and rejects invalid ids in %s",
    async (nodeEnv) => {
      const port = new FixturePort();
      const { base } = await start(nodeEnv, port);
      const first = threadPageSchema.parse(
        await (await fetch(`${base}/v1/community/threads`)).json(),
      );
      expect(first.items[0]?.unread).toBeNull();
      const second = await fetch(
        `${base}/v1/community/threads?page=2&anchor=${encodeURIComponent(first.anchor)}`,
      );
      expect(second.status).toBe(200);
      expect(port.anchors).toEqual([undefined, first.anchor]);
      const one = threadSummarySchema.parse(
        await (await fetch(`${base}/v1/community/threads/${threadId}`)).json(),
      );
      expect(one.id).toBe(threadId);
      const missing = await fetch(
        `${base}/v1/community/threads/thread-${"f".repeat(32)}`,
      );
      expect(missing.status).toBe(404);
      expect(apiErrorSchema.parse(await missing.json()).error.code).toBe(
        "ITEM_NOT_FOUND",
      );
      expect(
        (await fetch(`${base}/v1/community/threads/not-a-thread`)).status,
      ).toBe(404);
      expect(
        (await fetch(`${base}/v1/community/threads?pageSize=999`)).status,
      ).toBe(400);
    },
  );

  it.each(["development", "production"] as const)(
    "records session-bound read markers in %s",
    async (nodeEnv) => {
      const port = new FixturePort();
      const { base, sessions } = await start(nodeEnv, port);
      const anonymous = await fetch(
        `${base}/v1/community/threads/${threadId}/read`,
        { method: "POST" },
      );
      expect(anonymous.status).toBe(401);
      // Test-only session injection, also when the Development sign-in route is absent.
      const session = await sessions.signInDevelopmentAccount(
        fixtureUsers.active.handle,
      );
      if (session === null) throw new Error("Missing synthetic account");
      const marked = await fetch(
        `${base}/v1/community/threads/${threadId}/read`,
        {
          method: "POST",
          headers: {
            authorization: `Bearer ${session.token}`,
            "content-type": "application/json",
            "x-author-account": session.profile.id,
          },
          body: JSON.stringify({
            observedActivityAt: "2999-01-01T00:00:00.000Z",
          }),
        },
      );
      expect(marked.status).toBe(200);
      expect(
        threadReadResultSchema.parse(await marked.json()).observedActivityAt,
      ).toBe("2026-09-22T00:00:00.000Z");
      expect(port.marked).toEqual([`${session.profile.id}:${threadId}`]);
      const listed = threadPageSchema.parse(
        await (
          await fetch(`${base}/v1/community/threads`, {
            headers: { authorization: `Bearer ${session.token}` },
          })
        ).json(),
      );
      expect(listed.items[0]?.unread).toBe(true);
    },
  );

  it.each(["development", "production"] as const)(
    "proposes a Thread as the session account in %s",
    async (nodeEnv) => {
      const port = new FixturePort();
      const { base, sessions } = await start(nodeEnv, port);
      const requestId = "0f0f0f0f-0f0f-4f0f-8f0f-0f0f0f0f0f0f";
      const body = JSON.stringify({ requestId, title: "  初次访碑  " });
      const anonymous = await fetch(`${base}/v1/community/threads`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body,
      });
      expect(anonymous.status).toBe(401);
      expect(apiErrorSchema.parse(await anonymous.json()).error.code).toBe(
        "UNAUTHENTICATED",
      );
      const session = await sessions.signInDevelopmentAccount(
        fixtureUsers.active.handle,
      );
      if (session === null) throw new Error("Missing synthetic account");
      const headers = {
        authorization: `Bearer ${session.token}`,
        "content-type": "application/json",
      };
      // A tab that has not seen an account switch never writes as the other one.
      const switched = await fetch(`${base}/v1/community/threads`, {
        method: "POST",
        headers: { ...headers, "x-author-account": fixtureUsers.second.id },
        body,
      });
      expect(switched.status).toBe(401);
      expect(port.proposals).toEqual([]);

      const created = await fetch(`${base}/v1/community/threads`, {
        method: "POST",
        headers: { ...headers, "x-author-account": session.profile.id },
        body,
      });
      expect(created.status).toBe(201);
      expect(created.headers.get("cache-control")).toBe("private, no-store");
      expect(threadSummarySchema.parse(await created.json()).id).toBe(threadId);
      const second = "0e0e0e0e-0e0e-4e0e-8e0e-0e0e0e0e0e0e";
      const described = await fetch(`${base}/v1/community/threads`, {
        method: "POST",
        headers,
        body: JSON.stringify({
          requestId: second,
          title: "\t初次访碑\u3000",
          description: "\r\n  第一行\r\n第二行\r  ",
        }),
      });
      expect(described.status).toBe(201);
      // The Session account and the Contract-valid text, an absent description
      // as empty; the adapter normalizes before it fingerprints and stores
      // (thread-proposals.test.ts).
      expect(port.proposals).toEqual([
        {
          actor: session.profile.id,
          command: { requestId, title: "  初次访碑  ", description: "" },
        },
        {
          actor: session.profile.id,
          command: {
            requestId: second,
            title: "\t初次访碑\u3000",
            description: "\r\n  第一行\r\n第二行\r  ",
          },
        },
      ]);
    },
  );

  it("refuses an unusable proposal before the port, naming thread_text_invalid only for the text", async () => {
    const port = new FixturePort();
    const { base, sessions } = await start("development", port);
    const session = await sessions.signInDevelopmentAccount(
      fixtureUsers.active.handle,
    );
    if (session === null) throw new Error("Missing synthetic account");
    const requestId = "1f1f1f1f-1f1f-4f1f-8f1f-1f1f1f1f1f1f";
    const propose = (
      body: string,
      contentType = "application/json",
      path = "/v1/community/threads",
    ) =>
      fetch(`${base}${path}`, {
        method: "POST",
        headers: {
          authorization: `Bearer ${session.token}`,
          "content-type": contentType,
        },
        body,
      });
    const refusal = async (response: Response) => {
      expect(response.status).toBe(422);
      const { error } = apiErrorSchema.parse(await response.json());
      expect(error.code).toBe("INVALID_INPUT");
      return error.message;
    };
    for (const command of [
      { requestId, title: "   " },
      { requestId, title: "第一行\n第二行" },
      { requestId, title: "合".repeat(121) },
      { requestId, title: "\u200B" },
      { requestId, title: "访碑\u0000" },
      { requestId },
      { requestId, title: "访碑", description: "说明\t含制表符" },
      { requestId, title: "访碑", description: "说".repeat(2001) },
    ])
      expect(await refusal(await propose(JSON.stringify(command)))).toBe(
        "thread_text_invalid",
      );
    // Every other unusable body answers the generic message.
    for (const response of [
      propose(JSON.stringify({ requestId, title: "访碑", tags: ["田野"] })),
      propose(JSON.stringify({ requestId, title: "访碑", hidden: false })),
      propose(JSON.stringify({ requestId: "not-a-uuid", title: "访碑" })),
      propose(JSON.stringify({ title: "访碑" })),
      // A bad requestId alongside bad text is not only a text failure.
      propose(JSON.stringify({ requestId: "not-a-uuid", title: "   " })),
      propose(JSON.stringify(["访碑"])),
      propose("{not json"),
      propose(JSON.stringify({ requestId, title: "访碑" }), "text/plain"),
      propose(
        JSON.stringify({
          requestId,
          title: "访碑",
          description: "x".repeat(70_000),
        }),
      ),
    ])
      expect(await refusal(await response)).toBe("Invalid community input");
    const query = await propose(
      JSON.stringify({ requestId, title: "访碑" }),
      "application/json",
      "/v1/community/threads?page=1",
    );
    expect(query.status).toBe(400);
    expect(apiErrorSchema.parse(await query.json()).error.code).toBe(
      "INVALID_QUERY",
    );
    expect(port.proposals).toEqual([]);
    for (const method of ["PUT", "DELETE", "PATCH"]) {
      const response = await fetch(`${base}/v1/community/threads`, {
        method,
        headers: { authorization: `Bearer ${session.token}` },
      });
      expect(response.status, method).toBe(405);
      expect(response.headers.get("allow")).toBe("GET, POST");
    }
  });

  it("answers the port's refusals with their codes and messages", async () => {
    const port = new FixturePort();
    const { base, sessions } = await start("development", port);
    const session = await sessions.signInDevelopmentAccount(
      fixtureUsers.active.handle,
    );
    if (session === null) throw new Error("Missing synthetic account");
    const propose = (refusal: Error) => {
      port.refusal = refusal;
      return fetch(`${base}/v1/community/threads`, {
        method: "POST",
        headers: {
          authorization: `Bearer ${session.token}`,
          "content-type": "application/json",
        },
        body: JSON.stringify({
          requestId: "2f2f2f2f-2f2f-4f2f-8f2f-2f2f2f2f2f2f",
          title: "访碑",
        }),
      });
    };
    for (const [refusal, status, code, message] of [
      [
        new CommunityInputError("thread_proposal_restricted"),
        422,
        "INVALID_INPUT",
        "thread_proposal_restricted",
      ],
      [
        new CommunityConflictError(
          "Request identity was already used for different content",
        ),
        409,
        "CONFLICT",
        "Request identity was already used for different content",
      ],
      [new CommunityNotFoundError(), 404, "ITEM_NOT_FOUND", null],
      [new CommunityStoreUnavailableError(), 503, "SERVICE_UNAVAILABLE", null],
    ] as const) {
      const response = await propose(refusal);
      expect(response.status, code).toBe(status);
      const { error } = apiErrorSchema.parse(await response.json());
      expect(error.code).toBe(code);
      if (message !== null) expect(error.message).toBe(message);
    }
    expect(port.proposals).toHaveLength(4);
  });

  it("requires a Thread port and keeps Production operator access private", async () => {
    const { base: withoutPort } = await start("development");
    expect((await fetch(`${withoutPort}/v1/community/threads`)).status).toBe(
      404,
    );
    const { base: production, sessions } = await start(
      "production",
      new FixturePort(),
    );
    expect((await fetch(`${production}/v1/community/threads`)).status).toBe(
      200,
    );
    const session = await sessions.signInDevelopmentAccount(
      fixtureUsers.active.handle,
    );
    if (session === null) throw new Error("Missing synthetic account");
    for (const headers of [{}, { authorization: `Bearer ${session.token}` }])
      expect(
        (await fetch(`${production}/internal/community/threads`, { headers }))
          .status,
      ).toBe(401);
    const operator = await fetch(`${production}/internal/community/threads`, {
      headers: { authorization: `Bearer ${operatorCredential}` },
    });
    expect(operator.status).toBe(200);
    expect(await operator.json()).toMatchObject({ items: [] });
    expect(
      (await fetch(`${production}/v1/development/sign-in`, { method: "POST" }))
        .status,
    ).toBe(404);
  });
});
