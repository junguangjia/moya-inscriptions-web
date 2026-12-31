import {
  createBackendApplication,
  createBackendServer,
  createDevelopmentCatalogFixtureQueryPort,
  startServer,
  stopServer,
} from "@moya/backend-runtime";
import {
  apiErrorSchema,
  articleCollectionDetailSchema,
  articleCollectionPageSchema,
  articleDetailSchema,
  articleDetailWithCreditsSchema,
  articleDetailWithExhibitionSchema,
  articlePageSchema,
  articlePageWithExhibitionsSchema,
} from "@moya/contracts/schemas";
import { MappedStorageUrlResolver } from "@moya/image";
import { afterEach, describe, expect, it, vi } from "vitest";

import { InMemoryCommunityIdentityPort } from "./community-identity-fixture.js";

import type {
  ArticleCollectionDetailRecord,
  ArticleDetailRecord,
  AuthorCommunityPort,
  EditorialContentReadPort,
  StorageUrlResolver,
} from "@moya/api";
import type { NodeEnvironment } from "@moya/backend-runtime";
import type { ArticleId, MediaId } from "@moya/contracts";
import type { Server } from "node:http";

const servers = new Set<Server>();
const articleId = `article-${"a".repeat(32)}` as ArticleId;
const collectionId = `collection-${"b".repeat(32)}`;
const mediaId = "media-synthetic-cover" as MediaId;
const cover = {
  id: mediaId,
  objectKey: `display/v1/media_${"a".repeat(32)}/${"b".repeat(64)}.webp`,
  alt: "封面",
  width: 1200,
  height: 800,
};
const article: ArticleDetailRecord = {
  id: articleId,
  presentation: "academic",
  title: "石与纸之间",
  subtitle: "碑刻图像的观看与传递",
  summary: "摘要",
  section: "金石学",
  issue: "专题一",
  byline: "由艺编辑室",
  cover,
  firstPublishedAt: "2026-09-20T10:00:00.000Z",
  publishedAt: "2026-09-21T10:00:00.000Z",
  updatedAt: "2026-09-21T10:00:00.000Z",
  intro: "导语",
  sections: [
    {
      heading: "问题的起点",
      body: "第一段。\n\n第二段。\n \n第三段。",
      image: cover,
      imageCaption: "图 1",
    },
  ],
  citations: [{ text: "由艺编辑室：《石与纸之间》", url: null }],
};
const collection: ArticleCollectionDetailRecord = {
  id: collectionId as ArticleCollectionDetailRecord["id"],
  title: "重返碑刻现场",
  subtitle: null,
  summary: "简介",
  category: "田野方法",
  issue: "专题三",
  cover: null,
  memberTotal: 1,
  firstPublishedAt: "2026-09-20T10:00:00.000Z",
  publishedAt: "2026-09-21T10:00:00.000Z",
  updatedAt: "2026-09-21T10:00:00.000Z",
  members: [{ kind: "article", position: 0, article }],
};

class FixtureEditorialPort implements EditorialContentReadPort {
  readonly calls: string[] = [];
  constructor(private readonly record: ArticleDetailRecord = article) {}
  async listArticles(query: { page: number; pageSize: number }) {
    this.calls.push(`list:${query.page}:${query.pageSize}`);
    return {
      items: [this.record],
      total: 1,
      page: query.page,
      pageSize: query.pageSize,
    };
  }
  async findArticle(id: ArticleId) {
    return id === articleId ? this.record : null;
  }
  async isArticlePublished(id: string) {
    return id === articleId;
  }
  async listCollections(query: { page: number; pageSize: number }) {
    return {
      items: [collection],
      total: 1,
      page: query.page,
      pageSize: query.pageSize,
    };
  }
  async findCollection(id: string) {
    return id === collectionId ? collection : null;
  }
}

