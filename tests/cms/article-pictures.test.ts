import { createHash, randomBytes, randomUUID } from "node:crypto";
import { createServer, type Server } from "node:http";
import type { AddressInfo } from "node:net";

import type { Client } from "@modelcontextprotocol/sdk/client/index.js";
import {
  currentCatalogRecipePolicy,
  readCatalogSourceSnapshot,
} from "@moya/backend-production/internal/catalog-delivery";
import {
  handleOperatorRequest,
  type OperatorRouteDependencies,
} from "@moya/backend-runtime/internal/community-operator";
import {
  closePostgresPool,
  createPostgresPool,
  parsePostgresConfig,
  PostgresEditorialContentAdapter,
} from "@moya/catalog-postgres";
import {
  adminMcpEnvelopeSchema,
  type AdminMcpEnvelope,
} from "@moya/contracts/internal/admin-mcp";
import { sql, type PostgresAdapter } from "@payloadcms/db-postgres";
import {
  createLocalReq,
  docAccessOperation,
  duplicateOperation,
  getPayload,
  restoreVersionOperation,
  type Payload,
  type SanitizedConfig,
  type TypedUser,
} from "payload";
import sharp from "sharp";
import {
  afterAll,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";

import { saveDraft } from "admin/editorial";
import {
  approveArticleBatch,
  publishApprovedArticle,
  saveArticleDraft,
} from "admin/editorial-content";

import {
  connectClient,
  serveRoutes,
  syntheticCatalogDraft,
} from "./admin-mcp-wire.js";

/*
 * article-own-pictures-v1 (#553): an editorial Article carries pictures of its own,
 * from a draft save through the Admin MCP to what the public views, the worker's
 * snapshot and the Backend's reader answer. Rows of the Behavior Matrix in
 * docs/development/article-own-pictures-v1.md. The Backend's two answers, the render
 * recipe and which images have a complete public set, are said by the test over the real
 * operator route; admin-mcp-delivery-render.test.ts runs the real worker.
 */
if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const run = randomUUID();
const PLACE = "article pictures";

let config: SanitizedConfig;
let payload: Payload;
let server: Awaited<ReturnType<typeof serveRoutes>>;
let client: Client;
let operator: Server;
let pool: ReturnType<typeof createPostgresPool>;
let owner: TypedUser;
let automation: TypedUser;
let reviewer: TypedUser;
/** The media ids whose public set the Backend calls complete. */
const complete = new Set<string>();
let policyReads = 0;

const adapter = () => payload.db as unknown as PostgresAdapter;
const rowsOf = async (query: ReturnType<typeof sql>) =>
  (await adapter().drizzle.execute(query)).rows as Json[];
const reqFor = (user: TypedUser) => createLocalReq({ user }, payload);
const codeOf = async (operation: Promise<unknown>) => {
  try {
    await operation;
    return "NONE";
  } catch (error) {
    const { data, message } = error as {
      data?: { code?: string; fields?: string[] };
      message: string;
    };
    return [data?.code ?? message, ...(data?.fields ?? [])].join(" ");
  }
};

const call = async (name: string, args: Json): Promise<Json> => {
  const result = await client.callTool({ name, arguments: args });
  const envelope = adminMcpEnvelopeSchema.parse(result.structuredContent);
  expect(result.isError === true).toBe(!envelope.ok);
  return envelope as AdminMcpEnvelope as Json;
};
const execute = (op: string, input: Json, requestId = randomUUID()) =>
  call("admin_execute", { requestId, op, input });
const read = (op: string, input: Json) => call("admin_read", { op, input });
const preview = (op: string, targets: readonly Json[]) =>
  call("admin_preview", { requestId: randomUUID(), op, targets });
const rowOf = (answer: Json) => answer.data.results[0] as Json;
const refusalOf = (answer: Json) =>
  [...(answer.data?.failed ?? []), ...(answer.data?.conflict ?? [])][0] as Json;

const facts = {
  credit: "合成博物馆",
  source: "合成博物馆官网",
  sourceUrl: "https://museum.example.invalid/exhibition",
  rightsState: "official_unconfirmed",
} as const;

let pictures = 0;
const upload = async (
  user: TypedUser,
  data: Json,
  size: { width: number; height: number } = { width: 30, height: 20 },
) => {
  pictures += 1;
  const bytes = await sharp({
    create: {
      ...size,
      channels: 3,
      background: { r: pictures % 256, g: 90, b: 60 },
    },
  })
    .png()
    .toBuffer();
  return payload.create({
    collection: "media",
    req: await reqFor(user),
    user,
    overrideAccess: false,
    data: {
      mediaId: `picture-${pictures}-${run}`,
      origin: "upload",
      objectKey: "",
      sha256: "",
      alt: `合成配图 ${pictures}`,
      ...data,
    } as never,
    file: {
      name: "synthetic.png",
      data: bytes,
      mimetype: "image/png",
      size: bytes.length,
    },
  });
};
const picture = (data: Json = {}) =>
  upload(owner, { use: "article", ...facts, ...data });

/** A new Article, as an AI makes one: previewed, then run. */
const article = async (content: Json = {}) => {
  const planned = await preview("editorial.save-article-draft", [
    {
      content: {
        presentation: "news",
        title: `合成近闻 ${randomUUID()}`,
        byline: "合成编辑部",
        sections: [{ body: "第一段。" }],
        citations: [],
        ...content,
      },
    },
  ]);
  expect(planned, JSON.stringify(planned)).toMatchObject({ ok: true });
  const done = await call("admin_execute_irreversible", {
    requestId: randomUUID(),
    previewId: planned.data.previewId,
  });
  expect(done, JSON.stringify(done)).toMatchObject({ ok: true });
  return rowOf(done) as {
    id: number;
    articleId: string;
    revision: number;
    fingerprint: string;
  };
};
const save = async (id: number, content: Json) => {
  const [{ revision }] = (await rowsOf(sql`
    SELECT version_revision::integer AS revision FROM _articles_v
    WHERE parent_id = ${id} AND latest`)) as [{ revision: number }];
  return execute("editorial.save-article-draft", {
    id,
    expectedRevision: revision,
    content,
  });
};
const act = async (op: "publish" | "withdraw", id: number) => {
  const [{ revision }] = (await rowsOf(sql`
    SELECT version_revision::integer AS revision FROM _articles_v
    WHERE parent_id = ${id} AND latest`)) as [{ revision: number }];
  return execute(`article.${op}`, { id, expected: { revision } });
};

const requestsOf = async (id: number) =>
  (
    await rowsOf(sql`
      SELECT state, state_version, expires_at > now() + interval '6 days' AS fresh
      FROM article_picture_requests WHERE media_document_id = ${id}
      ORDER BY created_at, state_version`)
  ).map(({ state, fresh }) => (fresh ? state : `${state} old`));
/** Whether readers can be served the picture: the worker's own published list. */
const isPublic = async (mediaId: string) =>
  (
    await rowsOf(
      sql`SELECT catalog_id, is_representative, position FROM catalog_media WHERE media_id = ${mediaId}`,
    )
  ).length === 1;
const publicArticle = (articleId: string) =>
  new PostgresEditorialContentAdapter(pool).findArticle(articleId as never);

beforeAll(async () => {
  const credential = randomUUID();
  operator = createServer((request, response) => {
    void handleOperatorRequest(
      request,
      response,
      new URL(request.url!, "http://127.0.0.1").pathname,
      {
        moderationService: {},
        operatorCredential: credential,
        catalogRecipePolicy: async () => {
          policyReads += 1;
          return currentCatalogRecipePolicy();
        },
        catalogPublishedRenditions: async (
          media: readonly { mediaId: string; objectKey: string }[],
        ) => ({
          media: media.map(({ mediaId, objectKey }) => ({
            mediaId,
            objectKey,
            complete: complete.has(mediaId),
          })),
        }),
      } as unknown as OperatorRouteDependencies,
    );
  });
  await new Promise<void>((resolve) =>
    operator.listen(0, "127.0.0.1", resolve),
  );
  vi.stubEnv(
    "COMMUNITY_OPERATOR_BASE_URL",
    `http://127.0.0.1:${(operator.address() as AddressInfo).port}`,
  );
  vi.stubEnv("COMMUNITY_OPERATOR_TOKEN", credential);
  config = await (await import("admin/config")).default;
  payload = await getPayload({ config });
  const account = (role: string) =>
    payload.create({
      collection: "users",
      overrideAccess: true,
      data: {
        email: `pictures-${role}-${run}@example.invalid`,
        password: randomBytes(24).toString("hex"),
        role: role as never,
        scopeCatalogIds: [],
      },
    });
  owner = await account("owner");
  automation = await account("automation");
  reviewer = await account("reviewer");
  const ai = await account("ai_operator");
  const secret = randomBytes(32).toString("hex");
  await payload.create({
    collection: "payload-mcp-api-keys",
    overrideAccess: true,
    data: {
      user: ai.id,
      label: "synthetic-pictures",
      enableAPIKey: true,
      apiKey: secret,
      toolProfile: "full",
    } as never,
  });
  server = await serveRoutes(config);
  client = (
    await connectClient(server.endpoint, {
      authorization: ["Bearer", secret].join(" "),
    })
  ).client;
  pool = createPostgresPool(
    parsePostgresConfig({ DATABASE_URL: process.env.CMS_DATABASE_URL }),
  );
}, 60_000);

beforeEach(() => complete.clear());

afterAll(async () => {
  await client?.close();
  await server?.close();
  if (pool) await closePostgresPool(pool);
  await payload?.destroy();
  if (operator) {
    operator.closeAllConnections();
    await new Promise((resolve) => operator.close(resolve));
  }
  vi.unstubAllEnvs();
});

describe("a picture of an Article's own", () => {
  it("is refused without who made it, where it came from and its rights state", async () => {
    const without = async (field: string) =>
      codeOf(picture({ [field]: undefined }));
    expect(await without("credit")).toBe(
      "ARTICLE_PICTURE_RIGHTS_REQUIRED credit",
    );
    expect(await without("source")).toBe(
      "ARTICLE_PICTURE_RIGHTS_REQUIRED source",
    );
    expect(await without("rightsState")).toBe(
      "ARTICLE_PICTURE_RIGHTS_REQUIRED rightsState",
    );
    // A licence that asks for its address, and an address where there is no licence.
    expect(await codeOf(picture({ rightsState: "cc_by" }))).toBe(
      "ARTICLE_PICTURE_RIGHTS_REQUIRED licenceUrl",
    );
    expect(
      await codeOf(
        picture({ licenceUrl: "https://licence.example.invalid/by/4.0" }),
      ),
    ).toBe("ARTICLE_PICTURE_RIGHTS_REQUIRED licenceUrl");
    expect(await codeOf(picture({ sourceUrl: "http://plain.invalid/" }))).toBe(
      "ARTICLE_PICTURE_RIGHTS_REQUIRED sourceUrl",
    );
    // Readers follow the address, so one copied with its signature is not taken.
    expect(
      await codeOf(
        picture({
          sourceUrl: `https://cdn.example.invalid/a.jpg?signature=${"0".repeat(8)}`,
        }),
      ),
    ).toBe("ARTICLE_PICTURE_LINK_REFUSED sourceUrl");
  });

  it("takes an official picture and one from other material whose permission is not confirmed", async () => {
    for (const rightsState of ["official_unconfirmed", "other_unconfirmed"]) {
      const row = await picture({ rightsState });
      expect(row).toMatchObject({
        use: "article",
        rightsState,
        credit: facts.credit,
        source: facts.source,
      });
      // One place in the store for all of them, where no record's originals are.
      expect(row.objectKey).toContain(
        `editorial/${createHash("sha256").update(PLACE).digest("hex")}/`,
      );
    }
  });

  it("opens an empty form for the Owner and tells a person what is missing in words", async () => {
    // The Admin asks with nothing chosen yet, and shows the form only on a yes.
    const mayCreate = async (user: TypedUser) =>
      (
        await docAccessOperation({
          collection: payload.collections.media,
          data: { _status: "draft" },
          req: await reqFor(user),
        })
      ).create;
    expect(await mayCreate(owner)).toBe(true);
    expect(await mayCreate(automation)).toBeFalsy();
    expect(await mayCreate(reviewer)).toBeFalsy();
    // The yes is for the form alone: a row still needs its record, or its use and facts.
    await expect(upload(owner, {})).rejects.toThrow();
    await expect(picture({ credit: "" })).rejects.toThrow(
      /^请填写完整：署名.*（ARTICLE_PICTURE_RIGHTS_REQUIRED）$/u,
    );
  });

  it("keeps a description readers can be given, whoever wrote it with a space", async () => {
    // One Article's bad description would fail the public list for every other.
    const own = await picture({ alt: "  展厅一角 " });
    expect(own.alt).toBe("展厅一角");
    await expect(picture({ alt: "   " })).rejects.toThrow("图片说明");
    const made = await article({ coverImage: own.id });
    complete.add(own.mediaId);
    expect(await act("publish", made.id)).toMatchObject({ ok: true });
    const edited = await payload.update({
      collection: "media",
      id: own.id,
      req: await reqFor(owner),
      user: owner,
      overrideAccess: false,
      data: { alt: "展厅另一角 " },
    });
    expect(edited.alt).toBe("展厅另一角");
    // The Article's own words for its cover are trimmed where they are read.
    await save(made.id, { coverAlt: " 封面说明 " });
    expect(await act("publish", made.id)).toMatchObject({ ok: true });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: own.mediaId, alt: "封面说明" },
    });
    // A row that breaks the rule some other way is not published.
    const other = await picture();
    const waiting = await article({ coverImage: other.id });
    complete.add(other.mediaId);
    await rowsOf(sql`UPDATE media SET alt = ' 合成' WHERE id = ${other.id}`);
    expect(await act("publish", waiting.id)).toMatchObject({
      ok: false,
      code: "ARTICLE_PICTURE_INVALID",
    });
  });

  it("is attached, replaced and removed by the Owner and the operator AI alone, and shown by an approved publication", async () => {
    const own = await picture();
    const inside = await picture();
    const made = await article({
      coverImage: own.id,
      sections: [{ body: "第一段。" }, { body: "第二段。", image: inside.id }],
    });
    const asAutomation = async (content: Json, id?: number) =>
      saveArticleDraft(await reqFor(automation), {
        ...(id === undefined ? {} : { id, expectedRevision: made.revision }),
        idempotencyKey: randomUUID(),
        content: {
          presentation: "news",
          title: "合成近闻",
          byline: "合成编辑部",
          coverImage: own.id,
          sections: [
            { body: "第一段。" },
            { body: "第二段。", image: inside.id },
          ],
          citations: [],
          ...content,
        } as never,
      });
    expect(await codeOf(asAutomation({}))).toBe(
      "ARTICLE_PICTURE_OWNER_ONLY coverImage sections",
    );
    for (const coverImage of [inside.id, null])
      expect(await codeOf(asAutomation({ coverImage }, made.id))).toBe(
        "ARTICLE_PICTURE_OWNER_ONLY coverImage",
      );
    expect(
      await codeOf(asAutomation({ sections: [{ body: "第一段。" }] }, made.id)),
    ).toBe("ARTICLE_PICTURE_OWNER_ONLY sections");
    // Nor does a copy of the Owner's Article carry them off.
    expect(
      await codeOf(
        duplicateOperation({
          collection: payload.collections.articles,
          id: made.id,
          depth: 0,
          draft: true,
          overrideAccess: false,
          req: await reqFor(automation),
        }),
      ),
    ).toBe("ARTICLE_PICTURE_OWNER_ONLY coverImage sections");
    // The text around them, and the order of the sections, stay its to edit.
    const edited = await asAutomation(
      {
        summary: "自动化改过的摘要",
        sections: [
          { body: "第二段，改过。", image: inside.id },
          { body: "第一段。" },
        ],
      },
      made.id,
    );
    // What the Owner approves for it, it publishes, pictures included.
    const approval = await approveArticleBatch(await reqFor(owner), {
      automationUserId: Number(automation.id),
      items: [{ id: made.id, revision: edited.revision }],
    });
    const publish = async () =>
      publishApprovedArticle(await reqFor(automation), {
        approvalId: approval.approvalId,
        id: made.id,
        idempotencyKey: `${run}:approved`,
      });
    expect(await codeOf(publish())).toBe(
      "ARTICLE_PICTURE_NOT_READY coverImage sections",
    );
    complete.add(own.mediaId);
    complete.add(inside.mediaId);
    expect(await publish()).toMatchObject({ status: "published" });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: own.mediaId },
      sections: [{ image: { id: inside.mediaId } }, { image: null }],
    });
  });

  it("belongs to the Owner and the operator AI, and to no Catalog record", async () => {
    expect(
      await codeOf(upload(automation, { use: "article", ...facts })),
    ).toMatch(/not allowed|MEDIA_FORBIDDEN/u);
    expect(await codeOf(picture({ catalogId: `catalog-${run}` }))).toBe(
      "MEDIA_IDENTITY_INVALID",
    );
    // A Catalog original says nothing of these, and an own picture has no place in one.
    expect(
      await codeOf(upload(owner, { catalogId: `catalog-${run}`, ...facts })),
    ).toBe("MEDIA_INPUT_INVALID");
    const own = await picture();
    expect(
      await codeOf(
        saveDraft(await reqFor(owner), {
          idempotencyKey: `${run}:lists-a-picture`,
          content: {
            ...syntheticCatalogDraft(`catalog-${run}`, `source-${run}`),
            media: [
              {
                mediaId: own.mediaId,
                objectKey: own.objectKey,
                width: own.width,
                height: own.height,
                alt: own.alt,
                position: 0,
                isRepresentative: true,
              },
            ],
          },
        }),
      ),
    ).toBe("MEDIA_REFERENCE_INVALID");
    // What it is for never changes; what it says of its maker can be corrected.
    const change = async (data: Json) =>
      payload.update({
        collection: "media",
        id: own.id,
        req: await reqFor(owner),
        user: owner,
        overrideAccess: false,
        data: data as never,
      });
    expect(await codeOf(change({ use: "catalog" }))).toBe(
      "MEDIA_IDENTITY_IMMUTABLE",
    );
    expect(await codeOf(change({ credit: "" }))).toBe(
      "ARTICLE_PICTURE_RIGHTS_REQUIRED credit",
    );
    expect(await change({ rightsState: "permission_given" })).toMatchObject({
      rightsState: "permission_given",
      credit: facts.credit,
    });
  });
});

