"use client";

import { useCallback, useEffect, useRef, useState } from "react";

import { useAuthors } from "../authors/author-context";
import { requestIdentity } from "../shell/request-identity";
import {
  AuthorRequestError,
  authorClient,
  checkProposedThreadText,
  proposedThreadDescriptionRule,
  proposedThreadTitleRule,
} from "./thread-data";
import { announceThreadsChanged } from "./thread-events";

import type {
  ProposeThreadCommand,
  ThreadProposalFailureCode,
  ThreadSummary,
} from "@moya/contracts";
import type {
  ProposedThreadTextCheck,
  ProposedThreadTextIssue,
  ProposedThreadTextRule,
} from "./thread-data";

/**
 * 提出话题 (contextual-publish-entry-v1, Issue #390 r2 D1): a signed-in member
 * proposes a Thread with a 标题 and an optional 说明.
 *
 * In the application `ThreadProposalProvider` (thread-proposal-provider.tsx)
 * holds this hook above the dock entry, which reads it and passes it to
 * `ThreadProposalComposer`; the entry falls back to its own instance only
 * where no provider exists. A proposal whose outcome is unknown therefore
 * outlives the composer and a remount of the dock entry: reopening it shows
 * the same locked text and 重试确认发布, and the retry re-sends the same
 * `requestId`, so a Thread that was in fact committed is confirmed instead of
 * published twice. A known refusal drops the command and keeps the text; the
 * next 发布 is a new command. Every answer is fenced to the account and the
 * account epoch it was sent for, and an account change clears everything.
 *
 * The text is checked with the contract's own rule before it is sent: UTF-16
 * code units after CRLF→LF and trimming, one line for the 标题, and the same
 * refused characters (NUL, lone surrogates, C0/C1 controls other than the 说明's
 * line breaks, the zero width space, direction marks, bidi embeddings,
 * overrides and isolates, and the line and paragraph separators). The Backend
 * checks it again.
 *
 * A confirmed Thread goes back only to the composer that sent it, and only
 * while that composer is still attached. Otherwise (it was closed from
 * outside, the dock itself unmounted, or the dock entry remounted and another
 * composer was opened while the proposal was in flight) it is announced with
 * `THREAD_PROPOSAL_ORPHAN_NOTICE` instead of being opened, so it is always
 * either opened or announced, never neither.
 */

/** A Thread was confirmed but no composer is left to open it from. */
export const THREAD_PROPOSAL_ORPHAN_NOTICE =
  "话题已发布，可在 讨论 → 话题 中查看。";
/** The account is still being checked, failed, does not match, or the session ended (401). */
export const THREAD_PROPOSAL_ACCOUNT_NOTICE = "请先确认当前账号后提出话题。";
/** The account fence moved while the proposal was in flight. */
export const THREAD_PROPOSAL_ACCOUNT_CHANGED_NOTICE =
  "账号验证已变化，发布结果尚未确认；请重新确认账号后重试同一次发布。";
/** The answer was lost: the retry confirms the same proposal. */
export const THREAD_PROPOSAL_UNKNOWN_NOTICE =
  "发布结果尚未确认，重试会确认同一次发布，不会重复发布。";
/** 403: this account may not use the product now (closed beta). */
export const THREAD_PROPOSAL_REFUSED_NOTICE = "当前账号暂时无法提出话题。";
/** 404: the account is suspended, deleted or no longer active. */
export const THREAD_PROPOSAL_INACTIVE_NOTICE = "当前账号不可用，无法提出话题。";
/** 409: this requestId was already used for other text. */
export const THREAD_PROPOSAL_CONFLICT_NOTICE =
  "这次提交与之前的请求不一致，请重新发布。";
/** Any other known refusal: the next 发布 is a new proposal. */
export const THREAD_PROPOSAL_FAILED_NOTICE = "暂时无法提出话题，请重试。";

/** The refusal codes a 422 names, in product text; never the Backend's own message. */
const REASON_TEXT: Readonly<Record<ThreadProposalFailureCode, string>> = {
  thread_text_invalid: "标题或说明含有无法保存的字符，请修改后再发布。",
  thread_proposal_restricted: "当前账号已被限制评论，暂时不能提出话题。",
};

const fieldMessage = (
  label: string,
  issue: ProposedThreadTextIssue,
  maximum: number,
): string =>
  issue === "empty"
    ? `请填写${label}`
    : issue === "too_long"
      ? `${label}最多 ${maximum} 字`
      : issue === "line_break"
        ? `${label}不能换行`
        : `${label}含有制表符或不可见字符，请删除后再发布`;

