import { fixtureQueuePage } from "./discover-queue.ts";
import { createHash } from "node:crypto";
import { createServer } from "node:http";
import { gzipSync } from "node:zlib";

import sharp from "sharp";

import type {
  ArticlePage,
  ContentCard,
  InscriptionFilters,
  CatalogDetail,
  CatalogId,
  CatalogPage,
  CatalogSummary,
  MediaId,
  MediaRendition,
  PublicMedia,
  ThreadPage,
  TimelineEntry,
  TimelineManifest,
  TimelinePart,
} from "@moya/contracts";
import type { IncomingMessage, ServerResponse } from "node:http";

const host = "127.0.0.1";
const port = Number(process.env.MOYA_E2E_PUBLIC_API_PORT ?? "3101");
const baseUrl = `http://${host}:${port}`;

const catalogId = (value: string) => value as CatalogId;
const mediaId = (value: string) => value as MediaId;

const publicMedia = (
  id: string,
  fileName: string,
  alt: string,
  width: number,
  height: number,
): PublicMedia => ({
  alt,
  height,
  id: mediaId(id),
  kind: "image",
  src: `${baseUrl}/media/${fileName}`,
  width,
});

/*
 * unified-media-pipeline-v1: two images carry real rendition candidates, each
 * a solid-colour WebP generated at its declared size (truthful MIME). In the
 * detail list the 1600 × 900 candidate is the anchor (`src`) and 3200 × 1800
 * a Viewer zoom level. Every other fixture stays on the legacy path without
 * candidates.
 */
const renditionFiles = new Map<
  string,
  { color: string; height: number; width: number }
>();
const renditions = (
  name: string,
  color: string,
  sizes: readonly (readonly [width: number, height: number])[],
): MediaRendition[] =>
  sizes.map(([width, height]) => {
    const path = `/media/renditions/${name}-${width}x${height}.webp`;
    renditionFiles.set(path, { color, height, width });
    return {
      src: `${baseUrl}${path}`,
      width,
      height,
      contentType: "image/webp",
    };
  });

const inscriptionFront = publicMedia(
  "runtime-inscription-front",
  "inscription-front.svg",
  "运行时多图碑刻正面",
  1200,
  1600,
);
const inscriptionDetailRenditions = renditions(
  "inscription-detail",
  "#8b735f",
  [
    [480, 270],
    [1080, 608],
    [1600, 900],
    [3200, 1800],
  ],
);
const inscriptionDetail: PublicMedia = {
  ...publicMedia(
    "runtime-inscription-detail",
    "inscription-detail.svg",
    "运行时多图碑刻局部",
    1600,
    900,
  ),
  src: inscriptionDetailRenditions[2]!.src,
  renditions: inscriptionDetailRenditions,
  placeholderColor: "#8b735f",
};
/*
 * catalog-deep-zoom-v1: Catalog Detail images with a `zoom` frame. Each is
 * a 1600 × 900 rendition ladder ending at 3200, plus a block frame: 6144 ×
 * 3456 (6 × 4 blocks) on the `runtime-zoom-blocks` record, whose third image
 * answers 404 on its block list, and 8192 × 4608 (8 × 5) on
 * `runtime-zoom-large`. Each block is a JPEG of its exact cell size, coloured
 * by its index, rendered on first request.
 */
