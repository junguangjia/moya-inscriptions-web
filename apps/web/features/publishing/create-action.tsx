"use client";

import { useEffect, useState } from "react";

import searchStyles from "../search/search.module.css";
import styles from "./create-action.module.css";
import {
  useGlobalUploadProgress,
  useUploadSession,
} from "./publishing-provider";
import { usePublishingEntry } from "./publishing-entry";
import { hasPendingHighResolution } from "./upload-manager";

import type { EditorTarget } from "../product-shell/product-history";
import type { EditorSessionView } from "./publishing-runtime";
import type { UploadManagerSnapshot, UploadItemPhase } from "./upload-manager";

/** Longer counts stay legible inside the 60px (44px minimized) action. */
const countText = (count: number) => (count > 99 ? "99+" : String(count));

/** Bytes are only meaningful while an item is being transferred. */
const TRANSFER_PHASES: ReadonlySet<UploadItemPhase> = new Set([
  "queued",
  "uploading",
  "paused",
]);

/** Work in progress without a byte measure: preparing, or processing after 100 %. */
const UNMEASURED_PHASES: ReadonlySet<UploadItemPhase> = new Set([
  "waiting",
  "preprocessing",
  "registering",
  "uploaded",
  "processing",
]);

export type CreateActionRing =
  | { readonly kind: "track" }
  | { readonly kind: "indeterminate" }
  | { readonly kind: "determinate"; readonly fraction: number };

/**
 * The ring for the session's unfinished items only: ready items never count
 * as sent, a finished transfer is not shown as done while the Backend still
 * processes (100 % is not ready), and an empty arc is not drawn.
 */
export const createActionRing = (
  uploads: UploadManagerSnapshot | null,
): CreateActionRing => {
  let sent = 0;
  let total = 0;
  let unmeasured = false;
  for (const item of uploads?.items ?? []) {
    if (TRANSFER_PHASES.has(item.phase))
      for (const component of item.components) {
        total += component.byteSize;
        sent +=
          component.phase === "received"
            ? component.byteSize
            : component.bytesSent;
      }
    else if (
      UNMEASURED_PHASES.has(item.phase) ||
      hasPendingHighResolution(item)
    )
      unmeasured = true;
  }
  const fraction = total > 0 ? Math.min(1, sent / total) : 0;
  if (fraction > 0 && (fraction < 1 || !unmeasured))
    return { kind: "determinate", fraction };
  return unmeasured || total > 0
    ? { kind: "indeterminate" }
    : { kind: "track" };
};

/**
 * Where the plus returns: the kept editor session's entry. A new work whose
 * draft was saved meanwhile reopens as that draft (as the editor's own entry
 * does), so a reload finds the draft instead of a blank editor.
 */
const resumeTarget = (
  session: EditorSessionView | null,
  draftId: string | null,
): EditorTarget | null => {
  if (session === null) return null;
  if (
    session.target.type === "new" &&
    session.saveMode === "saved" &&
    draftId !== null
  )
    return { type: "draft", id: draftId };
  return session.target;
};

/** Which glyph the action draws: ＋, or 讨论's speech bubble with a plus. */
export type CreateActionGlyph = "plus" | "discussion";
/** What a new-content tap opens: a dialog (or editor), or the 讨论 menu. */
export type CreateActionPopup = "dialog" | "menu";

/** One animation frame, or a macrotask where frames are unavailable. */
const nextFrame = (callback: () => void): (() => void) => {
  if (typeof window.requestAnimationFrame === "function") {
    const frame = window.requestAnimationFrame(callback);
    return () => window.cancelAnimationFrame(frame);
  }
  const timer = setTimeout(callback, 0);
  return () => clearTimeout(timer);
};

