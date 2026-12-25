// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, describe, expect, it, vi } from "vitest";

import { CreateActionMenu } from "./create-action-menu";

import type { ComponentProps } from "react";
import type { Root } from "react-dom/client";
import type { CreateActionMenuItem } from "./create-action-menu";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const roots: Root[] = [];
afterEach(() => {
  for (const root of roots.splice(0)) act(() => root.unmount());
  document.body.replaceChildren();
  vi.clearAllMocks();
});

const thread = vi.fn<() => void>();
const article = vi.fn<() => void>();
const items = (
  overrides: Partial<CreateActionMenuItem> = {},
): CreateActionMenuItem[] => [
  { key: "thread", label: "提出话题", onChoose: thread },
  { key: "article", label: "写专题", onChoose: article, ...overrides },
];

type MenuProps = ComponentProps<typeof CreateActionMenu>;
const render = (props: Partial<MenuProps> = {}) => {
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  roots.push(root);
  const onDismiss = vi.fn<() => void>();
  const all: MenuProps = {
    label: "发起讨论",
    items: items(),
    onDismiss,
    ...props,
  };
  act(() => root.render(<CreateActionMenu {...all} />));
  const menu = container.querySelector<HTMLElement>('[role="menu"]');
  if (menu === null) throw new Error("Missing menu");
  const entries = [
    ...menu.querySelectorAll<HTMLButtonElement>('[role="menuitem"]'),
  ];
  const catcher = container.querySelector<HTMLButtonElement>(
    "[data-create-work-menu-catcher]",
  )!;
  return { container, menu, entries, catcher, onDismiss: all.onDismiss };
};
const key = (target: Element, name: string) => {
  const event = new KeyboardEvent("keydown", {
    key: name,
    bubbles: true,
    cancelable: true,
  });
  act(() => {
    target.dispatchEvent(event);
  });
  return event;
};

describe("CreateActionMenu", () => {
  it("is a labelled menu whose first item takes the focus", () => {
    const { menu, entries } = render();
    expect(menu.getAttribute("aria-label")).toBe("发起讨论");
    expect(entries.map((entry) => entry.textContent)).toEqual([
      "提出话题",
      "写专题",
    ]);
    expect(
      entries.map((entry) => entry.getAttribute("data-create-work-menu-item")),
    ).toEqual(["thread", "article"]);
    for (const entry of entries) expect(entry.type).toBe("button");
    expect(document.activeElement).toBe(entries[0]);
    act(() => entries[1]!.click());
    expect(article).toHaveBeenCalledOnce();
    expect(thread).not.toHaveBeenCalled();
  });

  it("moves with ↑ and ↓ (wrapping), Home and End", () => {
    const { entries } = render();
    const [first, second] = entries as [HTMLButtonElement, HTMLButtonElement];
    expect(key(first, "ArrowDown").defaultPrevented).toBe(true);
    expect(document.activeElement).toBe(second);
    key(second, "ArrowDown");
    expect(document.activeElement).toBe(first);
    key(first, "ArrowUp");
    expect(document.activeElement).toBe(second);
    key(second, "Home");
    expect(document.activeElement).toBe(first);
    key(first, "End");
    expect(document.activeElement).toBe(second);
    // Other keys are left alone.
    expect(key(second, "a").defaultPrevented).toBe(false);
    expect(document.activeElement).toBe(second);
  });

  it("closes on Escape and Tab without letting the key reach the page", () => {
    for (const name of ["Escape", "Tab"]) {
      const { entries, onDismiss } = render();
      const page = vi.fn<(event: KeyboardEvent) => void>();
      window.addEventListener("keydown", page);
      const event = key(entries[0]!, name);
      window.removeEventListener("keydown", page);
      expect(event.defaultPrevented).toBe(true);
      expect(page).not.toHaveBeenCalled();
      expect(onDismiss).toHaveBeenCalledOnce();
    }
  });

  it("closes on a tap on the veil, which is hidden, unfocusable and outside the menu", () => {
    const { menu, catcher, onDismiss } = render();
    expect(catcher.getAttribute("aria-hidden")).toBe("true");
    expect(catcher.tabIndex).toBe(-1);
    expect(catcher.type).toBe("button");
    expect(menu.contains(catcher)).toBe(false);
    act(() => catcher.click());
    expect(onDismiss).toHaveBeenCalledOnce();
  });

  it("keeps a busy item focusable but inert, and stays open while not dismissible", () => {
    const { entries, catcher, onDismiss } = render({
      items: items({ label: "正在创建…", busy: true, disabled: true }),
      dismissible: false,
    });
    const busy = entries[1]!;
    expect(busy.disabled).toBe(false);
    expect(busy.getAttribute("aria-disabled")).toBe("true");
    expect(busy.getAttribute("aria-busy")).toBe("true");
    act(() => busy.focus());
    expect(document.activeElement).toBe(busy);
    act(() => busy.click());
    expect(article).not.toHaveBeenCalled();
    // The idle item says nothing it is not.
    expect(entries[0]!.hasAttribute("aria-disabled")).toBe(false);
    expect(entries[0]!.hasAttribute("aria-busy")).toBe(false);
    for (const name of ["Escape", "Tab"])
      expect(key(busy, name).defaultPrevented).toBe(true);
    act(() => catcher.click());
    expect(onDismiss).not.toHaveBeenCalled();
    expect(document.activeElement).toBe(busy);
  });

  it("shows a notice as an alert outside the menu", () => {
    const { container, menu } = render({
      notice: "创建结果尚未确认，重试会确认同一次创建。",
    });
    const alert = container.querySelector('[role="alert"]');
    expect(alert?.textContent).toBe("创建结果尚未确认，重试会确认同一次创建。");
    expect(menu.contains(alert)).toBe(false);
    expect(
      container.querySelector("[data-create-work-menu]")?.contains(alert),
    ).toBe(true);
    expect(render().container.querySelector('[role="alert"]')).toBeNull();
  });
});