const zoomImage = (
  id: string,
  color: string,
  frame: { readonly width: number; readonly height: number },
) => {
  const ladder = renditions(id, color, [
    [480, 270],
    [1080, 608],
    [1600, 900],
    [3200, 1800],
  ]);
  return {
    ...publicMedia(
      id,
      "inscription-detail.svg",
      `深度缩放图像 ${id}`,
      1600,
      900,
    ),
    src: ladder[2]!.src,
    renditions: ladder,
    placeholderColor: color,
    zoom: frame,
  };
};
const zoomFrame = { width: 6144, height: 3456 } as const;
const zoomLargeFrame = { width: 8192, height: 4608 } as const;
const zoomMedia = [
  zoomImage("runtime-zoom-wide", "#7a6a5a", zoomFrame),
  zoomImage("runtime-zoom-second", "#6a5a7a", zoomFrame),
  zoomImage("runtime-zoom-missing", "#5a7a6a", zoomFrame),
];
const zoomLargeMedia = [
  zoomImage("runtime-zoom-large-1", "#7a5a5a", zoomLargeFrame),
];
const zoomBlockLists = new Map(
  [...zoomMedia.slice(0, 2), ...zoomLargeMedia].map((media) => {
    const columns = Math.ceil(media.zoom.width / 1024);
    const cells = columns * Math.ceil(media.zoom.height / 1024);
    return [
      media.id as string,
      {
        width: media.zoom.width,
        height: media.zoom.height,
        edge: 1024,
        overlap: 2,
        srcs: Array.from(
          { length: cells },
          (_, cell) =>
            `${baseUrl}/media/zoom-blocks/${media.id}/block-${String(cell).padStart(2, "0")}.jpg`,
        ),
      },
    ] as const;
  }),
);
const zoomBlockFiles = new Map<string, Buffer>();
const zoomBlock = async (
  mediaId: string,
  cell: number,
): Promise<Buffer | undefined> => {
  const list = zoomBlockLists.get(mediaId);
  if (list === undefined || cell >= list.srcs.length) return undefined;
  const key = `${mediaId}/${cell}`;
  const cached = zoomBlockFiles.get(key);
  if (cached !== undefined) return cached;
  const columns = Math.ceil(list.width / 1024);
  const x = (cell % columns) * 1024;
  const y = Math.floor(cell / columns) * 1024;
  const shade = 60 + ((cell * 37) % 140);
  const bytes = await sharp({
    create: {
      background: { r: shade, g: 255 - shade, b: 128 },
      channels: 3,
      width: Math.min(1026, list.width - x),
      height: Math.min(1026, list.height - y),
    },
  })
    .jpeg({ quality: 85 })
    .toBuffer();
  zoomBlockFiles.set(key, bytes);
  return bytes;
};

/** The Discover card of the multi-media record: card candidates of its front. */
const multiMediaCardRenditions = renditions(
  "inscription-front-card",
  "#655044",
  [
    [360, 480],
    [810, 1080],
    [1200, 1600],
  ],
);
const calligraphyLeaf = publicMedia(
  "runtime-calligraphy-leaf",
  "calligraphy-leaf.svg",
  "运行时书帖册页",
  1400,
  1000,
);
const pagingInscriptionFront = publicMedia(
  "runtime-paging-inscription-22-front",
  "inscription-front.svg",
  "分页碑刻二十二正面",
  1200,
  1600,
);
const pagingInscriptionDetail = publicMedia(
  "runtime-paging-inscription-22-detail",
  "inscription-detail.svg",
  "分页碑刻二十二局部",
  1600,
  900,
);
const pagingCalligraphyFront = publicMedia(
  "runtime-paging-calligraphy-24-front",
  "calligraphy-leaf.svg",
  "分页书帖二十四正面",
  1400,
  1000,
);
const pagingCalligraphyDetail = publicMedia(
  "runtime-paging-calligraphy-24-detail",
  "inscription-detail.svg",
  "分页书帖二十四局部",
  1600,
  900,
);