const refusalNotice = (error: AuthorRequestError): string =>
  error.status === 401
    ? THREAD_PROPOSAL_ACCOUNT_NOTICE
    : error.status === 403
      ? THREAD_PROPOSAL_REFUSED_NOTICE
      : error.status === 404
        ? THREAD_PROPOSAL_INACTIVE_NOTICE
        : error.status === 409
          ? THREAD_PROPOSAL_CONFLICT_NOTICE
          : error.status === 422 &&
              error.reason !== null &&
              Object.hasOwn(REASON_TEXT, error.reason)
            ? REASON_TEXT[error.reason as ThreadProposalFailureCode]
            : THREAD_PROPOSAL_FAILED_NOTICE;

export interface ThreadProposalField {
  /** The text as typed. */
  readonly value: string;
  /** UTF-16 code units of the normalized text, the unit the contract bounds. */
  readonly length: number;
  readonly maximum: number;
  /**
   * Why the text cannot be sent, in product text, else null. An untouched
   * empty 标题 says nothing until a 发布 is attempted, but is still not valid.
   */
  readonly message: string | null;
  /** The text passes the contract rule. */
  readonly valid: boolean;
}

export interface ThreadProposal {
  readonly title: ThreadProposalField;
  readonly description: ThreadProposalField;
  /** Something was typed: closing asks before discarding it. */
  readonly dirty: boolean;
  /** A proposal is in flight. */
  readonly submitting: boolean;
  /**
   * The last outcome is unknown: the text stays locked and the next submit
   * re-sends the same requestId.
   */
  readonly retrying: boolean;
  readonly notice: string | null;
  /** Ignored while the text is locked (in flight or retrying). */
  readonly setTitle: (value: string) => void;
  readonly setDescription: (value: string) => void;
  /**
   * The confirmed Thread when the composer that sent it is still attached to
   * open it; else null, and `notice`, the field messages or the orphan notice
   * say why.
   */
  readonly submit: () => Promise<ThreadSummary | null>;
  /**
   * Drops the text, the pending command and the notice: closing the composer,
   * or 放弃 after an unknown outcome. Ignored while a proposal is in flight.
   */
  readonly discard: () => void;
  /**
   * A mounted composer registers itself; the result releases it. The latest
   * registration holds the proposal: a submit belongs to the composer holding
   * it when it is sent, and its Thread is returned only while that same
   * registration still holds it.
   */
  readonly attach: () => () => void;
}

interface ThreadProposalDraft {
  readonly title: string;
  readonly description: string;
}

interface PendingCommand {
  readonly ownerId: string;
  readonly content: ProposeThreadCommand;
}

type ProposalContent = Omit<ProposeThreadCommand, "requestId">;

const EMPTY_DRAFT: ThreadProposalDraft = { title: "", description: "" };

const sameContent = (
  sent: ProposeThreadCommand,
  next: ProposalContent,
): boolean =>
  sent.title === next.title &&
  (sent.description ?? "") === (next.description ?? "");

const toField = (
  raw: string,
  check: ProposedThreadTextCheck,
  label: string,
  rule: ProposedThreadTextRule,
  attempted: boolean,
): ThreadProposalField => ({
  value: raw,
  length: check.length,
  maximum: rule.maximum,
  message:
    check.issue === null ||
    (check.issue === "empty" && raw === "" && !attempted)
      ? null
      : fieldMessage(label, check.issue, rule.maximum),
  valid: check.issue === null,
});

