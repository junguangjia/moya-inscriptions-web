import { createHash, randomUUID } from "node:crypto";
import { getFileKey } from "@payloadcms/plugin-cloud-storage/utilities";
import {
  ARTICLE_PICTURE_FIELDS,
  ARTICLE_PICTURE_RIGHTS_LABELS,
  ARTICLE_PICTURE_RIGHTS_STATES,
  CATALOG_ORIGINAL_MAX_BYTES,
  CATALOG_ORIGINAL_MAX_EDGE,
  CATALOG_ORIGINAL_MAX_PIXELS,
  editorialDraftSchema,
  editorialMediaSchema,
  type ArticlePictureFacts,
  type EditorialMediaUse,
} from "@moya/contracts/internal/editorial";

import {
  ARTICLE_PICTURE_CREDIT_MAXIMUM,
  ARTICLE_PICTURE_SOURCE_MAXIMUM,
  ARTICLE_PICTURE_URL_MAXIMUM,
} from "@moya/contracts/schemas";
import {
  APIError,
  type Access,
  type CollectionConfig,
  type Field,
  type PayloadRequest,
} from "payload";
import sharp from "sharp";
import {
  ARTICLE_PICTURE_HOME,
  articlePictureFactsOf,
  assertArticlePictureFacts,
  given,
  isArticlePicture,
} from "./article-picture";
import { createLocalPublishedMediaReadAccess } from "./local-read";
import { catalogThumbnailURL } from "./thumbnail-url";

const MIME_FORMATS = {
  "image/jpeg": "jpeg",
  "image/png": "png",
  "image/webp": "webp",
} as const;
export const MAX_MEDIA_BYTES = 40 * 1024 * 1024;
export const MAX_MEDIA_PIXELS = 80_000_000;
const immutableFields = [
  "mediaId",
  "use",
  "catalogId",
  "objectKey",
  "sha256",
  "origin",
  "prefix",
  "filename",
  "mimeType",
  "filesize",
  "width",
  "height",
  "rights",
  "orderConfidence",
] as const;
const controlledFields = [
  "url",
  "thumbnailURL",
  "sizes",
  "focalX",
  "focalY",
] as const;
function fail(code: string): never {
  throw new APIError(code, 400);
}
const validKey = (value: unknown): value is string =>
  typeof value === "string" &&
  value.length > 0 &&
  value.length <= 2048 &&
  value === value.trim() &&
  !value.includes("\u0000");

function assertAdapterPreservesKey(
  objectKey: string,
  prefix: string,
  filename: string,
): void {
  let actual: string;
  try {
    actual = getFileKey({ docPrefix: prefix, filename }).fileKey;
  } catch {
    fail("MEDIA_OBJECT_KEY_REQUIRES_ADAPTER_EXTENSION");
  }
  if (actual !== objectKey) fail("MEDIA_OBJECT_KEY_REQUIRES_ADAPTER_EXTENSION");
}

const keyDigest = (value: string) =>
  createHash("sha256").update(value).digest("hex");

/**
 * The content-addressed key of an editorial original, as the native branch
 * below derives it: editorial/<sha(catalogId)>/<sha(mediaId)>-<sha(bytes)>.<ext>.
 */
export const editorialObjectKey = (
  catalogId: string,
  mediaId: string,
  sha256: string,
  mimeType: keyof typeof MIME_FORMATS,
) => {
  const prefix = `editorial/${keyDigest(catalogId)}`;
  const filename = `${keyDigest(mediaId)}-${sha256}.${mimeType === "image/jpeg" ? "jpg" : MIME_FORMATS[mimeType]}`;
  return { prefix, filename, objectKey: `${prefix}/${filename}` };
};

/** An original the ingest endpoint verified in storage (catalog-ingest.ts). */
export type VerifiedIngest = Readonly<{
  use: EditorialMediaUse;
  /** ARTICLE_PICTURE_HOME for a picture of an Article's own. */
  catalogId: string;
  credit?: string;
  source?: string;
  sourceUrl?: string;
  rightsState?: ArticlePictureFacts["rightsState"];
  licenceUrl?: string;
  mediaId: string;
  origin: "upload";
  objectKey: string;
  prefix: string;
  filename: string;
  sha256: string;
  filesize: number;
  mimeType: keyof typeof MIME_FORMATS;
  width: number;
  height: number;
  alt: string;
  rights?: string;
  orderConfidence?: "HIGH" | "LOW";
}>;
// Module-private: the only way a fileless `upload` create passes the hook.
const verifiedIngests = new WeakMap<PayloadRequest, VerifiedIngest>();