const baseSummaries: readonly CatalogSummary[] = [
  {
    aliases: ["无图运行记录"],
    id: catalogId("runtime-inscription-no-media"),
    kind: "inscription",
    periodLabel: "唐",
    summary: "用于验证真实无图记录不会获得演示图像。",
    title: "运行时无图碑刻",
  },
  {
    aliases: ["多图运行记录"],
    id: catalogId("runtime-inscription-multi-media"),
    kind: "inscription",
    periodLabel: "北魏",
    representativeMedia: inscriptionFront,
    summary: "用于验证多媒体与响应式连续性。",
    title: "运行时多图碑刻",
  },
  {
    aliases: [],
    id: catalogId("runtime-identity-mismatch"),
    kind: "inscription",
    summary: "用于验证错误身份不会替代所选资源。",
    title: "运行时身份校验条目",
  },
  {
    aliases: ["运行时册页"],
    id: catalogId("runtime-calligraphy"),
    kind: "calligraphy",
    periodLabel: "宋",
    representativeMedia: calligraphyLeaf,
    summary: "用于验证书帖运行时身份。",
    title: "运行时书帖",
  },
];

/** A small fictional timeline in read order: rows, a linked row, a group, a shelf. */
const timelineEntry = (
  id: string,
  title: string,
  chapter: TimelineEntry["chapter"],
  startYear: number,
  overrides: Partial<TimelineEntry> = {},
): TimelineEntry => ({
  id,
  title,
  fullTitle: `${chapter}${title}`,
  startYear,
  endYear: startYear,
  precision: "year",
  dateLabel: null,
  onAxis: true,
  chapter,
  polity: null,
  disputed: false,
  groupId: null,
  groupTitle: null,
  province: "运行时省",
  holder: null,
  catalogId: null,
  media: null,
  ...overrides,
});
const timelineGroup = { groupId: "runtime-group", groupTitle: "运行时石经" };
const timelineEntries: readonly TimelineEntry[] = [
  timelineEntry("runtime-warring-shelf", "运行时战国石", "战国", -300, {
    precision: "dynasty",
    onAxis: false,
  }),
  timelineEntry("runtime-tang-shelf", "运行时唐代石", "唐", 618, {
    precision: "dynasty",
    onAxis: false,
    endYear: 907,
  }),
  timelineEntry("runtime-tang-disputed", "运行时异说碑", "唐", 650, {
    disputed: true,
    dateLabel: "运行时纪年",
    polity: "唐",
  }),
  timelineEntry("runtime-tang-linked", "运行时多图碑刻", "唐", 650, {
    catalogId: catalogId("runtime-inscription-multi-media"),
    media: inscriptionFront,
  }),
  timelineEntry(
    "runtime-tang-group-1",
    "运行时石经一",
    "唐",
    700,
    timelineGroup,
  ),
  timelineEntry(
    "runtime-tang-group-2",
    "运行时石经二",
    "唐",
    700,
    timelineGroup,
  ),
  timelineEntry(
    "runtime-tang-group-3",
    "运行时石经三",
    "唐",
    700,
    timelineGroup,
  ),
  timelineEntry("runtime-tang-reign", "运行时年号碑", "唐", 742, {
    endYear: 756,
    precision: "reign",
    dateLabel: "运行时年号",
  }),
  timelineEntry("runtime-song-multi", "运行时多期题刻", "宋辽金夏", 1100, {
    precision: "multi",
    endYear: 1200,
  }),
];

/**
 * timeline-fast-load-v1: the same rows as a longer list travels, a manifest
 * and parts named by their content. Cut once, at year 0, so that the home page
 * brings the first part's rows and the browser asks for the parts itself.
 */
const contentId = (text: string) =>
  createHash("sha256").update(text).digest("hex").slice(0, 32);
const timelineParts = [
  { fromYear: -4096, toYear: 0 },
  { fromYear: 0, toYear: 4096 },
].map(({ fromYear, toYear }) => {
  const part: TimelinePart = {
    entries: timelineEntries.filter(
      ({ startYear }) => startYear >= fromYear && startYear < toYear,
    ),
  };
  const json = JSON.stringify(part);
  return { id: contentId(json), fromYear, entries: part.entries.length, json };
});
const timelineManifest: TimelineManifest = {
  version: contentId(timelineParts.map(({ id }) => id).join("")),
  parts: timelineParts.map(({ id, fromYear, entries }) => ({
    id,
    fromYear,
    entries,
  })),
};

