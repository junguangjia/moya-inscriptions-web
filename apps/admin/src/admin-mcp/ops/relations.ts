import {
  adminRelationCreateInputSchema,
  adminRelationDeleteInputSchema,
  adminRelationListInputSchema,
} from "@moya/contracts/internal/admin-mcp";
import type {
  AdminRelationEcho,
  AdminRelationListData,
} from "@moya/contracts/internal/admin-mcp";
import {
  CATALOG_RELATION_TYPES,
  canonicalRelationEndpoints,
  catalogRelationTypeSchema,
  relationLabelFrom,
} from "@moya/contracts/internal/editorial";
import type { CatalogRelationType } from "@moya/contracts/internal/editorial";
import type { PayloadRequest } from "payload";

import { actsAsOwner } from "../../editorial/access";
import { relationshipID } from "../../editorial/collections";
import { EditorialError } from "../../editorial/errors";
import {
  lockEditorialKey,
  withEditorialTransaction,
} from "../../editorial/transaction";
import { failedEnvelope, okEnvelope } from "../envelope";
import { CMS_FAMILIES, rowIdOf } from "../records";
import {
  NUMBERED_PAGE_SIZE,
  numberedPageAfter,
  requireAdmission,
  type AdminOpContext,
} from "./define";

/**
 * Typed relations between two Catalog records on Admin MCP (catalog-intake-upload-v1,
 * #454; amendment 2026-12-02 section 2 item 3). Each op runs the Local API on the
 * catalog-relations collection under this credential's user, overrideAccess false,
 * so the collection's own hook still canonicalizes a symmetric pair and refuses a self
 * relation, a second whole and a loop of wholes. Only the Owner and the operator AI
 * reach them: a reviewer or an automation account is refused before anything is read.
 */

const SLUG = "catalog-relations";

/** Every user-authored string a relation answer can hold. */
export const RELATION_ECHO_UNTRUSTED = [
  "/data/results/*/source",
  "/data/results/*/target",
  "/data/results/*/note",
] as const;
export const RELATION_LIST_UNTRUSTED = [
  "/data/record",
  "/data/relations",
] as const;

type Endpoint = AdminRelationEcho["source"];

interface RelationRow {
  readonly id: number | string;
  readonly source: unknown;
  readonly type: unknown;
  readonly target: unknown;
  readonly note?: unknown;
}

/**
 * A write refuses every role but the Owner's and the operator AI's as the editorial
 * operations do (requireActor's AUTHORIZATION_REQUIRED). A read answers NOT_FOUND
 * instead, as every admin_read does where a refusal reads as a miss
 * (isMissingRecord), so it says nothing of what is there.
 */
const requireOwner = (req: PayloadRequest) => {
  if (!actsAsOwner(req))
    throw new EditorialError("AUTHORIZATION_REQUIRED", 403);
};

const rowOf = (value: unknown): number => Number(relationshipID(value));

const noteOf = (value: unknown): string | undefined =>
  typeof value === "string" && value !== "" ? value : undefined;

/** Each row's latest draft: its identity, and its title as the Owner sees it now. */
const catalogsByRow = async (
  req: PayloadRequest,
  ids: readonly number[],
): Promise<ReadonlyMap<number, Endpoint>> => {
  const wanted = [...new Set(ids)];
  if (wanted.length === 0) return new Map();
  const { docs } = await req.payload.find({
    collection: "catalogs",
    draft: true,
    depth: 0,
    limit: wanted.length,
    pagination: false,
    overrideAccess: false,
    req,
    user: req.user,
    where: { id: { in: wanted } },
    select: { catalogId: true, title: true },
  });
  return new Map(
    docs.map((doc) => [
      Number(doc.id),
      {
        id: Number(doc.id),
        catalogId: String(doc.catalogId),
        ...(typeof doc.title === "string" && doc.title !== ""
          ? { title: doc.title }
          : {}),
      },
    ]),
  );
};

/** A row id or a catalogId, as every CMS op names a record. A miss names the field. */
const resolveRecord = async (
  req: PayloadRequest,
  ref: number | string,
  field: string,
): Promise<Endpoint> => {
  const row = await rowIdOf(req, CMS_FAMILIES.catalog, ref);
  const found =
    row === undefined ? undefined : (await catalogsByRow(req, [row])).get(row);
  if (found === undefined)
    throw new EditorialError("RECORD_UNAVAILABLE", 404, [field]);
  return found;
};

