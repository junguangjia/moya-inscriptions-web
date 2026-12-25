import { request as httpRequest } from "node:http";
import { brotliDecompressSync, gunzipSync } from "node:zlib";

import {
  AuthorCommunityService,
  CatalogQueryUnavailableError,
  CommunityInputError,
  CommunityNamedConflictError,
  CommunityNotFoundError,
} from "@moya/api";
import { ProductionCosStorageUrlResolver } from "@moya/backend-production/internal/production-cos";
import {
  createBackendApplication,
  createBackendServer,
  startServer,
  stopServer,
  TimelineSnapshots,
} from "@moya/backend-runtime";
import {
  PostgresCommunityDiscoveryAdapter,
  PostgresTimelineOperatorAdapter,
} from "@moya/community-postgres";
import { createTimelineEntryCommandSchema } from "@moya/contracts/internal/community-operator";
import {
  apiErrorSchema,
  timelineManifestSchema,
  timelinePartSchema,
  timelineSchema,
} from "@moya/contracts/schemas";
import { afterEach, describe, expect, it, vi } from "vitest";

import { InMemoryCommunityIdentityPort } from "./community-identity-fixture.js";

import type {
  AuthorCommunityPort,
  CatalogPublicationPort,
  CommunityDiscoveryPort,
  StorageUrlResolver,
  TimelinePostsPort,
  TimelineRecord,
} from "@moya/api";
import type { CatalogId, MediaId } from "@moya/contracts";
import type { IncomingHttpHeaders, Server } from "node:http";

// home-timeline-v1 over stand-in connections; the SQL itself runs in
// tests/integration/postgres/timeline-entries.test.ts. Rows are fictional.
type Pool = ConstructorParameters<typeof PostgresCommunityDiscoveryAdapter>[0];

const fakePool = (
  answer: (text: string, values: readonly unknown[]) => readonly unknown[],
) => {
  const statements: string[] = [];
  const release = vi.fn();
  const connect = vi.fn(async () => ({
    query: async (text: string, values: readonly unknown[] = []) => {
      statements.push(text);
      return { rows: answer(text, values) };
    },
    release,
  }));
  return { pool: { connect } as unknown as Pool, connect, statements, release };
};

const row = (id: string, catalogId: string | null = null) => ({
  entry_id: id,
  title: `虚构${id}`,
  full_title: `虚构朝虚构${id}`,
  start_year: -300,
  end_year: -200,
  precision: "period",
  date_label: "虚构纪年",
  on_axis: true,
  chapter: "战国",
  polity: "虚构国",
  disputed: false,
  group_id: null,
  group_title: null,
  province: "虚构省",
  holder: "虚构馆",
  catalog_id: catalogId,
});

const appAnswering =
  (rows: readonly unknown[]) =>
  (text: string): readonly unknown[] =>
    text.includes("community.timeline_entries") ? rows : [];

/** One eligible record beside its representative image, as the read joins them. */
const catalogRow = (id: string, media: string | null) => ({
  content_type: "catalog",
  content_id: id,
  kind: "inscription",
  title: "已发布记录",
  aliases: [],
  author_id: null,
  first_published_at: null,
  media_id: media,
  object_key: media === null ? null : `display/${media}`,
  width: media === null ? null : 1200,
  height: media === null ? null : 800,
  renditions: null,
  placeholder_color: null,
});

