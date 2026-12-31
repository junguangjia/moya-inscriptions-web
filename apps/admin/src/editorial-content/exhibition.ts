/**
 * The exhibition a news Article reports on, and the works its sections are about
 * (article-exhibition-v1). The form and the Admin MCP hold both in the shape readers
 * get them (`ArticleExhibition`, `ArticleWork` of the public contract), with null where
 * nothing is said.
 */
import {
  ARTICLE_BOOKING_NEED_LABELS,
  ARTICLE_HIGHLIGHTS_MAXIMUM,
  articleBookingNeedSchema,
  articleExhibitionSchema,
  articleWorkRoleSchema,
  articleWorkSchema,
} from "@moya/contracts/internal/editorial";
import type { Field, TextFieldSingleValidation } from "payload";

import { EditorialError } from "../editorial/errors";
import { linkCarriesCredential } from "../editorial/link-credential";
import { httpsUrl } from "./https-url";

type Content = Readonly<Record<string, unknown>>;

const day: TextFieldSingleValidation = (value) =>
  !value || articleExhibitionSchema.shape.opensOn.safeParse(value).success
    ? true
    : "请写成 2027-01-03 这样的日期";

/** Readers follow it: an address copied with its token would hand the token out. */
const bookingUrl: TextFieldSingleValidation = (value) =>
  value && linkCarriesCredential(value)
    ? "链接里带有登录或签名参数，请换成公开地址"
    : httpsUrl(value);

const text = (
  name: string,
  label: string,
  maxLength: number,
  description?: string,
): Field => ({
  name,
  type: "text",
  label,
  maxLength,
  ...(description ? { admin: { description } } : {}),
});

/** A news Article alone has them: the academic reader shows neither. */
const inNews = (data: Partial<Content>) => data.presentation !== "academic";

export const exhibitionField: Field = {
  name: "exhibition",
  type: "group",
  label: "展览信息",
  admin: {
    condition: inNews,
    description:
      "展讯填写，显示在文章顶部。以馆方公布的为准，查不到的留空。不是展讯就全部留空。",
  },
  fields: [
    {
      type: "row",
      fields: [
        {
          name: "opensOn",
          type: "text",
          label: "开始日期",
          admin: { placeholder: "2026-12-19" },
          validate: day,
        },
        {
          name: "closesOn",
          type: "text",
          label: "结束日期",
          admin: {
            placeholder: "2027-03-22",
            description: "馆方没有公布就留空。",
          },
          validate: day,
        },
      ],
    },
    text("venue", "地点", 80, "只写馆名，例如：上海博物馆东馆。"),
    text("hall", "展厅", 60, "楼层和展厅，例如：二楼中国历代书画馆。"),
    text(
      "hours",
      "开放时间",
      120,
      "一两行写清时间和闭馆日，其余写进正文的参观提醒。",
    ),
    text("admission", "票价", 100),
    {
      name: "booking",
      type: "group",
      label: "购票或预约",
      fields: [
        {
          name: "need",
          type: "select",
          label: "是否预约",
          options: articleBookingNeedSchema.options.map((value) => ({
            value,
            label: ARTICLE_BOOKING_NEED_LABELS[value],
          })),
          admin: { description: "馆方没有说明就留空。" },
        },
        text(
          "note",
          "说明",
          100,
          "例如：带身份证件原件，从 B1 层东门进入；或馆方小程序的名称。",
        ),
        {
          name: "link",
          type: "group",
          label: "官方入口",
          admin: { description: "只用馆方自己发布的地址，没有就留空。" },
          fields: [
            text("label", "按钮文字", 20),
            {
              name: "url",
              type: "text",
              label: "链接（仅 https）",
              maxLength: 500,
              validate: bookingUrl,
            },
          ],
        },
      ],
    },
  ],
};

export const workField: Field = {
  name: "work",
  type: "group",
  label: "展品",
  admin: {
    condition: inNews,
    description: "这一段讲一件展品时填写，章节标题写作品名称。",
  },
  fields: [
    {
      name: "role",
      type: "select",
      label: "位置",
      options: [
        { label: "重点藏品（大图，排在最前）", value: "highlight" },
        { label: "其他看点", value: "more" },
      ] satisfies {
        label: string;
        value: (typeof articleWorkRoleSchema.options)[number];
      }[],
    },
    text("artist", "作者", 80),
    text("date", "年代", 80),
    text(
      "onView",
      "展出时间",
      120,
      "只展一段时间的才写，例如：2月9日至2月28日展出。",
    ),
  ],
};

const filled = (value: unknown): string | null =>
  typeof value === "string" && value.trim() !== "" ? value.trim() : null;
const groupOf = (value: unknown): Content =>
  value !== null && typeof value === "object" ? (value as Content) : {};
