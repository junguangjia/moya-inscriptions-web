import { randomUUID } from "node:crypto";
import {
  afterAll,
  afterEach,
  beforeAll,
  describe,
  expect,
  it,
  vi,
} from "vitest";
import {
  createLocalReq,
  getPayload,
  type Payload,
  type TypedUser,
} from "payload";
import config from "admin/config";
import { readDraft, saveDraft } from "admin/editorial";
import { validateCatalogMedia } from "admin/media";
import { previewCatalogDetail } from "admin/preview";
import {
  EDITORIAL_STATEFUL_FIELDS,
  PRIVATE_OBJECT_KIND,
  editorialDraftSchema,
} from "@moya/contracts/internal/editorial";

/*
 * Shared images (amendment 2026-12-02, section 2 item 2): one registered image
 * listed by several Catalog records. The media row's catalogId is the image's
 * home; another record may list it when the saving actor may edit the home.
 * The image is public only through a published record that lists it, one public
 * row per published record, and a private `object` record that lists it is never
 * read publicly. Synthetic content only.
 */

if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("Synthetic CMS configuration required");

const run = randomUUID();
const catalogId = (name: string) => `shared-${name}-${run}`;
const home = catalogId("home");
const objectRecord = catalogId("object");
const second = catalogId("second");
const preview = catalogId("preview");
const scoped = catalogId("scoped");
const outside = catalogId("outside");
const mediaId = `shared-media-${run}`;
const filename = `shared-${run}.webp`;
// Not an `editorial/` key, so publishing needs no delivery preparation here.
const objectKey = `approved existing/${run}/${filename}`;

let payload: Payload;
let owner: TypedUser;
let aiOperator: TypedUser;
let automation: TypedUser;
let outsider: TypedUser;
let reviewer: TypedUser;

const reqFor = (user: TypedUser) => createLocalReq({ user }, payload);
const aiReq = () =>
  createLocalReq(
    {
      user: {
        ...aiOperator,
        collection: "users",
        _strategy: "mcp-api-key",
      } as unknown as TypedUser,
    },
    payload,
  );
const reviewerReq = () =>
  createLocalReq(
    {
      req: { headers: new Headers({ cookie: "payload-token=synthetic" }) },
      user: { ...reviewer, _strategy: "local-jwt" } as unknown as TypedUser,
    },
    payload,
  );

const account = async (
  name: string,
  role: "owner" | "automation" | "reviewer",
  scopeCatalogIds: string[] = [],
): Promise<TypedUser> => ({
  ...(await payload.create({
    collection: "users",
    overrideAccess: true,
    data: {
      email: `shared-${name}-${run}@example.invalid`,
      password: randomUUID(),
      role,
      scopeCatalogIds,
    },
  })),
  collection: "users",
});

const entry = (
  overrides: Partial<{
    alt: string;
    scope: "environment" | "whole" | "detail" | "label" | "other";
    parts: string[];
    width: number;
  }> = {},
) => ({
  mediaId,
  objectKey,
  width: overrides.width ?? 3,
  height: 2,
  alt: overrides.alt ?? "Synthetic shared caption",
  rights: "Fictional rights",
  orderConfidence: "LOW" as "HIGH" | "LOW",
  position: 0,
  isRepresentative: true,
  ...(overrides.scope === undefined ? {} : { scope: overrides.scope }),
  ...(overrides.parts === undefined ? {} : { parts: overrides.parts }),
});

const content = (
  id: string,
  kind: "inscription" | "calligraphy" | typeof PRIVATE_OBJECT_KIND,
  media: ReturnType<typeof entry>[],
) => ({
  catalogId: id,
  sourceId: `source-${id}`,
  kind,
  title: `Synthetic shared record ${id}`,
  summary: "Synthetic summary",
  ...Object.fromEntries(
    EDITORIAL_STATEFUL_FIELDS.map((name) => [name, { state: "UNSUPPLIED" }]),
  ),
  aliases: [],
  provenance: [],
  sourceCitations: [],
  contributors: [],
  media,
});

const publicRows = async () =>
  (
    await payload.db.pool.query<{
      catalog_id: string;
      alt_text: string;
      position: number;
      is_representative: boolean;
    }>(
      "SELECT catalog_id, alt_text, position, is_representative FROM catalog_media WHERE media_id = $1 ORDER BY catalog_id",
      [mediaId],
    )
  ).rows;

const publish = async (id: number | string, revision: number) =>
  payload.update({
    collection: "catalogs",
    id,
    data: { revision, _status: "published" },
    req: await reqFor(owner),
    user: owner,
    overrideAccess: false,
    overrideLock: false,
  });

const withdraw = async (id: number | string, revision: number) =>
  payload.update({
    collection: "catalogs",
    id,
    data: { revision, _status: "draft" },
    draft: false,
    req: await reqFor(owner),
    user: owner,
    overrideAccess: false,
    overrideLock: false,
  });

