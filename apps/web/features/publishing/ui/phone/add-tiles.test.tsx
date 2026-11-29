// @vitest-environment jsdom
import { act, createRef } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  AddSheet,
  CaptureInput,
  EmptySelection,
  ORIGINAL_QUALITY_STORAGE_KEY,
  PickInput,
  QualitySwitch,
  readOriginalQuality,
  storeOriginalQuality,
} from "./add-tiles";

import type {
  AddSheetProps,
  StartTimelineEntry,
  StartWithTimeline,
} from "./add-tiles";
import type { Root } from "react-dom/client";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

let container: HTMLDivElement;
let root: Root;

const sheet = () =>
  document.querySelector<HTMLDialogElement>('dialog[data-phone-sheet="add"]');
const choice = (name: "photos" | "camera" | "cancel") =>
  document.querySelector<HTMLButtonElement>(`[data-add-option="${name}"]`);

/** A pointer that is (or is not) coarse: 拍照 is drawn only on phones. */
const coarsePointer = () =>
  vi.stubGlobal(
    "matchMedia",
    vi.fn(() => ({
      matches: true,
      addEventListener: () => undefined,
      removeEventListener: () => undefined,
    })) as unknown as typeof window.matchMedia,
  );

const renderSheet = async (overrides: Partial<AddSheetProps> = {}) => {
  const props: AddSheetProps = {
    count: 3,
    maxItems: 50,
    original: false,
    onOriginalChange: vi.fn(),
    onPhotos: vi.fn(),
    onCamera: vi.fn(),
    onClose: vi.fn(),
    ...overrides,
  };
  await act(async () => root.render(<AddSheet {...props} />));
  return props;
};

beforeEach(() => {
  container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
  Object.defineProperty(HTMLDialogElement.prototype, "showModal", {
    configurable: true,
    value(this: HTMLDialogElement) {
      this.setAttribute("open", "");
    },
  });
  Object.defineProperty(HTMLDialogElement.prototype, "close", {
    configurable: true,
    value(this: HTMLDialogElement) {
      this.removeAttribute("open");
    },
  });
  window.localStorage.clear();
});