describe("from a draft to readers", () => {
  it("asks for the public copy on a draft save, refuses to publish before it is there, then publishes with the credit", async () => {
    const cover = await picture();
    const inside = await picture({
      credit: "合成摄影",
      source: "合成图录，第 12 页",
      sourceUrl: undefined,
      rightsState: "cc_by_sa",
      licenceUrl: "https://licence.example.invalid/by-sa/4.0",
    });
    const made = await article({
      coverImage: cover.id,
      sections: [
        { body: "第一段。", image: inside.id, imageCaption: "展厅一角" },
      ],
    });
    expect(await requestsOf(cover.id)).toEqual(["release_requested"]);
    expect(await requestsOf(inside.id)).toEqual(["release_requested"]);
    // A draft is no publication: nothing public names the pictures.
    expect(await isPublic(cover.mediaId)).toBe(false);

    // The worker reads them as it reads a Catalog release: one image a request.
    const snapshot = await readCatalogSourceSnapshot(pool, pool);
    expect(snapshot?.undecodableIntentIds).toBeUndefined();
    expect(
      snapshot?.preparations
        ?.filter(({ media }) =>
          media.some(({ mediaId }) => mediaId === cover.mediaId),
        )
        .map(({ state, documentId, catalogId, media }) => ({
          state,
          documentId,
          catalogId,
          media,
        })),
    ).toEqual([
      {
        state: "release_requested",
        documentId: 1_000_000_000 + cover.id,
        catalogId: `article-picture-${cover.id}`,
        media: [
          {
            ordinal: 1,
            mediaId: cover.mediaId,
            objectKey: cover.objectKey,
            sourceSha256: cover.sha256,
            width: 30,
            height: 20,
          },
        ],
      },
    ]);
    expect(
      snapshot?.publishedSources.some(
        ({ mediaId }) => mediaId === cover.mediaId,
      ),
    ).toBe(false);

    const status = await read("article.picture_status", { id: made.id });
    expect(status).toMatchObject({
      ok: true,
      data: {
        id: made.id,
        ready: false,
        pictures: [
          { field: "coverImage", media: cover.id, state: "preparing" },
          { field: "sections.0.image", media: inside.id, state: "preparing" },
        ],
      },
    });
    // The preview and the publish itself both name the places that are not ready.
    complete.add(inside.mediaId);
    const planned = await preview("article.publish", [
      { id: made.id, expected: { revision: made.revision } },
    ]);
    expect(planned).toMatchObject({ ok: false, code: "INPUT_INVALID" });
    expect(planned.issues).toEqual([
      {
        path: ["targets", 0, "content", "coverImage"],
        code: "picture_not_ready",
      },
    ]);
    const requestId = randomUUID();
    const publish = {
      id: made.id,
      expected: { revision: made.revision, fingerprint: made.fingerprint },
    };
    const early = await execute("article.publish", publish, requestId);
    expect(early).toMatchObject({
      ok: false,
      code: "ARTICLE_PICTURE_NOT_READY",
    });
    expect(refusalOf(early)).toMatchObject({ fields: ["coverImage"] });
    expect(await publicArticle(made.articleId)).toBeNull();

    // Once the copies are there the same request goes through.
    complete.add(cover.mediaId);
    expect(
      await preview("article.publish", [
        { id: made.id, expected: { revision: made.revision } },
      ]),
    ).toMatchObject({ ok: true, data: { sealed: true } });
    expect(await execute("article.publish", publish, requestId)).toMatchObject({
      ok: true,
    });
    expect(await requestsOf(cover.id)).toEqual(["released"]);
    const [listed] = await rowsOf(
      sql`SELECT * FROM catalog_media WHERE media_id = ${cover.mediaId}`,
    );
    expect(listed).toMatchObject({
      catalog_id: null,
      is_representative: false,
      position: null,
      object_key: cover.objectKey,
    });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: cover.mediaId, objectKey: cover.objectKey, alt: cover.alt },
      // Not confirmed is told to the Admin, and never read as a licence.
      coverCredit: {
        type: "picture",
        credit: facts.credit,
        source: facts.source,
        sourceUrl: facts.sourceUrl,
        licence: null,
      },
      sections: [
        {
          image: { id: inside.mediaId },
          imageCaption: "展厅一角",
          imageCredit: {
            type: "picture",
            credit: "合成摄影",
            source: "合成图录，第 12 页",
            sourceUrl: null,
            licence: {
              code: "cc-by-sa",
              url: "https://licence.example.invalid/by-sa/4.0",
            },
          },
        },
      ],
    });
    // A text edit of the live Article asks for nothing again.
    const before = policyReads;
    expect(await save(made.id, { summary: "改过的摘要" })).toMatchObject({
      ok: true,
    });
    expect(policyReads).toBe(before);
    expect(await requestsOf(cover.id)).toEqual(["released"]);
  });

  it("changes, then removes, the picture of a published Article without a withdrawal", async () => {
    const first = await picture();
    const second = await picture();
    const made = await article({ coverImage: first.id });
    complete.add(first.mediaId);
    expect(await act("publish", made.id)).toMatchObject({ ok: true });

    expect(await save(made.id, { coverImage: second.id })).toMatchObject({
      ok: true,
      data: { results: [{ changedFields: ["coverImage"] }] },
    });
    // The new one is on its way, and readers still have the old one.
    expect(await requestsOf(second.id)).toEqual(["release_requested"]);
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: first.mediaId },
    });
    expect(await act("publish", made.id)).toMatchObject({
      code: "ARTICLE_PICTURE_NOT_READY",
    });
    expect(await isPublic(first.mediaId)).toBe(true);
    complete.add(second.mediaId);
    expect(await act("publish", made.id)).toMatchObject({ ok: true });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: second.mediaId },
    });
    expect(await isPublic(first.mediaId)).toBe(false);
    expect(await requestsOf(first.id)).toEqual(["withdrawn"]);

    expect(await save(made.id, { coverImage: null })).toMatchObject({
      ok: true,
      data: { results: [{ changedFields: ["coverImage"] }] },
    });
    expect(await act("publish", made.id)).toMatchObject({ ok: true });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: null,
      coverCredit: null,
    });
    expect(await isPublic(second.mediaId)).toBe(false);
    expect(await requestsOf(second.id)).toEqual(["withdrawn"]);
  });

  it("keeps a picture two Articles show until both let go, and asks again after a withdrawal", async () => {
    const shared = await picture();
    const one = await article({ coverImage: shared.id });
    const two = await article({
      sections: [{ body: "第一段。", image: shared.id }],
    });
    complete.add(shared.mediaId);
    expect(await act("publish", one.id)).toMatchObject({ ok: true });
    expect(await act("publish", two.id)).toMatchObject({ ok: true });
    // Shown twice, listed once.
    expect(await isPublic(shared.mediaId)).toBe(true);
    expect(await act("withdraw", one.id)).toMatchObject({ ok: true });
    expect(await isPublic(shared.mediaId)).toBe(true);
    expect(await requestsOf(shared.id)).toEqual(["released"]);
    expect(await act("withdraw", two.id)).toMatchObject({ ok: true });
    expect(await isPublic(shared.mediaId)).toBe(false);
    expect(await requestsOf(shared.id)).toEqual(["withdrawn"]);

    // The copy may still be there for a minute, and it is not what readers would keep.
    expect(
      await read("article.picture_status", { id: one.articleId }),
    ).toMatchObject({
      data: { ready: false, pictures: [{ state: "not_requested" }] },
    });
    expect(await act("publish", one.id)).toMatchObject({
      code: "ARTICLE_PICTURE_NOT_READY",
    });
    const asked = await execute("article.prepare_pictures", { id: one.id });
    expect(asked).toMatchObject({ ok: true });
    expect(await requestsOf(shared.id)).toEqual([
      "withdrawn",
      "release_requested",
    ]);
    complete.clear();
    const again = await execute("article.prepare_pictures", { id: one.id });
    expect(again).toMatchObject({
      ok: false,
      code: "QUEUED",
      next: {
        tool: "admin_read",
        args: { op: "article.picture_status", input: { id: one.id } },
      },
    });
    expect(await requestsOf(shared.id)).toHaveLength(2);
    complete.add(shared.mediaId);
    expect(await act("publish", one.id)).toMatchObject({ ok: true });
  });

  it("asks again when a release has changed the render recipes", async () => {
    // The worker takes no request of other recipes, so the old one would never be done.
    const cover = await picture();
    const made = await article({ coverImage: cover.id });
    await rowsOf(
      sql`UPDATE article_picture_requests SET recipe_manifest_sha256 = ${"e".repeat(64)} WHERE media_document_id = ${cover.id}`,
    );
    await save(made.id, { summary: "合成" });
    const both = ["superseded", "release_requested"];
    expect(await requestsOf(cover.id)).toEqual(both);
    await save(made.id, { summary: "合成，再改" });
    expect(await requestsOf(cover.id)).toEqual(both);
  });

  it("asks again for the picture a restored version brings back", async () => {
    const first = await picture();
    const made = await article({ coverImage: first.id });
    await save(made.id, { coverImage: null });
    const [version] = await rowsOf(sql`
      SELECT id, (SELECT version_revision::integer FROM _articles_v
        WHERE parent_id = ${made.id} AND latest) AS revision
      FROM _articles_v
      WHERE parent_id = ${made.id} AND version_cover_image_id = ${first.id}
      ORDER BY created_at LIMIT 1`);
    await rowsOf(
      sql`UPDATE article_picture_requests SET expires_at = now() - interval '1 hour' WHERE media_document_id = ${first.id}`,
    );
    const req = await createLocalReq({ user: owner }, payload);
    req.query = { expectedRevision: String(version!.revision) };
    // The operation the Admin's restore button calls; the Local API drops `draft`.
    await restoreVersionOperation({
      collection: payload.collections.articles,
      id: version!.id,
      draft: true,
      overrideAccess: false,
      req,
    });
    expect((await requestsOf(first.id)).at(-1)).toBe("release_requested");
    complete.add(first.mediaId);
    expect(await act("publish", made.id)).toMatchObject({ ok: true });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: first.mediaId },
    });
  });

  it("lets a person publish ahead of the picture under the Development switch, and never an AI key", async () => {
    const cover = await picture();
    const made = await article({ coverImage: cover.id });
    vi.stubEnv("CMS_CATALOG_DIRECT_PUBLISH", "on");
    try {
      expect(await act("publish", made.id)).toMatchObject({
        code: "ARTICLE_PICTURE_NOT_READY",
      });
      const latest = await payload.findByID({
        collection: "articles",
        id: made.id,
        depth: 0,
        draft: true,
        overrideAccess: true,
      });
      await payload.update({
        collection: "articles",
        id: made.id,
        req: await reqFor(owner),
        user: owner,
        overrideAccess: false,
        data: { revision: latest.revision ?? null, _status: "published" },
      });
      expect(await isPublic(cover.mediaId)).toBe(true);
    } finally {
      vi.stubEnv("CMS_CATALOG_DIRECT_PUBLISH", "off");
    }
  });

  it("renews a request that is about to lapse, and drops one that has", async () => {
    const cover = await picture();
    const made = await article({ coverImage: cover.id });
    await rowsOf(
      sql`UPDATE article_picture_requests SET expires_at = now() + interval '1 hour' WHERE media_document_id = ${cover.id}`,
    );
    await save(made.id, { summary: "合成" });
    expect(await requestsOf(cover.id)).toEqual([
      "superseded old",
      "release_requested",
    ]);
    await rowsOf(
      sql`UPDATE article_picture_requests SET expires_at = now() - interval '1 hour' WHERE media_document_id = ${cover.id} AND ended_at IS NULL`,
    );
    complete.add(cover.mediaId);
    // Lapsed: the worker is taking the copy back, so it is not ready whatever is there.
    expect(await act("publish", made.id)).toMatchObject({
      code: "ARTICLE_PICTURE_NOT_READY",
    });
    const snapshot = await readCatalogSourceSnapshot(pool, pool);
    expect(
      snapshot?.preparations
        ?.filter(({ catalogId }) => catalogId === `article-picture-${cover.id}`)
        .map(({ state, media }) => [state, media.length])
        .sort(),
    ).toEqual([
      ["expired", 0],
      ["superseded", 0],
    ]);
  });
});