/**
 * Arms the glyph morph two frames after the product boot is ready
 * (`html[data-yoyi-boot="ready"]`). A boot, reload or deep link into 讨论
 * (a restored editor included) therefore shows the bubble at once: the
 * restored destination and the boot-ready marker may land in one style
 * change, which a CSS-only gate would still animate. A mount after the boot
 * waits the same two frames. Without the marker it never arms (no motion).
 */
const useGlyphMotionReady = (): boolean => {
  const [ready, setReady] = useState(false);
  useEffect(() => {
    const root = document.documentElement;
    let observer: MutationObserver | null = null;
    let cancelFrame: (() => void) | null = null;
    const arm = () => {
      observer?.disconnect();
      observer = null;
      if (cancelFrame !== null) return;
      cancelFrame = nextFrame(() => {
        cancelFrame = nextFrame(() => {
          cancelFrame = null;
          setReady(true);
        });
      });
    };
    if (root.dataset.yoyiBoot === "ready") arm();
    else if (typeof MutationObserver === "function") {
      observer = new MutationObserver(() => {
        if (root.dataset.yoyiBoot === "ready") arm();
      });
      observer.observe(root, {
        attributes: true,
        attributeFilter: ["data-yoyi-boot"],
      });
    }
    return () => {
      observer?.disconnect();
      cancelFrame?.();
    };
  }, []);
  return ready;
};

/**
 * The author composition's single floating dock action. While an editor
 * session still prepares, transfers or processes media, or holds unsaved
 * changes, the same action carries a progress ring and the unfinished item
 * count (§11 item 9). Whenever an editor session is kept, it returns to that
 * editor, also once its work has settled. There is no second button.
 *
 * The glyph follows the destination (#390 r2 D3, R12): ＋ on Home and 用户,
 * a speech bubble with a plus inside on 讨论. Both are always drawn, stacked
 * in one cell, and the stylesheet shows one: the ＋ shrinks (scale) at its
 * own stroke weight onto the inner plus's place and becomes it, then the
 * bubble's stroke draws in around it (stroke-dashoffset); leaving erases the
 * bubble before the ＋ grows back. Under reduced motion the glyphs swap at
 * once and the static inner plus stands in. The scale and the stroke draw
 * both go beyond motion-and-accessibility.md's small opacity and 1–4px
 * moves: they are the Owner-directed D3 motion exception, run only on token
 * durations and easings and never under reduced motion
 * (create-action.module.css). The ring and the count are drawn over
 * whichever glyph shows. The ＋ stays the first `svg[data-create-work-icon]`
 * with its exact path.
 *
 * `popup` names what a new-content tap opens (`aria-haspopup`); with "menu"
 * the caller owns the menu and reports it through `expanded`. A kept session
 * always resumes, so it is announced as a dialog without `aria-expanded`.
 */