describe("timeline discovery adapter", () => {
  it("reads rows in contract order without opening the Catalog connection when nothing links", async () => {
    const app = fakePool(appAnswering([row("a"), row("b")]));
    const catalog = fakePool(() => []);
    const record = await new PostgresCommunityDiscoveryAdapter(app.pool, {
      catalogPool: catalog.pool,
    }).timeline();
    expect(catalog.connect).not.toHaveBeenCalled();
    expect(record.cards).toEqual([]);
    expect(record.entries.map((entry) => entry.id)).toEqual(["a", "b"]);
    expect(record.entries[0]).toEqual({
      id: "a",
      title: "虚构a",
      fullTitle: "虚构朝虚构a",
      startYear: -300,
      endYear: -200,
      precision: "period",
      dateLabel: "虚构纪年",
      onAxis: true,
      chapter: "战国",
      polity: "虚构国",
      disputed: false,
      groupId: null,
      groupTitle: null,
      province: "虚构省",
      holder: "虚构馆",
      catalogId: null,
    });
    const read = app.statements.find((text) =>
      text.includes("community.timeline_entries"),
    )!;
    // Every visible row: the read sets no maximum.
    expect(read).toMatch(
      /WHERE hidden_at IS NULL ORDER BY start_year,position,entry_id$/u,
    );
    expect(app.statements).toContain(
      "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY",
    );
    expect(app.statements).toContain("COMMIT");
    expect(app.release).toHaveBeenCalledOnce();
  });

  it("keeps a link only while its record is published, and reads one image a record", async () => {
    const app = fakePool(
      appAnswering([
        row("unlinked"),
        row("published", "catalog-published"),
        row("textual", "catalog-textual"),
        row("unpublished", "catalog-unpublished"),
      ]),
    );
    const linkedIds: unknown[] = [];
    const catalog = fakePool((text, values) => {
      if (!text.includes("FROM catalog_discovery")) return [];
      linkedIds.push(...values);
      return [
        catalogRow("catalog-published", "media-one"),
        catalogRow("catalog-textual", null),
      ];
    });
    const record = await new PostgresCommunityDiscoveryAdapter(app.pool, {
      catalogPool: catalog.pool,
    }).timeline();
    expect(linkedIds).toEqual([
      ["catalog-published", "catalog-textual", "catalog-unpublished"],
    ]);
    // One statement: no discovery source, card text or contributor is read.
    expect(
      catalog.statements.filter((text) => text.includes("SELECT")),
    ).toHaveLength(1);
    expect(catalog.statements.join("\n")).not.toMatch(
      /LIMIT 10001|catalog_entries|catalog_contributors/u,
    );
    expect(catalog.statements).toContain(
      "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY",
    );
    expect(catalog.release).toHaveBeenCalledOnce();
    expect(record.entries.map(({ id, catalogId }) => [id, catalogId])).toEqual([
      ["unlinked", null],
      ["published", "catalog-published"],
      ["textual", "catalog-textual"],
      ["unpublished", null],
    ]);
    const identity = {
      title: "已发布记录",
      aliases: [],
      kind: "inscription",
      authorId: null,
      firstPublishedAt: null,
    };
    expect(record.cards).toEqual([
      {
        ...identity,
        target: { type: "catalog", id: "catalog-published" },
        media: {
          type: "catalog",
          id: "media-one",
          objectKey: "display/media-one",
          width: 1200,
          height: 800,
        },
      },
      {
        ...identity,
        target: { type: "catalog", id: "catalog-textual" },
        media: null,
      },
    ]);
  });
});

const entry = (
  id: string,
  catalogId: string | null = null,
): TimelineRecord["entries"][number] => ({
  id,
  title: `虚构${id}`,
  fullTitle: `虚构朝虚构${id}`,
  startYear: 618,
  endYear: 618,
  precision: "year",
  dateLabel: null,
  onAxis: true,
  chapter: "唐",
  polity: null,
  disputed: false,
  groupId: null,
  groupTitle: null,
  province: null,
  holder: null,
  catalogId: catalogId as CatalogId | null,
});
const serviceFor = (record: TimelineRecord, resolver?: StorageUrlResolver) =>
  new AuthorCommunityService(
    {} as AuthorCommunityPort,
    {} as CatalogPublicationPort,
    undefined,
    { timeline: async () => record } as unknown as CommunityDiscoveryPort,
    resolver,
  );
const card = (
  id: string,
  media: TimelineRecord["cards"][number]["media"],
): TimelineRecord["cards"][number] => ({
  target: { type: "catalog", id },
  title: "已发布记录",
  aliases: [],
  kind: "inscription",
  authorId: null,
  firstPublishedAt: null,
  media,
});