const pagingSummary = (
  kind: "calligraphy" | "inscription",
  number: number,
): CatalogSummary => {
  const sequence = String(number).padStart(2, "0");
  const id = `runtime-paging-${kind}-${sequence}`;
  const representativeMedia =
    number % 3 === 0
      ? undefined
      : publicMedia(
          `${id}-representative`,
          kind === "inscription"
            ? "inscription-front.svg"
            : "calligraphy-leaf.svg",
          `${kind === "inscription" ? "分页碑刻" : "分页书帖"}${number}代表图`,
          kind === "inscription" ? 1200 : 1400,
          kind === "inscription" ? 1600 : 1000,
        );
  return {
    aliases: [],
    id: catalogId(id),
    kind,
    periodLabel: number % 2 === 0 ? "唐" : "宋",
    ...(representativeMedia === undefined ? {} : { representativeMedia }),
    summary: `用于验证${kind === "inscription" ? "碑刻" : "书帖"}渐进加载第 ${number} 条记录。`,
    title: `${kind === "inscription" ? "分页碑刻" : "分页书帖"} ${number}`,
  };
};

const pagingSummaries: readonly CatalogSummary[] = [
  ...baseSummaries,
  ...Array.from({ length: 52 }, (_, index) =>
    pagingSummary("inscription", index + 1),
  ),
  ...Array.from({ length: 54 }, (_, index) =>
    pagingSummary("calligraphy", index + 1),
  ),
];

const details = new Map<string, CatalogDetail>([
  [
    "runtime-zoom-blocks",
    {
      aliases: [],
      id: catalogId("runtime-zoom-blocks"),
      kind: "inscription",
      media: zoomMedia,
      representativeMedia: publicMedia(
        "runtime-zoom-wide",
        "inscription-detail.svg",
        "深度缩放图像 runtime-zoom-wide",
        1600,
        900,
      ),
      sourceCitations: [{ label: "测试公开资料" }],
      title: "运行时深度缩放碑刻",
    },
  ],
  [
    "runtime-zoom-large",
    {
      aliases: [],
      id: catalogId("runtime-zoom-large"),
      kind: "inscription",
      media: zoomLargeMedia,
      sourceCitations: [{ label: "测试公开资料" }],
      title: "运行时大幅深度缩放碑刻",
    },
  ],
  [
    "runtime-inscription-no-media",
    {
      aliases: ["无图运行记录"],
      description: "此记录有真实文字资料，但没有任何公开媒体。",
      dynasty: "唐",
      id: catalogId("runtime-inscription-no-media"),
      kind: "inscription",
      media: [],
      periodLabel: "唐",
      sourceCitations: [{ label: "测试公开资料" }],
      summary: "用于验证真实无图记录不会获得演示图像。",
      title: "运行时无图碑刻",
    },
  ],
  [
    "runtime-inscription-multi-media",
    {
      aliases: ["多图运行记录"],
      contributors: [
        { name: "运行时撰文者", role: "textAuthor" },
        { name: "运行时书者", role: "calligrapher" },
      ],
      currentLocation: "测试陈列区",
      dateText: "太和年间",
      description:
        "此记录提供两张公开图像，并用于验证详情独立纵向滚动与历史恢复。".repeat(
          24,
        ),
      dynasty: "北魏",
      historicalContext: "运行时历史背景内容。",
      id: catalogId("runtime-inscription-multi-media"),
      kind: "inscription",
      media: [inscriptionFront, inscriptionDetail],
      periodLabel: "北魏",
      representativeMedia: inscriptionFront,
      scholarlyResearch: "运行时学术研究内容。",
      scriptStyle: "碑额篆书，正文楷书",
      sourceCitations: [
        { label: "测试公开资料" },
        {
          appliesTo: ["transcription", "historicalContext"],
          citation: "运行时多范围公开引文",
          label: "测试分区资料",
        },
      ],
      summary: "用于验证多媒体与响应式连续性。",
      title: "运行时多图碑刻",
      transcription: "运行时释文第一行\n运行时释文第二行",
    },
  ],
  [
    "runtime-calligraphy",
    {
      aliases: ["运行时册页"],
      description: "此记录验证书帖使用真实运行时身份。",
      dynasty: "宋",
      id: catalogId("runtime-calligraphy"),
      kind: "calligraphy",
      media: [calligraphyLeaf],
      periodLabel: "宋",
      representativeMedia: calligraphyLeaf,
      sourceCitations: [{ label: "测试公开资料" }],
      summary: "用于验证书帖运行时身份。",
      title: "运行时书帖",
    },
  ],
  [
    "runtime-paging-inscription-22",
    {
      aliases: [],
      description:
        "此记录用于验证第二页碑刻进入详情、查看多媒体并准确返回列表位置。".repeat(
          12,
        ),
      dynasty: "唐",
      id: catalogId("runtime-paging-inscription-22"),
      kind: "inscription",
      media: [pagingInscriptionFront, pagingInscriptionDetail],
      periodLabel: "唐",
      representativeMedia: pagingInscriptionFront,
      sourceCitations: [{ label: "测试公开资料" }],
      summary: "用于验证碑刻分页往返。",
      title: "分页碑刻 22",
    },
  ],
  [
    "runtime-paging-calligraphy-24",
    {
      aliases: [],
      description:
        "此记录用于验证第二页书帖进入详情、查看多媒体并准确返回全部分类位置。".repeat(
          12,
        ),
      dynasty: "唐",
      id: catalogId("runtime-paging-calligraphy-24"),
      kind: "calligraphy",
      media: [pagingCalligraphyFront, pagingCalligraphyDetail],
      periodLabel: "唐",
      representativeMedia: pagingCalligraphyFront,
      sourceCitations: [{ label: "测试公开资料" }],
      summary: "用于验证书帖分页往返。",
      title: "分页书帖 24",
    },
  ],
]);

