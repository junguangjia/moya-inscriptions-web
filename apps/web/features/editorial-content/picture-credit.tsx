"use client";
import type {
  ArticlePictureCredit,
  ArticlePictureLicence,
} from "@moya/contracts";
import styles from "./picture-credit.module.css";

const LICENCE_LABELS: Readonly<Record<ArticlePictureLicence["code"], string>> =
  {
    "cc-by": "CC BY",
    "cc-by-sa": "CC BY-SA",
    cc0: "CC0",
    "public-domain": "公有领域",
  };

const Linked = ({ url, text }: { url: string | null; text: string }) =>
  url === null ? (
    text
  ) : (
    <a href={url} rel="noreferrer noopener" target="_blank">
      {text}
    </a>
  );

/**
 * Who made a picture and where it came from, for a reader. A picture lent by a Catalog
 * record says so, so it does not read as what the Article reports on. A licence is named
 * only where the picture has one.
 */
export function PictureCredit({
  credit,
}: {
  credit: ArticlePictureCredit | null;
}) {
  if (credit === null) return null;
  return (
    <span className={styles.credit} data-picture-credit={credit.type}>
      {credit.type === "catalog" ? (
        `图片来自本站资料：${credit.title}`
      ) : (
        <>
          图：{credit.credit} · 来源：
          <Linked url={credit.sourceUrl} text={credit.source} />
          {credit.licence && (
            <>
              {" · "}
              <Linked
                url={credit.licence.url}
                text={LICENCE_LABELS[credit.licence.code]}
              />
            </>
          )}
        </>
      )}
    </span>
  );
}
