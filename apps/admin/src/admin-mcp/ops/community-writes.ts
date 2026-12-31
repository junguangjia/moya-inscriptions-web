import {
  AI_OPERATOR_LABEL,
  AI_OPERATOR_REQUEST_ID_HEADER,
  AI_OPERATOR_RUN_HEADER,
  adminCommunityWriteEchoSchema,
} from "@moya/contracts/internal/admin-mcp";
import type {
  AdminJobRef,
  AdminPreviewConsequence,
  AdminSelectorTarget,
  AiSelectItem,
  AiSelectMovable,
  AiSettlementQuery,
  AiStampSource,
} from "@moya/contracts/internal/admin-mcp";
import type { z } from "zod";

import { CommunityOperatorError } from "../../community/backend";
import {
  communityOperationDefinitions,
  type CommunityOperationName,
} from "../../community/endpoints";
import { BACKEND_CONTRACT_MISMATCH } from "../backend-answer";
import { okEnvelope } from "../envelope";
import { notBuilt, type Unbuilt } from "../not-built";
import { settledBy } from "../settlement";
import type { CommunityOpRoute } from "./community";
import {
  askCommunity,
  backendAnswer,
  COMMUNITY_CODE_HERE,
  communityWriteCall,
  isOwnerOnly,
  shortOrFacts,
  type CommunityItem,
  type CommunityReadRoute,
} from "./community-reads";
import { isIssuedTicket, onField, requestKeyOf } from "./define";
import type { AdminOpContext, AdminOpEntry } from "./define";

/**
 * The community's writes (admin-mcp-completion-v1 section 7): reversible ones on
 * admin_execute, irreversible ones inside a run, through the route each human page already uses, on the AI credential, so the
 * Backend's services do the work and label it `ai-admin`. A write with a receipt
 * replays by its key. One guarded by a version has none, so a repeat that conflicts
 * reads the record and asks whether this command is what moved it.
 */

/** Nothing ran on these, whatever their status says. */
const NOTHING_RAN: ReadonlySet<string> = new Set([
  "AI_CREDENTIAL_NOT_CONFIGURED",
  "OPERATOR_NOT_CONFIGURED",
  "EXECUTE_BUSY",
]);

/**
 * What a Backend refusal says about one target. Past a 5xx or a lost answer the write
 * may have committed, so it reads as unknown and never as a refusal. An answer that
 * cannot be read says so by name, because a repeat reads the same answer. Anything else
 * keeps its bare code, or the one it has here, so a bad input answers a named refusal.
 */
const writeFailure = (error: unknown): unknown => {
  if (!(error instanceof CommunityOperatorError)) return error;
  const { code, status } = error;
  if (NOTHING_RAN.has(code) || code === BACKEND_CONTRACT_MISMATCH)
    return new Error(code);
  const here = COMMUNITY_CODE_HERE[code];
  if (here !== undefined) return new Error(here);
  if (status >= 500) return new Error("OUTCOME_UNKNOWN");
  if (status === 404) return new Error("NOT_FOUND");
  if (status === 401) return new Error("AI_ROUTE_FORBIDDEN");
  return new Error(code);
};

const isStateConflict = (error: unknown) =>
  error instanceof CommunityOperatorError && error.code === "STATE_CONFLICT";

/** Nothing shows what this command did, so it is not read as having done nothing. */
const readBackFailed = () => new Error("OUTCOME_UNKNOWN");

interface WriteAnswer {
  readonly answer: CommunityItem;
  readonly replayed: boolean;
}

/**
 * One route's write, under this target's key. The route's own command takes it in its
 * body, or in a header when it has no such field. Inside an issued run it carries the
 * run's id, which the Backend asks for on an irreversible write and nowhere else
 * (S8 plan 2.8). Checked against what the route answers once the words only AI is told
 * are off it.
 */
