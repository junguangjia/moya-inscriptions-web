import { describe, expect, it } from "vitest";
import { authorCommunityJsonSchemas } from "@moya/contracts/json-schema";
import {
  DIRECT_MESSAGE_TEXT_MAXIMUM,
  directConversationSchema,
  directMessageSchema,
  sendDirectMessageCommandSchema,
} from "@moya/contracts/schemas";

const conversationId = `dm-${"1".repeat(32)}`;
const senderId = `user-${"2".repeat(32)}`;
const lastMessage = {
  sequence: 1,
  senderId,
  removed: false,
  createdAt: "2026-12-05T00:00:00Z",
};
const message = {
  id: `dmsg-${"3".repeat(32)}`,
  conversationId,
  ...lastMessage,
};
const conversation = {
  id: conversationId,
  participant: { id: senderId, displayName: "合成读者", available: true },
  state: "active",
  canSend: true,
  sendRefusal: null,
  unreadCount: 0,
  muted: false,
  hidden: false,
  readSequence: 1,
  createdAt: lastMessage.createdAt,
};

describe("direct message response text", () => {
  it("uses the send command's code-point limit for both message and preview", () => {
    const command = {
      requestId: "10000000-0000-4000-8000-000000000001",
      conversationId,
    };
    for (const fill of ["墨", "𠮷"]) {
      const maximum = fill.repeat(DIRECT_MESSAGE_TEXT_MAXIMUM);
      const overLimit = maximum + fill;
      expect(
        sendDirectMessageCommandSchema.safeParse({ ...command, text: maximum })
          .success,
      ).toBe(true);
      expect(
        sendDirectMessageCommandSchema.safeParse({
          ...command,
          text: overLimit,
        }).success,
      ).toBe(false);
      expect(
        directMessageSchema.parse({ ...message, text: maximum }).text,
      ).toBe(maximum);
      expect(
        directMessageSchema.safeParse({ ...message, text: overLimit }).success,
      ).toBe(false);
      expect(
        directConversationSchema.parse({
          ...conversation,
          lastMessage: { ...lastMessage, text: maximum },
        }).lastMessage?.text,
      ).toBe(maximum);
      expect(
        directConversationSchema.safeParse({
          ...conversation,
          lastMessage: { ...lastMessage, text: overLimit },
        }).success,
      ).toBe(false);
    }
    expect(
      directMessageSchema.parse({ ...message, text: null, removed: true }).text,
    ).toBeNull();
    expect(
      directConversationSchema.parse({
        ...conversation,
        lastMessage: { ...lastMessage, text: null, removed: true },
      }).lastMessage?.text,
    ).toBeNull();
  });

  it("keeps the published JSON Schema length expressed in code points", () => {
    const text = {
      anyOf: expect.arrayContaining([
        { type: "string", maxLength: DIRECT_MESSAGE_TEXT_MAXIMUM },
        { type: "null" },
      ]),
    };
    expect(authorCommunityJsonSchemas.DirectMessage).toMatchObject({
      properties: { text },
    });
    expect(authorCommunityJsonSchemas.DirectConversation).toMatchObject({
      properties: {
        lastMessage: {
          anyOf: expect.arrayContaining([
            expect.objectContaining({
              properties: expect.objectContaining({ text }),
            }),
          ]),
        },
      },
    });
  });
});