describe("a Catalog record's picture beside it", () => {
  it("takes one source for one place, and tells readers which record it is", async () => {
    const own = await picture();
    const catalogId = `lender-${run}`;
    const media = await upload(owner, { catalogId, rights: "Synthetic" });
    const title = "合成碑刻";
    const draft = await saveDraft(await reqFor(owner), {
      idempotencyKey: `${run}:lender`,
      content: {
        ...syntheticCatalogDraft(catalogId, `source-${catalogId}`),
        title,
        media: [
          {
            mediaId: media.mediaId,
            objectKey: media.objectKey,
            width: media.width,
            height: media.height,
            alt: media.alt,
            position: 0,
            isRepresentative: true,
            rights: "Synthetic",
          },
        ],
      },
    });
    complete.add(media.mediaId);
    expect(
      await execute("catalog.publish", {
        id: draft.id,
        expected: { revision: draft.revision },
      }),
    ).toMatchObject({ ok: true });
    const made = await article({ coverCatalog: draft.id });
    expect(await act("publish", made.id)).toMatchObject({ ok: true });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: media.mediaId },
      coverCredit: { type: "catalog", catalogId, title },
    });

    const both = await save(made.id, { coverImage: own.id });
    expect(both).toMatchObject({
      ok: false,
      code: "ARTICLE_PICTURE_TWO_SOURCES",
    });
    const planned = await preview("editorial.save-article-draft", [
      {
        content: {
          presentation: "news",
          title: "合成",
          byline: "合成",
          sections: [
            { body: "第一段。" },
            { body: "第二段。", image: own.id, imageCatalog: draft.id },
          ],
        },
      },
    ]);
    expect(planned.issues).toEqual([
      {
        path: ["targets", 0, "content", "sections", "1", "image"],
        code: "content_invalid",
      },
    ]);
    // One save swaps them.
    expect(
      await save(made.id, { coverCatalog: null, coverImage: own.id }),
    ).toMatchObject({ ok: true });
    complete.add(own.mediaId);
    expect(await act("publish", made.id)).toMatchObject({ ok: true });
    expect(await publicArticle(made.articleId)).toMatchObject({
      cover: { id: own.mediaId },
      coverCredit: { type: "picture" },
    });
  });

  it("refuses a Catalog original as an own picture, and a missing row", async () => {
    const original = await upload(owner, { catalogId: `other-${run}` });
    for (const coverImage of [original.id, 2_000_000_000]) {
      const planned = await preview("editorial.save-article-draft", [
        { content: { title: "合成", byline: "合成", coverImage } },
      ]);
      expect(planned).toMatchObject({ ok: false, code: "INPUT_INVALID" });
      expect(planned.issues).toEqual([
        {
          path: ["targets", 0, "content", "coverImage"],
          code: "content_invalid",
        },
      ]);
    }
  });
});

