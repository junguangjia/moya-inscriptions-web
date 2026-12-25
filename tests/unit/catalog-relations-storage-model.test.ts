import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

import { describe, expect, it } from "vitest";

import {
  CATALOG_PART_OF_RELATION,
  CATALOG_PHOTO_SCOPES,
  CATALOG_PHOTO_SCOPE_LABELS,
  CATALOG_RELATION_NOTE_MAX_LENGTH,
  CATALOG_RELATION_TYPES,
  EDITORIAL_STATEFUL_FIELDS,
  PRIVATE_OBJECT_KIND,
  SYMMETRIC_CATALOG_RELATION_TYPES,
  canonicalRelationEndpoints,
  editorialContentFromDocument,
  editorialDraftSchema,
  editorialPublishSchema,
  relationLabelFrom,
} from "@moya/contracts/internal/editorial";
import { catalogDetailSchema } from "@moya/contracts/schemas";
import { editorialFields } from "admin/fields";

/**
 * catalog-relations-storage-v1 (#438): the server vocabulary is the intake
 * manifest's vocabulary, so the later upload (#429 step D) maps one to one.
 */
const repository = fileURLToPath(new URL("../../", import.meta.url));
const manifestVocabulary = JSON.parse(
  execFileSync(
    "python3",
    [
      "-I",
      "-B",
      "-c",
      [
        "import json, sys",
        "sys.path.insert(0, 'scripts/intake')",
        "import manifest",
        "print(json.dumps({'scopes': manifest.SCOPES, 'relations': manifest.RELATIONS, 'parent': manifest.PARENT_RELATION, 'kinds': sorted(manifest.CATALOG_KINDS)}, ensure_ascii=False))",
      ].join("\n"),
    ],
    { cwd: repository, encoding: "utf8" },
  ),
) as {
  scopes: Record<string, string>;
  relations: Record<
    string,
    { label: string; reverse: string; symmetric: boolean }
  >;
  parent: Record<
    string,
    { label: string; reverse: string; symmetric: boolean }
  >;
  kinds: string[];
};

const identity = {
  catalogId: "synthetic-catalog-438",
  sourceId: "synthetic-source-438",
  kind: "inscription" as const,
};
const complete = (extra: Record<string, unknown> = {}) => ({
  ...identity,
  title: "合成关系测试",
  ...Object.fromEntries(
    EDITORIAL_STATEFUL_FIELDS.map((name) => [name, { state: "UNSUPPLIED" }]),
  ),
  ...extra,
});
const media = (extra: Record<string, unknown> = {}) => ({
  mediaId: "synthetic-media-438",
  objectKey: "synthetic/438.webp",
  width: 10,
  height: 10,
  alt: "合成图片",
  position: 0,
  isRepresentative: true,
  ...extra,
});

describe("vocabulary shared with the intake manifest", () => {
  it("has exactly the manifest's photo scopes and labels", () => {
    expect(
      Object.fromEntries(
        CATALOG_PHOTO_SCOPES.map((scope) => [
          scope,
          CATALOG_PHOTO_SCOPE_LABELS[scope],
        ]),
      ),
    ).toEqual(manifestVocabulary.scopes);
  });

  it("has exactly the manifest's relation types and its parent relation, labels and symmetry", () => {
    expect(CATALOG_RELATION_TYPES).toEqual({
      ...manifestVocabulary.relations,
      ...manifestVocabulary.parent,
    });
  });

  // catalog-intake-upload-v1 (#454): a manifest's `parent` becomes one part-of
  // relation, and `relations` never names it.
  it("keeps part-of the manifest's parent relation alone, directed", () => {
    expect(Object.keys(manifestVocabulary.parent)).toEqual([
      CATALOG_PART_OF_RELATION,
    ]);
    expect(Object.keys(manifestVocabulary.relations)).not.toContain(
      CATALOG_PART_OF_RELATION,
    );
    expect(CATALOG_RELATION_TYPES[CATALOG_PART_OF_RELATION]).toEqual({
      label: "是…的一部分",
      reverse: "有部分",
      symmetric: false,
    });
    expect(canonicalRelationEndpoints(CATALOG_PART_OF_RELATION, 9, 3)).toEqual({
      source: 9,
      target: 3,
    });
    expect(relationLabelFrom(CATALOG_PART_OF_RELATION, "target")).toBe(
      "有部分",
    );
  });

  it("keeps the public kinds and adds only the private object kind", () => {
    const options = editorialFields
      .flatMap((field) => (field.type === "tabs" ? field.tabs : []))
      .flatMap((tab) => tab.fields)
      .find((field) => "name" in field && field.name === "kind");
    expect(
      options && "options" in options
        ? options.options.map((option) =>
            typeof option === "string" ? option : option.value,
          )
        : [],
    ).toEqual([...manifestVocabulary.kinds.reverse(), PRIVATE_OBJECT_KIND]);
  });

  it("matches the symmetric list written into the database constraint", () => {
    expect(SYMMETRIC_CATALOG_RELATION_TYPES).toEqual([
      "same-text-different-carrier",
      "part-of-same-work",
      "same-site",
      "related",
    ]);
  });
});