const mismatchedDetail: CatalogDetail = {
  aliases: [],
  id: catalogId("wrong-runtime-resource"),
  kind: "inscription",
  media: [],
  sourceCitations: [],
  title: "错误替代资源",
};

const mediaAssets = new Map([
  ["/media/inscription-front.svg", "#655044"],
  ["/media/inscription-detail.svg", "#8b735f"],
  ["/media/calligraphy-leaf.svg", "#5f6f58"],
]);

// Rendered once before the fixture listens, so its health check also means
// every candidate file exists.
const renditionAssets = new Map(
  await Promise.all(
    [...renditionFiles].map(
      async ([path, { color, height, width }]) =>
        [
          path,
          await sharp({
            create: { background: color, channels: 3, height, width },
          })
            .webp()
            .toBuffer(),
        ] as const,
    ),
  ),
);

const sendJson = (response: ServerResponse, status: number, body: unknown) => {
  response.writeHead(status, { "Content-Type": "application/json" });
  response.end(JSON.stringify(body));
};

/** An answer the browser keeps under its tag, compressed when accepted. */
const sendTagged = (
  request: IncomingMessage,
  response: ServerResponse,
  answer: { json: string; lifetime: string; tag: string },
) => {
  const headers = {
    "Cache-Control": `private, ${answer.lifetime}`,
    ETag: `"${answer.tag}"`,
    Vary: "Accept-Encoding",
  };
  if (request.headers["if-none-match"] === headers.ETag) {
    response.writeHead(304, headers);
    response.end();
    return;
  }
  const gzip = /\bgzip\b/u.test(String(request.headers["accept-encoding"]));
  response.writeHead(200, {
    ...headers,
    "Content-Type": "application/json",
    ...(gzip ? { "Content-Encoding": "gzip" } : {}),
  });
  response.end(gzip ? gzipSync(answer.json) : answer.json);
};

