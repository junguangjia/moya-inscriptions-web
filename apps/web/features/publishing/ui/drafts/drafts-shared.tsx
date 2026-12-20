"use client";

import { Icon } from "@moya/ui";
import { useEffect, useId, useLayoutEffect, useRef, useState } from "react";

import { textExcerpt } from "./drafts-format";
import styles from "./drafts.module.css";

import type { RefObject } from "react";

/**
 * An inline confirmation inside an open panel. A second AuthorDialog would
 * share the first one's history entry, so confirmations stay in the same
 * dialog: focus moves to the safe choice, Escape cancels, and focus returns
 * to the control that asked when the confirmation goes away.
 */
export const ConfirmPanel = ({
  title,
  description,
  confirmLabel,
  busyLabel,
  busy,
  onConfirm,
  onCancel,
}: {
  readonly title: string;
  readonly description: string;
  readonly confirmLabel: string;
  readonly busyLabel: string;
  readonly busy: boolean;
  readonly onConfirm: () => void;
  readonly onCancel: () => void;
}) => {
  const titleId = useId();
  const descriptionId = useId();
  const cancelRef = useRef<HTMLButtonElement>(null);
  // Read while rendering: the control that asked still has focus then, even
  // when another confirmation's cleanup moves focus during the same commit.
  const [opener] = useState(() =>
    typeof document !== "undefined" &&
    document.activeElement instanceof HTMLElement
      ? document.activeElement
      : null,
  );
  useEffect(() => {
    cancelRef.current?.focus();
    return () => {
      if (opener?.isConnected) opener.focus();
    };
  }, [opener]);
  return (
    <div
      aria-describedby={descriptionId}
      aria-labelledby={titleId}
      className={styles.confirm}
      onKeyDown={(event) => {
        if (event.key !== "Escape") return;
        // Keeps the surrounding dialog open: Escape answers this question only.
        event.preventDefault();
        event.stopPropagation();
        if (!busy) onCancel();
      }}
      role="alertdialog"
    >
      <p className={styles.confirmTitle} id={titleId}>
        {title}
      </p>
      <p className={styles.confirmText} id={descriptionId}>
        {description}
      </p>
      {/* Busy buttons stay focusable (aria-disabled), so focus is never
          dropped to the page while the command runs or after it fails. */}
      <div className={styles.actions}>
        <button
          ref={cancelRef}
          aria-disabled={busy || undefined}
          className={styles.button}
          onClick={() => {
            if (!busy) onCancel();
          }}
          type="button"
        >
          取消
        </button>
        <button
          aria-disabled={busy || undefined}
          className={`${styles.button} ${styles.primary}`}
          onClick={() => {
            if (!busy) onConfirm();
          }}
          type="button"
        >
          {busy ? busyLabel : confirmLabel}
        </button>
      </div>
    </div>
  );
};

/**
 * Where focus goes after the row that held it left the list: the list while
 * rows remain, the empty state when none do, otherwise the panel itself
 * (while later pages load). Never a hidden element.
 */
export const useFocusAfterRemoval = (
  count: number,
  refs: {
    readonly list: RefObject<HTMLElement | null>;
    readonly empty: RefObject<HTMLElement | null>;
    readonly panel: RefObject<HTMLElement | null>;
  },
) => {
  const pending = useRef(false);
  useLayoutEffect(() => {
    if (!pending.current) return;
    pending.current = false;
    const target =
      count > 0
        ? refs.list.current
        : (refs.empty.current ?? refs.panel.current);
    target?.focus({ preventScroll: true });
  });
  return () => {
    pending.current = true;
  };
};

/**
 * A small private cover: the derivative when there is one, otherwise the
 * text itself (no fake cover), otherwise a neutral mark.
 */