const endpointOf = (
  ends: ReadonlyMap<number, Endpoint>,
  id: number,
): Endpoint => ends.get(id) ?? { id, catalogId: "" };

const echoOf = (
  row: RelationRow,
  ends: ReadonlyMap<number, Endpoint>,
): AdminRelationEcho => {
  const note = noteOf(row.note);
  return {
    id: Number(row.id),
    type: catalogRelationTypeSchema.parse(row.type),
    source: endpointOf(ends, rowOf(row.source)),
    target: endpointOf(ends, rowOf(row.target)),
    ...(note === undefined ? {} : { note }),
  };
};

const storedTriple = async (
  req: PayloadRequest,
  source: number,
  type: CatalogRelationType,
  target: number,
): Promise<RelationRow | undefined> => {
  const { docs } = await req.payload.find({
    collection: SLUG,
    depth: 0,
    limit: 1,
    pagination: false,
    overrideAccess: false,
    req,
    user: req.user,
    where: {
      and: [
        { source: { equals: source } },
        { type: { equals: type } },
        { target: { equals: target } },
      ],
    },
  });
  return docs[0] as RelationRow | undefined;
};

/**
 * State-idempotent: the stored relation with this canonical triple and note is the
 * answer, written now or found already there (replayed). The same triple with another
 * note is refused, since this op never edits a relation. The triple's lock makes a
 * second call wait and then find what the first wrote.
 */
export const createRelation = async (raw: unknown, context: AdminOpContext) => {
  const { req } = context;
  requireOwner(req);
  const input = adminRelationCreateInputSchema.parse(raw);
  const source = await resolveRecord(req, input.source, "source");
  const target = await resolveRecord(req, input.target, "target");
  if (source.id === target.id)
    throw new EditorialError("RELATION_SELF", 400, ["target"]);
  const ends = new Map([
    [source.id, source],
    [target.id, target],
  ]);
  const ordered = canonicalRelationEndpoints(input.type, source.id, target.id);
  const { row, replayed } = await withEditorialTransaction(req, async () => {
    await lockEditorialKey(
      req,
      `relation:${ordered.source}:${input.type}:${ordered.target}`,
    );
    const existing = await storedTriple(
      req,
      ordered.source,
      input.type,
      ordered.target,
    );
    if (existing !== undefined) {
      if (noteOf(existing.note) !== input.note)
        throw new EditorialError("RELATION_EXISTS", 409, ["note"]);
      return { row: existing, replayed: true };
    }
    const created = await req.payload.create({
      collection: SLUG,
      data: {
        source: ordered.source,
        type: input.type,
        target: ordered.target,
        ...(input.note === undefined ? {} : { note: input.note }),
      },
      depth: 0,
      overrideAccess: false,
      req,
      user: req.user,
    });
    return { row: created as RelationRow, replayed: false };
  });
  return okEnvelope({
    ...echoOf(row, ends),
    ...(replayed ? { replayed: true } : {}),
  });
};

/** A row id or a catalogId to its row, or undefined where no record answers. */
const rowOfRecord = async (
  req: PayloadRequest,
  ref: number | string,
): Promise<number | undefined> => {
  const row = await rowIdOf(req, CMS_FAMILIES.catalog, ref);
  return row === undefined || !(await catalogsByRow(req, [row])).has(row)
    ? undefined
    : row;
};

/**
 * Irreversible: a relation keeps no versions, so its note goes with it. Only a run
 * admits it, after a preview. State-idempotent through `expected`: the row the id
 * names must still be that relation, or it is refused as moved (STATE_CONFLICT); a
 * relation stored neither under the id nor under its triple is already deleted
 * (ALREADY_DELETED, already applied), which is what a repeat after a lost answer
 * meets. Nothing tells a relation deleted here from one deleted before: in both
 * the state the caller asked for holds.
 */