const ids: Record<string, { id: number | string; revision: number }> = {};

beforeAll(async () => {
  payload = await getPayload({ config });
  owner = await account("owner", "owner");
  // An ai_operator row is made the way the identity tests make one.
  const ai = await account("ai", "automation");
  aiOperator = {
    ...(await payload.update({
      collection: "users",
      id: ai.id,
      overrideAccess: true,
      data: { role: "ai_operator" },
    })),
    collection: "users",
  };
  automation = await account("automation", "automation", [home, scoped]);
  outsider = await account("outsider", "automation", [outside, preview]);
  reviewer = await account("reviewer", "reviewer");
  await payload.create({
    collection: "media",
    req: await reqFor(owner),
    overrideAccess: false,
    data: {
      mediaId,
      catalogId: home,
      use: "catalog",
      origin: "existing",
      objectKey,
      sha256: "c".repeat(64),
      mimeType: "image/webp",
      filesize: 123,
      width: 3,
      height: 2,
      alt: "Synthetic shared caption",
      rights: "Fictional rights",
      orderConfidence: "LOW",
    },
  });
}, 60_000);
afterEach(() => vi.unstubAllEnvs());
afterAll(async () => {
  await payload?.destroy();
});

describe.sequential("one image listed by several Catalog records", () => {
  it("lets the Owner and the operator AI list another record's image, each record keeping its own scope, parts and alt", async () => {
    const created = await saveDraft(await reqFor(owner), {
      idempotencyKey: `${run}:home`,
      content: content(home, "inscription", [
        entry({ alt: "Home caption", scope: "whole", parts: ["碑阳"] }),
      ]),
    });
    ids.home = created;
    // The Owner lists the home's image on a private object record.
    const object = await saveDraft(await reqFor(owner), {
      idempotencyKey: `${run}:object`,
      content: content(objectRecord, PRIVATE_OBJECT_KIND, [
        entry({ alt: "Private object caption", scope: "detail" }),
      ]),
    });
    // The operator AI edits that listing: other scope and parts, other alt.
    const edited = await saveDraft(await aiReq(), {
      id: object.id,
      expectedRevision: object.revision,
      idempotencyKey: `${run}:object-ai`,
      content: content(objectRecord, PRIVATE_OBJECT_KIND, [
        entry({
          alt: "Private object caption",
          scope: "detail",
          parts: ["碑阴", "印章"],
        }),
      ]),
    });
    ids.object = edited;
    // The operator AI creates a record that lists it too.
    ids.second = await saveDraft(await aiReq(), {
      idempotencyKey: `${run}:second`,
      content: content(second, "calligraphy", [
        entry({ alt: "Second caption", scope: "environment" }),
      ]),
    });
    ids.preview = await saveDraft(await reqFor(owner), {
      idempotencyKey: `${run}:preview`,
      content: content(preview, "calligraphy", [entry()]),
    });

    const homeMedia = (await readDraft(await reqFor(owner), { id: created.id }))
      .content.media;
    const objectMedia = (
      await readDraft(await reqFor(owner), { id: edited.id })
    ).content.media;
    expect(homeMedia).toEqual([
      entry({ alt: "Home caption", scope: "whole", parts: ["碑阳"] }),
    ]);
    expect(objectMedia).toEqual([
      entry({
        alt: "Private object caption",
        scope: "detail",
        parts: ["碑阴", "印章"],
      }),
    ]);
    // Still one image, at its home.
    const rows = await payload.find({
      collection: "media",
      where: { mediaId: { equals: mediaId } },
      req: await reqFor(owner),
      overrideAccess: false,
      depth: 0,
    });
    expect(rows.docs.map((doc) => doc.catalogId)).toEqual([home]);
  });

  it("lets an automation account list it only when the home is inside its scope, and keeps every registered-fact check", async () => {
    // Inside the home's scope: accepted.
    await expect(
      saveDraft(await reqFor(automation), {
        idempotencyKey: `${run}:scoped`,
        content: content(scoped, "inscription", [entry()]),
      }),
    ).resolves.toMatchObject({ revision: expect.any(Number) });
    // Its own record is in scope, the image's home is not.
    await expect(
      saveDraft(await reqFor(outsider), {
        idempotencyKey: `${run}:outside`,
        content: content(outside, "inscription", [entry()]),
      }),
    ).rejects.toThrow("MEDIA_REFERENCE_INVALID");
    const candidate = editorialDraftSchema.parse(
      content(outside, "inscription", [entry()]),
    );
    await expect(
      validateCatalogMedia(await reqFor(outsider), candidate, {
        publishing: false,
      }),
    ).rejects.toThrow("MEDIA_REFERENCE_INVALID");
    await expect(
      validateCatalogMedia(await reqFor(outsider), candidate, {
        publishing: true,
      }),
    ).rejects.toThrow("MEDIA_PUBLICATION_REFERENCE_INVALID");
    // A reviewer never passes a write check, even on a shared image.
    await expect(
      validateCatalogMedia(await reviewerReq(), candidate, {
        publishing: false,
      }),
    ).rejects.toThrow("MEDIA_REFERENCE_INVALID");
    // The Owner may list it anywhere, but only with the registered facts.
    const ownerCandidate = editorialDraftSchema.parse(
      content(outside, "inscription", [entry()]),
    );
    await expect(
      validateCatalogMedia(await reqFor(owner), ownerCandidate, {
        publishing: true,
      }),
    ).resolves.toBeUndefined();
    for (const media of [
      { ...entry(), width: 4 },
      { ...entry(), objectKey: `approved existing/${run}/other.webp` },
      { ...entry(), rights: "Changed fictional rights" },
      { ...entry(), orderConfidence: "HIGH" as const },
    ])
      await expect(
        validateCatalogMedia(
          await reqFor(owner),
          editorialDraftSchema.parse(content(outside, "inscription", [media])),
          { publishing: false },
        ),
      ).rejects.toThrow("MEDIA_REFERENCE_INVALID");
  });

  it("shows the shared image on another record's draft preview, for the Owner and a reviewer, and not past an automation account's scope", async () => {
    vi.stubEnv("CMS_PUBLIC_URL", "https://cms.example.invalid");
    for (const req of [await reqFor(owner), await reviewerReq()]) {
      const detail = await previewCatalogDetail(req, ids.preview!.id);
      expect(detail.id).toBe(preview);
      expect(detail.media).toHaveLength(1);
      expect(detail.media[0]).toMatchObject({
        id: mediaId,
        kind: "image",
        width: 3,
        height: 2,
        src: `https://cms.example.invalid/api/media/file/${filename}`,
      });
    }
    // The outsider's scope holds this record but not the image's home.
    await expect(
      previewCatalogDetail(await reqFor(outsider), ids.preview!.id),
    ).rejects.toThrow("MEDIA_REFERENCE_INVALID");
    // A private object record still has no preview at all.
    await expect(
      previewCatalogDetail(await reqFor(owner), ids.object!.id),
    ).rejects.toThrow("PREVIEW_OBJECT_NOT_PUBLIC");
  });

  it("is public only through published records, one row each, and withdrawing one keeps the others and the private record intact", async () => {
    const objectBefore = await readDraft(await reqFor(owner), {
      id: ids.object!.id,
    });
    expect(await publicRows()).toEqual([]);
    // An object record can never be published, shared image or not.
    await expect(
      publish(ids.object!.id, ids.object!.revision),
    ).rejects.toMatchObject({ code: "OBJECT_NOT_PUBLISHABLE" });

    const homePublished = await publish(ids.home!.id, ids.home!.revision);
    expect(await publicRows()).toEqual([
      {
        catalog_id: home,
        alt_text: "Home caption",
        position: 0,
        is_representative: true,
      },
    ]);
    const secondPublished = await publish(ids.second!.id, ids.second!.revision);
    expect(await publicRows()).toEqual(
      [
        {
          catalog_id: home,
          alt_text: "Home caption",
          position: 0,
          is_representative: true,
        },
        {
          catalog_id: second,
          alt_text: "Second caption",
          position: 0,
          is_representative: true,
        },
      ].sort((a, b) => (a.catalog_id < b.catalog_id ? -1 : 1)),
    );
    // Photo scope and parts are not in the public view at all.
    const columns = (
      await payload.db.pool.query<{ column_name: string }>(
        "SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema() AND table_name = 'catalog_media'",
      )
    ).rows.map(({ column_name }) => column_name);
    expect(columns).not.toContain("scope");
    expect(columns).not.toContain("parts");
    expect(JSON.stringify(await publicRows())).not.toContain(
      "Private object caption",
    );

    // Withdrawing the home removes only its row: the image stays public through
    // the other published record.
    await withdraw(ids.home!.id, Number(homePublished.revision));
    expect(await publicRows()).toEqual([
      {
        catalog_id: second,
        alt_text: "Second caption",
        position: 0,
        is_representative: true,
      },
    ]);
    const objectAfter = await readDraft(await reqFor(owner), {
      id: ids.object!.id,
    });
    expect(objectAfter.revision).toBe(objectBefore.revision);
    expect(objectAfter.content).toEqual(objectBefore.content);

    // With no published record listing it, nothing is public; the image stays.
    await withdraw(ids.second!.id, Number(secondPublished.revision));
    expect(await publicRows()).toEqual([]);
    const media = await payload.find({
      collection: "media",
      where: { mediaId: { equals: mediaId } },
      req: await reqFor(owner),
      overrideAccess: false,
      depth: 0,
    });
    expect(media.docs).toHaveLength(1);
    await expect(
      payload.delete({
        collection: "media",
        id: media.docs[0]!.id,
        overrideAccess: true,
        req: await reqFor(owner),
      }),
    ).rejects.toThrow("MEDIA_DELETE_DISABLED");
  });
});