const sendSvg = (response: ServerResponse, color: string) => {
  response.writeHead(200, { "Content-Type": "image/svg+xml" });
  response.end(
    `<svg xmlns="http://www.w3.org/2000/svg" width="160" height="120" viewBox="0 0 160 120"><rect width="160" height="120" fill="${color}"/></svg>`,
  );
};

const server = createServer(async (request, response) => {
  const url = new URL(request.url ?? "/", baseUrl);

  const queueRead =
    request.method === "POST" &&
    url.pathname.replace(/^\/paging\//, "/") === "/v1/community/discover/queue";
  if (request.method !== "GET" && !queueRead) {
    response.writeHead(405, { Allow: "GET" });
    response.end();
    return;
  }

  if (url.pathname === "/health") {
    sendJson(response, 200, { status: "ok" });
    return;
  }

  if (url.pathname === "/v1/catalog" || url.pathname === "/paging/v1/catalog") {
    const summaries = url.pathname.startsWith("/paging/")
      ? pagingSummaries
      : baseSummaries;
    const kind = url.searchParams.get("kind");
    const items = summaries.filter(
      (item) => kind === null || item.kind === kind,
    );
    const pageNumber = Number(url.searchParams.get("page") ?? "1");
    const pageSize = Number(url.searchParams.get("pageSize") ?? "20");
    const offset = (pageNumber - 1) * pageSize;
    const page: CatalogPage = {
      items: items.slice(offset, offset + pageSize),
      page: pageNumber,
      pageSize,
      total: items.length,
      totalPages: items.length === 0 ? 0 : Math.ceil(items.length / pageSize),
    };
    sendJson(response, 200, page);
    return;
  }

  // Phase 4 product fixture: preserve these same Catalog identities while
  // answering the Development composition's bounded discovery/card reads.
  // Authentication and mutations remain outside this anonymous fixture.
  const communityPath = url.pathname.replace(/^\/paging\//, "/");
  // This anonymous fixture stands for a Backend in public mode: Web asks before
  // it renders the product, and every visitor is granted.
  if (communityPath === "/v1/community/access") {
    sendJson(response, 200, { mode: "public", access: "granted" });
    return;
  }
  // Anonymous mounted Discussion panels have valid empty lists in this fixture.
  // Keep authentication and mutations outside this synthetic read-only service.
  if (communityPath === "/v1/community/editorial/articles") {
    sendJson(response, 200, {
      items: [],
      total: 0,
      page: 1,
      pageSize: 12,
      totalPages: 0,
    } satisfies ArticlePage);
    return;
  }
  if (communityPath === "/v1/community/threads") {
    sendJson(response, 200, {
      items: [],
      total: 0,
      page: 1,
      pageSize: 22,
      totalPages: 0,
      anchor: "2026-10-05T00:00:00.000Z",
    } satisfies ThreadPage);
    return;
  }
  const summaries = url.pathname.startsWith("/paging/")
    ? pagingSummaries
    : baseSummaries;
  const multiMediaFront = {
    id: inscriptionFront.id,
    src: multiMediaCardRenditions[2]!.src,
    width: 1200,
    height: 1600,
    renditions: multiMediaCardRenditions,
    placeholderColor: "#655044",
  };
  const card = (item: CatalogSummary): ContentCard => ({
    aliases: [...item.aliases],
    target: { type: "catalog", id: item.id },
    title: item.title,
    kind: item.kind,
    authorId: null,
    firstPublishedAt: null,
    media: !item.representativeMedia
      ? null
      : item.id === "runtime-inscription-multi-media"
        ? multiMediaFront
        : {
            id: item.representativeMedia.id,
            src: item.representativeMedia.src,
            width: item.representativeMedia.width,
            height: item.representativeMedia.height,
          },
    // The multi-media record's post shows both public images.
    ...(item.id === "runtime-inscription-multi-media"
      ? {
          gallery: [
            multiMediaFront,
            {
              id: inscriptionDetail.id,
              src: inscriptionDetail.src,
              width: inscriptionDetail.width,
              height: inscriptionDetail.height,
              renditions: inscriptionDetailRenditions,
              placeholderColor: "#8b735f",
            },
          ],
          mediaCount: 2,
        }
      : {}),
  });
  if (queueRead) {
    const parts: Buffer[] = [];
    for await (const part of request) parts.push(Buffer.from(part));
    sendJson(
      response,
      200,
      fixtureQueuePage(
        summaries.map(card),
        JSON.parse(Buffer.concat(parts).toString("utf8")),
      ),
    );
    return;
  }
  if (communityPath === "/v1/community/discover/interests") {
    sendJson(response, 200, { options: [] });
    return;
  }
  if (communityPath === "/v1/community/discover") {
    const kind = url.searchParams.get("kind") ?? "all";
    const search = url.searchParams.get("search") ?? "";
    const filters = JSON.parse(
      url.searchParams.get("filters") ?? "{}",
    ) as Partial<InscriptionFilters>;
    const items = summaries.filter(
      (item) =>
        (kind === "all" || item.kind === kind) &&
        [item.title, ...item.aliases].some((value) => value.includes(search)) &&
        (!filters.dynasty?.length ||
          filters.dynasty.includes(item.periodLabel ?? "@unsupplied")),
    );
    const after = Number(url.searchParams.get("after") ?? "0");
    const size = Math.min(50, Number(url.searchParams.get("pageSize") ?? "12"));
    sendJson(response, 200, {
      items: items.slice(after, after + size).map(card),
      sequence: "f0de661e-3527-4c37-8d46-af96c5e5cf74",
      nextAfter: Math.min(items.length, after + size),
      hasMore: after + size < items.length,
    });
    return;
  }
  if (communityPath === "/v1/community/timeline") {
    sendJson(response, 200, { entries: timelineEntries });
    return;
  }
  if (communityPath === "/v1/community/timeline/manifest") {
    sendTagged(request, response, {
      json: JSON.stringify(timelineManifest),
      lifetime: "no-cache",
      tag: timelineManifest.version,
    });
    return;
  }
  const timelinePart = timelineParts.find(
    ({ id }) => communityPath === `/v1/community/timeline/parts/${id}`,
  );
  if (timelinePart) {
    sendTagged(request, response, {
      json: timelinePart.json,
      lifetime: "max-age=2592000, immutable",
      tag: timelinePart.id,
    });
    return;
  }
  if (communityPath === "/v1/community/filter-options") {
    const kind = url.searchParams.get("kind") ?? "inscription";
    const records = summaries.filter((item) => item.kind === kind);
    const periods = records.flatMap((item) =>
      item.periodLabel ? [item.periodLabel] : [],
    );
    sendJson(
      response,
      200,
      Object.fromEntries(
        [
          "dynasty",
          "textAuthor",
          "calligrapher",
          "originalRegion",
          "script",
        ].map((key) => [
          key,
          {
            values: key === "dynasty" ? [...new Set(periods)] : [],
            unknown: 0,
            unsupplied:
              key === "dynasty"
                ? records.length - periods.length
                : key === "originalRegion" && kind === "calligraphy"
                  ? 0
                  : records.length,
          },
        ]),
      ),
    );
    return;
  }
  const communityCard = communityPath.match(
    /^\/v1\/community\/content\/catalog\/([^/]+)\/card$/,
  );
  if (communityCard) {
    const item = summaries.find(
      (candidate) =>
        candidate.id === decodeURIComponent(communityCard[1] ?? ""),
    );
    if (item) sendJson(response, 200, card(item));
    else {
      response.writeHead(404);
      response.end();
    }
    return;
  }
  const discussion = communityPath.match(
    /^\/v1\/community\/discussion\/catalog\/([^/]+)$/,
  );
  if (discussion) {
    const item = summaries.find(
      (candidate) => candidate.id === decodeURIComponent(discussion[1] ?? ""),
    );
    if (item)
      sendJson(response, 200, {
        hot: [],
        items: [],
        visibleTotal: 0,
        total: 0,
        page: Number(url.searchParams.get("page") ?? "1"),
        pageSize: Number(url.searchParams.get("pageSize") ?? "10"),
        totalPages: 0,
      });
    else {
      response.writeHead(404);
      response.end();
    }
    return;
  }

  // Community V1 (Mission 2C): the Formal root composes the live comment
  // section in the Development runtime, so the fixture answers the anonymous
  // reads with an empty listing for every known record. Writes and the
  // session probe stay outside the fixture: no cookie is ever issued here, so
  // the Web relay answers /api/community/me with 401 on its own.
  const commentListingMatch = url.pathname.match(
    /^\/(?:paging\/)?v1\/catalog\/([^/]+)\/comments$/,
  );
  if (commentListingMatch) {
    const requestedId = decodeURIComponent(commentListingMatch[1] ?? "");
    if (!details.has(requestedId)) {
      response.writeHead(404);
      response.end();
      return;
    }
    const pageSize = Number(url.searchParams.get("pageSize") ?? "10");
    sendJson(response, 200, {
      hot: [],
      items: [],
      page: Number(url.searchParams.get("page") ?? "1"),
      pageSize,
      total: 0,
      totalPages: 0,
    });
    return;
  }

  // catalog-deep-zoom-v1: the per-image block list (404 for every other image).
  const zoomBlocksMatch = url.pathname.match(
    /^\/v1\/catalog\/([^/]+)\/media\/([^/]+)\/zoom-blocks$/,
  );
  if (zoomBlocksMatch) {
    const record = details.get(decodeURIComponent(zoomBlocksMatch[1] ?? ""));
    const mediaId = decodeURIComponent(zoomBlocksMatch[2] ?? "");
    const list = zoomBlockLists.get(mediaId);
    if (record?.media.some((media) => media.id === mediaId) && list) {
      sendJson(response, 200, list);
      return;
    }
    response.writeHead(404);
    response.end();
    return;
  }
  const zoomBlockFile = url.pathname.match(
    /^\/media\/zoom-blocks\/([^/]+)\/block-([0-9]{2})\.jpg$/,
  );
  if (zoomBlockFile) {
    void zoomBlock(zoomBlockFile[1] ?? "", Number(zoomBlockFile[2])).then(
      (bytes) => {
        if (bytes) {
          response.writeHead(200, {
            "Content-Length": bytes.byteLength,
            "Content-Type": "image/jpeg",
          });
          response.end(bytes);
          return;
        }
        response.writeHead(404);
        response.end();
      },
      () => {
        response.writeHead(500);
        response.end();
      },
    );
    return;
  }

  const catalogDetailMatch = url.pathname.match(
    /^\/(?:paging\/)?v1\/catalog\/([^/]+)$/,
  );
  if (catalogDetailMatch) {
    const requestedId = decodeURIComponent(catalogDetailMatch[1] ?? "");
    if (requestedId === "runtime-identity-mismatch") {
      sendJson(response, 200, mismatchedDetail);
      return;
    }
    const detail = details.get(requestedId);
    if (detail) {
      sendJson(response, 200, detail);
      return;
    }
    response.writeHead(404);
    response.end();
    return;
  }

  const color = mediaAssets.get(url.pathname);
  if (color) {
    sendSvg(response, color);
    return;
  }

  const rendition = renditionAssets.get(url.pathname);
  if (rendition) {
    response.writeHead(200, {
      "Content-Length": rendition.byteLength,
      "Content-Type": "image/webp",
    });
    response.end(rendition);
    return;
  }

  response.writeHead(404);
  response.end();
});

server.listen(port, host);
