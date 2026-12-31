import { ADMIN_RUN_FREEZE_MAX } from "@moya/contracts/internal/admin-mcp";
import type {
  AdminMcpEnvelope,
  AdminOpName,
  AdminPreviewInput,
  AdminSelectedRow,
  AdminSelectorTarget,
  AiSelectItem,
  AiSelectSource,
} from "@moya/contracts/internal/admin-mcp";
import type { PayloadRequest } from "payload";

import {
  failedEnvelope,
  inputInvalidEnvelope,
  issuesOfError,
} from "../envelope";
import { askSelection, selectorFilterOf } from "../ops/community-reads";
import {
  CATALOG_STATUSES,
  narrowsCatalogs,
  selectCatalogs,
} from "../ops/list-sources";
import { adminOpMeta, isAdminOpName } from "../registry";
import type { AdminOpEntry } from "../registry";
import {
  indexCursor,
  indexOfCursor,
  rowCursor,
  rowIdOfCursor,
} from "../cursor";
import { readChangedTargets, readRun } from "./ledger";
import { ABSENT_STAMP, stampsOf, withheldCode } from "./sources";
import { isTerminal } from "./state";

/**
 * The targets of a run nobody lists by id (admin-mcp-completion-v1 section 8): the rows
 * a list's own filter matches, or what an earlier run of this credential changed, so its
 * inverse op undoes it. Read a block a call, on the server: no id passes through the
 * model, and what an op could not move or AI may not touch is never counted as a target.
 *
 * An undo takes back that run and nothing after it: a row runs only while it stands as
 * the run left it, and a command that makes a row public again takes only one that was
 * public before the run. Anything else is named as a conflict, never passed over.
 */

type Selector = NonNullable<AdminPreviewInput["selector"]>;
type Command = Readonly<Record<string, unknown>>;

/** As the run stores it, resolved once, so each later block asks the same question. */
export type Selection =
  | {
      readonly kind: "selector";
      readonly listOp: string;
      readonly filter: Command;
    }
  | {
      readonly kind: "run";
      readonly listOp: string;
      readonly runId: string;
      /** What that run did, which says how it left each row. */
      readonly earlierOp: string;
    };

/** One block: rows to run, and rows named to the caller as conflicts that never will. */
export interface SelectedBlock {
  readonly rows: readonly AdminSelectedRow[];
  readonly refused: readonly {
    readonly refKey: string;
    readonly id: string;
    readonly stamp: string;
    readonly code: string;
  }[];
  /** Where the next block starts; undefined once this one reached the end. */
  readonly cursor?: string;
}

const COMMUNITY_SOURCES: Readonly<Record<string, AiSelectSource>> = {
  "list.comments": "comments",
  "list.works": "works",
  "list.users": "users",
  "list.jobs": "jobs",
  "list.member_articles": "articles",
};
/** Every list a selector reads, by the names `selectorSources` uses. */
export const SELECTOR_LISTS: readonly string[] = [
  ...Object.keys(COMMUNITY_SOURCES),
  "list.catalogs",
];

const PAGING = ["page", "pageSize", "cursor", "order"] as const;

const issue = (
  path: readonly string[],
  code: string,
  allowed?: readonly string[],
) =>
  inputInvalidEnvelope([
    {
      path: ["selector", ...path],
      code,
      ...(allowed === undefined ? {} : { allowedValues: [...allowed] }),
    },
  ]);

/** What the op takes of one list, or undefined where it draws no target from it. */
const targetOf = (
  entry: AdminOpEntry,
  listOp: string,
): AdminSelectorTarget | undefined =>
  entry.selectorSources?.includes(listOp) === true
    ? entry.previewHooks?.selectorTarget?.[listOp]
    : undefined;

/**
 * A filter as the list op takes it, checked by that op's own input and resolved. A page
 * names rows of a page and not of the filter, so it is refused by name; and so is a
 * filter that narrows nothing, which could only be a slip on a write.
 */