describe("timeline service", () => {
  it("gives a linked row its card image as public media and leaves the rest without", async () => {
    const resolveMany = vi.fn(
      async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) =>
        new Map(
          locators.map(({ mediaId }) => [
            mediaId,
            "https://media.example.invalid/approved.webp",
          ]),
        ),
    );
    const { timeline, complete } = await serviceFor(
      {
        entries: [
          entry("plain"),
          entry("linked", "catalog-linked"),
          entry("textual", "catalog-textual"),
        ],
        cards: [
          card("catalog-linked", {
            type: "catalog",
            id: "media-one" as MediaId,
            objectKey: "display/media-one",
            width: 1200,
            height: 800,
          }),
          card("catalog-textual", null),
        ],
      },
      { resolveMany },
    ).timeline();
    expect(timelineSchema.parse(timeline)).toEqual(timeline);
    // A record without an image lost none.
    expect(complete).toBe(true);
    expect(resolveMany).toHaveBeenCalledOnce();
    expect(timeline.entries.map(({ media }) => media)).toEqual([
      null,
      {
        id: "media-one",
        kind: "image",
        src: "https://media.example.invalid/approved.webp",
        alt: "虚构朝虚构linked",
        width: 1200,
        height: 800,
      },
      null,
    ]);
    expect(timeline.entries[2]!.catalogId).toBe("catalog-textual");
  });

  it("leaves only the row whose image cannot resolve without an image", async () => {
    const resolveMany = vi.fn(
      async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) => {
        if (locators.some(({ mediaId }) => mediaId === "media-bad"))
          throw new Error("COS object key invalid");
        return new Map(
          locators.map(({ mediaId }) => [
            mediaId,
            "https://media.example.invalid/approved.webp",
          ]),
        );
      },
    );
    const image = (id: string) => ({
      type: "catalog" as const,
      id: id as MediaId,
      objectKey: `display/${id}`,
      width: 1200,
      height: 800,
    });
    const { timeline, complete } = await serviceFor(
      {
        entries: [
          entry("plain"),
          entry("good", "catalog-good"),
          entry("bad", "catalog-bad"),
        ],
        cards: [
          card("catalog-good", image("media-good")),
          card("catalog-bad", image("media-bad")),
        ],
      },
      { resolveMany },
    ).timeline();
    expect(timeline.entries.map(({ media }) => media?.id ?? null)).toEqual([
      null,
      "media-good",
      null,
    ]);
    expect(timeline.entries[2]!.catalogId).toBe("catalog-bad");
    expect(complete).toBe(false);
  });

  const linkedImage = (id: string) => ({
    type: "catalog" as const,
    id: id as MediaId,
    objectKey: `display/${id}`,
    width: 1200,
    height: 800,
  });

  it("treats several failed records with no image resolved as an outage, in a few reads", async () => {
    const resolveMany = vi.fn(
      async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) => {
        if (locators.length > 0) throw new Error("credentials expired");
        return new Map();
      },
    );
    const ids = Array.from({ length: 60 }, (_, at) => at);
    await expect(
      serviceFor(
        {
          entries: ids.map((at) => entry(`row-${at}`, `catalog-${at}`)),
          cards: ids.map((at) =>
            card(`catalog-${at}`, linkedImage(`media-${at}`)),
          ),
        },
        { resolveMany },
      ).timeline(),
    ).rejects.toThrow("credentials expired");
    expect(resolveMany.mock.calls.length).toBeLessThan(16);
  });

  it("keeps the rows when one record fails beside records with no image", async () => {
    const resolveMany = vi.fn(
      async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) => {
        if (locators.length > 0) throw new Error("COS object key invalid");
        return new Map();
      },
    );
    const { timeline, complete } = await serviceFor(
      {
        entries: [
          entry("plain"),
          entry("bad", "catalog-bad"),
          entry("textual-1", "catalog-textual-1"),
          entry("textual-2", "catalog-textual-2"),
        ],
        cards: [
          card("catalog-bad", linkedImage("media-bad")),
          card("catalog-textual-1", null),
          card("catalog-textual-2", null),
        ],
      },
      { resolveMany },
    ).timeline();
    expect(timeline.entries).toHaveLength(4);
    expect(timeline.entries.every(({ media }) => media === null)).toBe(true);
    expect(complete).toBe(false);
  });

  it("fails an availability error at once, without retrying per row", async () => {
    const resolveMany = vi.fn(async () => {
      throw new CatalogQueryUnavailableError();
    });
    await expect(
      serviceFor(
        {
          entries: [entry("one", "catalog-one"), entry("two", "catalog-two")],
          cards: [
            card("catalog-one", linkedImage("media-one")),
            card("catalog-two", linkedImage("media-two")),
          ],
        },
        { resolveMany },
      ).timeline(),
    ).rejects.toBeInstanceOf(CatalogQueryUnavailableError);
    expect(resolveMany).toHaveBeenCalledOnce();
  });

  it("isolates one bad record among many in a few reads, one at a time", async () => {
    let concurrent = 0;
    let peak = 0;
    const resolveMany = vi.fn(
      async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) => {
        concurrent += 1;
        peak = Math.max(peak, concurrent);
        await Promise.resolve();
        concurrent -= 1;
        if (locators.some(({ mediaId }) => mediaId === "media-13"))
          throw new Error("COS object key invalid");
        return new Map(
          locators.map(({ mediaId }) => [
            mediaId,
            "https://media.example.invalid/approved.webp",
          ]),
        );
      },
    );
    const ids = Array.from({ length: 60 }, (_, at) => at);
    const { timeline } = await serviceFor(
      {
        entries: ids.map((at) => entry(`row-${at}`, `catalog-${at}`)),
        cards: ids.map((at) =>
          card(`catalog-${at}`, linkedImage(`media-${at}`)),
        ),
      },
      { resolveMany },
    ).timeline();
    expect(timeline.entries.filter(({ media }) => media !== null)).toHaveLength(
      59,
    );
    expect(peak).toBe(1);
    expect(resolveMany.mock.calls.length).toBeLessThan(16);
  });

  it("resolves any number of images, a thousand at a time", async () => {
    const batches: number[] = [];
    const refused = new Set([1_500, 2_000, 2_001, 2_002]);
    const resolveMany = vi.fn(
      async (locators: Parameters<StorageUrlResolver["resolveMany"]>[0]) => {
        batches.push(locators.length);
        // The lookups behind a card batch refuse a larger one.
        if (locators.length > 1_000) throw new Error("batch too large");
        if (
          locators.some(({ mediaId }) =>
            refused.has(Number(mediaId.slice("media-".length))),
          )
        )
          throw new Error("COS object key invalid");
        return new Map(
          locators.map(({ mediaId }) => [
            mediaId,
            "https://media.example.invalid/approved.webp",
          ]),
        );
      },
    );
    const ids = Array.from({ length: 2_003 }, (_, at) => at);
    const { timeline, complete } = await serviceFor(
      {
        entries: ids.map((at) => entry(`row-${at}`, `catalog-${at}`)),
        cards: ids.map((at) =>
          card(`catalog-${at}`, linkedImage(`media-${at}`)),
        ),
      },
      { resolveMany },
    ).timeline();
    expect(batches[0]).toBe(1_000);
    // The last batch holds three records, all bad: no outage, because images
    // resolved before it.
    expect(
      timeline.entries.flatMap(({ id, media }) => (media ? [] : [id])),
    ).toEqual([...refused].map((at) => `row-${at}`));
    expect(complete).toBe(false);
  });

  /** Resolves every image but the broken ones, as a fault leaves them. */
  const resolverWithout = (...broken: string[]) => ({
    resolveMany: async (
      locators: Parameters<StorageUrlResolver["resolveMany"]>[0],
    ) => {
      if (locators.some(({ mediaId }) => broken.includes(mediaId)))
        throw new Error("COS object key invalid");
      return new Map(
        locators.map(({ mediaId }) => [
          mediaId,
          `https://media.example.invalid/${mediaId}.webp`,
        ]),
      );
    },
  });
  const linkedPair = {
    entries: [entry("good", "catalog-good"), entry("bad", "catalog-bad")],
    cards: [
      card("catalog-good", linkedImage("media-good")),
      card("catalog-bad", linkedImage("media-bad")),
    ],
  };

  it("borrows an image that does not resolve from the kept ones, and lends it on", async () => {
    const kept = await serviceFor(linkedPair, resolverWithout()).timeline();
    expect(kept).toMatchObject({ complete: true, fellBack: false });
    // The row was renamed meanwhile: only the image is borrowed.
    const [good, bad] = linkedPair.entries;
    const next = {
      ...linkedPair,
      entries: [good!, { ...bad!, fullTitle: "虚构改题" }],
    };
    let images = kept.images;
    for (let build = 0; build < 2; build += 1) {
      const read = await serviceFor(
        next,
        resolverWithout("media-bad"),
      ).timeline(images);
      expect(read).toMatchObject({ complete: true, fellBack: true });
      expect(read.timeline.entries.map(({ media }) => media)).toEqual([
        kept.timeline.entries[0]!.media,
        { ...kept.timeline.entries[1]!.media, alt: "虚构改题" },
      ]);
      images = read.images;
    }
    expect(images).toEqual(kept.images);
  });

  it("borrows no other image: neither a replaced one nor a withdrawn record's", async () => {
    const { images } = await serviceFor(
      linkedPair,
      resolverWithout(),
    ).timeline();
    const read = async (media: TimelineRecord["cards"][number]["media"]) =>
      serviceFor(
        {
          ...linkedPair,
          cards: [linkedPair.cards[0]!, card("catalog-bad", media)],
        },
        resolverWithout("media-bad", "media-new"),
      ).timeline(images);
    for (const replacement of [
      linkedImage("media-new"),
      // The same media id under another object is another image as well.
      { ...linkedImage("media-bad"), objectKey: "display/media-new" },
    ]) {
      const { timeline, ...assembled } = await read(replacement);
      expect(timeline.entries[1]!.media).toBeNull();
      expect(assembled).toMatchObject({ complete: false, fellBack: false });
      expect(assembled.images.size).toBe(1);
    }
    // A record without an image lacks none, and an unpublished one has no card.
    for (const cards of [
      [linkedPair.cards[0]!, card("catalog-bad", null)],
      [linkedPair.cards[0]!],
    ]) {
      const { timeline, ...assembled } = await serviceFor(
        { ...linkedPair, cards },
        resolverWithout("media-bad"),
      ).timeline(images);
      expect(timeline.entries[1]!.media).toBeNull();
      expect(assembled).toMatchObject({ complete: true, fellBack: false });
    }
  });

  it("says how long its signed image URLs answer, once it holds one", async () => {
    const candidates = {
      ...linkedImage("media-good"),
      renditions: [
        {
          key: "synthetic-display",
          width: 1200,
          height: 800,
          contentType: "image/webp" as const,
          level: "display" as const,
        },
      ],
    };
    const lifetime = async (
      media: TimelineRecord["cards"][number]["media"],
      resolver: StorageUrlResolver,
    ) =>
      (
        await serviceFor(
          {
            entries: [entry("row", "catalog-row")],
            cards: [card("catalog-row", media)],
          },
          resolver,
        ).timeline()
      ).urlTtlSeconds;
    const signing: StorageUrlResolver = {
      ...resolverWithout(),
      urlTtlSeconds: 300,
      resolveKeys: async (keys) =>
        new Map(
          keys.map((key) => [key, `https://media.example.invalid/${key}.webp`]),
        ),
    };
    expect(await lifetime(linkedImage("media-good"), signing)).toBe(300);
    // Published candidates stand under URLs that never end.
    expect(await lifetime(candidates, signing)).toBeUndefined();
    // Their delivery is off: the approved image is signed again.
    expect(
      await lifetime(candidates, {
        ...signing,
        resolveKeys: async () => new Map(),
      }),
    ).toBe(300);
    expect(await lifetime(null, signing)).toBeUndefined();
    expect(
      await lifetime(linkedImage("media-good"), resolverWithout()),
    ).toBeUndefined();
  });

  it("never reaches media resolution for rows without a link", async () => {
    const resolveMany = vi.fn(async () => new Map());
    const catalogFacts = vi.fn(async () => new Map());
    const { timeline } = await serviceFor(
      { entries: [entry("plain")], cards: [] },
      { resolveMany, catalogFacts } as unknown as StorageUrlResolver,
    ).timeline();
    expect(timeline.entries[0]!.media).toBeNull();
    expect(resolveMany).not.toHaveBeenCalled();
    expect(catalogFacts).not.toHaveBeenCalled();
  });

  it("reads as unavailable without a discovery port", async () => {
    await expect(
      new AuthorCommunityService(
        {} as AuthorCommunityPort,
        {} as CatalogPublicationPort,
      ).timeline(),
    ).rejects.toBeInstanceOf(CommunityNotFoundError);
  });
});

