import { workspacePageLabel } from "../workspace/routes";
/**
 * Exact-revision Owner approval for Articles: the same rule as the Catalog
 * batch approval (`editorial-approvals`), kept as its own collection so the
 * Catalog approval validation stays untouched. An item binds one Article row,
 * its reviewed revision and a content fingerprint; a later edit changes the
 * fingerprint and the item fails individually at publication.
 */
import { createHash } from "node:crypto";

import type { CollectionConfig, PayloadRequest } from "payload";

import {
  isAutomation,
  actsAsOwner,
  isHumanReviewer,
} from "../editorial/access";
import {
  refuseApprovalDuplicate,
  relationshipID,
} from "../editorial/collections";
import { EditorialError } from "../editorial/errors";
import { isMissingRecord, lockEditorialKey } from "../editorial/transaction";
import { storedExhibition, storedWork } from "./exhibition";

const contentKeys = [
  "presentation",
  "title",
  "subtitle",
  "summary",
  "section",
  "issue",
  "byline",
  "coverCatalog",
  "coverImage",
  "coverAlt",
  "intro",
  "exhibition",
  "sections",
  "citations",
] as const;

const canonical = (value: unknown): unknown => {
  if (Array.isArray(value)) return value.map(canonical);
  if (value && typeof value === "object") {
    const record = value as Record<string, unknown>;
    if (
      "id" in record &&
      Object.keys(record).length > 1 &&
      "catalogId" in record
    )
      return record.id; // a populated relationship: identity only
    return Object.fromEntries(
      Object.keys(record)
        .filter((key) => key !== "id" || Object.keys(record).length === 1)
        .sort()
        .map((key) => [key, canonical(record[key])]),
    );
  }
  return value ?? null;
};

/** The Article's editorial content only, with row ids and populated rows left out. */
export const articleContentSubset = (
  document: object,
): Record<string, unknown> => {
  const record = document as Record<string, unknown>;
  const sections = Array.isArray(record.sections)
    ? (record.sections as Record<string, unknown>[]).map((section) => ({
        ...section,
        image: relationshipID(section.image) ?? null,
        work: storedWork(section.work),
      }))
    : record.sections;
  return Object.fromEntries(
    contentKeys.map((key) => [
      key,
      key === "coverCatalog" || key === "coverImage"
        ? (relationshipID(record[key]) ?? null)
        : canonical(
            key === "sections"
              ? sections
              : key === "exhibition"
                ? storedExhibition(record.exhibition)
                : record[key],
          ),
    ]),
  );
};

/** Fields a digest names only where they say something. */
const laterKeys = ["coverImage", "exhibition"] as const;
const laterSectionKeys = ["image", "work"] as const;
const present = (value: unknown) => value !== null && value !== undefined;

/**
 * Order-preserving digest of that content. A field that came later (an own picture,
 * article-own-pictures-v1; an exhibition and its works, article-exhibition-v1) counts
 * only where there is one: without any, the digest is what it was before the field
 * existed, so an approval given then still names the same content.
 */
export const articleContentFingerprint = (document: object): string => {
  const content = articleContentSubset(document);
  const withoutAbsent = (section: unknown) => {
    if (section === null || typeof section !== "object") return section;
    return Object.fromEntries(
      Object.entries(section).filter(
        ([key, value]) =>
          present(value) ||
          !(laterSectionKeys as readonly string[]).includes(key),
      ),
    );
  };
  const sections = Array.isArray(content.sections)
    ? content.sections.map(withoutAbsent)
    : content.sections;
  return createHash("sha256")
    .update(
      JSON.stringify(
        Object.fromEntries([
          ...contentKeys
            .filter((key) => !(laterKeys as readonly string[]).includes(key))
            .map((key) => [key, key === "sections" ? sections : content[key]]),
          ...laterKeys
            .filter((key) => present(content[key]))
            .map((key) => [key, content[key]]),
        ]),
      ),
    )
    .digest("hex");
};

export const editableArticle = async (
  req: PayloadRequest,
  id: number | string,
) => {
  try {
    return await req.payload.findByID({
      collection: "articles",
      id,
      draft: true,
      depth: 0,
      overrideAccess: false,
      req,
      user: req.user,
    });
  } catch (error) {
    if (isMissingRecord(error))
      throw new EditorialError("RECORD_UNAVAILABLE", 404);
    throw error;
  }
};

