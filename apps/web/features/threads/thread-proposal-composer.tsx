"use client";

import { useEffect, useId, useRef, useState } from "react";

import { AuthorDialog } from "../authors/author-dialog";
import styles from "./thread-proposal.module.css";

import type { ThreadSummary } from "@moya/contracts";
import type { RefObject } from "react";
import type {
  ThreadProposal,
  ThreadProposalField,
} from "./use-thread-proposal";

/** The composer's heading and dialog name. */
export const THREAD_PROPOSAL_TITLE = "提出话题";
/** What publishing a Thread means, under the fields. */
export const THREAD_PROPOSAL_HINT =
  "发布后立即公开，不显示发起人，暂不能修改或撤回。";
/** Asked before 放弃 drops a proposal whose outcome is unknown. */
export const THREAD_PROPOSAL_ABANDON_CONFIRM =
  "上一次发布的结果还未确认，话题可能已经发布。确定放弃吗？";
/** A counter shows from this share of the maximum, as in the editor. */
const COUNTER_FROM = 0.8;

/**
 * The 提出话题 composer (#390 r2 D1, R11): a full-screen `AuthorDialog` on
 * both layouts, the 编辑资料 idiom, with its own history step, a discard guard
 * for typed text and no saved draft.
 *
 * The proposal is the caller's (`useThreadProposal`, held by
 * `ThreadProposalProvider` and passed in by the dock entry), so a proposal
 * whose outcome is unknown survives this dialog: while it is retrying the text
 * is read-only, Back, Escape and 返回 do nothing, and only an
 * explicit 放弃 (after a confirm that says the Thread may already be public)
 * drops it. While a proposal is in flight nothing closes the dialog.
 *
 * `onCreated` runs after the dialog's own history step is gone, so the caller
 * can open the new Thread on the page underneath; `onClose` runs for every
 * other close.
 *
 * 标题 takes the initial focus. `autoFocus` cannot do it here: React focuses
 * an autoFocus field while the dialog is still closed, and `showModal()` then
 * moves focus to the first focusable control, 返回. The composer's own effect
 * runs after its child dialog's `showModal()` effect, so it focuses 标题
 * last.
 */
export const ThreadProposalComposer = ({
  proposal,
  onClose,
  onCreated,
}: {
  readonly proposal: ThreadProposal;
  readonly onClose: () => void;
  readonly onCreated: (thread: ThreadSummary) => void;
}) => {
  const [created, setCreated] = useState<ThreadSummary | null>(null);
  const [abandoned, setAbandoned] = useState(false);
  const titleRef = useRef<HTMLInputElement>(null);
  const { attach } = proposal;
  useEffect(() => attach(), [attach]);
  useEffect(() => {
    titleRef.current?.focus({ preventScroll: true });
  }, []);
  const closing = created !== null || abandoned;
  const locked = proposal.submitting || proposal.retrying;
  const sendable =
    proposal.retrying || (proposal.title.valid && proposal.description.valid);
  const abandon = () => {
    if (!window.confirm(THREAD_PROPOSAL_ABANDON_CONFIRM)) return;
    proposal.discard();
    setAbandoned(true);
  };
  return (
    <AuthorDialog
      title={THREAD_PROPOSAL_TITLE}
      dirty={!closing && proposal.dirty}
      dismissible={closing || !locked}
      closeRequested={closing}
      onClose={() => {
        if (created !== null) {
          onCreated(created);
          return;
        }
        proposal.discard();
        onClose();
      }}
    >
      <form
        className="phase4-form"
        data-thread-proposal=""
        noValidate
        onSubmit={(event) => {
          event.preventDefault();
          if (closing || proposal.submitting || !sendable) return;
          void proposal.submit().then((thread) => {
            if (thread !== null) setCreated(thread);
          });
        }}
      >
        <ProposalField
          name="title"
          label="标题"
          field={proposal.title}
          inputRef={titleRef}
          readOnly={locked}
          onChange={proposal.setTitle}
        />
        <ProposalField
          name="description"
          label="说明"
          optional
          field={proposal.description}
          readOnly={locked}
          onChange={proposal.setDescription}
        />
        <p className="phase4-muted">{THREAD_PROPOSAL_HINT}</p>
        {proposal.notice === null ? null : (
          <p
            role="alert"
            className="phase4-error"
            data-thread-proposal-notice=""
          >
            {proposal.notice}
          </p>
        )}
        <div className={styles.actions}>
          <button
            className="phase4-button"
            data-thread-proposal-submit=""
            type="submit"
            aria-busy={proposal.submitting || undefined}
            disabled={closing || proposal.submitting || !sendable}
          >
            {proposal.submitting
              ? "正在发布…"
              : proposal.retrying
                ? "重试确认发布"
                : "发布"}
          </button>
          {proposal.retrying && !proposal.submitting && !closing ? (
            <button
              className="phase4-button"
              data-thread-proposal-abandon=""
              type="button"
              onClick={abandon}
            >
              放弃
            </button>
          ) : null}
        </div>
      </form>
    </AuthorDialog>
  );
};

