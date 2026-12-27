import { Buffer } from "node:buffer";
import assert from "node:assert/strict";
import { randomUUID, randomBytes } from "node:crypto";
import { Readable } from "node:stream";
import { test } from "vitest";
import {
  createThreadAnswerSchema,
  createCatalogCommentReplyRequestSchema,
  threadSummarySchema,
  threadWithAnswersSchema,
  threadAnswerSchema,
  threadAnswerPageSchema,
} from "@moya/contracts/schemas";
import { handleAuthorRequest } from "@moya/backend-runtime";
import { PostgresCommunityCommentAdapter } from "@moya/community-postgres";
import { openApiDocument } from "@moya/public-api";

const id = "thread-" + "1".repeat(32);
const person = "user-" + "1".repeat(32);
const comment = "comment-" + "1".repeat(32);
const at = "2026-12-20T01:02:03.000Z";
const summary = {
  id,
  title: "题名",
  description: "考释",
  createdAt: at,
  latestActivityAt: null,
  heat: 4,
  postCount: 7,
  status: "open",
  tags: [],
  unread: null,
};
const head = {
  id: comment,
  author: { id: person, displayName: "读者" },
  text: "首个回答",
  createdAt: at,
  likeCount: 1,
  liked: false,
  deleted: false,
};
const answer = {
  ...head,
  target: { type: "thread", id },
  replies: [],
  replyTotal: 0,
  replyPageTotal: 0,
};
const meta = { answerCount: 1, leadingAnswer: head, ownAnswerId: null };
const base = "/v1/community/threads";
const replies = base + "/" + id + "/answers";
const before = {
  items: [summary],
  total: 1,
  page: 1,
  pageSize: 22,
  totalPages: 1,
  anchor: at,
};
function context({ hidden = false } = {}) {
  const events = [];
  const service = {
    threads: {
      list: async () => before,
      read: async () => summary,
      propose: async () => summary,
      posts: async () => ({ items: [], total: 7, page: 1, pageSize: 20 }),
    },
    ownComments: async () => ({
      items: [],
      total: 0,
      page: 1,
      pageSize: 20,
      totalPages: 0,
    }),
    assertTarget: (value) => {
      assert.deepEqual(value, { type: "thread", id });
    },
    discussion: {
      threadAnswerPreviews: async (ids, viewer, anchor) => {
        events.push({ kind: "preview", ids, viewer, anchor });
        return new Map(hidden ? [] : [[id, meta]]);
      },
      readDiscussion: async (target, viewer, q) => {
        events.push({ kind: "read", target, viewer, q });
        return {
          visibleTotal: 1,
          hot: [answer],
          items: [],
          page: 1,
          pageSize: 10,
          total: 0,
          totalPages: 0,
        };
      },
      readDiscussionReplies: async (...args) => {
        events.push({ kind: "replies", args });
        return {
          visibleTotal: 0,
          items: [],
          page: 1,
          pageSize: 10,
          total: 0,
          totalPages: 0,
        };
      },
      submitDiscussion: async (...args) => {
        events.push({ kind: "submit", args });
        return {
          id: comment,
          rootId: comment,
          item: head,
          awaitingApproval: false,
        };
      },
      locateDiscussion: async (...args) => {
        events.push({ kind: "locate", args });
        return { rootId: comment, page: 1, replyPage: 1 };
      },
    },
  };
  async function send(
    url,
    { body, enabled = true, login = false, actor = person } = {},
  ) {
    const req = Readable.from(body ? [Buffer.from(JSON.stringify(body))] : []);
    Object.assign(req, {
      url,
      method: body ? "POST" : "GET",
      headers: {
        "content-type": "application/json",
        ...(enabled
          ? { "x-yoyi-thread-answers": "1", "x-yoyi-comment-images": "1" }
          : {}),
        ...(login
          ? {
              authorization: "Bearer " + randomBytes(32).toString("base64url"),
              "x-author-account": actor,
            }
          : {}),
      },
    });
    let status, headers, result;
    const res = {
      getHeader() {
        return undefined;
      },
      writeHead(code, values) {
        status = code;
        headers = values;
      },
      end(data) {
        result = JSON.parse(String(data));
      },
    };
    await handleAuthorRequest(req, res, service, {
      identify: async () => ({ id: person }),
    });
    return { status, headers, result };
  }
  return { send, events };
}
test("V1 is unchanged and opting in keeps answers independent from works", async () => {
  const { send, events } = context();
  assert.deepEqual((await send(base, { enabled: false })).result, before);
  assert.equal(events.length, 0);
  const list = await send(base);
  assert.equal(list.status, 200);
  const row = list.result.items[0];
  assert.deepEqual(row, { ...summary, ...meta });
  assert.equal(threadSummarySchema.safeParse(row).success, false);
  assert.equal(threadWithAnswersSchema.safeParse(row).success, true);
  assert.equal(events[0].anchor, at);
  assert.equal((await send(base + "/" + id + "/posts")).result.total, 7);
  assert.deepEqual((await send(base + "/" + id)).result, row);
  assert.equal((await send(replies, { enabled: false })).status, 404);
});
test("answer text length, offsets, mentions and identity fields", () => {
  const image = { itemId: "media-item-" + "7".repeat(32), offset: 5000 };
  const input = {
    text: "書".repeat(5000),
    requestId: randomUUID(),
    images: [image],
  };
  assert.ok(createThreadAnswerSchema.safeParse(input).success);
  assert.equal(
    createCatalogCommentReplyRequestSchema.safeParse(input).success,
    false,
  );
  for (const invalid of [
    { text: input.text + "一" },
    { text: "" },
    { requestId: null },
    { authorId: person },
    { text: "😀", images: [{ ...image, offset: 1 }] },
    { mentions: [{ userId: person, handle: "abc", start: 0, end: 4 }] },
  ]) {
    assert.equal(
      createThreadAnswerSchema.safeParse({ ...input, ...invalid }).success,
      false,
    );
  }
  assert.equal(
    threadAnswerSchema.safeParse({ ...answer, text: input.text }).success,
    true,
  );
});
test("answer permissions, command identity and closed submission shape", async () => {
  const { send, events } = context();
  const body = { requestId: randomUUID(), text: "甲".repeat(1100) };
  assert.equal((await send(replies, { body })).status, 401);
  assert.equal(
    (await send(replies, { body, login: true, actor: "other" })).status,
    401,
  );
  assert.equal(
    (await send(replies, { body: { ...body, authorId: person }, login: true }))
      .status,
    422,
  );
  assert.equal(
    (await send(replies + "?page=1", { body, login: true })).status,
    422,
  );
  assert.equal(events.length, 0);
  assert.equal((await send(replies, { body, login: true })).status, 201);
  assert.deepEqual(events[0].args, [
    { type: "thread", id },
    person,
    body.text,
    undefined,
    undefined,
    undefined,
    undefined,
    body.requestId,
  ]);
});
test("reply, sibling, pagination and location use the same question", async () => {
  const { send, events } = context();
  const body = { requestId: randomUUID(), text: "回复", replyTo: comment };
  const endpoint = replies + "/replies/" + comment;
  assert.equal((await send(endpoint, { login: true, body })).status, 201);
  assert.deepEqual(events.pop().args.slice(0, 5), [
    { type: "thread", id },
    person,
    body.text,
    comment,
    comment,
  ]);
  assert.equal(
    (
      await send(endpoint, {
        login: true,
        body: { ...body, text: "字".repeat(1001) },
      })
    ).status,
    422,
  );
  assert.equal((await send(endpoint + "?page=2&pageSize=10")).status, 200);
  assert.equal(events.pop().args[3].page, 2);
  const page = await send(replies + "?page=1&pageSize=10&pinned=");
  assert.equal(page.status, 200);
  assert.ok(threadAnswerPageSchema.safeParse(page.result).success);
  assert.deepEqual(events.pop().q.pinned, []);
  assert.equal((await send(replies + "/locate/" + comment)).status, 401);
  assert.equal(
    (await send(replies + "/locate/" + comment, { login: true })).status,
    200,
  );
  assert.equal(events.pop().args[2], person);
});
test("the database adapter checks the current hidden/closed state before inserting", async () => {
  for (const hidden of [true, false]) {
    const writes = [];
    const store = new PostgresCommunityCommentAdapter({
      connect: async () => ({
        query: async (sql) => {
          if (
            /INSERT INTO community\.(?:thread_answers|thread_answer_replies|catalog_comments|catalog_comment_replies)\b/u.test(
              sql,
            )
          )
            writes.push(sql);
          if (sql.includes("FROM community.threads"))
            return {
              rowCount: hidden || sql.includes("status='open'") ? 0 : 1,
              rows: [],
            };
          if (sql.includes("FROM community.public_users WHERE id="))
            return { rowCount: 1, rows: [] };
          return { rowCount: 0, rows: [] };
        },
        release() {},
      }),
    });
    await assert.rejects(
      store.submitDiscussion(
        { type: "thread", id },
        person,
        "内容",
        undefined,
        undefined,
        [],
        [],
        randomUUID(),
      ),
      (e) =>
        hidden
          ? e.name === "CommunityNotFoundError"
          : e.message === "thread_closed",
    );
    assert.equal(writes.length, 0);
  }
});
test("public API description contains all new paths and schema references", () => {
  const paths = openApiDocument.paths;
  assert.equal(
    paths[base + "/{threadId}/answers"].post.operationId,
    "submitThreadAnswer",
  );
  assert.equal(
    paths[base + "/{threadId}/answers/replies/{rootId}"].post.operationId,
    "submitThreadAnswerReply",
  );
  assert.equal(
    paths[base + "/{threadId}/answers/locate/{commentId}"].get.operationId,
    "locateThreadAnswer",
  );
  for (const key of [
    "ThreadAnswerPage",
    "ThreadWithAnswers",
    "ThreadPageWithAnswers",
    "CreateThreadAnswer",
    "ThreadAnswerSubmitResult",
    "OwnCommentPageWithAnswers",
    "CreateThreadAnswerReply",
  ])
    assert.ok(openApiDocument.components.schemas[key]);
});