const resolveFilter = (
  listOp: string,
  sent: Command,
): Command | AdminMcpEnvelope => {
  // A CMS list's input holds its filter one level in; a selector may name it either way.
  const cms = COMMUNITY_SOURCES[listOp] === undefined;
  const input = cms && !Object.hasOwn(sent, "filter") ? { filter: sent } : sent;
  const paging = PAGING.filter((name) => Object.hasOwn(sent, name));
  if (paging.length > 0)
    return inputInvalidEnvelope(
      paging.map((name) => ({
        path: ["selector", "filter", name],
        code: "not_for_a_selector",
      })),
    );
  const schema = adminOpMeta[listOp as AdminOpName].input!;
  const parsed = schema.safeParse(input);
  if (!parsed.success)
    return inputInvalidEnvelope(
      issuesOfError(parsed.error, schema, ["selector", "filter"]),
    );
  if (!cms) {
    const filter = selectorFilterOf(parsed.data as Command);
    return Object.keys(filter).length === 0
      ? issue(["filter"], "filter_required")
      : filter;
  }
  const filter = (parsed.data as { filter?: Command }).filter ?? {};
  if (Object.keys(filter).length === 0)
    return issue(["filter"], "filter_required");
  // The list shows drafts unless asked, which a read says and a write must not assume.
  if (filter.status === undefined)
    return issue(["filter", "status"], "required", [...CATALOG_STATUSES]);
  return narrowsCatalogs(filter)
    ? filter
    : issue(["filter"], "filter_required");
};

const isEnvelope = (value: object): value is AdminMcpEnvelope =>
  "ok" in value && "code" in value;

/** A selector as a call sent it, resolved, or the refusal that says what is wrong. */
export const resolveSelection = async (
  entry: AdminOpEntry,
  selector: Selector,
  credential: string,
  req: PayloadRequest,
): Promise<Selection | AdminMcpEnvelope> => {
  const lists = entry.selectorSources ?? [];
  if (lists.length === 0) return issue([], "not_for_this_op");
  if (!("runId" in selector)) {
    const { listOp } = selector;
    if (
      !isAdminOpName(listOp) ||
      !SELECTOR_LISTS.includes(listOp) ||
      targetOf(entry, listOp) === undefined
    )
      return issue(["listOp"], "not_for_this_op", [...lists, "run"]);
    const filter = resolveFilter(listOp, selector.filter ?? {});
    return isEnvelope(filter) ? filter : { kind: "selector", listOp, filter };
  }
  const earlier = await readRun(req.payload, credential, selector.runId);
  // Another credential's run reads as none here too.
  if (earlier === undefined) return issue(["runId"], "unknown_run");
  if (!isTerminal(earlier.run.state)) return issue(["runId"], "run_not_ended");
  const listOp = lists.find(
    (name) => leavesOf(earlier.run.op, name) !== undefined,
  );
  return listOp === undefined
    ? issue(["runId"], "not_for_this_op")
    : {
        kind: "run",
        listOp,
        runId: selector.runId,
        earlierOp: earlier.run.op,
      };
};

/** What an op's write leaves on a row of this list; none, and no run is drawn from it. */
const leavesOf = (op: string, listOp: string): AdminSelectorTarget["leaves"] =>
  isAdminOpName(op) ? targetOf(adminOpMeta[op], listOp)?.leaves : undefined;

const cursorLost = () => new Error("RUN_PLANNING_CURSOR_INVALID");

