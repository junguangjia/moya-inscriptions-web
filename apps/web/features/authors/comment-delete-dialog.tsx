"use client";

import { useEffect, useId, useRef } from "react";
import { createPortal } from "react-dom";
import { acquireDesktopViewportScrollLock } from "../shell/desktop-viewport-scroll-lock";
import styles from "./comment-delete-dialog.module.css";

export interface CommentDeleteDialogProps {
  readonly title?: string;
  readonly description?: string;
  readonly confirmLabel?: string;
  readonly cancelLabel?: string;
  /** Element to restore focus to when cancelled. */
  readonly opener?: HTMLElement | null | undefined;
  readonly onConfirm: () => void;
  readonly onCancel: () => void;
}

/**
 * In-app confirmation modal for deleting a user's own comment and its
 * descendant replies.
 *
 * Replaces synchronous `window.confirm()`, which mobile WebViews, standalone
 * PWAs and WeChat's built-in browser silently suppress (returning `false` with
 * no prompt). Portaling a native `<dialog>` to `document.body` and opening it
 * with `showModal()` places it in the Top Layer above both horizontal feed /
 * colophon strips and an already-open `AuthorDialog`, without creating or
 * mutating any browser history entry.
 */
export const CommentDeleteDialog = ({
  title = "删除这条评论？",
  description = "其下的所有回复也会一并删除，且无法恢复。",
  confirmLabel = "删除",
  cancelLabel = "取消",
  opener,
  onConfirm,
  onCancel,
}: CommentDeleteDialogProps) => {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const cancelRef = useRef<HTMLButtonElement>(null);
  const openerRef = useRef<HTMLElement | null>(null);
  const closedByAction = useRef(false);
  const titleId = useId();
  const descriptionId = useId();

  const closeDialog = () => {
    const dialog = dialogRef.current;
    if (dialog === null) return;
    if (typeof dialog.close === "function" && dialog.open) {
      dialog.close();
    } else {
      dialog.removeAttribute("open");
    }
  };

  const restoreOpenerFocus = () => {
    const target = openerRef.current;
    if (
      target?.isConnected &&
      target.closest('[inert], [hidden], [aria-hidden="true"]') === null
    ) {
      target.focus({ preventScroll: true });
    }
  };

  const handleCancel = () => {
    if (closedByAction.current) return;
    closedByAction.current = true;
    closeDialog();
    onCancel();
    restoreOpenerFocus();
  };

  const handleConfirm = () => {
    if (closedByAction.current) return;
    closedByAction.current = true;
    closeDialog();
    onConfirm();
  };

  useEffect(() => {
    const dialog = dialogRef.current;
    if (dialog === null) return undefined;
    openerRef.current =
      opener ??
      (document.activeElement instanceof HTMLElement
        ? document.activeElement
        : null);
    closedByAction.current = false;
    if (!dialog.open) {
      if (typeof dialog.showModal === "function") {
        try {
          dialog.showModal();
        } catch {
          dialog.setAttribute("open", "");
        }
      } else {
        dialog.setAttribute("open", "");
      }
    }
    cancelRef.current?.focus({ preventScroll: true });
    const releaseScrollLock = acquireDesktopViewportScrollLock();
    return () => {
      releaseScrollLock();
      closeDialog();
    };
  }, [opener]);

  if (typeof document === "undefined") return null;

  const stop = (event: { stopPropagation: () => void }) => {
    event.stopPropagation();
  };

  return createPortal(
    <dialog
      ref={dialogRef}
      aria-describedby={descriptionId}
      aria-labelledby={titleId}
      className={styles.dialog}
      data-comment-delete-dialog=""
      role="alertdialog"
      onCancel={(event) => {
        event.preventDefault();
        event.stopPropagation();
        handleCancel();
      }}
      onClick={(event) => {
        event.stopPropagation();
        if (event.target === event.currentTarget) handleCancel();
      }}
      onKeyDown={(event) => {
        event.stopPropagation();
        if (event.key === "Escape") {
          event.preventDefault();
          handleCancel();
        }
      }}
      onMouseDown={stop}
      onPointerDown={stop}
      onPointerUp={stop}
      onTouchEnd={stop}
      onTouchMove={stop}
      onTouchStart={stop}
      onWheel={stop}
    >
      <div className={styles.card}>
        <h2 className={styles.title} id={titleId}>
          {title}
        </h2>
        <p className={styles.description} id={descriptionId}>
          {description}
        </p>
        <div className={styles.actions}>
          <button
            ref={cancelRef}
            className={styles.cancel}
            data-comment-delete-cancel=""
            onClick={handleCancel}
            type="button"
          >
            {cancelLabel}
          </button>
          <button
            className={styles.confirm}
            data-comment-delete-confirm=""
            onClick={handleConfirm}
            type="button"
          >
            {confirmLabel}
          </button>
        </div>
      </div>
    </dialog>,
    document.body,
  );
};
