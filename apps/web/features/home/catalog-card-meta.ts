import type { CatalogContributor, CatalogKind } from "@moya/contracts";

export interface CatalogCardMetaInput {
  readonly kind?: CatalogKind | null | undefined;
  readonly periodLabel?: string | undefined;
  readonly contributors?: readonly CatalogContributor[] | undefined;
  readonly scriptStyle?: string | undefined;
}

export interface CatalogCardExcerptInput {
  readonly excerpt?: string | undefined;
  readonly excerptSource?:
    "summary" | "description" | "transcription" | undefined;
  readonly summary?: string | undefined;
}

export interface ResolvedCatalogCardExcerpt {
  readonly text: string;
  readonly isTranscription: boolean;
}

export const formatCatalogContributor = (
  contributor: Pick<CatalogContributor, "name" | "attribution">,
): string =>
  contributor.attribution === "traditional"
    ? `传${contributor.name}`
    : contributor.name;

/**
 * Formats Catalog contributors for card display: prefers calligraphers, falls
 * back to text authors, preserves `传` for traditional attributions, and shows
 * at most two names (appending `等` when more exist).
 */
export const formatCatalogContributorsLabel = (
  contributors?: readonly CatalogContributor[] | undefined,
): string | undefined => {
  if (contributors === undefined || contributors.length === 0) return undefined;
  const calligraphers = contributors.filter(
    (entry) => entry.role === "calligrapher",
  );
  const selected =
    calligraphers.length > 0
      ? calligraphers
      : contributors.filter((entry) => entry.role === "textAuthor");
  if (selected.length === 0) return undefined;
  const names = selected.slice(0, 2).map(formatCatalogContributor).join("、");
  return selected.length > 2 ? `${names}等` : names;
};

export const formatCatalogKindLabel = (
  kind?: CatalogKind | null | undefined,
): string => (kind === "calligraphy" ? "书帖" : "碑刻");

/**
 * Joins the present Catalog bibliographic metadata (`period · contributor ·
 * script`) without falling back to the kind label. Used by the desktop
 * calligraphy colophon rail where `kind · province` already sits at the foot.
 */
export const formatCatalogCardColophon = (
  input: CatalogCardMetaInput,
): string | undefined => {
  const parts = [
    input.periodLabel?.trim() || undefined,
    formatCatalogContributorsLabel(input.contributors),
    input.scriptStyle?.trim() || undefined,
  ].filter((part): part is string => part !== undefined && part !== "");

  return parts.length > 0 ? parts.join(" · ") : undefined;
};

/**
 * Formats the primary single-line metadata (`period · contributor · script`)
 * for phone single-column Catalog cards, falling back to `书帖` / `碑刻` when
 * all three fields are absent. Province stays on the image badge.
 */
export const formatCatalogCardMeta = (input: CatalogCardMetaInput): string =>
  formatCatalogCardColophon(input) ?? formatCatalogKindLabel(input.kind);

/**
 * Resolves a Catalog card's reading excerpt and whether it fell back to
 * `transcription`. Supports enriched `excerpt`/`excerptSource` payloads as well
 * as legacy `CatalogSummary` fixtures supplying only `summary`.
 */
export const resolveCatalogCardExcerpt = (
  input: CatalogCardExcerptInput,
): ResolvedCatalogCardExcerpt | null => {
  const excerpt = input.excerpt?.trim() ?? "";
  if (excerpt !== "") {
    return {
      text: excerpt,
      isTranscription: input.excerptSource === "transcription",
    };
  }
  const summary = input.summary?.trim() ?? "";
  if (summary !== "") {
    return { text: summary, isTranscription: false };
  }
  return null;
};