/**
 * Runs `work`, one Local API create of exactly these fields with this
 * request, with the verified-ingest marker set, and always removes it.
 * Payload's Local API mutates and reuses the request it is given
 * (createLocalReq), so the media hook sees this same object.
 */
export async function withVerifiedIngest<T>(
  req: PayloadRequest,
  verified: VerifiedIngest,
  work: () => Promise<T>,
): Promise<T> {
  if (verifiedIngests.has(req)) fail("MEDIA_INPUT_INVALID");
  verifiedIngests.set(req, Object.freeze({ ...verified }));
  try {
    return await work();
  } finally {
    verifiedIngests.delete(req);
  }
}

/** Every persisted field present and equal to the marker, and no other. */
const matchesVerifiedIngest = (
  data: Record<string, unknown>,
  verified: VerifiedIngest,
) => {
  const fields = Object.keys(data)
    .filter((field) => data[field] !== undefined)
    .sort();
  const expected = Object.keys(verified).sort();
  return (
    fields.length === expected.length &&
    fields.every(
      (field, index) =>
        field === expected[index] &&
        data[field] === verified[field as keyof VerifiedIngest],
    )
  );
};

type MediaAccess = {
  read: Access;
  /** Never the read rule: a reviewer reads media and updates none (Issue #441). */
  update: Access;
  canWrite: (
    req: PayloadRequest,
    catalogId: string,
  ) => boolean | Promise<boolean>;
  canRegister: (req: PayloadRequest) => boolean | Promise<boolean>;
  /** Pictures of an Article's own: the Owner and the operator AI. */
  canWriteArticlePicture: (req: PayloadRequest) => boolean;
  localDirectory: string;
  apiBase?: string;
};

const showsArticlePicture = (data: unknown) =>
  isArticlePicture((data ?? {}) as { use?: unknown });

/**
 * Who made it, where it came from, and on what footing it is shown. Unlike a Catalog
 * original's statement these can be corrected: a permission is often confirmed later.
 */
const articlePictureFields: Field[] = [
  {
    name: "credit",
    type: "text",
    label: "署名",
    required: true,
    maxLength: ARTICLE_PICTURE_CREDIT_MAXIMUM,
    admin: {
      condition: showsArticlePicture,
      description: "摄影者、收藏机构或主办方。读者能看到。",
    },
  },
  {
    name: "source",
    type: "text",
    label: "来源",
    required: true,
    maxLength: ARTICLE_PICTURE_SOURCE_MAXIMUM,
    admin: {
      condition: showsArticlePicture,
      description: "从哪里来：官网、书名和页码、图录、媒体包。读者能看到。",
    },
  },
  {
    name: "sourceUrl",
    type: "text",
    label: "来源链接（可选，仅 https）",
    maxLength: ARTICLE_PICTURE_URL_MAXIMUM,
    admin: { condition: showsArticlePicture },
  },
  {
    name: "rightsState",
    type: "select",
    label: "权利状态",
    required: true,
    options: ARTICLE_PICTURE_RIGHTS_STATES.map((value) => ({
      label: ARTICLE_PICTURE_RIGHTS_LABELS[value],
      value,
    })),
    admin: {
      condition: showsArticlePicture,
      description:
        "按实际情况选择。没有确认过授权就选「授权未确认」，不要写成某种许可。",
    },
  },
  {
    name: "licenceUrl",
    type: "text",
    label: "许可协议链接",
    maxLength: ARTICLE_PICTURE_URL_MAXIMUM,
    admin: {
      condition: (data) =>
        showsArticlePicture(data) &&
        ["cc_by", "cc_by_sa", "cc0", "public_domain"].includes(
          String((data as { rightsState?: unknown }).rightsState),
        ),
      description: "CC BY 和 CC BY-SA 必填。",
    },
  },
];