const sendWrite = async (
  route: CommunityOperationName,
  raw: unknown,
  context: AdminOpContext,
): Promise<WriteAnswer> => {
  const definition = communityOperationDefinitions[route];
  const key = requestKeyOf(context);
  const shape = (definition.input as z.ZodObject).shape;
  const parsed = definition.input.parse(
    "requestId" in shape ? { ...(raw as object), requestId: key } : raw,
  );
  const answered = (await definition.run(
    parsed,
    communityWriteCall({
      ...("requestId" in shape ? {} : { [AI_OPERATOR_REQUEST_ID_HEADER]: key }),
      ...(isIssuedTicket(context.run)
        ? { [AI_OPERATOR_RUN_HEADER]: context.run!.runId }
        : {}),
    }),
    context.req,
  )) as CommunityItem;
  const { replayed, alreadyInPlace, ...sent } = answered;
  const schema = definition.output.ai ?? definition.output.owner;
  // As sent, less any key the schema does not name.
  const answer =
    schema === undefined
      ? sent
      : (backendAnswer(schema, sent).kept as CommunityItem);
  // The effect was there already, so this call changed nothing and opened no case.
  if (alreadyInPlace === true) throw new Error("ALREADY_SET");
  return { answer, replayed: replayed === true };
};

type Echo = (answer: CommunityItem) => Record<string, unknown>;
type Moderation = Readonly<Record<string, unknown>>;

/** The staff cases a restore closed, which its write echoes and which opened none. */
const closedBy = ({ closedCases }: CommunityItem): Record<string, unknown> =>
  Array.isArray(closedCases) && closedCases.length > 0 ? { closedCases } : {};
const opensUnlessClosed = (answer: CommunityItem): boolean =>
  closedBy(answer).closedCases === undefined;

/** Runs the op, and answers the row `results` shows. A replay opens no case. */
const written =
  (
    route: CommunityOperationName,
    echo: Echo,
    opensCase: boolean | ((answer: CommunityItem) => boolean) = false,
  ) =>
  async (raw: unknown, context: AdminOpContext) => {
    try {
      const { answer, replayed } = await sendWrite(route, raw, context);
      return okEnvelope({
        ...echo(answer),
        ...(replayed
          ? { replayed: true }
          : (typeof opensCase === "function" ? opensCase(answer) : opensCase)
            ? { caseOpened: true }
            : {}),
      });
    } catch (error) {
      throw writeFailure(error);
    }
  };

const nested = (item: CommunityItem, name: string) =>
  (item[name] ?? {}) as CommunityItem;

/** `target`, its source and `affectedUserId` name what a decision acts on and settles. */
const reportEcho: Echo = (report) => ({
  id: report.id,
  state: report.status,
  version: report.version,
  kind: report.kind,
  urgent: report.urgent,
  legalHold: report.legalHold,
  target: report.target,
  targetSource: nested(report, "snapshot").source,
  affectedUserId: report.affectedUserId,
  decision:
    report.decision === null
      ? null
      : {
          id: nested(report, "decision").id,
          action: nested(report, "decision").action,
          reversedAt: nested(report, "decision").reversedAt,
        },
  appeal: nested(report, "appeal").status ?? null,
});

/**
 * Whether the record already shows this command, by `ai-admin`. Past that a conflict is
 * what it says: someone moved the record, and it wants reading again.
 */
type ShowsCommand = (
  report: CommunityItem,
  command: Readonly<Record<string, unknown>>,
) => boolean;

type HistoryRow = {
  readonly operator: string;
  readonly action: string;
  readonly reason: string;
};

const historyOf = (report: CommunityItem) =>
  (report.history ?? []) as readonly HistoryRow[];

/** A prefix can stand before the reason: an official record's verification says so. */
const showsReason = (
  report: CommunityItem,
  action: unknown,
  reason: unknown,
): boolean =>
  historyOf(report).some(
    (row) =>
      row.operator === AI_OPERATOR_LABEL &&
      row.action === action &&
      typeof reason === "string" &&
      row.reason.endsWith(reason),
  );

const showsDecision: ShowsCommand = (report, { action, reason }) => {
  const decision = nested(report, "decision");
  return (
    decision.action === action &&
    decision.reversedAt === null &&
    showsReason(report, action, reason)
  );
};

const showsReview: ShowsCommand = (report, { outcome, reason }) =>
  (nested(report, "decision").reversedAt !== null) ===
    (outcome === "overturn") && showsReason(report, outcome, reason);

