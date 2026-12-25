import { CommunitySessionService } from "@moya/api";
import {
  createBackendApplication,
  createBackendServer,
  startServer,
  stopServer,
} from "@moya/backend-runtime";
import {
  apiErrorSchema,
  directConversationLookupSchema,
  directConversationPageSchema,
  directMessageSchema,
  directMessageUnreadSchema,
} from "@moya/contracts/schemas";
import { MappedStorageUrlResolver } from "@moya/image";
import { afterEach, describe, expect, it } from "vitest";

import {
  fixtureUsers,
  InMemoryCommunityIdentityPort,
} from "./community-identity-fixture.js";

import type {
  AuthorCommunityPort,
  DirectMessagePort,
  DirectMessageSendInput,
} from "@moya/api";
import type { DirectConversation, DirectMessage } from "@moya/contracts";
import type { Server } from "node:http";

const servers = new Set<Server>();
const conversationId = `dm-${"c".repeat(32)}` as DirectConversation["id"];

class FixturePort implements DirectMessagePort {
  readonly sends: (DirectMessageSendInput & { actor: string })[] = [];
  readonly reads: { actor: string; sequence: number }[] = [];
  conversation(viewer: string): DirectConversation {
    return {
      id: conversationId,
      participant: {
        id: `user-${"9".repeat(32)}` as never,
        displayName: "对方",
        available: true,
      },
      state: "requested",
      canSend: false,
      sendRefusal: "request_pending",
      lastMessage: null,
      unreadCount: viewer === "x" ? 1 : 0,
      muted: false,
      hidden: false,
      readSequence: 0,
      createdAt: "2026-09-22T00:00:00.000Z",
    };
  }
  async send(
    actor: string,
    input: DirectMessageSendInput,
  ): Promise<DirectMessage> {
    this.sends.push({ ...input, actor });
    return {
      id: `dmsg-${"d".repeat(32)}` as never,
      conversationId,
      sequence: 1,
      senderId: actor as never,
      text: input.text,
      removed: false,
      createdAt: "2026-09-22T00:00:01.000Z",
    };
  }
  async listConversations(actor: string) {
    return { items: [this.conversation(actor)], nextCursor: null };
  }
  async readConversation(actor: string) {
    return {
      conversation: this.conversation(actor),
      items: [],
      nextBefore: null,
    };
  }
  async findConversationWith(actor: string, otherId: string) {
    const conversation = this.conversation(actor);
    return otherId === conversation.participant.id ? conversation : null;
  }
  async setHidden(actor: string) {
    return { ...this.conversation(actor), hidden: true };
  }
  async setMuted(actor: string) {
    return { ...this.conversation(actor), muted: true };
  }
  async markRead(actor: string, _id: unknown, sequence: number) {
    this.reads.push({ actor, sequence });
    return this.conversation(actor);
  }
  async unread() {
    return { unreadConversations: 2 };
  }
  async operatorReadConversation(): Promise<never> {
    throw new Error("not exercised");
  }
  async operatorFindConversation() {
    return null;
  }
  async operatorRemoveMessage(): Promise<never> {
    throw new Error("not exercised");
  }
}

const start = async (
  nodeEnv: "development" | "production",
  port?: DirectMessagePort,
) => {
  const identity = new InMemoryCommunityIdentityPort();
  const sessions = new CommunitySessionService(identity);
  const server = createBackendServer(
    createBackendApplication({
      nodeEnv,
      communityIdentityPort: identity,
      authorCommunityPort: {} as unknown as AuthorCommunityPort,
      storageUrlResolver: new MappedStorageUrlResolver(new Map()),
      ...(port ? { directMessagePort: port } : {}),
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
    }),
  );
  servers.add(server);
  const address = await startServer(server, { host: "127.0.0.1", port: 0 });
  return { base: `http://${address.address}:${address.port}`, sessions };
};
const signIn = async (sessions: CommunitySessionService, handle: string) => {
  // Synthetic Backend-owned grant injected by the test, never by the runtime.
  const grant = await sessions.signInDevelopmentAccount(handle);
  if (grant === null) throw new Error("Missing synthetic account");
  return grant;
};

afterEach(async () => {
  await Promise.all(
    [...servers].map(async (server) => {
      await stopServer(server);
      servers.delete(server);
    }),
  );
});