const start = async (
  nodeEnv: NodeEnvironment,
  port?: EditorialContentReadPort,
  storageUrlResolver: StorageUrlResolver = new MappedStorageUrlResolver(
    new Map([[cover.objectKey, "http://media.invalid/cover.jpg"]]),
  ),
) => {
  const server = createBackendServer(
    createBackendApplication({
      nodeEnv,
      catalogQueryPort: createDevelopmentCatalogFixtureQueryPort(),
      communityIdentityPort: new InMemoryCommunityIdentityPort(),
      // The editorial reads never touch the author port; the branch only needs it composed.
      authorCommunityPort: {} as unknown as AuthorCommunityPort,
      storageUrlResolver,
      ...(port ? { editorialContentPort: port } : {}),
    }),
  );
  servers.add(server);
  const address = await startServer(server, { host: "127.0.0.1", port: 0 });
  return `http://${address.address}:${address.port}/v1/community/editorial`;
};

afterEach(async () => {
  await Promise.all(
    [...servers].map(async (server) => {
      await stopServer(server);
      servers.delete(server);
    }),
  );
});

describe("published editorial content HTTP reads (content-community-completion-v1)", () => {
  it.each(["development", "production"] as const)(
    "lists and reads Articles with resolved media and split paragraphs in %s",
    async (nodeEnv) => {
      const base = await start(nodeEnv, new FixtureEditorialPort());
      const list = await fetch(
        `${base}/articles?pageSize=5&presentation=academic`,
      );
      expect(list.status).toBe(200);
      expect(list.headers.get("cache-control")).toBe("private, no-store");
      const page = articlePageSchema.parse(await list.json());
      expect(page.items[0]?.cover?.src).toBe("http://media.invalid/cover.jpg");
      expect(page.totalPages).toBe(1);
      const detail = await fetch(`${base}/articles/${articleId}`);
      expect(detail.status).toBe(200);
      const body = articleDetailSchema.parse(await detail.json());
      expect(body.sections[0]?.paragraphs).toEqual([
        "第一段。",
        "第二段。",
        "第三段。",
      ]);
      expect(body.sections[0]?.image?.src).toBe(
        "http://media.invalid/cover.jpg",
      );
      expect(JSON.stringify(body)).not.toContain("objectKey");
    },
  );

  it.each(["development", "production"] as const)(
    "omits unpublished editorial originals while preserving Article text in %s",
    async (nodeEnv) => {
      const image = {
        ...cover,
        objectKey: `editorial/${"a".repeat(64)}/${"b".repeat(64)}-${"c".repeat(64)}.webp`,
      };
      const record = {
        ...article,
        cover: image,
        sections: article.sections.map((section) => ({ ...section, image })),
      };
      const originalUrl =
        "http://media.invalid/original-must-stay-private.webp";
      const resolveMany = vi.fn(
        async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) =>
          new Map(locators.map(({ mediaId }) => [mediaId, originalUrl])),
      );
      const base = await start(nodeEnv, new FixtureEditorialPort(record), {
        resolveMany,
      });
      const list = await fetch(`${base}/articles`);
      expect(list.status).toBe(200);
      const page = articlePageSchema.parse(await list.json());
      const detail = await fetch(`${base}/articles/${articleId}`);
      expect(detail.status).toBe(200);
      const body = articleDetailSchema.parse(await detail.json());
      expect(page.items[0]?.cover).toBeNull();
      expect(body.cover).toBeNull();
      expect(body.sections[0]?.image).toBeNull();
      expect(body.title).toBe(article.title);
      expect(body.sections[0]?.paragraphs).toEqual([
        "第一段。",
        "第二段。",
        "第三段。",
      ]);
      for (const [locators] of resolveMany.mock.calls)
        expect(locators).toEqual([]);
      expect(resolveMany).toHaveBeenCalledTimes(2);
      expect(JSON.stringify([page, body])).not.toContain(originalUrl);
      expect(JSON.stringify([page, body])).not.toContain("objectKey");
    },
  );

  it.each(["development", "production"] as const)(
    "delivers editorial Article images only from the complete published family in %s",
    async (nodeEnv) => {
      const image = {
        ...cover,
        objectKey: `editorial/${"a".repeat(64)}/${"b".repeat(64)}-${"c".repeat(64)}.webp`,
      };
      const record = {
        ...article,
        cover: image,
        sections: article.sections.map((section) => ({ ...section, image })),
      };
      const family = [
        {
          key: "synthetic-card",
          level: "card" as const,
          width: 300,
          height: 200,
          contentType: "image/webp" as const,
        },
        {
          key: "synthetic-display",
          level: "display" as const,
          width: 1200,
          height: 800,
          contentType: "image/webp" as const,
        },
      ];
      const urls = new Map(
        family.map((entry) => [
          entry.key,
          `http://media.invalid/v1/${"a".repeat(32)}/${"b".repeat(32)}/base/${entry.level === "card" ? "cover" : "display"}.r1.webp`,
        ]),
      );
      const resolveMany = vi.fn(
        async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) => {
          if (locators.length !== 0)
            throw new Error("Editorial originals must not be resolved");
          return new Map<MediaId, string>();
        },
      );
      const resolveKeys = vi.fn(
        async (keys: readonly string[]) =>
          new Map(keys.map((key) => [key, urls.get(key)!])),
      );
      const resolver: StorageUrlResolver = {
        resolveMany,
        resolveKeys,
        catalogFacts: async () =>
          new Map([
            [
              JSON.stringify([mediaId, image.objectKey]),
              { renditions: family },
            ],
          ]),
      };
      const base = await start(
        nodeEnv,
        new FixtureEditorialPort(record),
        resolver,
      );
      const list = await fetch(`${base}/articles`);
      expect(list.status).toBe(200);
      const page = articlePageSchema.parse(await list.json());
      const detail = await fetch(`${base}/articles/${articleId}`);
      expect(detail.status).toBe(200);
      const body = articleDetailSchema.parse(await detail.json());
      for (const delivered of [
        page.items[0]?.cover,
        body.cover,
        body.sections[0]?.image,
      ]) {
        expect(delivered?.src).toBe(urls.get("synthetic-display"));
        expect(delivered?.renditions?.map((r) => r.src)).toEqual([
          ...urls.values(),
        ]);
      }
      expect(resolveKeys).toHaveBeenCalledTimes(2);
      for (const [keys] of resolveKeys.mock.calls)
        expect(keys).toEqual(family.map((entry) => entry.key));
      for (const [locators] of resolveMany.mock.calls)
        expect(locators).toEqual([]);
      expect(resolveMany).toHaveBeenCalledTimes(2);
      expect(JSON.stringify([page, body])).not.toContain("objectKey");
    },
  );

  it.each(["development", "production"] as const)(
    "rejects unknown or malformed identities and bad queries in %s",
    async (nodeEnv) => {
      const base = await start(nodeEnv, new FixtureEditorialPort());
      const missing = await fetch(`${base}/articles/article-${"f".repeat(32)}`);
      expect(missing.status).toBe(404);
      expect(apiErrorSchema.parse(await missing.json()).error.code).toBe(
        "ITEM_NOT_FOUND",
      );
      const malformed = await fetch(`${base}/articles/12`);
      expect(malformed.status).toBe(404);
      const badQuery = await fetch(`${base}/articles?presentation=video`);
      expect(badQuery.status).toBe(400);
      expect(apiErrorSchema.parse(await badQuery.json()).error.code).toBe(
        "INVALID_QUERY",
      );
      const post = await fetch(`${base}/articles`, { method: "POST" });
      expect(post.status).toBe(405);
    },
  );

  it.each(["development", "production"] as const)(
    "lists and reads Collections with typed eligible members in %s",
    async (nodeEnv) => {
      const base = await start(nodeEnv, new FixtureEditorialPort());
      const list = articleCollectionPageSchema.parse(
        await (await fetch(`${base}/collections`)).json(),
      );
      expect(list.items[0]?.memberTotal).toBe(1);
      const detail = articleCollectionDetailSchema.parse(
        await (await fetch(`${base}/collections/${collectionId}`)).json(),
      );
      expect(detail.members[0]?.kind).toBe("article");
      if (detail.members[0]?.kind === "article")
        expect(detail.members[0].article.id).toBe(articleId);
    },
  );

  it.each(["development", "production"] as const)(
    "requires an explicitly composed editorial port in %s",
    async (nodeEnv) => {
      const withoutPort = await start(nodeEnv);
      expect((await fetch(`${withoutPort}/articles`)).status).toBe(404);
    },
  );
});

