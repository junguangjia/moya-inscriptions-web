import {
  ARTICLE_BOOKING_NEED_LABELS,
  articleCollectionDetailSchema,
  articleCollectionPageSchema,
  articleDetailSchema,
  articleDetailWithCreditsSchema,
  articleDetailWithExhibitionSchema,
  articlePageSchema,
  articlePageWithExhibitionsSchema,
  exhibitionDatesText,
} from "@moya/contracts/schemas";

import type { ArticleDetailRecord } from "../ports/editorial-content-read-port.js";
import type {
  ArticleCollectionDetail,
  ArticleCollectionPage,
  ArticleDetail,
  ArticleDetailWithCredits,
  ArticleDetailWithExhibition,
  ArticleExhibition,
  ArticlePage,
  ArticlePageWithExhibitions,
  ArticleWork,
} from "@moya/contracts";

/**
 * The editorial read DTOs are validated against the public Contracts at the
 * application boundary; the runtime schemas stay inside this mapper.
 */
export const parseArticlePage = (value: unknown): ArticlePage =>
  articlePageSchema.parse(value);
export const parseArticlePageWithExhibitions = (
  value: unknown,
): ArticlePageWithExhibitions => articlePageWithExhibitionsSchema.parse(value);
export const parseArticleDetail = (value: unknown): ArticleDetail =>
  articleDetailSchema.parse(value);
export const parseArticleDetailWithCredits = (
  value: unknown,
): ArticleDetailWithCredits => articleDetailWithCreditsSchema.parse(value);
export const parseArticleDetailWithExhibition = (
  value: unknown,
): ArticleDetailWithExhibition =>
  articleDetailWithExhibitionSchema.parse(value);
export const parseArticleCollectionPage = (
  value: unknown,
): ArticleCollectionPage => articleCollectionPageSchema.parse(value);
export const parseArticleCollectionDetail = (
  value: unknown,
): ArticleCollectionDetail => articleCollectionDetailSchema.parse(value);

/** One paragraph for each thing a visitor needs to know. */
const visitText = ({
  venue,
  hall,
  hours,
  admission,
  booking,
  ...days
}: ArticleExhibition): string =>
  [
    `展期：${exhibitionDatesText(days)}`,
    `地点：${[venue, hall].filter(Boolean).join("，")}`,
    hours && `开放时间：${hours}`,
    admission && `票价：${admission}`,
    (booking.need || booking.note) &&
      `预约：${[booking.need && ARTICLE_BOOKING_NEED_LABELS[booking.need], booking.note].filter(Boolean).join("，")}`,
    booking.link && `${booking.link.label}：${booking.link.url}`,
  ]
    .filter(Boolean)
    .join("\n\n");

const workText = ({ artist, date, onView }: ArticleWork): string =>
  [artist, date, onView].filter(Boolean).join(" · ");

/**
 * The same Article for a client that does not ask for exhibitions: what stands in the
 * fields is read in the text, the works in their sections and the visit at the end.
 */
export const withExhibitionInText = (
  record: ArticleDetailRecord,
): ArticleDetailRecord => ({
  ...record,
  sections: [
    ...record.sections.map((section) =>
      section.work
        ? {
            ...section,
            body: `${workText(section.work)}\n\n${section.body}`,
          }
        : section,
    ),
    ...(record.exhibition
      ? [
          {
            heading: "参观信息",
            body: visitText(record.exhibition),
            image: null,
            imageCaption: null,
          },
        ]
      : []),
  ],
});