/** Its audit row holds the command as sent, version included, so this is the very one. */
const showsMetadata: ShowsCommand = (report, command) => {
  const sent = Object.entries(command).filter(([name]) => name !== "id");
  return historyOf(report).some((row) => {
    if (row.operator !== AI_OPERATOR_LABEL || row.action !== "metadata")
      return false;
    try {
      const stored = JSON.parse(row.reason) as CommunityItem;
      return (
        Object.keys(stored).length === sent.length &&
        sent.every(([name, value]) => stored[name] === value)
      );
    } catch {
      return false;
    }
  });
};

/** A report's write. Its expected version has moved after a commit whose answer was lost. */
const reportWrite =
  (route: CommunityOperationName, shows: ShowsCommand) =>
  async (raw: unknown, context: AdminOpContext) => {
    try {
      const { answer } = await sendWrite(route, raw, context);
      return okEnvelope(reportEcho(answer));
    } catch (error) {
      if (!isStateConflict(error)) throw writeFailure(error);
      const command = communityOperationDefinitions[route].input.parse(raw) as {
        id: string;
      } & Record<string, unknown>;
      let report: CommunityItem;
      try {
        report = (await askCommunity(
          "read-report",
          { id: command.id },
          context.req,
        )) as CommunityItem;
      } catch (failure) {
        // A replay would read the same unreadable answer, so that one is named.
        throw failure instanceof CommunityOperatorError &&
          failure.code === BACKEND_CONTRACT_MISMATCH
          ? new Error(BACKEND_CONTRACT_MISMATCH)
          : readBackFailed();
      }
      if (isOwnerOnly(report) || !shows(report, command))
        throw writeFailure(error);
      return okEnvelope({ ...reportEcho(report), replayed: true });
    }
  };

/** `filled` names a field the preview reads for a caller who leaves it out. */
const withoutKey = (route: CommunityOperationName, filled?: string) => {
  const { input } = communityOperationDefinitions[route];
  const object = input as z.ZodObject;
  if (!("requestId" in object.shape)) return input;
  const keyless = object.omit({ requestId: true });
  return filled === undefined
    ? keyless
    : keyless.extend({
        [filled]: (keyless.shape[filled] as z.ZodType).optional(),
      });
};

const write = (
  route: CommunityOperationName,
  target: NonNullable<AdminOpEntry["target"]>,
  run: NonNullable<AdminOpEntry["run"]>,
  untrusted: readonly string[] = [],
): Partial<AdminOpEntry> => ({
  input: withoutKey(route),
  output: { ai: adminCommunityWriteEchoSchema },
  target,
  run,
  untrusted,
});

type Hooks = NonNullable<AdminOpEntry["previewHooks"]>;

/**
 * How a list's rows become this op's targets (admin-mcp-full-control-v1, slice F2): the
 * row's id, and the version its write compares where it takes one. `movable` reads the
 * command the whole run shares, so a row that command would find nothing to do on, or
 * could not touch, is left out before it is counted.
 */
const drawnFrom = (
  listOp: string,
  movable: (common: Moderation) => AiSelectMovable | undefined,
  {
    versioned = false,
    ...undo
  }: { readonly versioned?: boolean } & Pick<
    AdminSelectorTarget,
    "leaves" | "returnsTo"
  > = {},
): Hooks["selectorTarget"] => ({
  [listOp]: {
    ...undo,
    movable,
    target: (row) => ({
      id: row.id,
      ...(versioned ? { expectedVersion: (row as AiSelectItem).version } : {}),
    }),
  },
});

/** By a word of the common input, and nothing where it holds no such word. */
const byWord =
  <Value extends string>(
    field: string,
    values: Readonly<Record<string, Value>>,
  ) =>
  (common: Moderation): Value | undefined => {
    const word = common[field];
    return typeof word === "string" && Object.hasOwn(values, word)
      ? values[word]
      : undefined;
  };

/**
 * One of these writes moves the row's own counter, or its version, by one: the first
 * number of its stamp. A row that shows any other has been touched by something else.
 */
const oneStepOn = (stamp: string): string =>
  stamp.replace(
    /^([a-z])(\d+)/u,
    (_all, kind: string, count: string) => `${kind}${BigInt(count) + 1n}`,
  );

