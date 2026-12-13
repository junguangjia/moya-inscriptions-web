import type { CatalogDetailPresentation } from "./catalog-detail-presentation";

export interface DetailReadingSectionItem {
  readonly key: string;
  readonly label: string;
}

const SECTION_LABELS = {
  description: "简介",
  transcription: "释文",
  historicalContext: "背景",
  scholarlyResearch: "研究",
} as const;

const nonEmptyText = (value: string | undefined): string | undefined => {
  const trimmed = value?.trim();
  return trimmed === undefined || trimmed === "" ? undefined : trimmed;
};

/**
 * Returns the ordered navigable sections strictly inside the 详情 reading area
 * (never duplicating 评论/题跋). Absent sections are omitted completely.
 */
export const buildDetailReadingSections = (
  detail: CatalogDetailPresentation,
): readonly DetailReadingSectionItem[] => {
  const sections: DetailReadingSectionItem[] = [];

  if (detail.contentType === "work") {
    const hasWorkBody = (detail.sections ?? []).some(
      (section) => section.key === "description" && section.text.trim() !== "",
    );
    const hasLead =
      nonEmptyText(detail.title) !== undefined ||
      hasWorkBody ||
      (detail.firstPublishedAt !== null &&
        detail.firstPublishedAt !== undefined);
    if (hasLead) sections.push({ key: "overview", label: "正文" });
    if (detail.authorship !== undefined)
      sections.push({ key: "authorship", label: "性质" });
    return sections;
  }

  const hasLead =
    nonEmptyText(detail.title) !== undefined ||
    nonEmptyText(detail.periodLabel) !== undefined ||
    nonEmptyText(detail.summary) !== undefined ||
    detail.aliases.length > 0;
  if (hasLead) sections.push({ key: "overview", label: "题要" });

  if (
    detail.facts.some(
      (fact) => fact.label.trim() !== "" && fact.value.trim() !== "",
    )
  )
    sections.push({ key: "facts", label: "档案" });

  for (const section of detail.sections ?? []) {
    if (section.text.trim() === "") continue;
    sections.push({ key: section.key, label: SECTION_LABELS[section.key] });
  }

  if (detail.sourceCitations.length > 0)
    sections.push({ key: "sources", label: "来源" });

  return sections;
};