export const EditorialArticleApprovals: CollectionConfig = {
  slug: "editorial-article-approvals",
  disableDuplicate: true,
  labels: {
    singular: workspacePageLabel(
      "/admin/collections/editorial-article-approvals",
    ),
    plural: workspacePageLabel(
      "/admin/collections/editorial-article-approvals",
    ),
  },
  admin: {
    useAsTitle: "label",
    group: "系统与自动化",
    description:
      "批准所选文章版本供自动化账号发布。内容变动后该项需重新批准；可撤销尚未执行的批准。",
    defaultColumns: ["label", "automationUser", "status", "approvedAt"],
  },
  access: {
    create: ({ req }) => actsAsOwner(req),
    delete: () => false,
    read: ({ req }) =>
      actsAsOwner(req) ||
      isHumanReviewer(req) ||
      (isAutomation(req)
        ? { automationUser: { equals: req.user?.id } }
        : false),
    update: ({ req }) => actsAsOwner(req),
  },
  fields: [
    {
      name: "label",
      type: "text",
      required: true,
      maxLength: 200,
      label: "批次名称",
    },
    {
      name: "automationUser",
      type: "relationship",
      relationTo: "users",
      required: true,
      label: "获准自动化账号",
    },
    {
      name: "status",
      type: "select",
      options: ["active", "revoked"],
      defaultValue: "active",
      required: true,
      label: "批准状态",
    },
    {
      name: "items",
      type: "array",
      labels: { singular: "文章版本", plural: "文章版本" },
      minRows: 1,
      maxRows: 100,
      required: true,
      label: "精确版本清单",
      fields: [
        {
          name: "article",
          type: "relationship",
          relationTo: "articles",
          required: true,
          label: "文章",
        },
        {
          name: "revision",
          type: "number",
          required: true,
          min: 1,
          label: "审核版本号",
        },
        {
          name: "fingerprint",
          type: "text",
          admin: { readOnly: true },
          label: "内容校验",
        },
      ],
    },
    {
      name: "approvedBy",
      type: "relationship",
      relationTo: "users",
      admin: { readOnly: true },
      label: "批准人",
    },
    {
      name: "approvedAt",
      type: "date",
      admin: { readOnly: true },
      label: "批准时间",
    },
  ],
  hooks: {
    beforeOperation: [
      async ({ args, operation, req }) => {
        if (operation === "create") refuseApprovalDuplicate(args);
        if (operation === "update") {
          if (!actsAsOwner(req))
            throw new EditorialError("APPROVAL_OWNER_ONLY", 403);
          if (!("id" in args) || !args.id)
            throw new EditorialError("SINGLE_RECORD_REQUIRED", 400);
          await lockEditorialKey(req, `approval:${String(args.id)}`);
        }
        if (operation === "delete")
          throw new EditorialError("HARD_DELETE_DISABLED", 403);
        return args;
      },
    ],
    beforeValidate: [
      async ({ data, operation, originalDoc, req }) => {
        if (!actsAsOwner(req))
          throw new EditorialError("APPROVAL_OWNER_ONLY", 403);
        if (!data) throw new EditorialError("APPROVAL_INVALID", 400);
        if (operation === "update") {
          if (data.status !== "revoked")
            throw new EditorialError("APPROVAL_IMMUTABLE", 400);
          return { ...originalDoc, status: "revoked" };
        }
        const automationUserID = relationshipID(data.automationUser);
        const items = Array.isArray(data.items)
          ? (data.items as Record<string, unknown>[])
          : [];
        if (!automationUserID || items.length < 1 || items.length > 100)
          throw new EditorialError("APPROVAL_INVALID", 400);
        const account = await req.payload.findByID({
          collection: "users",
          id: automationUserID,
          depth: 0,
          // After the gate; account rows are reserved to the Owner's browser.
          select: { role: true },
          overrideAccess: true,
          req,
          user: req.user,
        });
        if (account.role !== "automation")
          throw new EditorialError("APPROVAL_ACCOUNT_INVALID", 400);
        const ids = items.map((item) =>
          String(relationshipID(item.article) ?? ""),
        );
        if (ids.some((id) => !id) || new Set(ids).size !== ids.length)
          throw new EditorialError("APPROVAL_INVALID", 400);
        for (const id of [...ids].sort())
          await lockEditorialKey(req, `document:${id}`);
        for (const item of items) {
          const id = String(relationshipID(item.article));
          const document = await editableArticle(req, id);
          if (document.revision !== item.revision)
            throw new EditorialError("REVISION_CONFLICT", 409);
          item.fingerprint = articleContentFingerprint(document);
        }
        data.approvedBy = req.user?.id;
        data.approvedAt = new Date().toISOString();
        data.status = "active";
        return data;
      },
    ],
  },
};