export const useThreadProposal = (): ThreadProposal => {
  const author = useAuthors();
  const [draft, setDraft] = useState<ThreadProposalDraft>(EMPTY_DRAFT);
  const [attempted, setAttempted] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [retrying, setRetrying] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const command = useRef<PendingCommand | null>(null);
  const inFlight = useRef(false);
  const generation = useRef(0);
  const alive = useRef(true);
  /** The registration of the composer attached now, else null. */
  const holder = useRef<number | null>(null);
  const registrations = useRef(0);
  const viewerId = author.viewer?.id;

  // An account change (only): the text, a pending command and any answer
  // still on its way belong to the previous account.
  useEffect(() => {
    generation.current++;
    command.current = null;
    inFlight.current = false;
    setDraft(EMPTY_DRAFT);
    setAttempted(false);
    setSubmitting(false);
    setRetrying(false);
    setNotice(null);
  }, [viewerId]);

  // Unmounting only: a late answer is not mistaken for an account change.
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const setTitle = useCallback((value: string) => {
    if (command.current !== null) return;
    setDraft((current) => ({ ...current, title: value }));
    setNotice(null);
  }, []);

  const setDescription = useCallback((value: string) => {
    if (command.current !== null) return;
    setDraft((current) => ({ ...current, description: value }));
    setNotice(null);
  }, []);

  const attach = useCallback(() => {
    const registration = ++registrations.current;
    holder.current = registration;
    return () => {
      // A later registration is not released by an earlier one.
      if (holder.current === registration) holder.current = null;
    };
  }, []);

  const discard = useCallback(() => {
    if (inFlight.current) return;
    command.current = null;
    setDraft(EMPTY_DRAFT);
    setAttempted(false);
    setRetrying(false);
    setNotice(null);
  }, []);

  const submit = useCallback(async (): Promise<ThreadSummary | null> => {
    if (inFlight.current) return null;
    const ownerId = author.viewer?.id;
    if (
      author.checking ||
      author.sessionError ||
      ownerId === undefined ||
      authorClient.account() !== ownerId
    ) {
      setNotice(THREAD_PROPOSAL_ACCOUNT_NOTICE);
      return null;
    }
    const title = checkProposedThreadText(draft.title, proposedThreadTitleRule);
    const description = checkProposedThreadText(
      draft.description,
      proposedThreadDescriptionRule,
    );
    if (title.issue !== null || description.issue !== null) {
      setAttempted(true);
      return null;
    }
    const content: ProposalContent = {
      title: title.value,
      ...(description.value === "" ? {} : { description: description.value }),
    };
    const pending = command.current;
    if (
      pending === null ||
      pending.ownerId !== ownerId ||
      !sameContent(pending.content, content)
    )
      command.current = {
        ownerId,
        content: { requestId: requestIdentity(), ...content },
      };
    const sent = command.current!.content;
    // The composer this submit belongs to, the only one that may open its
    // Thread.
    const sender = holder.current;
    const epoch = authorClient.accountEpoch();
    const run = ++generation.current;
    const fenced = () =>
      run === generation.current &&
      authorClient.account() === ownerId &&
      authorClient.accountEpoch() === epoch;
    inFlight.current = true;
    setSubmitting(true);
    setNotice(null);
    try {
      const thread = await authorClient.threads.propose(sent);
      if (!fenced()) {
        // Unconfirmed for this account: the command stays for the retry.
        if (run === generation.current && alive.current) {
          setRetrying(true);
          setNotice(THREAD_PROPOSAL_ACCOUNT_CHANGED_NOTICE);
        }
        return null;
      }
      command.current = null;
      announceThreadsChanged();
      if (alive.current) {
        setDraft(EMPTY_DRAFT);
        setAttempted(false);
        setRetrying(false);
      }
      // Not to a composer that was opened after the sender left (a remount of
      // the dock entry while the proposal was in flight): it did not send it
      // and would drop it.
      if (!alive.current || sender === null || holder.current !== sender) {
        author.notify(THREAD_PROPOSAL_ORPHAN_NOTICE);
        return null;
      }
      return thread;
    } catch (error) {
      if (run !== generation.current) return null;
      // The request layer reports an epoch that moved after a committed answer
      // as a 401, so a moved fence is unknown whatever the error says.
      const moved =
        authorClient.account() !== ownerId ||
        authorClient.accountEpoch() !== epoch;
      const unknown =
        moved || !(error instanceof AuthorRequestError) || error.status >= 500;
      if (!unknown) command.current = null;
      if (alive.current) {
        setRetrying(unknown);
        setNotice(
          moved
            ? THREAD_PROPOSAL_ACCOUNT_CHANGED_NOTICE
            : unknown
              ? THREAD_PROPOSAL_UNKNOWN_NOTICE
              : refusalNotice(error as AuthorRequestError),
        );
      }
      return null;
    } finally {
      if (run === generation.current) {
        inFlight.current = false;
        if (alive.current) setSubmitting(false);
      }
    }
  }, [author, draft]);

  return {
    title: toField(
      draft.title,
      checkProposedThreadText(draft.title, proposedThreadTitleRule),
      "标题",
      proposedThreadTitleRule,
      attempted,
    ),
    description: toField(
      draft.description,
      checkProposedThreadText(draft.description, proposedThreadDescriptionRule),
      "说明",
      proposedThreadDescriptionRule,
      attempted,
    ),
    dirty: draft.title !== "" || draft.description !== "",
    submitting,
    retrying,
    notice,
    setTitle,
    setDescription,
    submit,
    discard,
    attach,
  };
};
