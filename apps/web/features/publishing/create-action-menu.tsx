"use client";

import { useEffect, useRef } from "react";

import styles from "./create-action.module.css";

import type { KeyboardEvent } from "react";

export interface CreateActionMenuItem {
  /** Names the item in `data-create-work-menu-item`. */
  readonly key: string;
  readonly label: string;
  /** Announced and inert, but still focusable (`aria-disabled`). */
  readonly disabled?: boolean;
  /** Work for this item is in flight (`aria-busy`). */
  readonly busy?: boolean;
  readonly onChoose: () => void;
}

/**
 * The 讨论 menu above the phone dock's action (#390 r2 W4), the timeline
 * deck's 「上传」 menu pattern (timeline-card-deck.tsx DeckUpload). It is
 * rendered inside the dock action, so it hides with the dock, and it adds no
 * history entry. The first item takes the focus when it opens; ↑/↓ wrap,
 * Home and End jump; Escape, Tab or a tap on the veil closes it, and the
 * caller returns the focus to the action. While it is not dismissible (an
 * item's work is in flight) none of these closes it, and Tab keeps the focus
 * in the menu.
 *
 * Items use `aria-disabled`, not `disabled`, so the focus stays on a busy
 * item. A notice (a refusal or an unknown outcome) is an alert below the
 * items, outside role=menu.
 */
export const CreateActionMenu = ({
  label,
  items,
  notice = null,
  dismissible = true,
  onDismiss,
}: {
  readonly label: string;
  readonly items: readonly CreateActionMenuItem[];
  readonly notice?: string | null;
  readonly dismissible?: boolean;
  /** Escape, Tab or the veil, while dismissible. */
  readonly onDismiss: () => void;
}) => {
  const menuRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    menuRef.current
      ?.querySelector<HTMLElement>("[role='menuitem']")
      ?.focus({ preventScroll: true });
  }, []);

  const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
    if (event.key === "Escape" || event.key === "Tab") {
      // The menu answers before anything under it, and the focus never falls
      // into a menu that is going.
      event.preventDefault();
      event.stopPropagation();
      if (dismissible) onDismiss();
      return;
    }
    const entries = [
      ...(menuRef.current?.querySelectorAll<HTMLElement>("[role='menuitem']") ??
        []),
    ];
    if (entries.length === 0) return;
    const at = entries.indexOf(document.activeElement as HTMLElement);
    const target =
      event.key === "ArrowDown"
        ? (at + 1) % entries.length
        : event.key === "ArrowUp"
          ? (at - 1 + entries.length) % entries.length
          : event.key === "Home"
            ? 0
            : event.key === "End"
              ? entries.length - 1
              : null;
    if (target === null) return;
    event.preventDefault();
    entries[target]?.focus({ preventScroll: true });
  };

  return (
    <>
      <button
        aria-hidden="true"
        className={styles.menuCatcher}
        data-create-work-menu-catcher=""
        onClick={() => {
          if (dismissible) onDismiss();
        }}
        tabIndex={-1}
        type="button"
      />
      <div className={styles.menuPopover} data-create-work-menu="">
        <div
          aria-label={label}
          className={styles.menuList}
          onKeyDown={onKeyDown}
          ref={menuRef}
          role="menu"
        >
          {items.map((item) => (
            <button
              aria-busy={item.busy === true ? true : undefined}
              aria-disabled={item.disabled === true ? true : undefined}
              className={styles.menuItem}
              data-create-work-menu-item={item.key}
              key={item.key}
              onClick={() => {
                if (item.disabled !== true) item.onChoose();
              }}
              role="menuitem"
              type="button"
            >
              {item.label}
            </button>
          ))}
        </div>
        {notice === null ? null : (
          <p
            className={styles.menuNotice}
            data-create-work-menu-notice=""
            role="alert"
          >
            {notice}
          </p>
        )}
      </div>
    </>
  );
};