/** Synthetic signing credentials for this unit test only. */
const SYNTHETIC_COS_ID = "synthetic_unit_id";
const SYNTHETIC_COS_KEY = "synthetic_unit_key";

describe("the kept list over the service and the Production signer", () => {
  it("never answers an image URL with less than half its life left", async () => {
    const start = 1_788_820_000;
    let seconds = 0;
    const service = serviceFor(
      {
        entries: [entry("row", "catalog-row")],
        cards: [
          card("catalog-row", {
            type: "catalog",
            id: "media-one" as MediaId,
            objectKey: `display/v1/media_${"a".repeat(32)}/${"b".repeat(64)}.webp`,
            width: 1200,
            height: 800,
          }),
        ],
      },
      new ProductionCosStorageUrlResolver(
        {
          bucket: "synthetic-example-1250000000",
          region: "ap-guangzhou",
          mediaOrigin: "https://media.example.invalid",
          credentials: async () => ({
            secretId: SYNTHETIC_COS_ID,
            secretKey: SYNTHETIC_COS_KEY,
          }),
        },
        { now: () => (start + seconds) * 1_000 },
      ),
    );
    const kept = new TimelineSnapshots(() => seconds * 1_000).buildWith(
      (images) => service.timeline(images),
    );
    /** Seconds the image URL a reader gets now still answers. */
    const left = async () => {
      const { list } = await kept.read();
      const { entries } = timelineSchema.parse(
        JSON.parse(list.json.toString("utf8")),
      );
      const [, end] = new URL(entries[0]!.media!.src).searchParams
        .get("q-sign-time")!
        .split(";");
      return Number(end) - start - seconds;
    };
    expect(await left()).toBe(300);
    // The first reader after a quiet stretch of any length.
    for (const quiet of [149, 150, 299, 301, 420, 599, 600, 3_600]) {
      seconds += quiet;
      expect(await left(), `${quiet} s`).toBeGreaterThan(149);
    }
  });
});