describe("direct message HTTP surface (content-community-completion-v1)", () => {
  it.each(["development", "production"] as const)(
    "requires a session and derives the sender from it in %s",
    async (nodeEnv) => {
      const port = new FixturePort();
      const { base, sessions } = await start(nodeEnv, port);
      expect((await fetch(`${base}/v1/community/messages`)).status).toBe(401);
      expect((await fetch(`${base}/v1/community/messages/unread`)).status).toBe(
        401,
      );
      const session = await signIn(sessions, "dev-user-01");
      const headers = {
        authorization: `Bearer ${session.token}`,
        "content-type": "application/json",
        "x-author-account": session.profile.id,
      };
      const sent = await fetch(`${base}/v1/community/messages`, {
        method: "POST",
        headers,
        body: JSON.stringify({
          requestId: "11111111-1111-4111-8111-111111111111",
          recipientId: `user-${"9".repeat(32)}`,
          text: "  你好  ",
          senderId: "user-forged",
        }),
      });
      // A forged senderId is not part of the contract: strict input refuses it.
      expect(sent.status).toBe(422);
      const ok = await fetch(`${base}/v1/community/messages`, {
        method: "POST",
        headers,
        body: JSON.stringify({
          requestId: "11111111-1111-4111-8111-111111111111",
          recipientId: `user-${"9".repeat(32)}`,
          text: "  你好  ",
        }),
      });
      expect(ok.status).toBe(201);
      const message = directMessageSchema.parse(await ok.json());
      expect(message.senderId).toBe(session.profile.id);
      expect(port.sends[0]?.actor).toBe(session.profile.id);
      const list = directConversationPageSchema.parse(
        await (
          await fetch(`${base}/v1/community/messages`, { headers })
        ).json(),
      );
      expect(list.items[0]?.sendRefusal).toBe("request_pending");
      const lookup = (id: string) =>
        fetch(`${base}/v1/community/messages/with/${id}`, { headers });
      const existingPair = await lookup(
        port.conversation(session.profile.id).participant.id,
      );
      expect(existingPair.status).toBe(200);
      expect(
        directConversationLookupSchema.parse(await existingPair.json())
          .conversation?.id,
      ).toBe(conversationId);
      const missingPair = await lookup(fixtureUsers.second.id);
      expect(missingPair.status).toBe(200);
      expect(
        directConversationLookupSchema.parse(await missingPair.json()),
      ).toEqual({
        conversation: null,
      });
      const invalidQuery = await fetch(
        `${base}/v1/community/messages?pageSize=51`,
        { headers },
      );
      expect(invalidQuery.status).toBe(400);
      expect(apiErrorSchema.parse(await invalidQuery.json()).error.code).toBe(
        "INVALID_QUERY",
      );
      const unread = directMessageUnreadSchema.parse(
        await (
          await fetch(`${base}/v1/community/messages/unread`, { headers })
        ).json(),
      );
      expect(unread.unreadConversations).toBe(2);
      const read = await fetch(
        `${base}/v1/community/messages/${conversationId}/read`,
        {
          method: "POST",
          headers,
          body: JSON.stringify({
            requestId: "22222222-2222-4222-8222-222222222222",
            sequence: 5,
          }),
        },
      );
      expect(read.status).toBe(200);
      expect(port.reads).toEqual([{ actor: session.profile.id, sequence: 5 }]);
      const both = await fetch(`${base}/v1/community/messages`, {
        method: "POST",
        headers,
        body: JSON.stringify({
          requestId: "33333333-3333-4333-8333-333333333333",
          recipientId: `user-${"9".repeat(32)}`,
          conversationId,
          text: "x",
        }),
      });
      expect(both.status).toBe(422);
      expect(apiErrorSchema.parse(await both.json()).error.code).toBe(
        "INVALID_INPUT",
      );
    },
  );

  // account-switching-v1: a tab that has not seen an account switch asserts
  // the account it shows; private reads refuse a session of another account.
  it.each(["development", "production"] as const)(
    "refuses a direct-message read whose asserted account is not the session's in %s",
    async (nodeEnv) => {
      const { base, sessions } = await start(nodeEnv, new FixturePort());
      const session = await signIn(sessions, "dev-user-01");
      const other = await signIn(sessions, "dev-user-02");
      const read = (path: string, account?: string) =>
        fetch(`${base}/v1/community/${path}`, {
          headers: {
            authorization: `Bearer ${session.token}`,
            ...(account === undefined ? {} : { "x-author-account": account }),
          },
        });
      for (const path of [
        "messages",
        "messages/unread",
        `messages/${conversationId}`,
        `messages/with/user-${"9".repeat(32)}`,
      ]) {
        const refused = await read(path, other.profile.id);
        expect(refused.status).toBe(401);
        expect(apiErrorSchema.parse(await refused.json()).error.code).toBe(
          "UNAUTHENTICATED",
        );
        expect((await read(path, session.profile.id)).status).toBe(200);
        expect((await read(path)).status).toBe(200);
      }
    },
  );

  it("requires a port and keeps Production messages behind Backend session authorization", async () => {
    const { base: withoutPort, sessions } = await start("development");
    const session = await signIn(sessions, "dev-user-01");
    expect(
      (
        await fetch(`${withoutPort}/v1/community/messages`, {
          headers: { authorization: `Bearer ${session.token}` },
        })
      ).status,
    ).toBe(404);
    const { base: production } = await start("production", new FixturePort());
    expect((await fetch(`${production}/v1/community/messages`)).status).toBe(
      401,
    );
    expect(
      (await fetch(`${production}/v1/development/sign-in`, { method: "POST" }))
        .status,
    ).toBe(404);
  });
});