/**
 * What admin_preview freezes of a write and shows of it (S8 plan 2.5): the state a
 * stamp reads of its record, where one does, and whether its subject gets a message.
 * A write that opens a case sends one, and a decision or a review does too.
 */
const previewOf = (
  stampSource: AiStampSource | "none",
  {
    notifies = false,
    released = false,
    lost = [],
    selectorTarget,
    impact,
  }: {
    readonly notifies?: boolean;
    readonly released?: boolean;
    /** What the write takes for good, whatever its input. */
    readonly lost?: readonly AdminPreviewConsequence[];
    readonly selectorTarget?: Hooks["selectorTarget"];
    readonly impact?: Hooks["impact"];
  } = {},
): { readonly previewHooks: Hooks } => ({
  previewHooks: {
    stampSource,
    ...(selectorTarget === undefined ? {} : { selectorTarget }),
    ...(impact === undefined ? {} : { impact }),
    consequences: (input) => [
      ...lost,
      ...(notifies ? (["subject_notified"] as const) : []),
      ...(released && (input as { legalHold?: unknown }).legalHold === false
        ? (["legal_hold_released"] as const)
        : []),
    ],
    ...(notifies ? { notifiesSubject: () => true } : {}),
  },
});

const TITLE = ["/data/results/*/title"];

const threadEcho: Echo = (thread) => ({
  id: thread.id,
  title: shortOrFacts(thread.title),
  state: thread.hidden === true ? "hidden" : thread.status,
  version: thread.version,
});

/**
 * A timeline row's id is its writer's own text, so the echo leaves it out and the
 * answer names the row by its index, as it does any id that is not a fixed shape.
 */
const timelineEcho: Echo = (entry) => ({
  title: shortOrFacts(entry.title),
  state: entry.hidden === true ? "hidden" : "visible",
  version: entry.version,
  linkState: entry.linkState,
});

const onTimelineEntry = onField("timeline_entry", "id");

/**
 * A timeline write runs only as a plain admin_execute call. Its receipt key is
 * `requestKeyFor(requestId, index, connection id)`, which the Admin audit row recomputes
 * (amendment 2026-11-06-home-timeline-admin-mcp, row "Admin answer for a timeline
 * write"); inside a run the key would be the run's, so it never enters one.
 */
const EXECUTE_ONLY = { previewable: false } as const;

/**
 * timeline-posts-v1: the post's work by its id, which is of a fixed shape. The row it
 * sits on is the Owner's own text, so the echo leaves the entry out.
 */
const timelinePostEcho: Echo = (post) => ({
  id: post.workId,
  title: shortOrFacts(post.title),
  state: post.state,
  version: post.version,
  publiclyVisible: post.publiclyVisible,
});

const onReport = onField("report", "id");

/** These change no one's media: a warning, or comments restricted for the future. */
const MOVES_NO_MEDIA: ReadonlySet<unknown> = new Set([
  "retain",
  "warn",
  "restrict_comments",
]);

/**
 * A rule that cannot say what a committed command moved. It never reads as nothing
 * moved: settlement catches this and the target stays QUEUED, as unread.
 */
const subjectUnknown = () => new Error("SETTLEMENT_SUBJECT_UNKNOWN");

/**
 * What a case's decision acts on, as the reporting adapter's own subject rule has it. A
 * work or a community Article moves media, and a suspension moves all of its user's. An
 * official record's hide is verified before its decision, and it queues nothing here.
 */
const decisionRef = (
  report: CommunityItem,
  action: unknown,
  intent: AiSettlementQuery["intent"],
): AdminJobRef | null => {
  if (action === undefined) throw subjectUnknown();
  if (MOVES_NO_MEDIA.has(action)) return null;
  if (action === "suspend") {
    if (typeof report.affectedUserId !== "string") throw subjectUnknown();
    return { type: "user", id: report.affectedUserId, intent };
  }
  const { type, id } = nested(report, "target") as {
    type?: unknown;
    id?: string;
  };
  if (id === undefined) throw subjectUnknown();
  if (type === "work") return { type, id, intent };
  return type === "article" && report.targetSource === "community"
    ? { type, id, intent }
    : null;
};

