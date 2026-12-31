// @vitest-environment jsdom
import { createElement, type ComponentType } from "react";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const runtime = await vi.hoisted(async () => {
  const { createRequire } = await import("node:module");
  const { realpathSync } = await import("node:fs");
  const { join } = await import("node:path");
  const require = createRequire(
    join(import.meta.dirname, "../../../apps/admin/"),
  );
  return {
    ui: realpathSync(require.resolve("@payloadcms/ui")),
    drawer: {} as { drawerSlug?: string; onSelect?: (args: unknown) => void },
  };
});

// Payload's cell in the two shapes that matter here: a link, or a button once it is
// handed a click.
vi.mock(runtime.ui, () => ({
  useListDrawerContext: () => runtime.drawer,
  DefaultCell: ({
    cellData,
    link,
    onClick,
    rowData,
  }: {
    cellData: string;
    link?: boolean;
    onClick?: (args: unknown) => void;
    rowData: { id: number };
  }) =>
    onClick
      ? createElement(
          "button",
          { type: "button", onClick: () => onClick({ rowData }) },
          cellData,
        )
      : createElement(
          link ? "a" : "span",
          link ? { href: `/admin/collections/media/${rowData.id}` } : {},
          cellData,
        ),
}));

const { MediaTitleCell } =
  await import("../../../apps/admin/src/media/MediaTitleCell");
const cell = () =>
  render(
    createElement(
      MediaTitleCell as unknown as ComponentType<Record<string, unknown>>,
      {
        field: { name: "alt", type: "text" },
        link: true,
        rowData: { id: 7, alt: "合成配图" },
      },
    ),
  );

beforeEach(() => {
  runtime.drawer = {};
});
afterEach(cleanup);

describe("the title of a picture in a list", () => {
  it("opens the picture from the list page", () => {
    cell();
    expect(
      screen.getByRole("link", { name: "合成配图" }).getAttribute("href"),
    ).toBe("/admin/collections/media/7");
  });

  it("chooses the picture in a picker, and never leaves the form that asked", () => {
    const onSelect = vi.fn();
    runtime.drawer = { drawerSlug: "picker", onSelect };
    cell();
    expect(screen.queryByRole("link")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "合成配图" }));
    expect(onSelect).toHaveBeenCalledExactlyOnceWith({
      collectionSlug: "media",
      doc: { id: 7, alt: "合成配图" },
      docID: 7,
    });
  });
});
