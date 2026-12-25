import {
  deriveCatalogPeriodLabel,
  mapCatalogDetail,
  type CatalogDetailProjection,
  type ResolvedMediaUrl,
} from "@moya/api";
import type { MediaId } from "@moya/contracts";
import {
  catalogDetailSchema,
  publicMediaSchema,
} from "@moya/contracts/schemas";
import { PRIVATE_OBJECT_KIND } from "@moya/contracts/internal/editorial";
import { APIError, type Endpoint, type PayloadRequest } from "payload";

import { readDraftForPreview } from "../editorial/operations";
import { requireReader } from "../editorial/access";
import { EditorialError } from "../editorial/errors";
import { validateCatalogMedia } from "../media/validation";

const privateHeaders = {
  "Cache-Control": "private, no-store, max-age=0",
  Vary: "Cookie, Authorization",
  "X-Robots-Tag": "noindex, nofollow",
};
function configuredOrigin(name: "CMS_PUBLIC_URL" | "CMS_PREVIEW_WEB_URL"): URL {
  let url: URL;
  try {
    url = new URL(process.env[name] ?? "");
  } catch {
    throw new APIError("PREVIEW_CONFIGURATION_REQUIRED", 503);
  }
  const loopback = ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname);
  if (
    url.username ||
    url.password ||
    url.hash ||
    url.search ||
    url.pathname !== "/" ||
    (url.protocol !== "https:" &&
      !(
        url.protocol === "http:" &&
        loopback &&
        process.env.CMS_ENVIRONMENT === "synthetic"
      ))
  )
    throw new APIError("PREVIEW_CONFIGURATION_INVALID", 503);
  return url;
}

export type AdminPreviewLocation =
  | { readonly href: string }
  | {
      readonly reason:
        "PREVIEW_ORIGIN_NOT_CONFIGURED" | "PREVIEW_HOST_MISMATCH";
    };

/** The rendered page's address, or why this environment has none. */
export function adminPreviewLocation(id: unknown): AdminPreviewLocation {
  if (!id || !/^[1-9]\d*$/.test(String(id)))
    return { reason: "PREVIEW_ORIGIN_NOT_CONFIGURED" };
  try {
    const web = configuredOrigin("CMS_PREVIEW_WEB_URL");
    const cms = configuredOrigin("CMS_PUBLIC_URL");
    // Payload's session cookie is host-only. A shared public hostname with
    // separate proxy routes (or synthetic ports) keeps that boundary intact.
    if (web.hostname !== cms.hostname)
      return { reason: "PREVIEW_HOST_MISMATCH" };
    return { href: new URL(`/editorial-preview/${String(id)}`, web).href };
  } catch {
    return { reason: "PREVIEW_ORIGIN_NOT_CONFIGURED" };
  }
}

/** The Admin link contains only the internal document id. Authentication remains a session cookie. */
export function adminPreviewURL(doc: Record<string, unknown>): string | null {
  const location = adminPreviewLocation(doc.id);
  return "href" in location ? location.href : null;
}

/**
 * `mediaBase` is where an image's protected URL starts. Admin MCP passes its own,
 * because it replaces each one with a media id and needs no public origin for that.
 */