afterEach(async () => {
  await act(async () => root.unmount());
  container.remove();
  document.body.replaceChildren();
  window.localStorage.clear();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("AddSheet (编辑's +)", () => {
  it("offers 原图画质, 选择照片 (focused first) and 取消 under the count", async () => {
    const props = await renderSheet();
    const dialog = sheet()!;
    expect(dialog.open).toBe(true);
    expect(dialog.querySelector("h2")!.textContent).toBe("添加照片");
    expect(dialog.querySelector("small")!.textContent).toBe(
      "已选 3 项 · 最多 50 项",
    );
    expect(
      dialog.querySelector('[data-editor-switch="original"] [role="switch"]'),
    ).not.toBe(null);
    expect(
      [...dialog.querySelectorAll("[data-add-option]")].map((entry) =>
        entry.getAttribute("data-add-option"),
      ),
    ).toEqual(["photos", "cancel"]);
    expect(choice("photos")!.textContent).toBe("选择照片");
    expect(document.activeElement).toBe(choice("photos"));

    await act(async () => choice("cancel")!.click());
    expect(props.onClose).toHaveBeenCalledOnce();
    expect(props.onPhotos).not.toHaveBeenCalled();
  });

  it("changes 原图画质 through the screen, one change per tap", async () => {
    const props = await renderSheet();
    await act(async () =>
      document
        .querySelector<HTMLButtonElement>(
          'dialog [data-editor-switch="original"] [role="switch"]',
        )!
        .click(),
    );
    expect(props.onOriginalChange).toHaveBeenCalledExactlyOnceWith(true);
    // The sheet stays: the pick comes next.
    expect(props.onClose).not.toHaveBeenCalled();
    await renderSheet({
      original: true,
      onOriginalChange: props.onOriginalChange,
    });
    expect(
      document
        .querySelector('dialog [role="switch"]')!
        .getAttribute("aria-checked"),
    ).toBe("true");
  });

  it("closes its dialog before 选择照片 opens the album, then lets the screen drop it", async () => {
    const order: string[] = [];
    const props = await renderSheet({
      onPhotos: vi.fn(() =>
        order.push(
          // The strip's input outside the sheet is not inert at this point.
          `photos:${document.querySelector("dialog[open]") === null}`,
        ),
      ),
      onClose: vi.fn(() => order.push("close")),
    });
    await act(async () => choice("photos")!.click());
    expect(order).toEqual(["photos:true", "close"]);
    expect(props.onCamera).not.toHaveBeenCalled();
  });

  it("offers 拍照 on a phone, opened the same way", async () => {
    coarsePointer();
    const order: string[] = [];
    await renderSheet({
      onCamera: vi.fn(() =>
        order.push(`camera:${document.querySelector("dialog[open]") === null}`),
      ),
      onClose: vi.fn(() => order.push("close")),
    });
    expect(
      [...sheet()!.querySelectorAll("[data-add-option]")].map((entry) =>
        entry.getAttribute("data-add-option"),
      ),
    ).toEqual(["photos", "camera", "cancel"]);
    await act(async () => choice("camera")!.click());
    expect(order).toEqual(["camera:true", "close"]);
  });

  it("lets the picks wait when nothing can be added", async () => {
    coarsePointer();
    await renderSheet({ disabled: true });
    expect(choice("photos")!.disabled).toBe(true);
    expect(choice("camera")!.disabled).toBe(true);
    expect(choice("cancel")!.disabled).toBe(false);
  });
});

describe("the start screen's 时间轴 tile (#390 r2 D2)", () => {
  const start: StartWithTimeline = { timeline: { entryId: null } };
  const tile = () =>
    container.querySelector<HTMLButtonElement>(
      '[data-start-option="timeline"]',
    )!;
  /** What the tile's description says of the entry (`aria-describedby`). */
  const entryLine = () =>
    container.querySelector<HTMLElement>("[data-start-timeline-entry]");
  /** What a sighted author sees of it: the caption line at the tile's foot. */
  const caption = () =>
    container.querySelector<HTMLElement>('[class*="pickEntry"]');
  const said = (element: Element, attribute: string) =>
    element
      .getAttribute(attribute)!
      .split(" ")
      .map((id) => document.getElementById(id)!.textContent);
  const renderTile = async (
    entry: StartTimelineEntry | null,
    onOpen = vi.fn(),
    reading = false,
  ) => {
    await act(async () =>
      root.render(
        <EmptySelection
          disabled={false}
          onFiles={vi.fn()}
          onSkip={vi.fn()}
          reading={reading}
          start={start}
          timeline={{ entry, onOpen }}
        />,
      ),
    );
    return onOpen;
  };

  it("is plain 时间轴 with no entry: no chosen look, no line, its hint as description", async () => {
    const onOpen = await renderTile(null);
    expect(tile().textContent).toBe("时间轴");
    expect(tile().hasAttribute("data-start-chosen")).toBe(false);
    // The tile's own caption line stays empty and reserved (`::after`).
    expect(tile().hasAttribute("data-start-entry")).toBe(false);
    expect(entryLine()).toBe(null);
    expect(caption()).toBe(null);
    expect(said(tile(), "aria-labelledby")).toEqual(["时间轴"]);
    expect(said(tile(), "aria-describedby")).toEqual([
      "选择这件作品的词条，发布后会出现在这个词条下",
    ]);
    expect(tile().getAttribute("aria-haspopup")).toBe("dialog");
    await act(async () => tile().click());
    expect(onOpen).toHaveBeenCalledOnce();
  });

  it("turns chosen with the entry's title on the tile's caption line, the column around the row unchanged", async () => {
    await renderTile(null);
    const picker = container.querySelector("[data-media-picker]")!;
    const before = [...picker.children];
    const button = tile();
    await renderTile({ caption: "北魏虚构永平碑", unavailable: false });
    // The same tile; the line is inside it, nothing new beside the row.
    expect(tile()).toBe(button);
    const line = caption()!;
    expect(button.contains(line)).toBe(true);
    const after = [...picker.children];
    expect(after).toHaveLength(before.length);
    after.forEach((child, index) => expect(child).toBe(before[index]));
    expect(button.hasAttribute("data-start-chosen")).toBe(true);
    // The line takes the reserved caption line's place.
    expect(button.hasAttribute("data-start-entry")).toBe(true);
    expect(line.hasAttribute("data-entry-unavailable")).toBe(false);
    // Drawn: the title alone, the last thing in the tile's flow; said:
    // 关联词条 · and the title, hidden inside the tile.
    expect(line.textContent).toBe("北魏虚构永平碑");
    expect(line.getAttribute("aria-hidden")).toBe("true");
    expect(line.previousElementSibling!.textContent).toBe("时间轴");
    const description = entryLine()!;
    expect(button.contains(description)).toBe(true);
    expect(description.className).toMatch(/visuallyHidden/u);
    expect(description.textContent).toBe("关联词条 · 北魏虚构永平碑");
    // Still named 时间轴, a dialog popup; the description names the entry.
    expect(said(button, "aria-labelledby")).toEqual(["时间轴"]);
    expect(said(button, "aria-describedby")).toEqual([
      "选择这件作品的词条，发布后会出现在这个词条下",
      "关联词条 · 北魏虚构永平碑",
    ]);
    expect(button.getAttribute("aria-haspopup")).toBe("dialog");
  });

  it("draws 词条已不可用 for an entry that can no longer be chosen, without the chosen look, and says the remedy", async () => {
    await renderTile({ unavailable: true });
    const line = caption()!;
    expect(tile().hasAttribute("data-start-chosen")).toBe(false);
    expect(tile().hasAttribute("data-start-entry")).toBe(true);
    expect(line.hasAttribute("data-entry-unavailable")).toBe(true);
    expect(line.textContent).toBe("词条已不可用");
    expect(entryLine()!.textContent).toBe("关联词条 · 已不可用，请重新选择");
    expect(said(tile(), "aria-describedby")).toEqual([
      "选择这件作品的词条，发布后会出现在这个词条下",
      "关联词条 · 已不可用，请重新选择",
    ]);
  });

  it("waits while photos are read, chosen or not", async () => {
    const onOpen = await renderTile(
      { caption: "北魏虚构永平碑", unavailable: false },
      vi.fn(),
      true,
    );
    expect(tile().getAttribute("aria-disabled")).toBe("true");
    expect(tile().disabled).toBe(false);
    await act(async () => tile().click());
    expect(onOpen).not.toHaveBeenCalled();
  });

  it("gives the photo tiles no entry line: their caption line stays reserved and empty", async () => {
    coarsePointer();
    await renderTile({ caption: "北魏虚构永平碑", unavailable: false });
    for (const name of ["photos", "camera"]) {
      const other = container.querySelector(`[data-start-option="${name}"]`)!;
      expect(other.hasAttribute("data-start-entry")).toBe(false);
      expect(other.querySelector('[class*="pickEntry"]')).toBe(null);
    }
  });
});

describe("the add inputs", () => {
  it("are hidden file inputs: several photos, or one from the rear camera", async () => {
    const pick = createRef<HTMLInputElement>();
    const capture = createRef<HTMLInputElement>();
    const onFiles = vi.fn();
    await act(async () =>
      root.render(
        <>
          <PickInput disabled={false} inputRef={pick} onFiles={onFiles} />
          <CaptureInput disabled inputRef={capture} onFiles={onFiles} />
        </>,
      ),
    );
    expect(pick.current!.hidden).toBe(true);
    expect(pick.current!.multiple).toBe(true);
    expect(pick.current!.hasAttribute("capture")).toBe(false);
    expect(pick.current!.accept).toContain("image/heic");
    expect(capture.current!.getAttribute("capture")).toBe("environment");
    expect(capture.current!.multiple).toBe(false);
    expect(capture.current!.disabled).toBe(true);

    const file = new File(["x"], "a.jpg", { type: "image/jpeg" });
    Object.defineProperty(pick.current!, "files", {
      configurable: true,
      value: [file],
    });
    await act(async () =>
      pick.current!.dispatchEvent(new Event("change", { bubbles: true })),
    );
    expect(onFiles).toHaveBeenCalledExactlyOnceWith([file]);
  });

  it("hand a pick on whole and in order, and nothing when it comes back empty or is cancelled", async () => {
    const pick = createRef<HTMLInputElement>();
    const onFiles = vi.fn<(files: File[]) => void>();
    await act(async () =>
      root.render(
        <PickInput disabled={false} inputRef={pick} onFiles={onFiles} />,
      ),
    );
    const choose = async (files: File[]) => {
      Object.defineProperty(pick.current!, "files", {
        configurable: true,
        value: files,
      });
      await act(async () =>
        pick.current!.dispatchEvent(new Event("change", { bubbles: true })),
      );
    };
    const files = ["a", "b", "c"].map(
      (name) => new File([name], `${name}.jpg`, { type: "image/jpeg" }),
    );
    await choose(files);
    expect(onFiles).toHaveBeenCalledOnce();
    // The same File objects, in the picker's order.
    expect(
      onFiles.mock.calls[0]![0].map((file) => files.indexOf(file)),
    ).toEqual([0, 1, 2]);

    // A cancelled pick must never count as a pick.
    await choose([]);
    await act(async () =>
      pick.current!.dispatchEvent(new Event("cancel", { bubbles: true })),
    );
    expect(onFiles).toHaveBeenCalledOnce();
  });
});

describe("原图画质", () => {
  it("toggles from anywhere on its block and says its effect", async () => {
    const onToggle = vi.fn();
    await act(async () =>
      root.render(<QualitySwitch onToggle={onToggle} original={false} />),
    );
    const control =
      container.querySelector<HTMLButtonElement>('[role="switch"]')!;
    expect(control.getAttribute("aria-checked")).toBe("false");
    expect(
      document.getElementById(control.getAttribute("aria-describedby")!)!
        .textContent,
    ).toBe("下一批选择的图片先优化为标准画质再上传");
    await act(async () => control.click());
    expect(onToggle).toHaveBeenCalledExactlyOnceWith(true);
    await act(async () =>
      document
        .getElementById(control.getAttribute("aria-labelledby")!)!
        .click(),
    );
    expect(onToggle).toHaveBeenCalledTimes(2);
  });

  it("is remembered for the device, and survives blocked storage", () => {
    expect(readOriginalQuality()).toBe(null);
    storeOriginalQuality(true);
    expect(window.localStorage.getItem(ORIGINAL_QUALITY_STORAGE_KEY)).toBe(
      "original",
    );
    expect(readOriginalQuality()).toBe(true);
    storeOriginalQuality(false);
    expect(readOriginalQuality()).toBe(false);
    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("blocked");
    });
    expect(() => storeOriginalQuality(true)).not.toThrow();
    expect(readOriginalQuality()).toBe(null);
  });
});
