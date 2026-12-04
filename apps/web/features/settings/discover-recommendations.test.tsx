// @vitest-environment jsdom
import { readFileSync } from "node:fs";
import path from "node:path";
import { act } from "react";
import { createRoot } from "react-dom/client";
import type { Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { DiscoverInterestOptions } from "@moya/contracts";

const { discoverInterests } = vi.hoisted(() => ({
  discoverInterests: vi.fn(),
}));
vi.mock("../authors/author-data", () => ({
  authorClient: { discoverInterests },
}));

import { DiscoverInterestCard } from "../authors/discover-interest-card";
import {
  readDiscoverPreferences,
  setDiscoverPreferences,
} from "../product-shell/preferences";
import { DiscoverRecommendationSettings } from "./discover-recommendations";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const options: DiscoverInterestOptions["options"] = [
  { dimension: "category", value: "inscription", label: "碑刻", count: 8 },
  { dimension: "category", value: "calligraphy", label: "书帖", count: 6 },
  { dimension: "script", value: "隶书", label: "隶书", count: 5 },
  { dimension: "script", value: "行书", label: "行书", count: 5 },
  { dimension: "script", value: "楷书", label: "楷书", count: 5 },
  { dimension: "script", value: "草书", label: "草书", count: 4 },
  { dimension: "era", value: "商", label: "商", count: 3 },
  { dimension: "era", value: "秦", label: "秦", count: 3 },
  { dimension: "era", value: "西汉", label: "西汉", count: 4 },
  { dimension: "era", value: "东汉", label: "东汉", count: 6 },
  { dimension: "era", value: "两晋", label: "两晋", count: 4 },
  { dimension: "era", value: "南北朝", label: "南北朝", count: 5 },
  { dimension: "era", value: "唐", label: "唐", count: 7 },
];

let root: Root;
let container: HTMLDivElement;

const buttonByText = (text: string) =>
  [...container.querySelectorAll<HTMLButtonElement>("button")].find(
    (node) => node.textContent === text,
  )!;

beforeEach(() => {
  window.localStorage.clear();
  setDiscoverPreferences({ enabled: true, dismissed: false, interests: {} });
  discoverInterests.mockReset();
  container = document.createElement("div");
  document.body.appendChild(container);
  root = createRoot(container);
});

afterEach(async () => {
  await act(async () => root.unmount());
  container.remove();
});

describe("DiscoverInterestCard and DiscoverRecommendationSettings", () => {
  it("renders grouped pills, selection counter, privacy link, top skip and 12-item cap", async () => {
    await act(async () =>
      root.render(<DiscoverInterestCard options={options} />),
    );
    const card = container.querySelector(".discover-interest-card")!;
    expect(card.getAttribute("aria-label")).toBe("兴趣方向");
    expect(card.querySelectorAll('[role="group"]').length).toBe(3);
    const rails = card.querySelectorAll(".discover-choice-pills");
    expect(rails.length).toBe(3);
    for (const rail of rails) {
      expect(rail.hasAttribute("data-local-horizontal")).toBe(true);
      expect(rail.hasAttribute("data-settings-no-swipe")).toBe(true);
    }
    expect(
      card.querySelector(".discover-interest-privacy")?.getAttribute("href"),
    ).toBe("/policies/privacy");
    expect(card.textContent).toContain("最多可选 12 项");
    expect(buttonByText("完成").disabled).toBe(true);

    for (const option of options.slice(0, 12)) {
      await act(async () => buttonByText(option.label).click());
    }
    expect(card.textContent).toContain("已选 12 项");
    expect(buttonByText("唐").disabled).toBe(true);
    expect(buttonByText("碑刻").getAttribute("aria-pressed")).toBe("true");
    expect(buttonByText("完成").disabled).toBe(false);

    await act(async () => buttonByText("跳过").click());
    expect(readDiscoverPreferences().dismissed).toBe(true);
  });

  it("supports brand switch toggling, loading state and retry recovery in Settings", async () => {
    let resolveLoad!: (value: DiscoverInterestOptions) => void;
    discoverInterests.mockImplementationOnce(
      () =>
        new Promise<DiscoverInterestOptions>((resolve) => {
          resolveLoad = resolve;
        }),
    );

    await act(async () =>
      root.render(<DiscoverRecommendationSettings viewer="viewer-1" />),
    );
    const toggle =
      container.querySelector<HTMLButtonElement>('[role="switch"]')!;
    expect(toggle.getAttribute("aria-checked")).toBe("true");
    await act(async () => toggle.click());
    expect(readDiscoverPreferences().enabled).toBe(false);
    expect(toggle.getAttribute("aria-checked")).toBe("false");

    const label = document.getElementById(
      toggle.getAttribute("aria-labelledby")!,
    )!;
    await act(async () => label.click());
    expect(readDiscoverPreferences().enabled).toBe(true);
    expect(toggle.getAttribute("aria-checked")).toBe("true");

    const expand = buttonByText("兴趣方向");
    expect(expand.getAttribute("aria-expanded")).toBe("false");
    expect(expand.getAttribute("aria-description")).toBe("全部内容");
    await act(async () => expand.click());
    expect(expand.getAttribute("aria-expanded")).toBe("true");
    expect(container.querySelector('[role="status"]')?.textContent).toContain(
      "正在读取兴趣方向…",
    );

    await act(async () => resolveLoad({ options }));
    await act(async () => buttonByText("隶书").click());
    await act(async () => buttonByText("完成").click());
    expect(readDiscoverPreferences().interests).toEqual({ script: ["隶书"] });
    expect(buttonByText("兴趣方向").getAttribute("aria-expanded")).toBe(
      "false",
    );
    expect(buttonByText("兴趣方向").getAttribute("aria-description")).toBe(
      "已选 1 项",
    );

    discoverInterests.mockResolvedValueOnce({ options });
    await act(async () => buttonByText("兴趣方向").click());
    await act(async () => Promise.resolve());
    await act(async () => buttonByText("清空").click());
    expect(readDiscoverPreferences().interests).toEqual({});
    expect(buttonByText("兴趣方向").getAttribute("aria-description")).toBe(
      "全部内容",
    );
    await act(async () => buttonByText("兴趣方向").click());

    discoverInterests.mockRejectedValueOnce(new Error("network"));
    await act(async () =>
      root.render(<DiscoverRecommendationSettings viewer="viewer-2" />),
    );
    await act(async () => buttonByText("兴趣方向").click());
    await act(async () => Promise.resolve());
    expect(container.textContent).toContain("读取兴趣方向失败");

    let resolveRetry!: (value: DiscoverInterestOptions) => void;
    discoverInterests.mockImplementationOnce(
      () =>
        new Promise<DiscoverInterestOptions>((resolve) => {
          resolveRetry = resolve;
        }),
    );
    await act(async () => buttonByText("重试").click());
    expect(container.querySelector('[role="status"]')?.textContent).toContain(
      "正在读取兴趣方向…",
    );
    await act(async () => resolveRetry({ options }));
    expect(buttonByText("隶书")).toBeDefined();
  });

  it("opens ancestor touch-action along WebKit horizontal rail paths while locking siblings", () => {
    const settingsCss = readFileSync(
      path.resolve(import.meta.dirname, "settings-view.module.css"),
      "utf8",
    );
    const pagerCss = readFileSync(
      path.resolve(import.meta.dirname, "../shell/horizontal-pager.module.css"),
      "utf8",
    );
    const authorCss = readFileSync(
      path.resolve(import.meta.dirname, "../authors/author-styles.css"),
      "utf8",
    );

    expect(settingsCss).toMatch(
      /\.viewport:has\(\[data-settings-no-swipe\]\)[\s\S]*?touch-action:\s*pan-x pan-y pinch-zoom;/u,
    );
    expect(settingsCss).toMatch(
      /:not\(\[data-settings-no-swipe\],\s*:has\(\[data-settings-no-swipe\]\)\)[\s\S]*?touch-action:\s*pan-y pinch-zoom;/u,
    );
    expect(pagerCss).toMatch(
      /\.frame\[data-home-feed-pager\]:not\(\[data-horizontal-pager-platform="pc"\]\):has\([\s\S]*?\[data-home-feed-panel="discover"\]\s+\[data-local-horizontal\][\s\S]*?touch-action:\s*pan-x pan-y pinch-zoom;/u,
    );
    expect(pagerCss).toMatch(
      /\.panel\[data-home-feed-panel="discover"\]:has\(\[data-local-horizontal\]\)[\s\S]*?:not\(\[data-local-horizontal\],\s*:has\(\[data-local-horizontal\]\)\)[\s\S]*?touch-action:\s*pan-y pinch-zoom;/u,
    );
    expect(authorCss).toMatch(
      /\.discover-choice-pills\s*\{[\s\S]*?touch-action:\s*pan-x pan-y pinch-zoom;/u,
    );
  });
});