const RESTORES: ReadonlySet<unknown> = new Set(["approve", "restore"]);

/** What an AI command asked of the media, from the words its route takes. */
const onWork = settledBy(
  ({ id, state }: { id: string; state: string }): AdminJobRef => ({
    type: "work",
    id,
    intent: state === "visible" ? "publish" : "withdraw",
  }),
);

const onUser = settledBy(
  ({ id, action }: { id: string; action: string }): AdminJobRef => ({
    type: "user",
    id,
    intent: action === "suspend" ? "withdraw" : "publish",
  }),
);

/** A submission's answer names its work, and the command names only the revision. */
const onSubmission = settledBy(
  ({ action }: { action: string }, result?: Moderation): AdminJobRef => {
    if (typeof result?.workId !== "string") throw subjectUnknown();
    return {
      type: "work",
      id: result.workId,
      intent: action === "approve" ? "publish" : "withdraw",
    };
  },
);

const onArticle = settledBy(
  ({ id, action }: { id: string; action: string }): AdminJobRef => ({
    type: "article",
    id,
    intent: action === "approve" ? "publish" : "withdraw",
  }),
);

const onArticleVisibility = settledBy(
  ({ id, state }: { id: string; state: string }): AdminJobRef => ({
    type: "article",
    id,
    intent: state === "visible" ? "publish" : "withdraw",
  }),
);

const onDecision = settledBy(
  ({ action }: Moderation, result?: CommunityItem): AdminJobRef | null => {
    if (result === undefined) throw subjectUnknown();
    return decisionRef(
      result,
      action,
      RESTORES.has(action) ? "publish" : "withdraw",
    );
  },
);

/**
 * A review acts on the decision before it. Overturned, what that decision withdrew comes
 * back. Upheld, nothing moves, and what the decision queued is still what is awaited.
 */
const onReview = settledBy(
  ({ outcome }: Moderation, result?: CommunityItem): AdminJobRef | null => {
    if (result === undefined) throw subjectUnknown();
    const { action } = nested(result, "decision");
    return decisionRef(
      result,
      action,
      RESTORES.has(action) === (outcome === "overturn")
        ? "withdraw"
        : "publish",
    );
  },
);

const onJob = settledBy(({ id }: { id: string }): AdminJobRef => ({
  type: "publishing_job",
  id,
}));

/** Every route of an op that is not a read. */
export type CommunityWriteRoute = Exclude<CommunityOpRoute, CommunityReadRoute>;

/** What each built write adds to its row, or which slice brings it. */
export const COMMUNITY_WRITE_FACTS: Readonly<
  Record<CommunityWriteRoute, Partial<AdminOpEntry> | Unbuilt>
