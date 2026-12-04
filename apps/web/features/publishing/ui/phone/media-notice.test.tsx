// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { UploadsPausedNotice } from "./media-notice";

import type { Root } from "react-dom/client";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

let container: HTMLDivElement;
let root: Root;

beforeEach(() => {
  container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
});

afterEach(() => {
  act(() => root.unmount());
  container.remove();
});

const render = (reason: "account" | "offline" | null, onContinue = vi.fn()) => {
  act(() => {
    root.render(
      <UploadsPausedNotice onContinue={onContinue} reason={reason} />,
    );
  });
  return onContinue;
};

describe("UploadsPausedNotice (#461)", () => {
  it("shows nothing while uploads are not paused", () => {
    render(null);
    expect(container.querySelector("[data-media-paused]")).toBe(null);
  });

  it("explains a connection or restore pause and continues on 继续上传", () => {
    const onContinue = render("offline");
    const notice = container.querySelector("[data-media-paused]")!;
    expect(notice.querySelector("p")!.textContent).toBe(
      "上传已暂停，确认网络正常后可继续",
    );
    const button = notice.querySelector("button")!;
    expect(button.textContent).toBe("继续上传");
    act(() => button.click());
    expect(onContinue).toHaveBeenCalledOnce();
  });

  it("names an account change", () => {
    render("account");
    expect(container.querySelector("[data-media-paused] p")!.textContent).toBe(
      "账户状态已变化，上传已暂停",
    );
  });
});
