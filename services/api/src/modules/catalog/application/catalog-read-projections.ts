import type {
  CatalogCitationScope,
  CatalogContributorRole,
  CatalogId,
  CatalogKind,
  MediaId,
} from "@moya/contracts";

/** Matches `WORK_EXCERPT_MAXIMUM` in `@moya/contracts/schemas` without a runtime transport import. */
const CATALOG_CARD_EXCERPT_MAXIMUM = 160;

export type CatalogFieldState =
  "VALUE" | "UNSUPPLIED" | "UNKNOWN" | "NOT_APPLICABLE" | "CLEAR";

export interface CatalogStatefulTextProjection {
  readonly state: CatalogFieldState;
  readonly value?: string;
}

/**
 * The context class of a Catalog rendition (unified media pipeline, CW4):
 * `card` (thumb, cover), `display` (the anchor) or `zoom` (viewer, full).
 */
export type CatalogMediaRenditionLevel = "card" | "display" | "zoom";

/**
 * One ready rendition of a published Catalog image, named by its opaque
 * delivery key (never a storage key); the URL resolver turns the key into
 * a delivery URL.
 */
export interface CatalogMediaRenditionProjection {
  readonly key: string;
  readonly width: number;
  readonly height: number;
  readonly contentType: "image/webp" | "image/jpeg";
  readonly level: CatalogMediaRenditionLevel;
}

export interface CatalogMediaProjection {
  readonly id: MediaId;
  readonly position: number;
  readonly isRepresentative: boolean;
  readonly kind: "image";
  readonly alt: string;
  readonly width: number;
  readonly height: number;
  readonly objectKey: string;
  /**
   * Ready renditions of the image's Catalog asset, ascending by size; absent
   * when the reader has no delivery facts for it.
   */
  readonly renditions?: readonly CatalogMediaRenditionProjection[];
  /** Loading colour of an opaque image whose Catalog asset is ready. */
  readonly placeholderColor?: string;
}

/**
 * catalog-deep-zoom-v1: the frame of a published image's complete block set
 * (every block listed by the published-blocks view, in exact geometry).
 */
export interface CatalogZoomFrameProjection {
  readonly width: number;
  readonly height: number;
}

/**
 * The opaque delivery keys of one published image's complete block set, in
 * row-major order, with its frame.
 */
export interface CatalogZoomBlocksProjection extends CatalogZoomFrameProjection {
  readonly keys: readonly string[];
}

export type CatalogCardExcerptSource =
  "summary" | "description" | "transcription";

export interface CatalogCardExcerpt {
  readonly excerpt: string;
  readonly excerptSource: CatalogCardExcerptSource;
}

export interface CatalogListItemProjection {
  readonly id: CatalogId;
  readonly kind: CatalogKind;
  readonly title: string;
  readonly aliases: readonly string[];
  readonly summary?: string;
  readonly periodLabel?: string;
  readonly province?: CatalogStatefulTextProjection;
  readonly contributors?: readonly CatalogContributorProjection[];
  readonly scriptStyle?: CatalogStatefulTextProjection;
  readonly excerpt?: string;
  readonly excerptSource?: CatalogCardExcerptSource;
  readonly representativeMedia?: CatalogMediaProjection;
}

export interface CatalogContributorProjection {
  readonly name: string;
  readonly role: CatalogContributorRole;
  /** 传: shown before the name; absent for a plain credit. */
  readonly attribution?: "traditional";
}

export interface CatalogSourceCitationProjection {
  readonly label: string;
  readonly citation?: string;
  readonly url?: string;
  readonly appliesTo?: readonly CatalogCitationScope[];
}

export interface CatalogDetailProjection extends CatalogListItemProjection {
  readonly dynasty?: CatalogStatefulTextProjection;
  readonly dateText?: CatalogStatefulTextProjection;
  readonly province?: CatalogStatefulTextProjection;
  readonly prefecture?: CatalogStatefulTextProjection;
  readonly county?: CatalogStatefulTextProjection;
  readonly currentLocation?: CatalogStatefulTextProjection;
  readonly currentCustodian?: CatalogStatefulTextProjection;
  readonly description?: string;
  readonly contributors?: readonly CatalogContributorProjection[];
  readonly scriptStyle?: CatalogStatefulTextProjection;
  readonly transcription?: CatalogStatefulTextProjection;
  readonly historicalContext?: CatalogStatefulTextProjection;
  readonly scholarlyResearch?: CatalogStatefulTextProjection;
  readonly sourceCitations: readonly CatalogSourceCitationProjection[];
  readonly media: readonly CatalogMediaProjection[];
}

export interface CatalogListPageProjection {
  readonly items: readonly CatalogListItemProjection[];
  readonly total: number;
  readonly page: number;
  readonly pageSize: number;
  readonly totalPages: number;
}

const renderableTextField = (
  field?: CatalogStatefulTextProjection,
): string | undefined => (field?.state === "VALUE" ? field.value : undefined);

export const deriveCatalogPeriodLabel = (input: {
  readonly dynasty?: CatalogStatefulTextProjection;
  readonly dateText?: CatalogStatefulTextProjection;
  readonly storedPeriodLabel?: string;
}): string | undefined => {
  if (input.storedPeriodLabel !== undefined) {
    return input.storedPeriodLabel;
  }

  const dynasty = renderableTextField(input.dynasty);
  const dateText = renderableTextField(input.dateText);

  if (dynasty !== undefined && dateText !== undefined) {
    return `${dynasty} · ${dateText}`;
  }
  if (dynasty !== undefined) {
    return dynasty;
  }
  if (dateText !== undefined) {
    return dateText;
  }
  return undefined;
};

const trimCatalogExcerpt = (value: string | undefined): string | undefined => {
  if (value === undefined) return undefined;
  const cleaned = value.trim();
  if (
    cleaned === "" ||
    cleaned.includes("\u0000") ||
    /[\uD800-\uDFFF]/u.test(cleaned)
  ) {
    return undefined;
  }
  const sliced = [...cleaned]
    .slice(0, CATALOG_CARD_EXCERPT_MAXIMUM)
    .join("")
    .trim();
  return sliced === "" ? undefined : sliced;
};

/**
 * Derive a card reading excerpt for official Catalog records in strict
 * priority order: `summary` → `description` → `transcription`. Non-VALUE
 * stateful fields are ignored.
 */
export const deriveCatalogCardExcerpt = (input: {
  readonly summary?: string | undefined;
  readonly description?: string | undefined;
  readonly transcription?: CatalogStatefulTextProjection | string | undefined;
}): CatalogCardExcerpt | undefined => {
  const summary = trimCatalogExcerpt(input.summary);
  if (summary !== undefined) {
    return { excerpt: summary, excerptSource: "summary" };
  }
  const description = trimCatalogExcerpt(input.description);
  if (description !== undefined) {
    return { excerpt: description, excerptSource: "description" };
  }
  const transcriptionRaw =
    typeof input.transcription === "string"
      ? input.transcription
      : renderableTextField(input.transcription);
  const transcription = trimCatalogExcerpt(transcriptionRaw);
  if (transcription !== undefined) {
    return { excerpt: transcription, excerptSource: "transcription" };
  }
  return undefined;
};
