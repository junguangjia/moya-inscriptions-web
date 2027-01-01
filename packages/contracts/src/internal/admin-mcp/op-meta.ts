import type { z } from "zod";

import type {
  AiSelectItem,
  AiSelectMovable,
  AiStampSource,
} from "./ai-reads.js";
import type { AdminMcpEnvelope } from "./envelope.js";
import type { AdminPreviewConsequence } from "./runs.js";

/** Class decides the tool, so a tool's annotations are always true. */
export type AdminOpClass = "read" | "reversible" | "irreversible";

/**
 * The tools an op can run on: read to admin_read, a sensitive read to
 * admin_sensitive_read, reversible to admin_execute, irreversible to admin_preview
 * then admin_execute_irreversible. No tool mixes read and write.
 */
export const ADMIN_OP_TOOLS = [
  "admin_read",
  "admin_sensitive_read",
  "admin_execute",
  "admin_execute_irreversible",
] as const;
export type AdminOpTool = (typeof ADMIN_OP_TOOLS)[number];

/** How a retry after a lost answer finds out what happened. */
export type AdminOpRecovery = "receipt" | "cas_read_back" | "state_idempotent";

/** Which Backend credential an op needs; `none` runs in Admin on the Local API. */
export type AdminOpCredential = "none" | "base" | "community";

/**
 * What a settlement rule says of one target. `jobs` names what stopped on
 * MEDIA_JOB_FAILED, and `mediaGate` that no job exists because a publish gate is shut.
 */
export type AdminOpSettlement = Pick<
  AdminMcpEnvelope,
  "ok" | "code" | "state" | "next" | "hint"
> & {
  readonly jobs?: readonly string[];
  readonly mediaGate?: "off";
};

/** An async op answers from its settlement rule, so accepted never reads as done. */
export type AdminOpCompletion<Input, Context> =
  | { readonly kind: "sync" }
  | {
      readonly kind: "async";
      /**
       * Read again on a replay. Absent, the op answers QUEUED: nothing has shown it
       * finished, so it never reads as done. `result` is what the op answered, and
       * absent when the op found its effect already in place and wrote nothing. A
       * `hint` replaces the code's, when more calls cannot change this answer.
       */
      readonly settle?: (
        input: Input,
        result: unknown,
        context: Context,
      ) => Promise<AdminOpSettlement>;
    };

/**
 * A process switch an op needs, read on each call, by the reason a call names while it
 * is off: such a call answers NOT_AVAILABLE with `data.unavailable` set to it. Unlike a
 * sensitive switch, the Owner sets it in the process's configuration, not on a page.
 * `catalog_ingest` is CMS_CATALOG_INGEST (catalog-intake-upload-v1, #454).
 */
export const ADMIN_OP_GATES = { catalog_ingest: "ingest_off" } as const;
export type AdminOpGate = keyof typeof ADMIN_OP_GATES;

/** The four Owner-only switches. Each stays off until the Owner opens it. */
export type AdminMcpSensitiveCategory =
  "dm" | "evidence" | "rawIp" | "selfOnly";

/**
 * A checked answer, by actor. No `owner`: the Owner route relays the answer as it
 * always has. No `ai`: AI gets the Owner's shape.
 */
export interface AdminOpOutput {
  readonly owner?: z.ZodType;
  readonly ai?: z.ZodType;
}

/** One identity a target binds for good, by the field that holds it. */
export interface AdminPreviewIdentity {
  readonly field: string;
  readonly value: string;
}

/** One field a target's own record would refuse, by name: never its value. */
export interface AdminPreviewIssue {
  /** Inside the target's `content`. */
  readonly path: readonly string[];
  readonly code:
    | "required"
    | "content_invalid"
    /** A picture readers would not see yet: published, the page would lack it. */
    | "picture_not_ready";
}

/** A row a selector froze: a community row from `ai/select`, or a CMS row. */
export type AdminSelectedRow =
  AiSelectItem | { readonly id: number; readonly revision: number };

/**
 * What a selected CMS row must still allow, as AI_SELECT_MOVABLE says it of a community
 * row: `unpublished`, its latest version waits as a draft; `live`, readers have it.
 */
export type AdminCmsSelectMovable = "unpublished" | "live";

/** How a source's selected rows become this op's targets. */
export interface AdminSelectorTarget {
  /** The target's own fields, merged over the common input as a given target is. */
  readonly target: (row: AdminSelectedRow) => Readonly<Record<string, unknown>>;
  /**
   * Picked by the op from its common input, never by the model. Undefined where that
   * input names no command, which its schema then refuses.
   */
  readonly movable: (
    common: Readonly<Record<string, unknown>>,
  ) => AiSelectMovable | AdminCmsSelectMovable | undefined;
  /**
   * The stamp this op's own write leaves where it found `stamp`, so a later run on the
   * same targets knows a row nothing else has touched since. Absent, no run is drawn
   * from a run of this op.
   */
  readonly leaves?: (stamp: string) => string;
  /**
   * The public state this command returns a row to, where it returns one. Drawn from an
   * earlier run, it takes only rows that were in that state before that run.
   */
  readonly returnsTo?: (
    common: Readonly<Record<string, unknown>>,
  ) => string | undefined;
}