/** A block of what an earlier run changed, each row weighed against what it left. */
const earlierRunBlock = async (
  source: AiSelectSource,
  selection: Extract<Selection, { kind: "run" }>,
  { movable, returnsTo }: AdminSelectorTarget,
  common: Command,
  cursor: string | undefined,
  req: PayloadRequest,
): Promise<SelectedBlock> => {
  const after = cursor === undefined ? -1 : indexOfCursor(cursor);
  const leaves = leavesOf(selection.earlierOp, selection.listOp);
  if (after === undefined || leaves === undefined) throw cursorLost();
  const read = await readChangedTargets(
    req.payload,
    selection.runId,
    after,
    ADMIN_RUN_FREEZE_MAX + 1,
  );
  const changed = read.slice(0, ADMIN_RUN_FREEZE_MAX).map((target) => ({
    ...target,
    id: target.refKey.slice(target.refKey.indexOf(":") + 1),
  }));
  const items = await stampsOf(
    source,
    changed.map(({ id }) => id),
    movable(common),
  );
  const before = returnsTo?.(common);
  const rows: AiSelectItem[] = [];
  const refused: SelectedBlock["refused"][number][] = [];
  for (const { id, refKey, ref, stamp, state } of changed) {
    const item = items.get(id);
    const code =
      state === "unknown" || state === "pending"
        ? "OUTCOME_UNKNOWN"
        : (withheldCode(item) ??
          (stamp === null ||
          item!.stamp !== leaves(stamp) ||
          (before !== undefined && ref.state !== before)
            ? "STATE_CONFLICT"
            : undefined));
    if (code === undefined) rows.push(item!);
    else refused.push({ refKey, id, stamp: item?.stamp ?? ABSENT_STAMP, code });
  }
  return {
    rows,
    refused,
    ...(read.length > ADMIN_RUN_FREEZE_MAX
      ? { cursor: indexCursor(changed.at(-1)!.index) }
      : {}),
  };
};

/** The next block of a selection, past `cursor`, as this process reads it now. */
export const selectBlock = async (
  entry: AdminOpEntry,
  selection: Selection,
  common: Command,
  cursor: string | undefined,
  req: PayloadRequest,
): Promise<SelectedBlock | AdminMcpEnvelope> => {
  const { listOp } = selection;
  const source = COMMUNITY_SOURCES[listOp];
  const drawn = targetOf(entry, listOp)!;
  const movable = drawn.movable(common);
  if (selection.kind === "run")
    return earlierRunBlock(source!, selection, drawn, common, cursor, req);
  const filter = selection.filter;
  if (source !== undefined) {
    const { items, next } = await askSelection({
      ...(filter as Record<string, string>),
      source,
      ...(movable === undefined ? {} : { movable }),
      ...(cursor === undefined ? {} : { after: cursor }),
    });
    return {
      rows: items,
      refused: [],
      ...(typeof next === "string" ? { cursor: next } : {}),
    };
  }
  const below = cursor === undefined ? undefined : rowIdOfCursor(cursor);
  if (cursor !== undefined && below === undefined) throw cursorLost();
  const found = await selectCatalogs(req, {
    filter,
    movable,
    ...(below === undefined ? {} : { below }),
  });
  if (found === "timed_out") return failedEnvelope("READ_TIMED_OUT");
  return {
    rows: found.rows,
    refused: [],
    ...(found.next === undefined ? {} : { cursor: rowCursor(found.next) }),
  };
};

/** Each row's own fields, as a caller would have sent them for it. */
export const targetsOfRows = (
  entry: AdminOpEntry,
  selection: Selection,
  rows: readonly AdminSelectedRow[],
): readonly Command[] => {
  const { target } = targetOf(entry, selection.listOp)!;
  return rows.map(target);
};

/** Rows a stamp source read: their stamps are frozen as this one statement saw them. */
export const itemsOfRows = (
  rows: readonly AdminSelectedRow[],
): ReadonlyMap<string, AiSelectItem> =>
  new Map(
    rows.flatMap((row) => ("stamp" in row ? [[row.id, row] as const] : [])),
  );

/** A selection as its run stores it, read back; undefined for given targets. */
export const storedSelection = (
  selection: Readonly<Record<string, unknown>>,
): Selection | undefined =>
  selection.kind === "selector" || selection.kind === "run"
    ? (selection as unknown as Selection)
    : undefined;

/** What a filter resolved to, so a range or a default never reads as something else. */
export const shownSelection = (
  selection: Readonly<Record<string, unknown>>,
): Readonly<Record<string, unknown>> | undefined => {
  const stored = storedSelection(selection);
  return stored?.kind === "selector" && stored.filter !== undefined
    ? { listOp: stored.listOp, filter: stored.filter }
    : undefined;
};