/** Native Payload uploads retain bytes; never configure global Payload `sharp`. */
export function createMediaCollection(options: MediaAccess): CollectionConfig {
  return {
    slug: "media",
    labels: { singular: "图片素材", plural: "图片素材" },
    admin: {
      useAsTitle: "alt",
      group: "内容",
      defaultColumns: ["alt", "use", "updatedAt"],
      description: "保存原始图片。需要更换图片时，请上传一张新图。",
    },
    disableDuplicate: true,
    disableBulkDelete: true,
    access: {
      read: createLocalPublishedMediaReadAccess(options.read),
      create: async ({ req, data }) =>
        // No record chosen: a picture of an Article's own, or the Admin asking whether to
        // open an empty form at all. A create that names neither fails on its fields.
        typeof data?.catalogId === "string" &&
        data.catalogId.length > 0 &&
        !isArticlePicture(data)
          ? options.canWrite(req, data.catalogId)
          : options.canWriteArticlePicture(req),
      update: options.update,
      delete: () => false,
    },
    upload: {
      staticDir: options.localDirectory,
      adminThumbnail: ({ doc }) => catalogThumbnailURL(doc, options.apiBase),
      cacheTags: false,
      mimeTypes: Object.keys(MIME_FORMATS),
      filesRequiredOnCreate: false,
      pasteURL: false,
      crop: false,
      focalPoint: false,
      bulkUpload: true,
      modifyResponseHeaders: ({ headers }) => {
        headers.set("Cache-Control", "private, no-store, max-age=0");
        headers.set("Vary", "Cookie, Authorization");
        return headers;
      },
    },
    fields: [
      {
        type: "collapsible",
        label: "图片详细信息",
        admin: { initCollapsed: true },
        fields: [
          {
            name: "mediaId",
            type: "text",
            label: "图片编号",
            defaultValue: () => `media-${randomUUID()}`,
            admin: { readOnly: true },
            required: true,
            unique: true,
            index: true,
          },
          {
            name: "origin",
            type: "select",
            label: "图片来源",
            required: true,
            defaultValue: "upload",
            options: [
              { label: "上传原图", value: "upload" },
              { label: "已有原图", value: "existing" },
            ],
          },
          {
            name: "objectKey",
            type: "text",
            label: "存储对象键",
            maxLength: 2048,
            required: true,
            unique: true,
            admin: { readOnly: true },
          },
          {
            name: "sha256",
            type: "text",
            label: "文件校验值",
            required: true,
            admin: { readOnly: true },
          },
        ],
      },
      {
        name: "use",
        type: "select",
        label: "用途",
        required: true,
        defaultValue: "catalog",
        options: [
          { label: "资料图片", value: "catalog" },
          { label: "文章配图", value: "article" },
        ],
        admin: {
          components: { Field: "./src/media/MediaUseField#MediaUseField" },
          description:
            "文章配图用于近闻和学术文章：可以是官方图片，也可以来自书籍、图录或网页，须写明署名和来源。",
        },
      },
      {
        name: "catalogId",
        type: "text",
        label: "所属资料",
        required: true,
        index: true,
        admin: {
          components: {
            Field: "./src/media/CatalogOwnershipField#CatalogOwnershipField",
          },
        },
      },
      {
        name: "alt",
        type: "text",
        label: "图片说明",
        admin: {
          components: { Cell: "/src/media/MediaTitleCell#MediaTitleCell" },
        },
        required: true,
        maxLength: 2000,
      },
      ...articlePictureFields,
      {
        name: "rights",
        type: "textarea",
        label: "原始权利说明",
        maxLength: 2000,
        admin: {
          components: {
            Field: "./src/media/OriginalMediaMetadataField#OriginalRightsField",
          },
          description: "创建时填写并保留原始声明；之后不可修改。",
        },
      },
      {
        name: "orderConfidence",
        type: "select",
        label: "排序可信度",
        options: [
          { label: "高", value: "HIGH" },
          { label: "低（顺序待核实）", value: "LOW" },
        ],
        admin: {
          condition: (data) => !isArticlePicture(data ?? {}),
          components: {
            Field:
              "./src/media/OriginalMediaMetadataField#OriginalOrderConfidenceField",
          },
          description: "保留原始排序可信度；LOW 警告不可自动提升或删除。",
        },
      },
    ],
    hooks: {
      beforeOperation: [
        async ({ args, operation, req }) => {
          if (operation === "delete") fail("MEDIA_DELETE_DISABLED");
          if (operation !== "create" && operation !== "update") return;
          if (!("data" in args) || !args.data || typeof args.data !== "object")
            fail("MEDIA_INPUT_INVALID");
          const data = args.data as Record<string, unknown>;
          if (
            ("duplicateFromID" in args && args.duplicateFromID) ||
            req.query?.uploadEdits
          )
            fail("MEDIA_TRANSFORM_DISABLED");
          if (
            controlledFields.some(
              (key) => data[key] !== undefined && data[key] !== null,
            )
          )
            fail("MEDIA_TRANSFORM_DISABLED");
          // A space typed at either end is no part of a description, and readers'
          // schema refuses one that has it. What is left is the field's to judge.
          if (typeof data.alt === "string") data.alt = data.alt.trim();
          if (operation === "update") {
            if (req.file) fail("MEDIA_REPLACEMENT_DISABLED");
            return;
          }
          // Left out reads as a Catalog original, as every row was before `use`.
          const picture = isArticlePicture(data);
          if (!picture && (data.use ?? "catalog") !== "catalog")
            fail("MEDIA_INPUT_INVALID");
          // Payload leaves a field's default out on a request that restored a version.
          data.use ??= "catalog";
          if (
            !editorialMediaSchema.shape.mediaId.safeParse(data.mediaId)
              .success ||
            (picture
              ? ![undefined, ARTICLE_PICTURE_HOME].includes(
                  given(data.catalogId) as string | undefined,
                )
              : !editorialDraftSchema.shape.catalogId.safeParse(data.catalogId)
                  .success)
          )
            fail("MEDIA_IDENTITY_INVALID");
          if (
            !(picture
              ? options.canWriteArticlePicture(req)
              : await options.canWrite(req, String(data.catalogId)))
          )
            throw new APIError("MEDIA_FORBIDDEN", 403);
          if (picture) {
            if (given(data.orderConfidence) !== undefined)
              fail("MEDIA_INPUT_INVALID");
            assertArticlePictureFacts(data);
            data.catalogId = ARTICLE_PICTURE_HOME;
          } else if (Object.keys(articlePictureFactsOf(data)).length > 0)
            fail("MEDIA_INPUT_INVALID");
          const found = await req.payload.find({
            collection: "media",
            where: { mediaId: { equals: data.mediaId } },
            limit: 1,
            depth: 0,
            req,
            overrideAccess: true,
          });
          if (found.docs.length)
            throw new APIError("MEDIA_IDENTITY_EXISTS", 409);
          if (data.origin === "existing") {
            // Only bytes this Admin received can be told to be the picture it names.
            if (picture || !(await options.canRegister(req)) || req.file)
              throw new APIError("MEDIA_REGISTRATION_FORBIDDEN", 403);
            if (
              !validKey(data.objectKey) ||
              !/^[a-f0-9]{64}$/.test(String(data.sha256))
            )
              fail("MEDIA_REGISTRATION_INVALID");
            if (
              !(String(data.mimeType) in MIME_FORMATS) ||
              !Number.isSafeInteger(data.filesize) ||
              Number(data.filesize) <= 0 ||
              !Number.isSafeInteger(data.width) ||
              !Number.isSafeInteger(data.height) ||
              Number(data.width) <= 0 ||
              Number(data.height) <= 0
            )
              fail("MEDIA_REGISTRATION_INVALID");
            const segments = data.objectKey.split("/");
            data.filename = segments.pop();
            data.prefix = segments.join("/");
            assertAdapterPreservesKey(
              data.objectKey,
              String(data.prefix),
              String(data.filename),
            );
            // Payload indexes filename globally, while object storage scopes it
            // by prefix. Never rename an approved legacy key to fit this model.
            const sameFilename = await req.payload.find({
              collection: "media",
              where: { filename: { equals: data.filename } },
              limit: 1,
              depth: 0,
              req,
              overrideAccess: true,
            });
            if (
              sameFilename.docs.some(
                (document) => document.objectKey !== data.objectKey,
              )
            )
              fail("MEDIA_OBJECT_KEY_REQUIRES_ADAPTER_EXTENSION");
            return;
          }
          if (data.origin !== undefined && data.origin !== "upload")
            fail("MEDIA_ORIGIN_INVALID");
          // A Catalog ingest registers bytes it verified in storage, so the
          // record is fileless; only with the module-private marker, only
          // with no file in the request or the storage context (the adapter
          // would PUT over the final key), and only for exactly its fields.
          const verified = verifiedIngests.get(req);
          if (verified) {
            // Single use; the ingest endpoint also removes it in finally.
            verifiedIngests.delete(req);
            const expected = editorialObjectKey(
              verified.catalogId,
              verified.mediaId,
              verified.sha256,
              verified.mimeType,
            );
            if (
              req.file ||
              req.context?._payloadCloudStorage !== undefined ||
              !matchesVerifiedIngest(data, verified) ||
              verified.origin !== "upload" ||
              !/^[a-f0-9]{64}$/.test(verified.sha256) ||
              verified.objectKey !== expected.objectKey ||
              verified.prefix !== expected.prefix ||
              verified.filename !== expected.filename ||
              !Number.isSafeInteger(verified.filesize) ||
              verified.filesize < 1 ||
              verified.filesize > CATALOG_ORIGINAL_MAX_BYTES ||
              !Number.isSafeInteger(verified.width) ||
              !Number.isSafeInteger(verified.height) ||
              verified.width < 1 ||
              verified.height < 1 ||
              verified.width > CATALOG_ORIGINAL_MAX_EDGE ||
              verified.height > CATALOG_ORIGINAL_MAX_EDGE ||
              verified.width * verified.height > CATALOG_ORIGINAL_MAX_PIXELS
            )
              fail("MEDIA_FILE_INVALID");
            data.origin = "upload";
            data.sha256 = verified.sha256;
            data.width = verified.width;
            data.height = verified.height;
            data.prefix = expected.prefix;
            data.objectKey = expected.objectKey;
            data.filename = expected.filename;
            data.filesize = verified.filesize;
            data.mimeType = verified.mimeType;
            return;
          }
          const file = req.file;
          if (
            !file ||
            file.tempFilePath ||
            !Buffer.isBuffer(file.data) ||
            file.size !== file.data.length ||
            file.size <= 0 ||
            file.size > MAX_MEDIA_BYTES ||
            !(file.mimetype in MIME_FORMATS)
          )
            fail("MEDIA_FILE_INVALID");
          if (typeof req.payload.config.sharp === "function")
            fail("MEDIA_ORIGINAL_BYTES_CONFIGURATION_REQUIRED");
          let width: number | undefined;
          let height: number | undefined;
          try {
            const probe = sharp(file.data, {
              limitInputPixels: MAX_MEDIA_PIXELS,
            });
            const info = await probe.metadata();
            if (
              info.format !==
                MIME_FORMATS[file.mimetype as keyof typeof MIME_FORMATS] ||
              (info.pages ?? 1) > 1 ||
              !info.width ||
              !info.height ||
              info.width * info.height > MAX_MEDIA_PIXELS
            )
              fail("MEDIA_FILE_INVALID");
            await probe.stats();
            width = info.width;
            height = info.height;
          } catch {
            fail("MEDIA_FILE_INVALID");
          }
          const digest = createHash("sha256").update(file.data).digest("hex");
          const key = editorialObjectKey(
            String(data.catalogId),
            String(data.mediaId),
            digest,
            file.mimetype as keyof typeof MIME_FORMATS,
          );
          file.name = key.filename;
          data.origin = "upload";
          data.sha256 = digest;
          data.width = width;
          data.height = height;
          data.prefix = key.prefix;
          data.objectKey = key.objectKey;
        },
      ],
      beforeChange: [
        async ({ data, originalDoc, operation, req }) => {
          if (operation === "update") {
            const picture = isArticlePicture(originalDoc);
            if (
              !(picture
                ? options.canWriteArticlePicture(req)
                : await options.canWrite(req, String(originalDoc.catalogId)))
            )
              throw new APIError("MEDIA_FORBIDDEN", 403);
            if (picture) assertArticlePictureFacts({ ...originalDoc, ...data });
            else if (Object.keys(articlePictureFactsOf(data)).length > 0)
              fail("MEDIA_INPUT_INVALID");
            for (const field of immutableFields) {
              if (
                data[field] !== undefined &&
                (data[field] ?? undefined) !== (originalDoc[field] ?? undefined)
              )
                fail("MEDIA_IDENTITY_IMMUTABLE");
              data[field] = originalDoc[field];
            }
          }
          // A form's empty field is no fact, and a Catalog original holds none.
          for (const field of ARTICLE_PICTURE_FIELDS)
            if (data[field] !== undefined)
              data[field] = given(data[field]) ?? null;
          if (
            !validKey(data.objectKey) ||
            data.objectKey !==
              `${data.prefix ? `${String(data.prefix)}/` : ""}${String(data.filename)}`
          )
            fail("MEDIA_OBJECT_KEY_MISMATCH");
          assertAdapterPreservesKey(
            data.objectKey,
            String(data.prefix ?? ""),
            String(data.filename),
          );
          return data;
        },
      ],
      beforeDelete: [() => fail("MEDIA_DELETE_DISABLED")],
    },
  };
}

export { validateCatalogMedia } from "./validation";