describe("picture credits (article-own-pictures-v1)", () => {
  const credit = {
    type: "picture",
    credit: "合成博物馆",
    source: "合成图录，第 12 页",
    sourceUrl: null,
    licence: null,
  } as const;
  const catalogCredit = {
    type: "catalog",
    catalogId: "synthetic-catalog" as never,
    title: "合成碑刻",
  } as const;
  const uncredited: ArticleDetailRecord = {
    ...article,
    sections: [
      article.sections[0]!,
      { heading: null, body: "无图。", image: null, imageCaption: null },
    ],
  };
  const credited: ArticleDetailRecord = {
    ...uncredited,
    coverCredit: credit,
    sections: [
      { ...uncredited.sections[0]!, imageCredit: catalogCredit },
      uncredited.sections[1]!,
    ],
  };
  const read = async (record: ArticleDetailRecord, version?: string) => {
    const base = await start("development", new FixtureEditorialPort(record));
    const response = await fetch(`${base}/articles/${articleId}`, {
      headers:
        version === undefined ? {} : { "x-yoyi-article-credits": version },
    });
    expect(response.status).toBe(200);
    expect(response.headers.get("vary")).toBe(
      "x-yoyi-article-credits, x-yoyi-article-exhibition",
    );
    return response.json();
  };

  it("are given only to a client that asks for them by name", async () => {
    const body = await read(credited, "1");
    const parsed = articleDetailWithCreditsSchema.parse(body);
    expect(parsed.coverCredit).toEqual(credit);
    expect(parsed.sections.map(({ imageCredit }) => imageCredit)).toEqual([
      catalogCredit,
      null,
    ]);
    // Released clients read this strictly: not one key more than before.
    for (const version of [undefined, "2"]) {
      const plain = await read(credited, version);
      expect(articleDetailSchema.parse(plain)).toEqual(plain);
      expect(plain).toEqual(await read(uncredited));
    }
  });

  it("stand and fall with the picture they are of, and are null where none is known", async () => {
    const none = articleDetailWithCreditsSchema.parse(await read(article, "1"));
    expect(none.coverCredit).toBeNull();
    expect(none.sections[0]!.imageCredit).toBeNull();
    const hidden = articleDetailWithCreditsSchema.parse(
      await read({ ...credited, cover: null }, "1"),
    );
    expect(hidden.cover).toBeNull();
    expect(hidden.coverCredit).toBeNull();
  });
});