export const CreateWorkAction = ({
  onNew,
  newLabel = "发布作品",
  glyph = "plus",
  popup = "dialog",
  expanded,
}: {
  readonly onNew?: (opener: HTMLElement) => void;
  readonly newLabel?: string;
  readonly glyph?: CreateActionGlyph;
  readonly popup?: CreateActionPopup;
  /** Whether the caller's menu is open; read only with `popup="menu"`. */
  readonly expanded?: boolean | undefined;
} = {}) => {
  const { checking, openEditor } = usePublishingEntry();
  const progress = useGlobalUploadProgress();
  const upload = useUploadSession();
  const motionReady = useGlyphMotionReady();
  const draftId = upload.autosave?.draftId ?? upload.session?.draftId ?? null;
  const resume = resumeTarget(upload.session, draftId);
  const active = resume !== null && progress.active;
  const uploadRing = active ? createActionRing(upload.uploads) : null;
  const ring =
    uploadRing?.kind === "track" &&
    progress.backgroundPublication &&
    !progress.paused &&
    ["queued", "submitting", "reconciling"].includes(
      progress.publicationStatus ?? "",
    ) &&
    (progress.summary?.blocking ?? 0) === 0
      ? { kind: "indeterminate" as const }
      : uploadRing;
  const unfinished = progress.summary?.blocking ?? 0;
  const state =
    progress.readiness ??
    (progress.hasUnsavedChanges ? "有未保存的更改" : null);
  const label =
    resume === null
      ? newLabel
      : progress.backgroundPublication
        ? `查看后台发布进度${state !== null ? `：${state}` : ""}`
        : `返回正在编辑的作品${active && state !== null ? `：${state}` : ""}`;
  const menu = resume === null && popup === "menu";
  return (
    <>
      <button
        aria-expanded={menu ? expanded === true : undefined}
        aria-haspopup={menu ? "menu" : "dialog"}
        aria-label={label}
        className={`${searchStyles.trigger} ${styles.action}`}
        data-create-work-action=""
        data-create-work-glyph={glyph}
        data-create-work-morph={motionReady ? "ready" : undefined}
        data-create-work-progress={active ? "active" : undefined}
        data-create-work-publication={progress.publicationStatus}
        data-create-work-resume={resume === null ? undefined : resume.type}
        data-paused={active && progress.paused ? "true" : undefined}
        disabled={checking}
        onClick={(event) =>
          resume === null && onNew !== undefined
            ? onNew(event.currentTarget)
            : openEditor(resume ?? { type: "new" }, event.currentTarget)
        }
        type="button"
      >
        {/* Drawn locally: the shared UI icon set is outside this task's scope. */}
        <svg
          aria-hidden="true"
          className={styles.icon}
          data-create-work-icon=""
          focusable="false"
          viewBox="0 0 24 24"
        >
          <path
            className={styles.plusStroke}
            d="M12 5v14m-7-7h14"
            data-create-work-glyph-part="plus"
          />
        </svg>
        {/*
          讨论's glyph: the bubble's path is one unit long so it can draw in.
          The inner plus shows under reduced motion only; with motion the
          shrunk ＋ above is the inner plus.
        */}
        <svg
          aria-hidden="true"
          className={styles.icon}
          data-create-work-glyph-art="discussion"
          focusable="false"
          viewBox="0 0 24 24"
        >
          <path
            className={styles.bubble}
            d="M11.5 16.5H17a3 3 0 0 0 3-3v-6a3 3 0 0 0-3-3H7a3 3 0 0 0-3 3v6a3 3 0 0 0 3 3h.5V20Z"
            data-create-work-glyph-part="bubble"
            pathLength={1}
          />
          <path
            className={styles.innerPlus}
            d="M12 8v5m-2.5-2.5h5"
            data-create-work-glyph-part="inner-plus"
          />
        </svg>
        {ring === null ? null : (
          <svg
            aria-hidden="true"
            className={styles.ring}
            data-create-work-ring={ring.kind}
            focusable="false"
            viewBox="0 0 48 48"
          >
            <circle
              className={styles.ringTrack}
              cx="24"
              cy="24"
              pathLength={100}
              r="21"
            />
            {ring.kind === "track" ? null : (
              <circle
                className={styles.ringArc}
                cx="24"
                cy="24"
                data-create-work-ring-arc={ring.kind}
                data-create-work-ring-fraction={
                  ring.kind === "determinate" ? ring.fraction : undefined
                }
                pathLength={100}
                r="21"
                strokeDasharray={
                  ring.kind === "determinate"
                    ? `${Math.max(1, Math.round(ring.fraction * 100))} 100`
                    : undefined
                }
              />
            )}
          </svg>
        )}
        {!active || unfinished === 0 ? null : (
          <span
            aria-hidden="true"
            className={styles.count}
            data-create-work-count=""
          >
            {countText(unfinished)}
          </span>
        )}
      </button>
      {/* Phase changes only (counts, not bytes), announced politely. */}
      <span
        aria-live="polite"
        className={searchStyles.visuallyHidden}
        data-create-work-status=""
        role="status"
      >
        {active ? (progress.readiness ?? "") : ""}
      </span>
    </>
  );
};