test("legacy moderator image projections and normal body bounds remain composable", async () => {
  const { operatorCommentSchema, operatorCommentDetailSchema } =
    await import("@moya/contracts/internal/community-operator");
  const legacy = operatorCommentSchema
    .omit({ images: true })
    .extend({ text: operatorCommentSchema.shape.text.min(1) });
  const row = {
    id: comment,
    kind: "comment",
    catalogId: null,
    catalogTitle: null,
    author: {
      id: person,
      handle: "reader",
      displayName: "读者",
      status: "active",
    },
    text: "答".repeat(5000),
    createdAt: "2026-12-01T00:00:00.000Z",
    moderation: "visible",
  };
  const item = operatorCommentDetailSchema.shape.item;
  assert.equal(legacy.safeParse(row).success, false);
  assert.equal(item.safeParse(row).success, false);
  assert.equal(item.safeParse({ ...row, answerThreadId: id }).success, true);
  assert.equal(
    item.safeParse({ ...row, answerThreadId: id, kind: "reply" }).success,
    false,
  );
});

test("a hidden proposal still returns its receipt without disclosing any answers", async () => {
  const { send } = context({ hidden: true });
  const result = await send(base, {
    login: true,
    body: { requestId: randomUUID(), title: summary.title },
  });
  assert.equal(result.status, 201);
  assert.deepEqual(result.result, {
    ...summary,
    answerCount: 0,
    leadingAnswer: null,
    ownAnswerId: null,
  });
  assert.equal((await send(base + "/" + id)).status, 404);
});
test("invalid reply text is rejected before storage and comment responses vary on both capabilities", async () => {
  const { send, events } = context();
  for (const text of ["a\0b", "\ud800", "\udc00"]) {
    const result = await send(replies + "/replies/" + comment, {
      login: true,
      body: { requestId: randomUUID(), text },
    });
    assert.equal(result.status, 422);
  }
  assert.equal(events.length, 0);
  for (const url of [replies, "/v1/community/me/comments"]) {
    const { status, headers } = await send(url, { login: true });
    assert.equal(status, 200);
    assert.deepEqual(headers.vary.toLowerCase().split(", ").sort(), [
      "authorization",
      "x-yoyi-comment-images",
      "x-yoyi-thread-answers",
    ]);
  }
});
