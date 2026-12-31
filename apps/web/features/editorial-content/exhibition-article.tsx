import {
  ARTICLE_BOOKING_NEED_LABELS,
  exhibitionDatesText,
} from "../../lib/public-api/article-exhibition";
import type { ArticleExhibition, ArticleWork } from "@moya/contracts";
import type { ReactNode } from "react";
import styles from "./exhibition-article.module.css";

/** Today where the reader is, as the contract writes a day. */
const today = (): string => {
  const now = new Date();
  return [now.getFullYear(), now.getMonth() + 1, now.getDate()]
    .map((part) => String(part).padStart(2, "0"))
    .join("-");
};

/**
 * What a visitor needs to know, in a few lines under the title, and the museum's own
 * entry for tickets or booking (article-exhibition-v1). A fact the museum does not give
 * has no line. Once the exhibition is over there is nothing left to book.
 */
export function ExhibitionFacts({
  exhibition,
}: {
  exhibition: ArticleExhibition;
}) {
  const { venue, hall, hours, admission, booking, closesOn } = exhibition;
  const closed = closesOn !== null && closesOn < today();
  const need = booking.need && ARTICLE_BOOKING_NEED_LABELS[booking.need];
  const facts: readonly (readonly [string, string | null])[] = [
    ["展期", `${exhibitionDatesText(exhibition)}${closed ? "（已闭幕）" : ""}`],
    ["地点", [venue, hall].filter(Boolean).join("，")],
    ["开放时间", hours],
    ["票价", admission],
    ["预约", [need, booking.note].filter(Boolean).join("，") || null],
  ];
  return (
    <section
      className={styles.facts}
      aria-label="参观信息"
      data-exhibition-facts={closed ? "closed" : "open"}
    >
      <dl>
        {facts.map(
          ([name, value]) =>
            value && (
              <div key={name}>
                <dt>{name}</dt>
                <dd>{value}</dd>
              </div>
            ),
        )}
      </dl>
      {booking.link && !closed && (
        <a
          className={`yoyi-button ${styles.entry}`}
          href={booking.link.url}
          rel="noreferrer noopener"
          target="_blank"
        >
          {booking.link.label}
        </a>
      )}
    </section>
  );
}

const GROUP_LABELS: Readonly<Record<ArticleWork["role"], string>> = {
  highlight: "重点藏品",
  more: "其他看点",
};

/**
 * One exhibited work, open from its picture to its last paragraph. `first` opens the
 * group of its role with the group's name.
 */
export function ExhibitedWork({
  name,
  work,
  first,
  figure,
  paragraphs,
}: {
  name: string | null;
  work: ArticleWork;
  first: boolean;
  figure: ReactNode;
  paragraphs: readonly string[];
}) {
  const maker = [work.artist, work.date].filter(Boolean).join(" · ");
  return (
    <>
      {first && <h3 className={styles.group}>{GROUP_LABELS[work.role]}</h3>}
      <section className={styles.work} data-exhibited-work={work.role}>
        {work.role === "highlight" && figure}
        {name && <h4>{name}</h4>}
        {maker && <p className={styles.maker}>{maker}</p>}
        {work.onView && <p className={styles.onView}>{work.onView}</p>}
        {work.role === "more" && figure}
        {paragraphs.map((paragraph, index) => (
          <p key={index}>{paragraph}</p>
        ))}
      </section>
    </>
  );
}