> = {
  "decide-report": {
    ...write(
      "decide-report",
      onReport,
      reportWrite("decide-report", showsDecision),
    ),
    ...previewOf("reports", { notifies: true }),
    completion: onDecision,
  },
  "review-report": {
    ...write(
      "review-report",
      onReport,
      reportWrite("review-report", showsReview),
    ),
    ...previewOf("reports", { notifies: true }),
    completion: onReview,
  },
  "set-report-metadata": {
    ...write(
      "set-report-metadata",
      onReport,
      reportWrite("set-report-metadata", showsMetadata),
    ),
    ...previewOf("reports", { released: true }),
    classify: async (input) =>
      (input as { legalHold?: unknown }).legalHold === false
        ? "irreversible"
        : "reversible",
  },
  "moderate-comment": {
    ...write(
      "moderate-comment",
      onField("comment", "id"),
      written(
        "moderate-comment",
        (answer) => ({
          id: answer.id,
          state: answer.moderation,
          ...closedBy(answer),
        }),
        opensUnlessClosed,
      ),
    ),
    ...previewOf("comments", {
      notifies: true,
      selectorTarget: drawnFrom(
        "list.comments",
        byWord("action", {
          approve: "pending",
          reject: "pending",
          hide: "visible",
          unhide: "hidden",
        }),
        {
          leaves: oneStepOn,
          returnsTo: byWord("action", {
            approve: "visible",
            unhide: "visible",
          }),
        },
      ),
    }),
  },
  "moderate-user": {
    ...write(
      "moderate-user",
      onField("user", "id"),
      written(
        "moderate-user",
        (answer) => ({
          id: answer.id,
          state: answer.status,
          revokedSessions: answer.revokedSessions,
          ...closedBy(answer),
        }),
        opensUnlessClosed,
      ),
    ),
    ...previewOf("users", {
      notifies: true,
      selectorTarget: drawnFrom(
        "list.users",
        byWord("action", { suspend: "active", reinstate: "suspended" }),
        {
          leaves: oneStepOn,
          returnsTo: byWord("action", { reinstate: "active" }),
        },
      ),
    }),
    completion: onUser,
  },
  "moderate-work": {
    ...write(
      "moderate-work",
      onField("work", "id"),
      written(
        "moderate-work",
        (work) => ({
          id: work.id,
          title: shortOrFacts(work.title),
          state: work.state,
          version: work.version,
          publiclyVisible: work.publiclyVisible,
          ...closedBy(work),
        }),
        opensUnlessClosed,
      ),
      TITLE,
    ),
    ...previewOf("works", {
      notifies: true,
      selectorTarget: drawnFrom(
        "list.works",
        byWord("state", {
          visible: "not_visible",
          hidden: "visible",
          removed: "not_removed",
        }),
        {
          versioned: true,
          leaves: oneStepOn,
          returnsTo: byWord("state", { visible: "visible" }),
        },
      ),
      // The list has no filter by state, so the preview says how many stood in each.
      impact: (_input, stamp) =>
        stamp?.state === undefined ? {} : { [`were_${stamp.state}`]: 1 },
    }),
    completion: onWork,
  },
  "moderate-work-submission": {
    ...write(
      "moderate-work-submission",
      onField("work_revision", "id"),
      written(
        "moderate-work-submission",
        ({ revisionId, workId, disposition, version }) => ({
          id: revisionId,
          workId,
          state: disposition,
          version,
        }),
        true,
      ),
    ),
    ...previewOf("none", { notifies: true }),
    completion: onSubmission,
  },
  "moderate-article-submission": {
    ...write(
      "moderate-article-submission",
      onField("article", "id"),
      written(
        "moderate-article-submission",
        ({ articleId, disposition, status, version, publicVersion }) => ({
          id: articleId,
          state: disposition,
          status,
          version,
          publicVersion,
        }),
        true,
      ),
    ),
    ...previewOf("none", { notifies: true }),
    completion: onArticle,
  },
  // A restore that closed the hide's own cases opened none.
  "moderate-article": {
    ...write(
      "moderate-article",
      onField("article", "id"),
      written(
        "moderate-article",
        ({ id, state, version, publiclyVisible, closedCases }) => ({
          id,
          state,
          version,
          publiclyVisible,
          closedCases,
        }),
        opensUnlessClosed,
      ),
    ),
    ...previewOf("articles", {
      notifies: true,
      selectorTarget: drawnFrom(
        "list.member_articles",
        byWord("state", { hidden: "published", visible: "hidden" }),
        {
          versioned: true,
          leaves: oneStepOn,
          returnsTo: byWord("state", { visible: "published" }),
        },
      ),
    }),
    completion: onArticleVisibility,
  },
  "recommend-user": {
    ...write(
      "recommend-user",
      onField("user", "id"),
      written("recommend-user", ({ version }) => ({ version })),
    ),
    ...previewOf("users"),
  },
  "set-featured": write(
    "set-featured",
    (input) => {
      const { target } = input as { target?: { type?: unknown; id?: unknown } };
      return {
        type: `featured_${String(target?.type)}`,
        ...(target?.id === undefined ? {} : { id: String(target.id) }),
      };
    },
    written("set-featured", ({ version }) => ({ version })),
  ),
  "set-featured-quantity": write(
    "set-featured-quantity",
    () => ({ type: "featured_settings" }),
    written("set-featured-quantity", ({ version }) => ({ version })),
  ),
  "create-thread": write(
    "create-thread",
    () => ({ type: "thread" }),
    written("create-thread", threadEcho),
    TITLE,
  ),
  "update-thread": write(
    "update-thread",
    onField("thread", "id"),
    written("update-thread", threadEcho),
    TITLE,
  ),
  "set-policy": write(
    "set-policy",
    () => ({ type: "comment_policy" }),
    written("set-policy", ({ policy, updatedBy, updatedAt }) => ({
      state: policy,
      updatedBy,
      updatedAt,
    })),
  ),
  "set-work-publishing-settings": write(
    "set-work-publishing-settings",
    () => ({ type: "work_publishing_settings" }),
    written("set-work-publishing-settings", (settings) => settings),
  ),
  "set-account-capacity": {
    ...write(
      "set-account-capacity",
      onField("user", "accountId"),
      written("set-account-capacity", (capacity) => capacity),
    ),
    ...previewOf("users"),
  },
  // Accepted never reads as done, and how far it got is the job's own state, read by
  // its settlement: this echo holds only what stays true of the job.
  "retry-publishing-job": {
    ...write(
      "retry-publishing-job",
      onField("publishing_job", "id"),
      written("retry-publishing-job", ({ id, kind, subjectId }) => ({
        id,
        kind,
        subjectId,
      })),
    ),
    ...previewOf("jobs", {
      selectorTarget: drawnFrom("list.jobs", () => "retryable"),
    }),
    completion: onJob,
  },
  "create-timeline-entry": {
    ...write(
      "create-timeline-entry",
      onTimelineEntry,
      written("create-timeline-entry", timelineEcho),
      TITLE,
    ),
    ...EXECUTE_ONLY,
  },
  "update-timeline-entry": {
    ...write(
      "update-timeline-entry",
      onTimelineEntry,
      written("update-timeline-entry", timelineEcho),
      TITLE,
    ),
    ...EXECUTE_ONLY,
  },
  // One target, many rows: a year's order moves all at once or not at all.
  "reorder-timeline": {
    ...write(
      "reorder-timeline",
      () => ({ type: "timeline_year" }),
      written("reorder-timeline", ({ startYear, count }) => ({
        startYear,
        count,
      })),
    ),
    ...EXECUTE_ONLY,
  },
  "set-timeline-post": {
    ...write(
      "set-timeline-post",
      onField("work", "id"),
      written("set-timeline-post", timelinePostEcho),
      TITLE,
    ),
    // The same receipted command as the rows' writes, so it is never previewed either
    // and no preview freezes its work. An operator withhold does not notify the author
    // (home-timeline-v1.md).
    ...EXECUTE_ONLY,
  },
  // Irreversible: admin_preview, then admin_execute_irreversible, whose run id their
  // routes ask for (admin-mcp-full-control-v1, slice F2).
  "delete-body": {
    ...write(
      "delete-body",
      onField("comment", "id"),
      written("delete-body", () => ({ state: "body_deleted" }), true),
    ),
    ...previewOf("comments", {
      notifies: true,
      lost: ["body_deleted_permanently"],
      selectorTarget: drawnFrom("list.comments", () => "body_present", {
        leaves: oneStepOn,
      }),
    }),
  },
  // One target, whatever its replies: the preview shows how many go with it.
  "remove-thread": {
    ...write(
      "remove-thread",
      onField("comment", "id"),
      written(
        "remove-thread",
        ({ removed }) => ({ state: "thread_removed", removed }),
        true,
      ),
    ),
    input: withoutKey("remove-thread", "expectedAffectedCount"),
    previewHooks: {
      ...previewOf("comments", {
        notifies: true,
        lost: ["thread_removed"],
        selectorTarget: drawnFrom("list.comments", () => "thread_present"),
      }).previewHooks,
      impact: (_input, stamp) =>
        stamp?.affected === undefined
          ? {}
          : { affectedReplies: stamp.affected - 1 },
      // The size the preview read is what the write compares, sent or not.
      fillFromStamp: (input, { affected }) => {
        const sent = (input as { expectedAffectedCount?: number })
          .expectedAffectedCount;
        return affected === undefined ||
          (sent !== undefined && sent !== affected)
          ? "conflict"
          : { ...(input as object), expectedAffectedCount: affected };
      },
    },
  },
  "forward-report": notBuilt("S8"),
  "abandon-publishing-job": notBuilt("S8"),
  // Behind the dm switch.
  "remove-dm-message": notBuilt("S13"),
};
