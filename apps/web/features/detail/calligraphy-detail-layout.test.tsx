// @vitest-environment jsdom
import { act, createRef } from "react";
import type { ReactNode } from "react";
import { createRoot } from "react-dom/client";
import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it, vi } from "vitest";
import { CatalogDetailScreen } from "./catalog-detail-screen";
import type { CatalogDetailPresentation } from "./catalog-detail-presentation";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const record: CatalogDetailPresentation = {
  id: "vertical-record",
  kind: "inscription",
  title: "题名“山川”12",
  aliases: ["别名"],
  summary: "简介完整显示。",
  facts: [{ label: "年代", value: "2026 年" }],
  sections: [
    { key: "description", title: "简介", text: "完整正文。\n\n".repeat(80) },
    { key: "transcription", title: "释文", text: "释文原文。" },
    { key: "historicalContext", title: "历史背景", text: "历史背景原文。" },
    { key: "scholarlyResearch", title: "学术研究", text: "学术研究原文。" },
  ],
  source: "qa",
  sourceCitations: [
    { label: "来源", url: "https://example.org/source", scopeLabel: "整体" },
  ],
  media: [
    {
      id: "portrait",
      src: "/portrait.jpg",
      alt: "完整竖图",
      width: 300,
      height: 1200,
    },
  ],
};

const render = (
  detail: CatalogDetailPresentation = record,
  calligraphy = true,
  colophon: ReactNode = <section data-test-colophon="">题跋</section>,
) =>
  renderToStaticMarkup(
    <CatalogDetailScreen
      activeMediaIndex={0}
      backButtonRef={createRef()}
      calligraphy={calligraphy}
      colophon={colophon}
      commentSection={<section data-test-normal-comments="">普通评论</section>}
      detailActions={<div data-test-actions="">操作</div>}
      onActiveMediaIndexChange={vi.fn()}
      onBack={vi.fn()}
      onOpenViewer={vi.fn()}
      orientation="portrait"
      platform="phone"
      state={{ state: "loaded", detail }}
    />,
  );