const anyFilled = (group: Content): boolean =>
  Object.values(group).some((value) =>
    value !== null && typeof value === "object"
      ? anyFilled(value as Content)
      : value !== null && value !== undefined,
  );

/** The stored group as readers would get it, unchecked; null when nothing is filled. */
export const storedExhibition = (value: unknown) => {
  const group = groupOf(value);
  const booking = groupOf(group.booking);
  const link = groupOf(booking.link);
  const label = filled(link.label);
  const url = filled(link.url);
  const exhibition = {
    opensOn: filled(group.opensOn),
    closesOn: filled(group.closesOn),
    venue: filled(group.venue),
    hall: filled(group.hall),
    hours: filled(group.hours),
    admission: filled(group.admission),
    booking: {
      need: filled(booking.need),
      note: filled(booking.note),
      link: label === null && url === null ? null : { label, url },
    },
  };
  return anyFilled(exhibition) ? exhibition : null;
};

export const storedWork = (value: unknown) => {
  const group = groupOf(value);
  const work = {
    role: filled(group.role),
    artist: filled(group.artist),
    date: filled(group.date),
    onView: filled(group.onView),
  };
  return anyFilled(work) ? work : null;
};

/**
 * A client clears a group with null, which Payload does not take for one. A row that
 * does not name its work is left as it came.
 */
export const withEmptyGroups = (content: Content): Record<string, unknown> => {
  const noWork = { role: null, artist: null, date: null, onView: null };
  const { exhibition, sections } = content;
  const booking = groupOf(groupOf(exhibition).booking);
  return {
    ...content,
    ...(exhibition === undefined
      ? {}
      : {
          exhibition: {
            opensOn: null,
            closesOn: null,
            venue: null,
            hall: null,
            hours: null,
            admission: null,
            ...groupOf(exhibition),
            booking: {
              need: null,
              note: null,
              ...booking,
              link: { label: null, url: null, ...groupOf(booking.link) },
            },
          },
        }),
    ...(Array.isArray(sections)
      ? {
          sections: sections.map((section: unknown) =>
            section !== null && typeof section === "object" && "work" in section
              ? { ...section, work: { ...noWork, ...groupOf(section.work) } }
              : section,
          ),
        }
      : {}),
  };
};

const refuse = (field: "exhibition" | "sections", words: string): never => {
  throw new EditorialError("CONTENT_INVALID", 422, [field], words);
};

/** A published page has every fact it needs, and its most important works first. */
export const assertExhibitionPublishable = (content: Content): void => {
  const exhibition = storedExhibition(content.exhibition);
  const sections = Array.isArray(content.sections)
    ? (content.sections as Content[]).map((section) => ({
        name: filled(section.heading),
        paragraphs: String(section.body ?? "").split(/\n[ \t]*\n+/u).length,
        pictured: Boolean(section.image ?? section.imageCatalog),
        work: storedWork(section.work),
      }))
    : [];
  const works = sections.filter(({ work }) => work !== null);
  if (content.presentation === "academic") {
    if (exhibition !== null) refuse("exhibition", "学术文章没有展览信息");
    if (works.length > 0) refuse("sections", "学术文章的章节不能标为展品");
    return;
  }
  if (exhibition !== null) {
    if (!articleExhibitionSchema.safeParse(exhibition).success)
      refuse(
        "exhibition",
        "展览信息要有开始日期和地点；官方入口的按钮文字和链接要一起填",
      );
    if (
      exhibition.closesOn !== null &&
      exhibition.closesOn < exhibition.opensOn!
    )
      refuse("exhibition", "结束日期早于开始日期");
    // A client that knows no exhibitions reads the visit as one section more.
    if (sections.length > 39) refuse("sections", "展讯最多 39 段");
  }
  if (
    works.some(
      ({ name, work }) =>
        name === null || !articleWorkSchema.safeParse(work).success,
    )
  )
    refuse("sections", "展品要选位置，并在章节标题写名称");
  // Its artist and dates are one paragraph more to a client that reads them in the text.
  if (works.some(({ paragraphs }) => paragraphs > 399))
    refuse("sections", "一件展品的正文最多 399 段");
  const highlights = works.filter(({ work }) => work!.role === "highlight");
  if (highlights.length > ARTICLE_HIGHLIGHTS_MAXIMUM)
    refuse("sections", `重点藏品最多 ${ARTICLE_HIGHLIGHTS_MAXIMUM} 件`);
  if (highlights.some(({ pictured }) => !pictured))
    refuse("sections", "重点藏品要有插图");
  if (
    sections
      .slice(0, highlights.length)
      .some((s) => s.work?.role !== "highlight")
  )
    refuse("sections", "重点藏品要排在所有段落最前");
};
