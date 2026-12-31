import type { EditorialDraft } from "@moya/contracts/internal/editorial";
import { APIError, type PayloadRequest } from "payload";

import { canEditCatalog } from "../editorial/access";
import { isArticlePicture } from "./article-picture";

/**
 * Catalog revisions embed metadata; only registered media may enter them, with the
 * registered facts. A media row's `catalogId` is the image's home: the record it was
 * first uploaded under, which its storage key, upload session and automation scope
 * keep using. Another record may list the image (shared images, amendment
 * 2026-12-02 section 2 item 2) when the actor may edit the home record: the Owner
 * and the operator AI always, an automation account only inside its scope.
 *
 * `access: "read"` is for a view that changes nothing (the draft preview, which a
 * reviewer may open): the lookup's read access alone decides there, so a reviewer
 * sees a shared image. An automation account cannot read an image whose home is
 * outside its scope, so its preview of a record listing one is refused
 * (MEDIA_REFERENCE_INVALID). Every save, publish and delivery step keeps the
 * default.
 */
export async function validateCatalogMedia(
  req: PayloadRequest,
  candidate: EditorialDraft,
  options: { publishing: boolean; access?: "write" | "read" },
): Promise<void> {
  const homeAllowed = (home: string) =>
    home === candidate.catalogId ||
    options.access === "read" ||
    canEditCatalog(req, home);
  const incoming = candidate.media;
  for (let offset = 0; offset < incoming.length; offset += 100) {
    const slice = incoming.slice(offset, offset + 100);
    const result = await req.payload.find({
      collection: "media",
      overrideAccess: false,
      req,
      depth: 0,
      limit: 100,
      where: { mediaId: { in: slice.map(({ mediaId }) => mediaId) } },
      select: {
        mediaId: true,
        use: true,
        catalogId: true,
        objectKey: true,
        width: true,
        height: true,
        sha256: true,
        rights: true,
        orderConfidence: true,
      },
    });
    const registered = new Map(result.docs.map((doc) => [doc.mediaId, doc]));
    for (const media of slice) {
      const stored = registered.get(media.mediaId);
      if (
        !stored ||
        // A picture of an Article's own enters no Catalog record.
        isArticlePicture(stored) ||
        !homeAllowed(stored.catalogId) ||
        stored.objectKey !== media.objectKey ||
        stored.width !== media.width ||
        stored.height !== media.height ||
        !/^[a-f0-9]{64}$/.test(stored.sha256) ||
        (stored.rights ?? undefined) !== media.rights ||
        (stored.orderConfidence ?? undefined) !== media.orderConfidence
      ) {
        throw new APIError(
          options.publishing
            ? "MEDIA_PUBLICATION_REFERENCE_INVALID"
            : "MEDIA_REFERENCE_INVALID",
          400,
        );
      }
    }
  }
}
