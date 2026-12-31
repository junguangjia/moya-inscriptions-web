// @vitest-environment jsdom
import { act, createRef } from "react";
import { createRoot } from "react-dom/client";
import type { ReactNode } from "react";
import type { Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/*
 * unified-media-pipeline-v1 (CW13): Article reader figures offer their inline
 * candidates. News figures letterbox (contain), so they reserve the anchor's
 * size without a placeholder colour; academic legacy figures keep their 4:3
 * box and gain only the candidates.
 */
const { fixture, readers } = vi.hoisted(() => ({
  fixture: {
    article: null as object | null,
    collection: null as object | null,
  },
  // The props each ArticleReader render receives (pc-browse-only-v1).
  readers: [] as Record<string, unknown>[],
}));
vi.mock("../product-shell/product-shell", () => ({
  useProductShell: () => ({ openCatalog: vi.fn() }),
}));
vi.mock("../discussion-preview/article-reader", () => ({
  ArticleReader: (props: {
    comments?: ReactNode;
    renderContent: (context: {
      active: boolean;
      scrollElement: null;
      overlayTarget: null;
    }) => ReactNode;
  }) => {
    readers.push(props);
    return (
      <>
        {props.renderContent({
          active: false,
          scrollElement: null,
          overlayTarget: null,
        })}
        {props.comments}
      </>
    );
  },
}));
vi.mock("./use-editorial-content", () => ({
  isArticleId: (id: string) => !id.startsWith("collection-"),
  listedArticlePresentation: () => null,
  useArticles: vi.fn(),
  useArticle: () => ({
    state: { state: "populated", item: fixture.article },
    retry: vi.fn(),
  }),
  useCollection: () => ({
    state: { state: "populated", item: fixture.collection },
    retry: vi.fn(),
  }),
}));
import {
  EditorialDetail,
  LiveArticleReader,
  academicViewFromArticle,
} from "./editorial-detail";
import { MEDIA_SIZES } from "../media/responsive-media";

import type { ArticleDetail } from "@moya/contracts";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const origin = "https://media.example.invalid/article";
const webp = "image/webp" as const;
const image = (name: string) => ({
  id: `media-${name}`,
  kind: "image" as const,
  alt: `${name}图`,
  src: `${origin}/${name}-1600.webp`,
  width: 1600,
  height: 1200,
  placeholderColor: "#47413a",
  renditions: [
    {
      src: `${origin}/${name}-480.webp`,
      width: 480,
      height: 360,
      contentType: webp,
    },
    {
      src: `${origin}/${name}-1600.webp`,
      width: 1600,
      height: 1200,
      contentType: webp,
    },
    {
      src: `${origin}/${name}-3200.webp`,
      width: 3200,
      height: 2400,
      contentType: webp,
    },
  ],
});
const article = (presentation: "news" | "academic") =>
  ({
    id: `article-${"5".repeat(32)}`,
    presentation,
    title: "合成文章",
    subtitle: null,
    summary: null,
    section: null,
    issue: null,
    byline: "合成作者",
    cover: image("cover"),
    firstPublishedAt: "2026-09-30T00:00:00Z",
    publishedAt: "2026-09-30T00:00:00Z",
    updatedAt: "2026-09-30T00:00:00Z",
    intro: null,
    sections: [
      {
        heading: "第一节",
        paragraphs: ["正文"],
        image: image("section"),
        imageCaption: null,
      },
    ],
    citations: [],
  }) as unknown as ArticleDetail;

let root: Root | null = null;
afterEach(async () => {
  await act(async () => root?.unmount());
  root = null;
  readers.length = 0;
  document.body.replaceChildren();
});

describe("News Article figures", () => {
  it("offer inline candidates and reserve the anchor's size without a colour", async () => {
    fixture.article = article("news");
    const node = document.createElement("div");
    document.body.append(node);
    root = createRoot(node);
    await act(async () => root!.render(<LiveArticleReader id="article" />));
    const figures = [...node.querySelectorAll("figure img")];
    expect(figures).toHaveLength(2);
    for (const [index, name] of ["cover", "section"].entries()) {
      const figure = figures[index]!;
      expect(figure.getAttribute("src")).toBe(`${origin}/${name}-1600.webp`);
      expect(figure.getAttribute("srcset")).toBe(
        `${origin}/${name}-480.webp 480w, ${origin}/${name}-1600.webp 1600w`,
      );
      expect(figure.getAttribute("sizes")).toBe(
        MEDIA_SIZES.newsFigure(image(name)),
      );
      expect(figure.getAttribute("width")).toBe("1600");
      expect(figure.getAttribute("height")).toBe("1200");
      expect((figure as HTMLElement).style.backgroundColor).toBe("");
    }
  });
});

describe("Academic legacy figures", () => {
  it("carry inline candidates and the figure sizes", () => {
    const [chapter] = academicViewFromArticle(article("academic")).chapters;
    expect(chapter?.figures).toEqual([
      {
        afterParagraph: 0,
        src: `${origin}/section-1600.webp`,
        srcSet: `${origin}/section-480.webp 480w, ${origin}/section-1600.webp 1600w`,
        sizes: MEDIA_SIZES.academicFigure(image("section")),
        alt: "section图",
        caption: "section图",
      },
    ]);
  });
});

/*
 * pc-browse-only-v1: browse-only Articles ask the reader for no comments at
 * all. They never build the live discussion or the pending note, and never
 * pass an empty comment slot (that would select the preview's comments).
 */
describe("Browse-only Articles", () => {
  const renderComments = vi.fn((articleId: string) => (
    <p data-live-discussion={articleId}>评论区</p>
  ));
  const mount = async (element: ReactNode) => {
    const node = document.createElement("div");
    document.body.append(node);
    root = createRoot(node);
    await act(async () => root!.render(element));
    return node;
  };
  const hidden = (node: HTMLElement) => {
    const props = readers.at(-1)!;
    expect(props.commentsHidden).toBe(true);
    expect("comments" in props).toBe(false);
    expect(renderComments).not.toHaveBeenCalled();
    expect(node.querySelector("[data-live-discussion]")).toBeNull();
    expect(node.querySelector("[data-editorial-comments]")).toBeNull();
    expect(node.textContent).not.toContain("评论功能尚未接入此文章。");
  };
  beforeEach(() => {
    renderComments.mockClear();
    fixture.article = article("news");
  });

  it("keeps the live discussion or the pending note by default", async () => {
    const node = await mount(
      <LiveArticleReader id="article" renderComments={renderComments} />,
    );
    expect("commentsHidden" in readers.at(-1)!).toBe(false);
    expect(renderComments).toHaveBeenCalledWith(article("news").id);
    expect(node.querySelector("[data-live-discussion]")).not.toBeNull();
    await act(async () => root!.render(<LiveArticleReader id="article" />));
    expect(
      node.querySelector('[data-editorial-comments="pending"]')?.textContent,
    ).toBe("评论功能尚未接入此文章。");
  });

  it("passes the reader no comments, live or pending", async () => {
    hidden(
      await mount(
        <LiveArticleReader
          id="article"
          commentsHidden
          renderComments={renderComments}
        />,
      ),
    );
    await act(async () =>
      root!.render(<LiveArticleReader id="article" commentsHidden />),
    );
    hidden(document.body);
  });

  it("forwards the mode from EditorialDetail to an Article", async () => {
    const node = await mount(
      <EditorialDetail
        id="article-direct"
        backButtonRef={createRef<HTMLButtonElement>()}
        onClose={vi.fn()}
        commentsHidden
        renderComments={renderComments}
      />,
    );
    hidden(node);
  });

  it("forwards the mode to an Article opened from its Collection", async () => {
    fixture.collection = {
      id: "collection-1",
      title: "合成专题",
      issue: null,
      category: null,
      subtitle: null,
      cover: null,
      summary: null,
      memberTotal: 1,
      publishedAt: "2026-09-30T00:00:00Z",
      members: [
        {
          kind: "article",
          position: 0,
          article: { id: "article-child", title: "子文章", byline: "合成作者" },
        },
      ],
    };
    const node = await mount(
      <EditorialDetail
        id="collection-1"
        backButtonRef={createRef<HTMLButtonElement>()}
        onClose={vi.fn()}
        commentsHidden
        renderComments={renderComments}
      />,
    );
    expect(readers).toHaveLength(0);
    await act(async () =>
      node
        .querySelector<HTMLButtonElement>('[aria-label="阅读文章 子文章"]')!
        .click(),
    );
    hidden(node);
  });
});

/*
 * article-own-pictures-v1 (#553): a reader is told who made a picture and where it came
 * from, and a picture lent by a Catalog record says so.
 */
describe("Picture credits", () => {
  const own = {
    type: "picture",
    credit: "合成博物馆",
    source: "合成博物馆官网",
    sourceUrl: "https://museum.example.invalid/show",
    licence: null,
  };
  const licensed = {
    ...own,
    credit: "合成摄影",
    source: "合成图录，第 12 页",
    sourceUrl: null,
    licence: { code: "cc-by-sa", url: "https://licence.example.invalid/4.0" },
  };
  const lent = {
    type: "catalog",
    catalogId: "synthetic-catalog",
    title: "合成碑刻",
  };
  const show = async (
    presentation: "news" | "academic",
    coverCredit: object | null,
    imageCredit: object | null,
    imageCaption: string | null = null,
  ) => {
    const base = article(presentation);
    fixture.article = {
      ...base,
      coverCredit,
      sections: [{ ...base.sections[0]!, imageCaption, imageCredit }],
    };
    const node = document.createElement("div");
    document.body.append(node);
    root = createRoot(node);
    await act(async () => root!.render(<LiveArticleReader id="article" />));
    return [...node.querySelectorAll("figure")];
  };

  it("stand under the cover and under a section picture, beside its caption", async () => {
    const [cover, section] = await show("news", own, licensed, "展厅一角");
    expect(cover!.querySelector("figcaption")!.textContent).toBe(
      "图：合成博物馆 · 来源：合成博物馆官网",
    );
    const link = cover!.querySelector("a")!;
    expect(link.getAttribute("href")).toBe(own.sourceUrl);
    expect(link.getAttribute("rel")).toBe("noreferrer noopener");
    expect(section!.querySelector("figcaption")!.textContent).toBe(
      "展厅一角图：合成摄影 · 来源：合成图录，第 12 页 · CC BY-SA",
    );
    expect(section!.querySelectorAll("a")).toHaveLength(1);
  });

  it("tell a Catalog record's picture from what the Article reports on", async () => {
    const [cover] = await show("news", lent, null);
    expect(cover!.querySelector("figcaption")!.textContent).toBe(
      "图片来自本站资料：合成碑刻",
    );
  });

  it("leave a figure as it was where a Backend names no credit", async () => {
    const [cover, section] = await show("news", null, null);
    expect(cover!.querySelector("figcaption")).toBeNull();
    expect(section!.querySelector("figcaption")).toBeNull();
  });
});

/*
 * article-exhibition-v1: the facts of the visit first, then the most important works
 * large, then the others, everything open.
 */
describe("A news Article about an exhibition", () => {
  const exhibition = {
    opensOn: "2026-06-27",
    closesOn: "2999-01-03",
    venue: "合成博物馆",
    hall: "二楼",
    hours: "10:00至17:00，周三闭馆",
    admission: null,
    booking: {
      need: "none",
      note: "现场可购票",
      link: { label: "官网购票", url: "https://museum.example.invalid/visit" },
    },
  };
  const section = (
    heading: string,
    role: "highlight" | "more" | null,
    media: ReturnType<typeof image> | null,
  ) => ({
    heading,
    paragraphs: [`${heading}第一段`, `${heading}第二段`],
    image: media,
    imageCaption: null,
    imageCredit: null,
    work: role && {
      role,
      artist: "合成作者",
      date: "1641年",
      onView: role === "more" ? "2月9日至2月28日展出" : null,
    },
  });
  const show = async (change: object = {}) => {
    fixture.article = {
      ...article("news"),
      intro: "导语",
      coverCredit: null,
      exhibition,
      sections: [
        section("《甲帖》", "highlight", image("cover")),
        section("《乙帖》", "highlight", image("second")),
        section("《丙帖》", "more", null),
        section("《丁帖》", "more", image("fourth")),
        section("参观提醒", null, null),
      ],
      ...change,
    };
    const node = document.createElement("div");
    document.body.append(node);
    root = createRoot(node);
    await act(async () => root!.render(<LiveArticleReader id="article" />));
    return node;
  };
  const factsOf = (node: Element) =>
    [...node.querySelectorAll("[data-exhibition-facts] dl > div")].map(
      (row) => [
        row.querySelector("dt")!.textContent,
        row.querySelector("dd")!.textContent,
      ],
    );

  it("says what a visitor needs under the title, and links the museum's own entry", async () => {
    const node = await show();
    expect(factsOf(node)).toEqual([
      ["展期", "2026年6月27日至2999年1月3日"],
      ["地点", "合成博物馆，二楼"],
      ["开放时间", "10:00至17:00，周三闭馆"],
      ["预约", "不用预约，现场可购票"],
    ]);
    const entry = node.querySelector("[data-exhibition-facts] a")!;
    expect(entry.textContent).toBe("官网购票");
    expect(entry.getAttribute("href")).toBe(exhibition.booking.link.url);
    expect(entry.getAttribute("rel")).toBe("noreferrer noopener");
    expect(entry.getAttribute("target")).toBe("_blank");
  });

  it("offers no entry once the exhibition is over", async () => {
    const node = await show({
      exhibition: { ...exhibition, closesOn: "2026-07-01" },
    });
    expect(factsOf(node)[0]).toEqual([
      "展期",
      "2026年6月27日至7月1日（已闭幕）",
    ]);
    expect(node.querySelector("[data-exhibition-facts] a")).toBeNull();
  });

  it("shows the highlights first and large, then the others, all of it open", async () => {
    const node = await show();
    expect(
      [...node.querySelectorAll("h3, h4")].map(({ tagName, textContent }) => [
        tagName,
        textContent,
      ]),
    ).toEqual([
      ["H3", "重点藏品"],
      ["H4", "《甲帖》"],
      ["H4", "《乙帖》"],
      ["H3", "其他看点"],
      ["H4", "《丙帖》"],
      ["H4", "《丁帖》"],
      ["H3", "参观提醒"],
    ]);
    const works = [...node.querySelectorAll("[data-exhibited-work]")];
    // The picture of a highlight opens it, and is asked for at its larger size.
    expect(works[0]!.firstElementChild!.tagName).toBe("FIGURE");
    expect(works[0]!.querySelector("img")!.getAttribute("sizes")).toBe(
      MEDIA_SIZES.newsHighlight(image("cover")),
    );
    expect(works[3]!.querySelector("img")!.getAttribute("sizes")).toBe(
      MEDIA_SIZES.newsFigure(image("fourth")),
    );
    expect(works[2]!.textContent).toBe(
      "《丙帖》合成作者 · 1641年2月9日至2月28日展出《丙帖》第一段《丙帖》第二段",
    );
    expect(node.querySelector("details, [aria-expanded]")).toBeNull();
  });

  it("shows a cover above only when no work below is it", async () => {
    const first = await show();
    expect(first.querySelectorAll('img[alt="cover图"]')).toHaveLength(1);
    await act(async () => root!.unmount());
    root = null;
    const poster = await show({ cover: image("poster") });
    expect(poster.querySelectorAll('img[alt="poster图"]')).toHaveLength(1);
  });
});