describe("the exhibition an Article reports on (article-exhibition-v1)", () => {
  const exhibition = {
    opensOn: "2026-06-27",
    closesOn: "2027-01-03",
    venue: "合成博物馆",
    hall: "二楼",
    hours: "10:00至17:00，周三闭馆",
    admission: "成人30美元",
    booking: {
      need: "none",
      note: "现场可购票",
      link: { label: "官网购票", url: "https://museum.example.invalid/visit" },
    },
  } as const;
  const work = {
    role: "highlight",
    artist: "合成作者",
    date: "1641年",
    onView: "2月9日至2月28日展出",
  } as const;
  const shown: ArticleDetailRecord = {
    ...article,
    presentation: "news",
    exhibition,
    sections: [
      { ...article.sections[0]!, heading: "《合成帖》", work },
      { heading: "参观提醒", body: "提醒。", image: null, imageCaption: null },
    ],
  };
  const read = async (
    record: ArticleDetailRecord,
    headers: Record<string, string> = {},
  ) => {
    const base = await start("development", new FixtureEditorialPort(record));
    const response = await fetch(`${base}/articles/${articleId}`, { headers });
    expect(response.status).toBe(200);
    return response.json();
  };
  const asked = { "x-yoyi-article-exhibition": "1" };

  it("comes in fields of its own to a client that asks, with the credits", async () => {
    for (const headers of [
      asked,
      { ...asked, "x-yoyi-article-credits": "1" },
    ]) {
      const body = articleDetailWithExhibitionSchema.parse(
        await read(shown, headers),
      );
      expect(body.exhibition).toEqual(exhibition);
      expect(body.sections.map((section) => section.work)).toEqual([
        work,
        null,
      ]);
      expect(body.sections[0]!.paragraphs).toEqual([
        "第一段。",
        "第二段。",
        "第三段。",
      ]);
      expect(body.coverCredit).toBeNull();
    }
    const none = articleDetailWithExhibitionSchema.parse(
      await read(article, asked),
    );
    expect(none.exhibition).toBeNull();
    expect(none.sections[0]!.work).toBeNull();
  });

  it("is read in the text by every other client, in the shape it knows", async () => {
    const plain = articleDetailSchema.parse(await read(shown));
    expect(
      plain.sections.map(({ heading, paragraphs }) => [heading, paragraphs]),
    ).toEqual([
      [
        "《合成帖》",
        [
          "合成作者 · 1641年 · 2月9日至2月28日展出",
          "第一段。",
          "第二段。",
          "第三段。",
        ],
      ],
      ["参观提醒", ["提醒。"]],
      [
        "参观信息",
        [
          "展期：2026年6月27日至2027年1月3日",
          "地点：合成博物馆，二楼",
          "开放时间：10:00至17:00，周三闭馆",
          "票价：成人30美元",
          "预约：不用预约，现场可购票",
          "官网购票：https://museum.example.invalid/visit",
        ],
      ],
    ]);
    const credited = articleDetailWithCreditsSchema.parse(
      await read(shown, { "x-yoyi-article-credits": "1" }),
    );
    expect(credited.sections).toHaveLength(3);
    expect(credited.sections[2]!.imageCredit).toBeNull();
  });

  it("comes with each Article of a list to a client that asks", async () => {
    const list = async (
      record: ArticleDetailRecord,
      headers: Record<string, string> = {},
    ) => {
      const base = await start("development", new FixtureEditorialPort(record));
      const response = await fetch(`${base}/articles`, { headers });
      expect(response.status).toBe(200);
      expect(response.headers.get("vary")).toBe("x-yoyi-article-exhibition");
      return response.json();
    };
    const page = articlePageWithExhibitionsSchema.parse(
      await list(shown, asked),
    );
    expect(page.items.map((item) => item.exhibition)).toEqual([exhibition]);
    expect(
      articlePageWithExhibitionsSchema.parse(await list(article, asked))
        .items[0]!.exhibition,
    ).toBeNull();
    // Released clients read the list strictly: not one key more than before.
    const plain = await list(shown);
    expect(articlePageSchema.parse(plain)).toEqual(plain);
  });

  it("says nothing in the text of what the museum has not said", async () => {
    const body = await read({
      ...shown,
      exhibition: {
        ...exhibition,
        closesOn: null,
        hall: null,
        hours: null,
        admission: null,
        booking: { need: null, note: null, link: null },
      },
      sections: [
        {
          ...shown.sections[1]!,
          work: { role: "more", artist: null, date: null, onView: null },
        },
      ],
    });
    expect(
      articleDetailSchema
        .parse(body)
        .sections.map(({ paragraphs }) => paragraphs),
    ).toEqual([["提醒。"], ["展期：2026年6月27日起", "地点：合成博物馆"]]);
  });
});