describe("calligraphy Detail composition", () => {
  it("separates the images from one complete title/content/colophon reading strip", () => {
    const markup = render();
    expect(markup).toContain('data-detail-mode="calligraphy"');
    expect(markup.indexOf("data-detail-calligraphy-media")).toBeLessThan(
      markup.indexOf("data-test-actions"),
    );
    expect(markup.indexOf("data-test-actions")).toBeLessThan(
      markup.indexOf("data-detail-reading-strip"),
    );
    expect(markup.indexOf("data-detail-title")).toBeLessThan(
      markup.indexOf('data-detail-section="description"'),
    );
    expect(markup.indexOf('data-detail-section="sources"')).toBeLessThan(
      markup.indexOf("data-test-colophon"),
    );
    expect(markup).not.toContain("data-test-normal-comments");
    expect(markup).not.toContain("data-detail-content-pager");
    expect(markup).not.toContain("data-feed-stage-comments");
    expect(markup).toContain('aria-label="详情与评论"');
    expect(markup.indexOf("data-detail-calligraphy-media")).toBeLessThan(
      markup.indexOf("data-detail-reading-navigation"),
    );
    expect(markup.indexOf("data-detail-reading-navigation")).toBeLessThan(
      markup.indexOf("data-detail-reading-strip"),
    );
    const controls = [...markup.matchAll(/aria-controls="([^"]+)"/g)].map(
      (match) => match[1],
    );
    expect(controls).toHaveLength(2);
    expect(controls[0]).toBe(controls[1]);
    expect(markup).toContain(`id="${controls[0]}"`);
    expect(markup).toContain('data-fit="contain"');
    expect(markup).toContain("题名「山川」");
    expect(markup.match(/完整正文。/g)).toHaveLength(80);
    expect(markup).toContain('href="https://example.org/source"');
    for (const anchor of ["aliases", "fact-0", "source-0"])
      expect(markup).toContain(`data-detail-reading-anchor="${anchor}"`);
    for (const text of ["释文原文", "历史背景原文", "学术研究原文", "基本资料"])
      expect(markup).toContain(text);
  });

  it("keeps normal Detail's pager and ordinary discussion", () => {
    const markup = render(record, false);
    expect(markup).toContain('data-detail-mode="normal"');
    expect(markup).toContain("data-detail-content-pager");
    expect(markup).toContain("data-test-normal-comments");
    expect(markup).not.toContain("data-detail-reading-strip");
    expect(markup).not.toContain("data-test-colophon");
    expect(markup).not.toContain("data-detail-reading-navigation");
  });

  it("disables the comments shortcut when this reader has no discussion", () => {
    const markup = render(record, true, null);
    const button = markup.match(
      /<button[^>]*data-detail-reading-target="comments"[^>]*>/,
    )?.[0];
    expect(button).toContain('disabled=""');
    expect(markup).toContain("data-detail-reading-navigation");
  });

  it("reads an untitled text-only work in the same strip without inventing an image or title", () => {
    const markup = render({
      id: "untitled-work",
      contentType: "work",
      title: "",
      aliases: [],
      facts: [],
      sections: [{ key: "description", title: "正文", text: "只有正文。" }],
      source: "qa",
      sourceCitations: [],
      media: [],
      authorId: "writer",
      authorName: "作者",
      canEdit: false,
      available: true,
    });
    expect(markup).toContain("data-detail-untitled");
    expect(markup).not.toContain("data-detail-calligraphy-media");
    expect(markup).not.toContain("暂无公开图像");
    expect(markup).not.toContain("data-detail-section-rail");
    expect(markup).toContain("data-detail-reading-strip");
    expect(markup).toContain("data-test-colophon");
  });

  it("keeps the region under media untouched and renders a 详情-only section rail without duplicating comments", () => {
    const markup = render();
    expect(markup).not.toContain("data-detail-quick-glance");
    expect(markup.indexOf("data-test-actions")).toBeLessThan(
      markup.indexOf("data-detail-reading-navigation"),
    );
    expect(markup.indexOf("data-detail-reading-navigation")).toBeLessThan(
      markup.indexOf("data-detail-section-rail"),
    );
    expect(markup.indexOf("data-detail-section-rail")).toBeLessThan(
      markup.indexOf("data-detail-reading-strip"),
    );
    const railMatch = markup.match(
      /<nav[^>]*data-detail-section-rail=""[^>]*>([\s\S]*?)<\/nav>/,
    );
    expect(railMatch).not.toBeNull();
    const railMarkup = railMatch![1]!;
    for (const key of [
      "overview",
      "facts",
      "description",
      "transcription",
      "historicalContext",
      "scholarlyResearch",
      "sources",
    ]) {
      expect(railMarkup).toContain(`data-detail-section-jump="${key}"`);
    }
    expect(railMarkup).not.toContain("题跋");
    expect(railMarkup).not.toContain("评论");
    expect(markup).not.toContain('role="progressbar"');
  });

  it("omits missing archive sections from the section rail and hides the rail when only one section exists", () => {
    const sparse: CatalogDetailPresentation = {
      id: "sparse-record",
      kind: "inscription",
      title: "孤本残碑",
      aliases: [],
      facts: [],
      sections: [],
      source: "qa",
      sourceCitations: [],
      media: [],
    };
    const markup = render(sparse);
    expect(markup).not.toContain("data-detail-section-rail");
    expect(markup).not.toContain("data-detail-facts");
    expect(markup).not.toContain("基本资料");
    expect(markup).not.toContain("资料来源");
  });

  it("hides the 详情目录 top bar when switched to comments so the space goes to the colophon area", () => {
    const host = document.createElement("div");
    document.body.append(host);
    const root = createRoot(host);
    act(() =>
      root.render(
        <CatalogDetailScreen
          activeMediaIndex={0}
          backButtonRef={createRef()}
          calligraphy
          colophon={
            <section>
              <header data-colophon-head="">题跋</header>
            </section>
          }
          detailActions={<div data-test-actions="">操作</div>}
          onActiveMediaIndexChange={vi.fn()}
          onBack={vi.fn()}
          onOpenViewer={vi.fn()}
          orientation="portrait"
          platform="phone"
          state={{ state: "loaded", detail: record }}
        />,
      ),
    );
    const strip = host.querySelector<HTMLElement>(
      "[data-detail-reading-strip]",
    )!;
    Object.defineProperty(strip, "scrollTo", {
      configurable: true,
      value: vi.fn(),
    });

    expect(
      host
        .querySelector("[data-detail-section-rail-wrap]")
        ?.hasAttribute("data-detail-rail-open"),
    ).toBe(true);
    expect(host.querySelector("[data-detail-rail-freed]")).toBeNull();

    const commentsButton = host.querySelector<HTMLButtonElement>(
      '[data-detail-reading-target="comments"]',
    )!;
    act(() => commentsButton.click());

    const collapsedWrap = host.querySelector(
      "[data-detail-section-rail-wrap]",
    )!;
    expect(collapsedWrap.hasAttribute("data-detail-rail-open")).toBe(false);
    expect(collapsedWrap.getAttribute("aria-hidden")).toBe("true");
    expect(
      host
        .querySelector<HTMLButtonElement>("[data-detail-section-jump]")
        ?.getAttribute("tabindex"),
    ).toBe("-1");
    expect(host.querySelector("[data-detail-rail-freed]")).not.toBeNull();

    const infoButton = host.querySelector<HTMLButtonElement>(
      '[data-detail-reading-target="information"]',
    )!;
    act(() => infoButton.click());

    expect(collapsedWrap.hasAttribute("data-detail-rail-open")).toBe(true);
    expect(collapsedWrap.getAttribute("aria-hidden")).toBe("false");
    expect(
      host
        .querySelector<HTMLButtonElement>("[data-detail-section-jump]")
        ?.getAttribute("tabindex"),
    ).toBe("0");
    expect(host.querySelector("[data-detail-rail-freed]")).toBeNull();

    act(() => root.unmount());
    host.remove();
  });
});