describe("what Admin MCP shows and edits", () => {
  it("answers a repeated description as already set, a space at its end included", async () => {
    const own = await picture({ alt: "展厅一角" });
    const got = await call("admin_get", { type: "media", id: own.id });
    expect(
      await execute("media.update_metadata", {
        id: own.id,
        alt: "展厅一角 ",
        expected: { fingerprint: got.data.fingerprint },
      }),
    ).toMatchObject({ data: { already_applied: [own.id] } });
  });

  it("lists the pictures apart, names no record for them, and corrects their facts", async () => {
    const own = await picture();
    const made = await article({ coverImage: own.id });
    complete.add(own.mediaId);
    expect(await act("publish", made.id)).toMatchObject({ ok: true });

    const listed = await call("admin_read", {
      op: "list.media",
      input: { filter: { use: "article" } },
      fields: ["credit", "source", "sourceUrl", "rightsState"],
    });
    const row = (listed.data.rows as Json[]).find(({ id }) => id === own.id)!;
    expect(row).toMatchObject({ use: "article", mediaId: own.mediaId });
    expect(JSON.stringify(listed)).not.toContain(PLACE);
    const got = await call("admin_get", { type: "media", id: own.id });
    expect(got).toMatchObject({ ok: true });
    expect(JSON.stringify(got)).not.toContain(PLACE);

    const edit = (picture: Json, fingerprint: string) =>
      execute("media.update_metadata", {
        id: own.id,
        picture,
        expected: { fingerprint },
      });
    const corrected = await edit(
      { credit: "合成博物馆（更正）", sourceUrl: null },
      got.data.fingerprint,
    );
    expect(corrected).toMatchObject({
      ok: true,
      data: { results: [{ warnings: ["published_articles_changed"] }] },
    });
    // The published page says it at once, with no publish of its own.
    expect(await publicArticle(made.articleId)).toMatchObject({
      coverCredit: { credit: "合成博物馆（更正）", sourceUrl: null },
    });
    // The fingerprint covers the facts, so an edit on what was read before is refused.
    expect(await edit({ source: "合成" }, got.data.fingerprint)).toMatchObject({
      ok: false,
      code: "REVISION_CONFLICT",
    });
    expect(
      await edit(
        { rightsState: "cc_by" },
        rowOf(corrected).fingerprint as string,
      ),
    ).toMatchObject({ ok: false, code: "ARTICLE_PICTURE_RIGHTS_REQUIRED" });
  });

  it("reads and asks for the Owner and the operator AI alone", async () => {
    const { adminOpMeta } = await import("admin/admin-mcp");
    const own = await picture();
    const made = await article({ coverImage: own.id });
    for (const user of [automation, reviewer]) {
      const context = {
        req: await reqFor(user),
        key: {} as never,
        requestKey: randomUUID(),
      };
      expect(
        await adminOpMeta["article.picture_status"].run!(
          { id: made.id },
          context,
        ),
      ).toMatchObject({ ok: false, code: "NOT_FOUND" });
      expect(
        await codeOf(
          adminOpMeta["article.prepare_pictures"].run!(
            { id: made.id },
            context,
          ),
        ),
      ).toBe("AUTHORIZATION_REQUIRED");
    }
  });
});

