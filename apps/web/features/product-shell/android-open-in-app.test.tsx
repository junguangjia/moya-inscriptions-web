import { renderToStaticMarkup } from "react-dom/server";
import { describe, expect, it } from "vitest";
import {
  AndroidOpenInApp,
  AndroidOpenInAppProvider,
} from "./android-open-in-app";
import { androidOpenInAppUrl } from "./android-open-in-app-url";
import { contentShareUrl } from "../authors/content-share-url";

const host = "archive.example";
const origin = `https://${host}`;

const fallback = (intent: string): URL => {
  const value = intent.match(/;S\.browser_fallback_url=([^;]+);end$/u)?.[1];
  if (!value) throw new Error("Expected an encoded HTTPS browser fallback");
  return new URL(decodeURIComponent(value));
};

describe("Android manual launch", () => {
  it("opens the selected Home feed without relying on domain verification", () => {
    const href = androidOpenInAppUrl(host, { feed: "timeline" });
    expect(href).toMatch(
      /^intent:\/\/archive\.example\/\?feed=timeline#Intent;scheme=https;package=com\.artvenn\.app;/u,
    );
    expect(fallback(href).href).toBe(`${origin}/?feed=timeline`);
  });

  it("uses the publication share shape for both a Catalog record and a Work", () => {
    const targets = [
      { type: "catalog", id: "虚构;catalog#Intent" },
      { type: "work", id: `work-${"a".repeat(32)}` },
    ] as const;
    for (const target of targets) {
      const href = androidOpenInAppUrl(host, { target });
      expect(href.split("#Intent;")).toHaveLength(2);
      expect(href).toContain(
        `/${contentShareUrl(target, origin).search}#Intent;`,
      );
      expect(fallback(href).href).toBe(contentShareUrl(target, origin).href);
    }
  });

  it("uses the public reader routes for articles, collections, threads, and authors", () => {
    for (const type of ["article", "collection", "thread"]) {
      const topic = `${type}-${"b".repeat(32)}`;
      const href = androidOpenInAppUrl(host, { topicId: topic });
      expect(href).toContain(`/?topic=${topic}#Intent;`);
      expect(fallback(href).href).toBe(`${origin}/?topic=${topic}`);
    }
    const authorId = `user-${"c".repeat(32)}`;
    const href = androidOpenInAppUrl(host, { authorId });
    expect(href).toContain(`/?authorId=${authorId}#Intent;`);
    expect(fallback(href).href).toBe(`${origin}/?authorId=${authorId}`);
  });

  it("does not render a launch action without the server-side configuration", () => {
    expect(renderToStaticMarkup(<AndroidOpenInApp feed="discover" />)).toBe("");
    expect(
      renderToStaticMarkup(
        <AndroidOpenInAppProvider host={host}>
          <AndroidOpenInApp feed="discover" />
        </AndroidOpenInAppProvider>,
      ),
    ).toContain("在 ArtVenn 中打开");
  });
});