const servers = new Set<Server>();
afterEach(async () => {
  await Promise.all(
    [...servers].map(async (server) => {
      await stopServer(server);
      servers.delete(server);
    }),
  );
});
const backend = async (
  discoveryPort?: unknown,
  timelinePostsPort?: unknown,
) => {
  const server = createBackendServer(
    createBackendApplication({
      nodeEnv: "development",
      communityIdentityPort: new InMemoryCommunityIdentityPort(),
      authorCommunityPort: {} as AuthorCommunityPort,
      catalogPublicationPort: {
        isPublished: async () => true,
        readTitle: async () => "Test catalog",
      },
      ...(discoveryPort === undefined
        ? {}
        : { discoveryPort: discoveryPort as CommunityDiscoveryPort }),
      ...(timelinePostsPort === undefined
        ? {}
        : { timelinePostsPort: timelinePostsPort as TimelinePostsPort }),
    }),
  );
  servers.add(server);
  const address = await startServer(server, { host: "127.0.0.1", port: 0 });
  return `http://${address.address}:${address.port}/v1/community/timeline`;
};

/** One answer as it is on the wire: fetch would unpack it. */
const raw = (url: string, headers: Record<string, string> = {}) =>
  new Promise<{
    status: number;
    headers: IncomingHttpHeaders;
    body: Buffer;
  }>((resolve, reject) => {
    httpRequest(url, { headers }, (response) => {
      const chunks: Buffer[] = [];
      response.on("data", (chunk: Buffer) => chunks.push(chunk));
      response.on("end", () =>
        resolve({
          status: response.statusCode!,
          headers: response.headers,
          body: Buffer.concat(chunks),
        }),
      );
    })
      .on("error", reject)
      .end();
  });