export const CoverThumb = ({
  src,
  text,
  className = styles.thumb,
  textClassName = styles.thumbText,
  maximum = 24,
  onSettled,
}: {
  readonly src: string | null;
  readonly text: string;
  readonly className?: string | undefined;
  readonly textClassName?: string | undefined;
  readonly maximum?: number;
  readonly onSettled?: (() => void) | undefined;
}) => {
  const [failed, setFailed] = useState<string | null>(null);
  const excerpt = textExcerpt(text, maximum);
  return (
    <div aria-hidden="true" className={className}>
      {src !== null && failed !== src ? (
        <img
          alt=""
          decoding="async"
          loading="lazy"
          onError={() => {
            setFailed(src);
            onSettled?.();
          }}
          onLoad={onSettled}
          src={src}
        />
      ) : excerpt !== "" ? (
        <p className={textClassName}>{excerpt}</p>
      ) : src !== null ? (
        <Icon name="error" />
      ) : (
        <DraftLandscape />
      )}
    </div>
  );
};

export function DraftLandscape() {
  return (
    <svg
      aria-hidden="true"
      className={styles.landscape}
      viewBox="0 0 206 100"
      fill="none"
      stroke="currentColor"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      <path
        d="M128 14C128 8 133 4 139 5C145 5 148 9 148 14C149 19 145 24 139 24C132 25 127 20 128 14Z"
        opacity="0.9"
        stroke="none"
        fill="var(--yoyi-color-seal-red)"
      />
      <path
        d="M6 61Q18 60 29 52L34 53L48 42L53 43L63 34L72 41L77 40L88 49M73 46Q83 39 86 39L92 33L98 34L106 29L110 30L121 19L126 21L132 28L137 27Q145 36 157 40L162 39L176 47L195 51"
        opacity="0.52"
        strokeWidth="1.15"
      />
      <path
        d="M36 56L46 50L49 46M52 48L57 43M59 45L64 36L65 39M67 39L70 44M80 47L91 40M97 40L107 31L106 35M110 35L118 26L116 31M122 23L125 27L125 25L131 33M134 31L141 38M143 37L146 39M156 44L166 48"
        opacity="0.37"
        strokeWidth="0.9"
      />
      <path
        d="M2 70Q19 68 33 61L38 62L42 59L48 60L62 52L65 53L72 47L78 48L80 45L85 47L92 44L98 46L102 44Q117 52 125 53L132 56M28 71L42 69L48 70L70 68M101 65L130 63L145 60L153 56L158 57L169 51L173 52L181 46L189 47L192 45L204 47"
        opacity="0.83"
        strokeWidth="1.35"
      />
      <path
        d="M20 66L32 63L27 66M34 65L44 61M44 64L53 60M56 60L62 55M64 57L73 50L70 55M77 53L80 48M82 49L85 53M91 48L97 50M102 48L110 52M121 54L125 55M174 55L185 49L182 53L192 49L191 51L201 48"
        opacity="0.57"
        strokeWidth="1.05"
      />
      <path
        d="M4 74C31 72 39 74 74 72M59 76L84 76M125 72C146 69 166 71 201 68M135 75L151 74M161 73L180 72M49 82Q75 80 96 82M72 87L91 86M113 87L143 86M60 91L74 91M98 94L119 93"
        opacity="0.54"
        strokeWidth="0.95"
      />
      <path
        d="M85 77Q99 81 123 76L116 81Q96 85 89 80ZM103 76L102 55L104 52L104 76Z"
        opacity="0.9"
        stroke="none"
        fill="currentColor"
      />
      <path
        d="M101 56Q99 66 90 76L101 74ZM105 60Q107 68 113 74L105 74M76 84L105 84M110 83L128 82"
        opacity="0.85"
        strokeWidth="1.25"
      />
      <path
        d="M155 64L154 42L151 37M154 48L149 43M154 52L160 46M162 61L164 49M163 55L160 53M169 60L169 54M66 68L66 61M71 67L72 58"
        opacity="0.92"
        strokeWidth="1.5"
      />
      <path
        d="M144 45Q150 41 155 43L148 44M148 41L152 38L157 40M154 48Q161 44 164 47L158 47M146 50Q149 47 154 49L147 51M158 53L163 50L168 52L161 53M165 57L172 55L174 57M62 62L67 60L68 62M68 60L73 57L76 59M66 65L74 63"
        opacity="0.78"
        strokeWidth="1.8"
      />
      <path
        d="M38 26Q44 25 47 29Q48 25 53 23M56 24Q59 23 61 25L65 21M27 35Q30 34 32 36L35 33"
        opacity="0.94"
        strokeWidth="1.4"
      />
    </svg>
  );
}