describe("relations", () => {
  it("stores a symmetric pair once, smaller endpoint first", () => {
    expect(canonicalRelationEndpoints("same-site", 9, 3)).toEqual({
      source: 3,
      target: 9,
    });
    expect(canonicalRelationEndpoints("same-site", 3, 9)).toEqual({
      source: 3,
      target: 9,
    });
  });

  it("keeps the direction of a directed relation", () => {
    expect(canonicalRelationEndpoints("rubbing-of", 9, 3)).toEqual({
      source: 9,
      target: 3,
    });
  });

  it("reads a directed relation from both sides", () => {
    expect(relationLabelFrom("rubbing-of", "source")).toBe("是…的拓本");
    expect(relationLabelFrom("rubbing-of", "target")).toBe("有拓本");
  });
});

describe("photo roles, evidence and the private object kind", () => {
  it("accepts optional scope and free part tags on an image", () => {
    const parsed = editorialDraftSchema.parse(
      complete({
        media: [media({ scope: "detail", parts: ["碑阴", "题跋"] })],
      }),
    );
    expect(parsed.media[0]).toMatchObject({
      scope: "detail",
      parts: ["碑阴", "题跋"],
    });
    expect(
      editorialDraftSchema.safeParse(complete({ media: [media()] })).success,
    ).toBe(true);
  });

  it("rejects an unknown scope, a repeated or multi-line part", () => {
    for (const extra of [
      { scope: "overview" },
      { parts: ["碑阳", "碑阳"] },
      { parts: ["碑\n阳"] },
      { parts: Array.from({ length: 21 }, (_, i) => `部位${i}`) },
    ])
      expect(
        editorialDraftSchema.safeParse(complete({ media: [media(extra)] }))
          .success,
      ).toBe(false);
  });

  it("accepts an empty list as clearing parts or evidence", () => {
    expect(
      editorialDraftSchema.safeParse(
        complete({ media: [media({ parts: [] })], evidence: [] }),
      ).success,
    ).toBe(true);
  });

  it("fits every manifest limit, counted in UTF-16 units", () => {
    // manifest.py: 12 parts of 40 code points, evidence items and relation
    // notes of 4,000 and 2,000 code points; 𠮷 is two UTF-16 units.
    expect(
      editorialDraftSchema.safeParse(
        complete({
          media: [
            media({
              parts: [..."甲乙丙丁戊己庚辛壬癸子丑"].map(
                (head) => head + "𠮷".repeat(39),
              ),
            }),
          ],
          evidence: [{ text: "𠮷".repeat(4_000) }],
        }),
      ).success,
    ).toBe(true);
    expect(CATALOG_RELATION_NOTE_MAX_LENGTH).toBeGreaterThanOrEqual(2 * 2_000);
  });

  it("keeps evidence as short private texts", () => {
    expect(
      editorialDraftSchema.parse(
        complete({ evidence: [{ text: "年代读自展签" }] }),
      ).evidence,
    ).toEqual([{ text: "年代读自展签" }]);
    expect(
      editorialDraftSchema.safeParse(
        complete({ evidence: [{ text: " 前后空白 " }] }),
      ).success,
    ).toBe(false);
  });

  it("lets an object record be a draft but never published", () => {
    const object = complete({ kind: PRIVATE_OBJECT_KIND });
    expect(editorialDraftSchema.safeParse(object).success).toBe(true);
    const published = editorialPublishSchema.safeParse(object);
    expect(published.success).toBe(false);
    expect(published.error?.issues.map(({ path }) => path)).toContainEqual([
      "kind",
    ]);
  });

  it("does not change the content of a record saved before these fields existed", () => {
    // Payload reads the new empty lists as []; they must vanish so existing
    // fingerprints, approvals and delivery intents stay valid.
    const before = complete({ media: [media()] });
    const after = editorialContentFromDocument({
      ...before,
      evidence: [],
      media: [media({ parts: [], scope: null })],
      contributors: [],
    });
    expect(JSON.stringify(editorialDraftSchema.parse(after))).toBe(
      JSON.stringify(editorialDraftSchema.parse(before)),
    );
  });
});

describe("传 on a public contributor", () => {
  it("is an optional public field with one value", () => {
    const detail = {
      id: "synthetic-catalog-438",
      kind: "inscription",
      title: "合成",
      aliases: [],
      sourceCitations: [],
      media: [],
    };
    expect(
      catalogDetailSchema.safeParse({
        ...detail,
        contributors: [
          {
            name: "合成书者",
            role: "calligrapher",
            attribution: "traditional",
          },
        ],
      }).success,
    ).toBe(true);
    expect(
      catalogDetailSchema.safeParse({
        ...detail,
        contributors: [
          { name: "合成书者", role: "calligrapher", attribution: "doubtful" },
        ],
      }).success,
    ).toBe(false);
  });
});

describe("the Payload write snapshot (review N4′)", () => {
  it("states empty evidence, parts and scope so Payload clears stale rows", async () => {
    const { payloadContentData } = await import("admin/editorial");
    const snapshot = payloadContentData(
      complete({
        media: [
          media(),
          media({
            mediaId: "synthetic-media-439",
            objectKey: "synthetic/439.webp",
            position: 1,
            isRepresentative: false,
            parts: ["碑阴"],
            scope: "detail",
          }),
        ],
      }),
    ) as unknown as {
      evidence: unknown;
      media: { parts: unknown; scope: unknown }[];
    };
    expect(snapshot.evidence).toEqual([]);
    expect(
      snapshot.media.map(({ parts, scope }) => ({ parts, scope })),
    ).toEqual([
      { parts: [], scope: null },
      { parts: ["碑阴"], scope: "detail" },
    ]);
  });
});