/**
 * What admin_preview shows of an op beyond its count, and what it freezes beside the
 * input (admin-mcp-completion-v1 section 8). Shown, never compared with the threshold,
 * which counts targets. `stamp` is the target's frozen row, absent where the source is
 * `none`.
 */
export interface AdminOpPreviewHooks<Input, Context> {
  /** Every hazard of the effect, required so none goes unnamed; empty when it has none. */
  readonly consequences: (
    input: Input,
    stamp: AiSelectItem | undefined,
  ) => readonly AdminPreviewConsequence[];
  /**
   * Where a target's state is read and frozen; `none` where a CAS field of the input
   * holds it, as a Catalog's revision does.
   */
  readonly stampSource: AiStampSource | "none";
  /** What a target binds for good. `classify` derives from it, so the two agree. */
  readonly newIdentities?: (
    input: Input,
    context: Context,
  ) => Promise<readonly AdminPreviewIdentity[]>;
  /**
   * What the record's own field rules would refuse of the content, read before anything
   * is sealed, so a preview never holds a target that could only fail. It writes nothing.
   */
  readonly contentIssues?: (
    input: Input,
    context: Context,
  ) => Promise<readonly AdminPreviewIssue[]>;
  /** Counts by name, summed over the targets: the replies a thread removal takes. */
  readonly impact?: (
    input: Input,
    stamp: AiSelectItem | undefined,
  ) => Readonly<Record<string, number>>;
  /** Fills what the input left to the frozen row, or `conflict` where the two disagree. */
  readonly fillFromStamp?: (
    input: Input,
    stamp: AiSelectItem,
  ) => Input | "conflict";
  /** By selector source, as `selectorSources` names it. */
  readonly selectorTarget?: Readonly<Record<string, AdminSelectorTarget>>;
  /** True when a target's subject receives a message it cannot recall. */
  readonly notifiesSubject?: (input: Input) => boolean;
}

/**
 * One registry entry. `Input` is the parsed contract input and `Context` the
 * server-side call context, which contracts never name. The facts hold from the
 * start; behaviour and schemas arrive with the slice that builds the op.
 */
export interface AdminOpMeta<Input, Output, Context> {
  /** Fixed English. Never interpolates content. */
  readonly summary: string;
  readonly klass: AdminOpClass;
  /** Set where the class rises with the input: a save binding a new identity. */
  readonly risesWhen?: string;
  readonly classify?: (input: Input, context: Context) => Promise<AdminOpClass>;
  readonly tool: AdminOpTool;
  readonly credential: AdminOpCredential;
  readonly sensitive?: AdminMcpSensitiveCategory;
  /** The process switch this op needs; absent, it needs none. */
  readonly gate?: AdminOpGate;
  readonly recovery: AdminOpRecovery;
  readonly completion: AdminOpCompletion<Input, Context>;
  /** JSON pointers in `Output` holding user-authored strings. */
  readonly untrusted: readonly string[];
  readonly selectorSources?: readonly string[];
  /**
   * How admin_read goes on from this op: by its last row, or by the `page` and
   * `pageSize` of its own input. Absent: it takes neither, and a cut cannot continue.
   */
  readonly paging?: "keyset" | "numbered";
  /** The most a page holds, whatever `pageSize` asked: the page a cut continues from. */
  readonly pageMax?: number;
  /** On a numbered op that answers rows: which of admin_read's own arguments it reads. */
  readonly readArgs?: readonly ("view" | "fields" | "groupBy")[];
  readonly input?: z.ZodType;
  readonly output?: AdminOpOutput;
  /** A valid `input`, shown by admin_actions and parsed by the registry test. */
  readonly example?: Readonly<Record<string, unknown>>;
  readonly target?: (input: Input) => {
    readonly type: string;
    readonly id?: string;
  };
  /** For DOCUMENT_LOCKED's lock block, when `target` is not the record that is held. */
  readonly lockedRecord?: (
    input: Input,
    context: Context,
  ) => Promise<{ readonly type: string; readonly id?: number }>;
  /** What a preview shows and freezes; absent, it names no hazard and freezes no row. */
  readonly previewHooks?: AdminOpPreviewHooks<Input, Context>;
  /**
   * False where a write runs only as a plain admin_execute call, never through
   * admin_preview or a run: each target keeps the key admin_execute derives from the
   * call's requestId, the target's index and the connection, the key the 2026-11-06
   * amendment traces a timeline write by. admin_preview refuses it, and for it
   * ADMIN_EXECUTE_MAX_TARGETS is a limit, not routing: the caller splits a longer list.
   * Such an op is reversible for every input and has no preview hooks. The exception
   * is item 4 of the 2026-11-29 Admin MCP consolidation amendment (signed 2026-11-29).
   */
  readonly previewable?: false;
  /** Absent until a slice builds the op; such an op reports not_available. */
  readonly run?: (input: Input, context: Context) => Promise<Output>;
}