/** One field: its label, a counter from 80% of the maximum, and its message. */
const ProposalField = ({
  name,
  label,
  optional = false,
  field,
  inputRef,
  readOnly,
  onChange,
}: {
  readonly name: "title" | "description";
  readonly label: string;
  readonly optional?: boolean;
  readonly field: ThreadProposalField;
  /** The 标题 input; 说明 takes none. */
  readonly inputRef?: RefObject<HTMLInputElement | null>;
  readonly readOnly: boolean;
  readonly onChange: (value: string) => void;
}) => {
  /**
   * The `timeStamp` of the last compositionend, until the next key event (see
   * the 标题 Enter).
   */
  const compositionEndedAt = useRef<number | null>(null);
  const id = useId();
  const counterId = useId();
  const messageId = useId();
  const over = field.length > field.maximum;
  const common = {
    id,
    value: field.value,
    readOnly,
    "aria-describedby":
      field.message === null ? counterId : `${counterId} ${messageId}`,
    "aria-invalid": field.message === null ? undefined : true,
    className: styles.control,
    "data-thread-proposal-input": name,
  } as const;
  return (
    <div className={styles.field} data-thread-proposal-field={name}>
      <div className={styles.fieldHead}>
        <label className={styles.label} htmlFor={id}>
          {label}
          {optional ? <span className={styles.optional}>（可选）</span> : null}
        </label>
        <span
          className={styles.counter}
          data-over={over ? "true" : undefined}
          id={counterId}
        >
          <span
            aria-hidden="true"
            hidden={!over && field.length < field.maximum * COUNTER_FROM}
          >
            {field.length}/{field.maximum}
          </span>
          <span className={styles.visuallyHidden}>
            已输入 {field.length} 字，最多 {field.maximum} 字
          </span>
        </span>
      </div>
      {name === "description" ? (
        <textarea
          {...common}
          rows={6}
          onChange={(event) => onChange(event.currentTarget.value)}
        />
      ) : (
        <input
          {...common}
          ref={inputRef}
          type="text"
          autoComplete="off"
          enterKeyHint="next"
          aria-required="true"
          onChange={(event) => onChange(event.currentTarget.value)}
          onCompositionEnd={(event) => {
            compositionEndedAt.current = event.nativeEvent.timeStamp;
          }}
          onKeyUp={() => {
            // The committing key's own release (Chrome, Firefox) or WebKit's
            // keyup after its keydown: whatever comes next is a separate key.
            compositionEndedAt.current = null;
          }}
          onKeyDown={(event) => {
            // Only the first key event after a compositionend can be the key
            // that ended it.
            const endedAt = compositionEndedAt.current;
            compositionEndedAt.current = null;
            // 下一项, never an implicit 发布: Enter moves on to 说明.
            if (event.key !== "Enter") return;
            // An IME keeps the Enter that commits its text. Chrome and Firefox
            // send it while composing, and it is left alone. WebKit sends it
            // just after compositionend, no longer composing: it is cancelled
            // so it never submits, and focus stays in 标题. WebKit marks it
            // with keyCode 229; failing that, it is the key pressed no later
            // than the compositionend it caused (a key event carries the time
            // of the press, however late it is dispatched). A separate Enter
            // pressed after the commit is later, so it always moves on, even
            // when a busy page dispatches it late.
            if (event.nativeEvent.isComposing) return;
            event.preventDefault();
            if (
              event.nativeEvent.keyCode === 229 ||
              (endedAt !== null && event.nativeEvent.timeStamp <= endedAt)
            )
              return;
            event.currentTarget.form
              ?.querySelector<HTMLElement>(
                '[data-thread-proposal-input="description"]',
              )
              ?.focus();
          }}
        />
      )}
      {field.message === null ? null : (
        <p id={messageId} role="alert" className="phase4-error">
          {field.message}
        </p>
      )}
    </div>
  );
};
