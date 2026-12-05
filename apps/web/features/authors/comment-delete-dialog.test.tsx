// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import type { Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { CommentDeleteDialog } from "./comment-delete-dialog";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

let host: HTMLDivElement;
let root: Root;

const restoreDialogPrototypes = () => {
  delete (HTMLDialogElement.prototype as { showModal?: unknown }).showModal;
  delete (HTMLDialogElement.prototype as { close?: unknown }).close;
};

beforeEach(() => {
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
});

afterEach(() => {
  act(() => root.unmount());
  restoreDialogPrototypes();
  document.body.replaceChildren();
  vi.restoreAllMocks();
});

describe("CommentDeleteDialog", () => {
  it("portals to document.body, opens via showModal, focuses Cancel, and cancels on button, Escape, and backdrop without window.confirm", () => {
    const showModal = vi.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    const close = vi.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
    });
    Object.defineProperty(HTMLDialogElement.prototype, "showModal", {
      configurable: true,
      value: showModal,
    });
    Object.defineProperty(HTMLDialogElement.prototype, "close", {
      configurable: true,
      value: close,
    });
    const nativeConfirm = vi.spyOn(window, "confirm");

    const opener = document.createElement("button");
    opener.textContent = "删除";
    document.body.append(opener);
    opener.focus();

    const onConfirm = vi.fn();
    const onCancel = vi.fn();
    const parentClick = vi.fn();
    const parentKeyDown = vi.fn();
    const parentCancel = vi.fn();

    act(() => {
      root.render(
        <dialog
          open
          onCancel={parentCancel}
          onClick={parentClick}
          onKeyDown={parentKeyDown}
        >
          <CommentDeleteDialog
            onCancel={onCancel}
            onConfirm={onConfirm}
            opener={opener}
          />
        </dialog>,
      );
    });

    const dialog = document.body.querySelector<HTMLDialogElement>(
      "[data-comment-delete-dialog]",
    );
    expect(dialog).not.toBeNull();
    expect(dialog?.parentElement).toBe(document.body);
    expect(host.contains(dialog)).toBe(false);
    expect(showModal).toHaveBeenCalledOnce();
    expect(nativeConfirm).not.toHaveBeenCalled();

    const cancel = dialog?.querySelector<HTMLButtonElement>(
      "[data-comment-delete-cancel]",
    );
    expect(document.activeElement).toBe(cancel);

    // Clicking Cancel closes the dialog, calls onCancel once, restores opener focus,
    // and never bubbles clicks into the React parent tree.
    act(() => {
      cancel?.click();
    });
    expect(close).toHaveBeenCalledOnce();
    expect(onCancel).toHaveBeenCalledOnce();
    expect(onConfirm).not.toHaveBeenCalled();
    expect(parentClick).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(opener);

    // Re-mount and test Escape (both cancel event and keydown) does not bubble.
    onCancel.mockClear();
    close.mockClear();
    act(() => root.unmount());
    root = createRoot(host);
    act(() => {
      root.render(
        <dialog
          open
          onCancel={parentCancel}
          onClick={parentClick}
          onKeyDown={parentKeyDown}
        >
          <CommentDeleteDialog
            onCancel={onCancel}
            onConfirm={onConfirm}
            opener={opener}
          />
        </dialog>,
      );
    });
    const dialog2 = document.body.querySelector<HTMLDialogElement>(
      "[data-comment-delete-dialog]",
    )!;
    act(() => {
      dialog2.dispatchEvent(
        new Event("cancel", { bubbles: true, cancelable: true }),
      );
      dialog2.dispatchEvent(
        new KeyboardEvent("keydown", {
          key: "Escape",
          bubbles: true,
          cancelable: true,
        }),
      );
    });
    expect(onCancel).toHaveBeenCalledOnce();
    expect(parentCancel).not.toHaveBeenCalled();
    expect(parentKeyDown).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(opener);

    // Re-mount and test backdrop click cancels, while clicking card content does not.
    onCancel.mockClear();
    act(() => root.unmount());
    root = createRoot(host);
    act(() => {
      root.render(
        <CommentDeleteDialog
          onCancel={onCancel}
          onConfirm={onConfirm}
          opener={opener}
        />,
      );
    });
    const dialog3 = document.body.querySelector<HTMLDialogElement>(
      "[data-comment-delete-dialog]",
    )!;
    const title = dialog3.querySelector("h2")!;
    act(() => {
      title.click();
    });
    expect(onCancel).not.toHaveBeenCalled();
    act(() => {
      dialog3.click();
    });
    expect(onCancel).toHaveBeenCalledOnce();
  });

  it("falls back to open attribute when showModal is absent and closes before invoking onConfirm", () => {
    const onConfirm = vi.fn(() => {
      const dialog = document.body.querySelector<HTMLDialogElement>(
        "[data-comment-delete-dialog]",
      );
      expect(dialog?.hasAttribute("open")).toBe(false);
    });
    const onCancel = vi.fn();

    act(() => {
      root.render(
        <CommentDeleteDialog
          description="其他人的回复会保留。"
          onCancel={onCancel}
          onConfirm={onConfirm}
          title="删除这条评论正文？"
        />,
      );
    });

    const dialog = document.body.querySelector<HTMLDialogElement>(
      "[data-comment-delete-dialog]",
    )!;
    expect(dialog.hasAttribute("open")).toBe(true);
    expect(dialog.textContent).toContain("删除这条评论正文？");
    expect(dialog.textContent).toContain("其他人的回复会保留。");

    act(() => {
      dialog
        .querySelector<HTMLButtonElement>("[data-comment-delete-confirm]")
        ?.click();
    });
    expect(onConfirm).toHaveBeenCalledOnce();
    expect(onCancel).not.toHaveBeenCalled();
  });
});