describe("the timeline reads", () => {
  const discovery = () => ({
    timeline: vi.fn(async () => ({
      entries: [
        { ...entry("early"), startYear: -300, endYear: -300 },
        entry("plain"),
      ],
      cards: [],
    })),
  });
  /** Every read of the list: its path, its schema and how long it holds. */
  const reads = async (base: string) => {
    const manifest = timelineManifestSchema.parse(
      JSON.parse((await raw(`${base}/manifest`)).body.toString("utf8")),
    );
    return [
      {
        url: base,
        tag: manifest.version,
        cache: "private, no-cache",
        schema: timelineSchema,
      },
      {
        url: `${base}/manifest`,
        tag: manifest.version,
        cache: "private, no-cache",
        schema: timelineManifestSchema,
      },
      ...manifest.parts.map(({ id }) => ({
        url: `${base}/parts/${id}`,
        tag: id,
        cache: "private, max-age=2592000, immutable",
        schema: timelinePartSchema,
      })),
    ];
  };

  it("answer a guest the whole list, or a manifest and parts holding the same rows", async () => {
    const port = discovery();
    const base = await backend(port);
    const whole = await fetch(base);
    expect(whole.status).toBe(200);
    // The body installed apps have always read.
    expect(await whole.text()).toBe(
      JSON.stringify({
        entries: [
          { ...entry("early"), startYear: -300, endYear: -300, media: null },
          { ...entry("plain"), media: null },
        ],
      }),
    );
    const listed = timelineManifestSchema.parse(
      await (await fetch(`${base}/manifest`)).json(),
    );
    expect(listed.parts.map(({ entries }) => entries)).toEqual([2]);
    expect(
      timelinePartSchema
        .parse(
          await (await fetch(`${base}/parts/${listed.parts[0]!.id}`)).json(),
        )
        .entries.map(({ id }) => id),
    ).toEqual(["early", "plain"]);
    // Assembled once, whoever reads and however often.
    expect(port.timeline).toHaveBeenCalledOnce();
  });

  it("carry their entity tag, and a coding only for a request that takes it", async () => {
    const base = await backend(discovery());
    for (const { url, tag, cache, schema } of await reads(base)) {
      const plain = await raw(url);
      expect(plain.status, url).toBe(200);
      expect(plain.headers).toMatchObject({
        etag: `"${tag}"`,
        "cache-control": cache,
        vary: "Accept-Encoding",
        "content-type": "application/json; charset=utf-8",
        "content-length": String(plain.body.byteLength),
      });
      expect(plain.headers).not.toHaveProperty("content-encoding");
      expect(
        schema.safeParse(JSON.parse(plain.body.toString("utf8"))).success,
      ).toBe(true);
      for (const [accepted, coding, unpack] of [
        ["gzip, deflate, br, zstd", "br", brotliDecompressSync],
        ["BR;q=0.1, gzip", "br", brotliDecompressSync],
        ["gzip;q=0, br", "br", brotliDecompressSync],
        ["gzip", "gzip", gunzipSync],
        ["br;q=0, GZIP;q=0.2", "gzip", gunzipSync],
        // Brotli only for a client that names it.
        ["deflate, *;q=0.5", "gzip", gunzipSync],
      ] as const) {
        const packed = await raw(url, { "accept-encoding": accepted });
        expect(packed.headers, accepted).toMatchObject({
          "content-encoding": coding,
          etag: `"${tag}"`,
          "cache-control": cache,
          vary: "Accept-Encoding",
          "content-length": String(packed.body.byteLength),
        });
        expect(unpack(packed.body).equals(plain.body)).toBe(true);
      }
      for (const refused of [
        "gzip;q=0",
        "identity",
        "deflate, zstd",
        "*;q=0",
        "gzip;q=0, *",
        "gzip; q=0.0, br;q=0",
        "gzip;q=high",
      ]) {
        const packed = await raw(url, { "accept-encoding": refused });
        expect(packed.headers, refused).not.toHaveProperty("content-encoding");
        expect(packed.body.equals(plain.body)).toBe(true);
      }
    }
  });

  it("answer 304 without a body to a reader that names the current tag", async () => {
    const base = await backend(discovery());
    for (const { url, tag, cache } of await reads(base)) {
      for (const header of [
        `"${tag}"`,
        `W/"${tag}"`,
        `"other", W/"${tag}" , "more"`,
        "*",
      ]) {
        const held = await raw(url, {
          "if-none-match": header,
          "accept-encoding": "gzip",
        });
        expect(held.status, header).toBe(304);
        expect(held.body.byteLength).toBe(0);
        expect(held.headers).toMatchObject({
          etag: `"${tag}"`,
          "cache-control": cache,
          vary: "Accept-Encoding",
        });
        expect(held.headers).not.toHaveProperty("content-encoding");
      }
      expect(
        (await raw(url, { "if-none-match": `"${"0".repeat(32)}"` })).status,
      ).toBe(200);
    }
  });

  it("answer an empty timeline with an empty list and a manifest without parts", async () => {
    const base = await backend({
      timeline: async () => ({ entries: [], cards: [] }),
    });
    expect(await (await fetch(base)).text()).toBe('{"entries":[]}');
    expect(
      timelineManifestSchema.parse(
        await (await fetch(`${base}/manifest`)).json(),
      ).parts,
    ).toEqual([]);
  });

  // An entry id may be any slug, so these two name rows as well.
  it("leave the posts of rows named parts and manifest where they are", async () => {
    const listTimelinePosts = vi.fn(async () => ({
      items: [],
      total: 0,
      page: 1,
      pageSize: 20,
    }));
    const base = await backend(discovery(), { listTimelinePosts });
    for (const id of ["parts", "manifest"])
      expect(await (await fetch(`${base}/${id}/posts`)).json()).toMatchObject({
        items: [],
        total: 0,
      });
    expect(
      listTimelinePosts.mock.calls.map((call: unknown[]) => call[0]),
    ).toEqual(["parts", "manifest"]);
  });

  it("find no part the current list does not hold, and never cache that", async () => {
    const base = await backend(discovery());
    const [held] = timelineManifestSchema.parse(
      await (await fetch(`${base}/manifest`)).json(),
    ).parts;
    for (const id of [
      "0".repeat(32),
      held!.id.toUpperCase(),
      "manifest",
      "constructor",
      "%ZZ",
    ]) {
      const response = await fetch(`${base}/parts/${id}`, {
        headers: { "if-none-match": "*" },
      });
      expect(response.status, id).toBe(404);
      expect(response.headers.get("cache-control")).toBe("no-store");
      expect(apiErrorSchema.parse(await response.json()).error.code).toBe(
        "ITEM_NOT_FOUND",
      );
    }
    for (const path of ["/parts", `/parts/${held!.id}/more`, "/manifest/x"])
      expect((await fetch(`${base}${path}`)).status, path).toBe(404);
  });

  it("reject any query string before reading", async () => {
    const timeline = vi.fn();
    const base = await backend({ timeline });
    for (const url of [
      `${base}?year=650`,
      `${base}/manifest?v=1`,
      `${base}/parts/${"0".repeat(32)}?v=1`,
    ]) {
      const response = await fetch(url);
      expect(response.status, url).toBe(422);
      expect(apiErrorSchema.parse(await response.json()).error.code).toBe(
        "INVALID_INPUT",
      );
    }
    expect(timeline).not.toHaveBeenCalled();
  });

  it("answer 503 for a row the contract refuses, without echoing it", async () => {
    const base = await backend({
      timeline: async () => ({
        entries: [{ ...entry("broken"), startYear: 0, endYear: 0 }],
        cards: [],
      }),
    });
    for (const path of ["", "/manifest", `/parts/${"0".repeat(32)}`]) {
      const response = await fetch(`${base}${path}`);
      expect(response.status, path).toBe(503);
      const text = await response.text();
      expect(apiErrorSchema.parse(JSON.parse(text)).error.code).toBe(
        "SERVICE_UNAVAILABLE",
      );
      expect(text).not.toContain("虚构broken");
    }
  });

  it("are no routes without a discovery port", async () => {
    const base = await backend();
    for (const path of ["", "/manifest", `/parts/${"0".repeat(32)}`])
      expect((await fetch(`${base}${path}`)).status, path).toBe(404);
  });

  it("are reads: another method is not routed", async () => {
    const timeline = vi.fn();
    const base = await backend({ timeline });
    for (const path of ["", "/manifest", `/parts/${"0".repeat(32)}`])
      expect(
        (await fetch(`${base}${path}`, { method: "POST" })).status,
        path,
      ).toBeGreaterThanOrEqual(400);
    expect(timeline).not.toHaveBeenCalled();
  });
});