export async function previewCatalogDetail(
  req: PayloadRequest,
  id: unknown,
  mediaBase: () => URL = () => configuredOrigin("CMS_PUBLIC_URL"),
) {
  requireReader(req);
  const { content } = await readDraftForPreview(req, { id });
  if (content.title === undefined)
    throw new APIError("PREVIEW_INCOMPLETE", 422);
  // A private object record (#438) has no public page to preview.
  if (content.kind === PRIVATE_OBJECT_KIND)
    throw new APIError("PREVIEW_OBJECT_NOT_PUBLIC", 422);
  const kind = content.kind;
  // A preview changes nothing: the reader's media access decides (a shared
  // image's home may be another record, amendment 2026-12-02).
  await validateCatalogMedia(req, content, {
    publishing: false,
    access: "read",
  });
  const resolved = new Map<MediaId, ResolvedMediaUrl>();
  if (content.media.length > 0) {
    const base = mediaBase();
    for (let offset = 0; offset < content.media.length; offset += 100) {
      const subset = content.media.slice(offset, offset + 100);
      const registered = await req.payload.find({
        collection: "media",
        // By media id alone: a shared image's home is another record.
        where: { mediaId: { in: subset.map(({ mediaId }) => mediaId) } },
        limit: 100,
        depth: 0,
        req,
        overrideAccess: false,
        select: { mediaId: true, filename: true },
      });
      for (const file of registered.docs) {
        if (!file.filename)
          throw new APIError("PREVIEW_MEDIA_UNAVAILABLE", 503);
        resolved.set(
          file.mediaId as MediaId,
          new URL(`/api/media/file/${encodeURIComponent(file.filename)}`, base)
            .href as ResolvedMediaUrl,
        );
      }
    }
  }
  // Authenticated draft originals use protected CMS URLs, not public delivery.
  const media = content.media.map((item) => {
    const src = resolved.get(item.mediaId as MediaId);
    if (src === undefined) throw new APIError("PREVIEW_MEDIA_UNAVAILABLE", 503);
    return publicMediaSchema.parse({
      id: item.mediaId,
      kind: "image",
      src,
      width: item.width,
      height: item.height,
      alt: item.alt,
    });
  });
  const periodLabel = deriveCatalogPeriodLabel({
    ...(content.dynasty === undefined ? {} : { dynasty: content.dynasty }),
    ...(content.dateText === undefined ? {} : { dateText: content.dateText }),
    ...(content.periodLabel === undefined
      ? {}
      : { storedPeriodLabel: content.periodLabel }),
  });
  const representative =
    media[content.media.findIndex(({ isRepresentative }) => isRepresentative)];
  const projection: CatalogDetailProjection = {
    id: content.catalogId,
    kind,
    title: content.title,
    aliases: content.aliases.map(({ alias }) => alias),
    ...(content.summary === undefined ? {} : { summary: content.summary }),
    ...(periodLabel === undefined ? {} : { periodLabel }),
    ...(content.dynasty === undefined ? {} : { dynasty: content.dynasty }),
    ...(content.dateText === undefined ? {} : { dateText: content.dateText }),
    ...(content.province === undefined ? {} : { province: content.province }),
    ...(content.prefecture === undefined
      ? {}
      : { prefecture: content.prefecture }),
    ...(content.county === undefined ? {} : { county: content.county }),
    ...(content.currentLocation === undefined
      ? {}
      : { currentLocation: content.currentLocation }),
    ...(content.currentCustodian === undefined
      ? {}
      : { currentCustodian: content.currentCustodian }),
    ...(content.description?.state === "VALUE"
      ? { description: content.description.value }
      : {}),
    ...(content.scriptStyle === undefined
      ? {}
      : { scriptStyle: content.scriptStyle }),
    ...(content.transcription === undefined
      ? {}
      : { transcription: content.transcription }),
    ...(content.historicalContext === undefined
      ? {}
      : { historicalContext: content.historicalContext }),
    ...(content.scholarlyResearch === undefined
      ? {}
      : { scholarlyResearch: content.scholarlyResearch }),
    contributors: content.contributors.map(({ name, role, attribution }) =>
      attribution === undefined ? { name, role } : { name, role, attribution },
    ),
    sourceCitations: content.sourceCitations.map((citation) => ({
      label: citation.label,
      ...(citation.citation === undefined
        ? {}
        : { citation: citation.citation }),
      ...(citation.url === undefined ? {} : { url: citation.url }),
      ...(citation.appliesTo === undefined
        ? {}
        : { appliesTo: citation.appliesTo }),
    })),
    media: [],
  };
  return catalogDetailSchema.parse({
    ...mapCatalogDetail(projection),
    ...(representative === undefined
      ? {}
      : { representativeMedia: representative }),
    media,
  });
}

export const editorialPreviewEndpoint: Endpoint = {
  path: "/editorial/preview/:id",
  method: "get",
  handler: async (req) => {
    try {
      const detail = await previewCatalogDetail(req, req.routeParams?.id);
      return Response.json(detail, { headers: privateHeaders });
    } catch (error) {
      const status =
        error instanceof APIError
          ? error.status
          : error instanceof EditorialError
            ? error.status
            : 500;
      return Response.json(
        {
          error:
            status === 422
              ? "PREVIEW_INCOMPLETE"
              : status === 403
                ? "PREVIEW_AUTHORIZATION_REQUIRED"
                : status === 404
                  ? "PREVIEW_UNAVAILABLE"
                  : "PREVIEW_FAILED",
        },
        { status, headers: privateHeaders },
      );
    }
  },
};