export const deleteRelation = async (raw: unknown, context: AdminOpContext) => {
  requireAdmission(context);
  const { req } = context;
  requireOwner(req);
  const input = adminRelationDeleteInputSchema.parse(raw);
  const id = Number(input.id);
  const { type } = input.expected;
  const source = await rowOfRecord(req, input.expected.source);
  const target = await rowOfRecord(req, input.expected.target);
  const ordered =
    source === undefined || target === undefined
      ? undefined
      : canonicalRelationEndpoints(type, source, target);
  const removed = await withEditorialTransaction(req, async () => {
    await lockEditorialKey(req, `relation-row:${id}`);
    if (ordered !== undefined)
      await lockEditorialKey(
        req,
        `relation:${ordered.source}:${type}:${ordered.target}`,
      );
    const row = (await req.payload.findByID({
      collection: SLUG,
      id,
      depth: 0,
      disableErrors: true,
      overrideAccess: false,
      req,
      user: req.user,
    })) as RelationRow | null;
    if (row === null) {
      const elsewhere =
        ordered === undefined
          ? undefined
          : await storedTriple(req, ordered.source, type, ordered.target);
      throw new EditorialError(
        elsewhere === undefined ? "ALREADY_DELETED" : "STATE_CONFLICT",
        409,
        ["id"],
      );
    }
    if (
      ordered === undefined ||
      row.type !== type ||
      rowOf(row.source) !== ordered.source ||
      rowOf(row.target) !== ordered.target
    )
      throw new EditorialError("STATE_CONFLICT", 409, ["expected"]);
    await req.payload.delete({
      collection: SLUG,
      id,
      depth: 0,
      overrideAccess: false,
      overrideLock: false,
      req,
      user: req.user,
    });
    return row;
  });
  const ends = await catalogsByRow(req, [
    rowOf(removed.source),
    rowOf(removed.target),
  ]);
  return okEnvelope({ ...echoOf(removed, ends), deleted: true });
};

/**
 * What a delete preview counts, by relation type: a preview holds no content, so
 * the endpoints stay in each target's frozen `expected`, which the run checks.
 */
export const relationDeleteImpact = (
  input: unknown,
): Readonly<Record<string, number>> => {
  const parsed = adminRelationDeleteInputSchema.safeParse(input);
  return parsed.success ? { [parsed.data.expected.type]: 1 } : {};
};

type Direction = AdminRelationListData["relations"][number]["direction"];

/**
 * One record's relations, where it is the source or the target, oldest first, a
 * numbered page at a time. Each reads from this record: its direction, its label from
 * this side, and the other record's catalogId and title.
 */
export const listRelations = async (
  raw: unknown,
  { req, read }: AdminOpContext,
) => {
  if (!actsAsOwner(req)) return failedEnvelope("NOT_FOUND");
  const input = adminRelationListInputSchema.parse(raw);
  const row = await rowIdOf(req, CMS_FAMILIES.catalog, input.catalogId);
  const record =
    row === undefined ? undefined : (await catalogsByRow(req, [row])).get(row);
  if (record === undefined) return failedEnvelope("NOT_FOUND");
  const page = input.page ?? 1;
  const pageSize = input.pageSize ?? NUMBERED_PAGE_SIZE;
  const found = await req.payload.find({
    collection: SLUG,
    depth: 0,
    page,
    limit: pageSize,
    sort: "id",
    overrideAccess: false,
    req,
    user: req.user,
    where: {
      or: [
        { source: { equals: record.id } },
        { target: { equals: record.id } },
      ],
    },
  });
  const docs = found.docs as unknown as readonly RelationRow[];
  const otherOf = (doc: RelationRow) =>
    rowOf(doc.source) === record.id ? rowOf(doc.target) : rowOf(doc.source);
  const others = await catalogsByRow(req, docs.map(otherOf));
  const relations = docs.map((doc) => {
    const type = catalogRelationTypeSchema.parse(doc.type);
    const outgoing = rowOf(doc.source) === record.id;
    const direction: Direction = CATALOG_RELATION_TYPES[type].symmetric
      ? "symmetric"
      : outgoing
        ? "outgoing"
        : "incoming";
    const note = noteOf(doc.note);
    return {
      id: Number(doc.id),
      type,
      direction,
      label: relationLabelFrom(type, outgoing ? "source" : "target"),
      other: endpointOf(others, otherOf(doc)),
      ...(note === undefined ? {} : { note }),
    };
  });
  const data: AdminRelationListData = {
    record,
    relations,
    totalDocs: found.totalDocs,
    page: found.page ?? page,
    totalPages: found.totalPages,
  };
  const envelope = okEnvelope(data, RELATION_LIST_UNTRUSTED);
  return found.hasNextPage
    ? {
        ...envelope,
        next: {
          tool: "admin_read",
          args: {
            ...read,
            input: {
              ...read?.input,
              ...numberedPageAfter(page, pageSize, docs.length),
            },
          },
        },
      }
    : envelope;
};