// Issue #384 r3: the operator adapter's backstops for a writer outside the
// shared lock; its writes themselves run in the PostgreSQL suite.
describe("timeline operator adapter backstops", () => {
  const command = createTimelineEntryCommandSchema.parse({
    requestId: "8f6f2b0e-3c1d-4f7a-9b2e-5d4c3b2a1f00",
    id: "fictional",
    title: "虚构碑",
    fullTitle: "虚构朝虚构碑",
    startYear: 618,
    endYear: 618,
    precision: "year",
    onAxis: true,
    chapter: "唐",
  });
  const insertFailing = (error: object) =>
    fakePool((text) => {
      if (text.startsWith("INSERT INTO community.timeline_entries"))
        throw Object.assign(new Error("driver error"), error);
      return [];
    });

  it.each([
    ["timeline_entries_pkey", "ENTRY_EXISTS"],
    ["timeline_entries_catalog_id_unique", "CATALOG_ALREADY_LINKED"],
  ])("names a unique violation of %s as %s", async (constraint, refusal) => {
    const { pool, statements, release } = insertFailing({
      code: "23505",
      constraint,
    });
    const error = await new PostgresTimelineOperatorAdapter(pool)
      .operatorCreateTimelineEntry("owner", command)
      .catch((caught: unknown) => caught);
    expect(error).toBeInstanceOf(CommunityNamedConflictError);
    expect(error).toMatchObject({ refusal });
    expect(statements.at(-1)).toBe("ROLLBACK");
    expect(release).toHaveBeenCalledOnce();
  });

  it("reads text PostgreSQL refuses as invalid input, and passes other errors on", async () => {
    await expect(
      new PostgresTimelineOperatorAdapter(
        insertFailing({ code: "22021" }).pool,
      ).operatorCreateTimelineEntry("owner", command),
    ).rejects.toBeInstanceOf(CommunityInputError);
    const other = await new PostgresTimelineOperatorAdapter(
      insertFailing({
        code: "23514",
        constraint: "timeline_entries_years_valid",
      }).pool,
    )
      .operatorCreateTimelineEntry("owner", command)
      .catch((caught: unknown) => caught);
    expect(other).not.toBeInstanceOf(CommunityNamedConflictError);
    expect(other).toMatchObject({ code: "23514" });
  });
});
