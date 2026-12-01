import {
  AuthenticationError,
  type Access,
  type CollectionAfterReadHook,
  type CollectionBeforeChangeHook,
  type CollectionBeforeLoginHook,
  type CollectionConfig,
  type FieldAccess,
} from "payload";

import {
  auditReservedCollection,
  noticePasswordChange,
} from "./admin-mcp/audit";
import {
  noticeConnectionStop,
  stopConnections,
} from "./agent-connections/account-hooks";
import {
  isHumanOwner,
  isHumanReviewer,
  isOwner,
  isReviewerAccount,
} from "./editorial/access";
import { EditorialError } from "./editorial/errors";

// Accounts are reserved to the Owner's browser session (amendment 2026-11-03,
// section 4). Any other Owner credential keeps reading its own row, because
// /api/users/me runs with overrideAccess:false.
const humanOwner: Access = ({ req }) => isHumanOwner(req);
const humanOwnerField: FieldAccess = ({ req }) => isHumanOwner(req);
// A reviewer reads account fields on its own row only (I7). When a query filters
// through a relationship (`lastEditedBy.email`, `actor.role`), Payload checks the
// related field with no row, so no row refuses too; the collection rule alone
// would let such a filter answer one character at a time. Payload's form state
// passes the row as `id` and no `doc`. Hidden auth fields and timestamps behind
// a relationship are refused by reviewer/query-guard.ts. Payload gives its own
// `sessions` field the same rule. Unchanged for every other role.
const reviewerOwnRowOnly: FieldAccess = ({ req, id, doc }) => {
  if (!isReviewerAccount(req)) return true;
  const row: unknown = id ?? doc?.id;
  return (
    row !== undefined && row !== null && String(row) === String(req.user?.id)
  );
};
const humanOwnerOrOwnRow: Access = ({ req }) => {
  if (isHumanOwner(req)) return true;
  return isOwner(req) || isHumanReviewer(req)
    ? { id: { equals: req.user?.id } }
    : false;
};
// A reviewer changes one thing: the password on their own row (Issue #441).
const humanOwnerOrReviewerOwnRow: Access = ({ req }) => {
  if (isHumanOwner(req)) return true;
  return isHumanReviewer(req) ? { id: { equals: req.user?.id } } : false;
};
// Unset, empty and false read as the same "nothing" on both sides.
const comparable = (value: unknown): string =>
  value === undefined || value === null || value === "" || value === false
    ? "null"
    : JSON.stringify(value);
// Payload's own bookkeeping, and the password Payload hashes after this hook.
const reviewerWritable = new Set([
  "password",
  "updatedAt",
  "salt",
  "hash",
  "sessions",
]);
// Account fields that may not change, whether or not the row holds a value yet.
// Anything else the stored row has is guarded too; keys that are neither, such
// as the Account form's `confirm-password`, are not fields and are never saved.
const reviewerGuarded = [
  "email",
  "role",
  "enableAPIKey",
  "apiKey",
  "apiKeyIndex",
  "agentPrincipal",
  "scopeCatalogIds",
  "createdAt",
];
const reviewerPasswordOnly: CollectionBeforeChangeHook = ({
  data,
  operation,
  originalDoc,
  req,
}) => {
  if (!isHumanReviewer(req)) return data;
  const own = operation === "update" && originalDoc?.id === req.user?.id;
  const guarded = new Set([
    ...reviewerGuarded,
    ...Object.keys(originalDoc ?? {}),
  ]);
  const changed = Object.keys(data).filter(
    (field) =>
      guarded.has(field) &&
      !reviewerWritable.has(field) &&
      comparable(data[field]) !== comparable(originalDoc?.[field]),
  );
  if (!own || changed.length > 0)
    throw new EditorialError("REVIEWER_PASSWORD_ONLY", 403);
  return data;
};
// Stopping a reviewer means a new password or another role, and it must end the
// sessions that are open now: Payload otherwise keeps refreshing them.
const endReviewerSessions: CollectionBeforeChangeHook = ({
  data,
  operation,
  originalDoc,
  req,
}) => {
  if (
    operation === "update" &&
    isHumanOwner(req) &&
    originalDoc?.id !== req.user?.id &&
    (originalDoc?.role === "reviewer" || data.role === "reviewer") &&
    (typeof data.password === "string" ||
      (data.role !== undefined && data.role !== originalDoc?.role))
  )
    return { ...data, sessions: [] };
  return data;
};
// A reviewer reads its own account and no other; this also covers Payload's
// internal lookups that skip access, such as a version diff naming its editor.
const hideOtherAccountsFromReviewer: CollectionAfterReadHook = ({
  doc,
  req,
}) =>
  isReviewerAccount(req) && doc?.id !== req.user?.id ? { id: doc.id } : doc;