describe("an exhibition and its works (article-exhibition-v1)", () => {
  const exhibition = {
    opensOn: "2026-06-27",
    closesOn: "2027-01-03",
    venue: "合成博物馆",
    hall: "二楼",
    hours: null,
    admission: "免费",
    booking: {
      need: "none",
      note: null,
      link: { label: "官网", url: "https://museum.example.invalid/visit" },
    },
  };
  const highlight = {
    role: "highlight",
    artist: "合成作者",
    date: "1641年",
    onView: null,
  };
  const more = {
    role: "more",
    artist: null,
    date: null,
    onView: "2月9日至2月28日展出",
  };

  it("goes from a draft save to readers, and leaves again when it is cleared", async () => {
    const own = await picture();
    complete.add(own.mediaId);
    const { id, articleId } = await article({
      // A blank line, as a form may leave one, says nothing to readers.
      exhibition: { ...exhibition, hours: "\u3000" },
      sections: [
        {
          heading: "《甲帖》",
          body: "第一段。",
          image: own.id,
          work: highlight,
        },
        { heading: "《乙帖》", body: "第二段。", work: more },
        { heading: "参观提醒", body: "提醒。" },
      ],
    });
    expect(await act("publish", id)).toMatchObject({ ok: true });
    const shown = (await publicArticle(articleId))!;
    expect(shown.exhibition).toEqual(exhibition);
    expect(shown.sections.map(({ work }) => work)).toEqual([
      highlight,
      more,
      null,
    ]);
    const listed = await new PostgresEditorialContentAdapter(pool).listArticles(
      { page: 1, pageSize: 50 },
    );
    expect(listed.items.find((item) => item.id === articleId)).toMatchObject({
      exhibition,
    });
    // What is read can be sent back as it is.
    const full = await call("admin_get", { type: "article", id, view: "full" });
    const valueOf = (name: string) =>
      full.data.fields.find((field: Json) => field.name === name).value;
    expect(valueOf("sections")[2]).toEqual({
      heading: "参观提醒",
      body: "提醒。",
    });
    expect(
      await save(id, {
        exhibition: valueOf("exhibition"),
        sections: valueOf("sections"),
      }),
    ).toMatchObject({ ok: true });
    // A change of the draft is the draft's alone until it is published.
    expect(
      await save(id, {
        exhibition: null,
        sections: [{ body: "第一段。", work: null }],
      }),
    ).toMatchObject({ ok: true });
    expect((await publicArticle(articleId))!.exhibition).toEqual(exhibition);
    expect(await act("publish", id)).toMatchObject({ ok: true });
    const cleared = (await publicArticle(articleId))!;
    expect(cleared.exhibition).toBeNull();
    expect(cleared.sections.map(({ work }) => work)).toEqual([null]);
  });

  it("is absent on an Article that has none", async () => {
    const { id, articleId } = await article();
    expect(await act("publish", id)).toMatchObject({ ok: true });
    const plain = (await publicArticle(articleId))!;
    expect(plain.exhibition).toBeNull();
    expect(plain.sections[0]!.work).toBeNull();
    const outline = await call("admin_get", { type: "article", id });
    expect(JSON.stringify(outline)).not.toMatch(
      /"name":"exhibition","state":"VALUE"/u,
    );
  });

  it("is refused at a save by its field rules, and at a publish where it is not whole", async () => {
    const { id } = await article();
    for (const wrong of [
      { ...exhibition, opensOn: "2026-02-30" },
      {
        ...exhibition,
        booking: {
          ...exhibition.booking,
          link: {
            label: "官网",
            url: "https://museum.example.invalid/?token=synthetic",
          },
        },
      },
    ])
      expect(await save(id, { exhibition: wrong })).toMatchObject({
        ok: false,
      });
    // A part left out would keep what an earlier save said of it.
    expect(await save(id, { exhibition: { venue: "别处" } })).toMatchObject({
      ok: false,
    });
    expect(
      await save(id, {
        exhibition,
        sections: [{ heading: "《甲帖》", body: "正文", work: highlight }],
      }),
    ).toMatchObject({ ok: true });
    const refused = await act("publish", id);
    expect(refused).toMatchObject({ ok: false });
    expect(JSON.stringify(refused)).toContain("sections");
  });
});

describe("when the Backend does not answer", () => {
  it("saves the draft, asks for nothing, and publishes nothing", async () => {
    const own = await picture();
    const base = process.env.COMMUNITY_OPERATOR_BASE_URL!;
    vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", "http://127.0.0.1:9");
    try {
      const made = await article({ coverImage: own.id });
      expect(await requestsOf(own.id)).toEqual([]);
      vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", base);
      await save(made.id, { summary: "合成" });
      expect(await requestsOf(own.id)).toEqual(["release_requested"]);
      vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", "http://127.0.0.1:9");
      expect(await act("publish", made.id)).toMatchObject({
        ok: false,
        code: "ARTICLE_PICTURE_READINESS_UNAVAILABLE",
        retryable: true,
      });
    } finally {
      vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", base);
    }
  });
});