// An ai_operator row acts only through a door on /api/mcp: an MCP key, or for the one
// seeded row a person's consented connection token. Never a password or REST key.
const refuseAiOperatorLogin: CollectionBeforeLoginHook = ({ req, user }) => {
  if (user.role === "ai_operator") throw new AuthenticationError(req.t);
  return user;
};
const refuseAiOperatorRestKey: CollectionBeforeChangeHook = ({
  data,
  originalDoc,
}) => {
  const merged = { ...originalDoc, ...data };
  if (merged.role === "ai_operator" && merged.enableAPIKey)
    throw new EditorialError("AI_OPERATOR_REST_KEY_REFUSED", 400);
  // A reviewer signs in with a browser and nothing else, so a row with a key
  // cannot become a reviewer either. Payload accepts a key by its index alone,
  // which it computes whenever a key is saved, ticked or not; clearing the key
  // (the Admin does when the box is unticked) clears the index.
  const key = "apiKey" in data ? data.apiKey : originalDoc?.apiKey;
  if (
    merged.role === "reviewer" &&
    (merged.enableAPIKey || (typeof key === "string" && key !== ""))
  )
    throw new EditorialError("REVIEWER_REST_KEY_REFUSED", 400);
  return data;
};
export const initialUserEndpoints = (
  environment = process.env.CMS_ENVIRONMENT,
): NonNullable<CollectionConfig["endpoints"]> =>
  environment === "synthetic"
    ? []
    : [
        {
          path: "/first-register",
          method: "post",
          handler: () =>
            Response.json(
              { error: "OPERATOR_SETUP_REQUIRED" },
              { status: 403 },
            ),
        },
      ];
export const Users: CollectionConfig = {
  slug: "users",
  labels: { singular: "后台账号", plural: "后台账号" },
  admin: {
    useAsTitle: "email",
    group: "设置",
    defaultColumns: ["email", "role", "updatedAt"],
    description: "管理后台登录账号和自动化账号。网站用户在“用户”工作区管理。",
  },
  auth: {
    useAPIKey: true,
    tokenExpiration: 7200,
    maxLoginAttempts: 5,
    lockTime: 600000,
    cookies: {
      secure: process.env.CMS_ENVIRONMENT !== "synthetic",
      sameSite: "Strict",
    },
  },
  disableBulkEdit: true,
  access: {
    admin: ({ req }) => isOwner(req) || isHumanReviewer(req),
    create: humanOwner,
    read: humanOwnerOrOwnRow,
    update: humanOwnerOrReviewerOwnRow,
    delete: () => false,
    unlock: humanOwner,
  },
  hooks: {
    beforeChange: [
      refuseAiOperatorRestKey,
      reviewerPasswordOnly,
      endReviewerSessions,
      noticePasswordChange,
      noticeConnectionStop,
    ],
    afterChange: [auditReservedCollection, stopConnections],
    afterRead: [hideOtherAccountsFromReviewer],
    beforeLogin: [refuseAiOperatorLogin],
  },
  endpoints: initialUserEndpoints(),
  fields: [
    {
      name: "role",
      type: "select",
      label: "角色",
      required: true,
      defaultValue: "automation",
      options: [
        { label: "管理员", value: "owner" },
        { label: "自动化账号", value: "automation" },
        { label: "AI 操作账号", value: "ai_operator" },
        { label: "审核员（只读）", value: "reviewer" },
      ],
      access: {
        read: reviewerOwnRowOnly,
        create: humanOwnerField,
        update: humanOwnerField,
      },
    },
    {
      type: "collapsible",
      label: "自动化授权信息",
      admin: { initCollapsed: true },
      fields: [
        {
          // Agent Administration V1 (Issue #141 r3): the machine principal this
          // operator identity's MCP API key acts as. The Backend holds the
          // principal's scopes and revocation; this is only the binding, and it
          // is never a public identity. Owner-only.
          name: "agentPrincipal",
          type: "text",
          label: "AI 身份标识",
          required: false,
          access: {
            read: reviewerOwnRowOnly,
            create: humanOwnerField,
            update: humanOwnerField,
          },
          validate: (value: unknown) =>
            value === undefined ||
            value === null ||
            value === "" ||
            (typeof value === "string" &&
              /^agent-[a-z0-9-]{2,57}$/u.test(value)) ||
            "代理主体标签形如 agent-xxx（小写字母、数字、连字符）",
        },
        {
          name: "scopeCatalogIds",
          type: "json",
          label: "允许编辑的资料编号",
          defaultValue: [],
          access: {
            read: reviewerOwnRowOnly,
            create: humanOwnerField,
            update: humanOwnerField,
          },
          validate: (value: unknown) =>
            (Array.isArray(value) &&
              value.length <= 10000 &&
              value.every(
                (id: unknown) =>
                  typeof id === "string" &&
                  /^[^\s]{1,128}$/.test(id) &&
                  !id.includes(String.fromCharCode(0)),
              )) ||
            "需要明确的 CatalogId 范围",
        },
      ],
    },
    // Payload's own auth fields, merged over its definitions: only the read rule
    // is added (Issue #441, I7).
    {
      name: "email",
      type: "email",
      label: ({ t }) => t("general:email"),
      access: { read: reviewerOwnRowOnly },
    },
    {
      name: "enableAPIKey",
      type: "checkbox",
      label: ({ t }) => t("authentication:enableAPIKey"),
      access: { read: reviewerOwnRowOnly },
    },
    {
      name: "apiKey",
      type: "text",
      label: ({ t }) => t("authentication:apiKey"),
      access: { read: reviewerOwnRowOnly },
    },
  ],
};
