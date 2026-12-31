import { articlesWithPicturesViewsSql } from "./article-pictures";

/**
 * article-exhibition-v1: the published Article views answer the exhibition an Article
 * reports on and the work a section is about, each as one jsonb in the shape readers
 * get it, or null. A blank field reads as nothing said.
 */

const said = (column: string) => `NULLIF(btrim(${column}), '')`;

const exhibitionJsonSql = `CASE WHEN ${said("a.exhibition_opens_on")} IS NOT NULL
    THEN jsonb_build_object(
      'opensOn', ${said("a.exhibition_opens_on")}, 'closesOn', ${said("a.exhibition_closes_on")},
      'venue', ${said("a.exhibition_venue")}, 'hall', ${said("a.exhibition_hall")}, 'hours', ${said("a.exhibition_hours")},
      'admission', ${said("a.exhibition_admission")},
      'booking', jsonb_build_object(
        'need', a.exhibition_booking_need::text, 'note', ${said("a.exhibition_booking_note")},
        'link', CASE WHEN ${said("a.exhibition_booking_link_url")} IS NOT NULL
          THEN jsonb_build_object('label', ${said("a.exhibition_booking_link_label")},
            'url', ${said("a.exhibition_booking_link_url")}) END)) END`;

const workJsonSql = `CASE WHEN s.work_role IS NOT NULL
    THEN jsonb_build_object('role', s.work_role::text, 'artist', ${said("s.work_artist")},
      'date', ${said("s.work_date")}, 'onView', ${said("s.work_on_view")}) END`;

/**
 * Both columns are appended, so CREATE OR REPLACE keeps the views' grants and a Backend
 * that does not know them reads as before. The migration holds this text as it stands;
 * a unit test keeps the two equal.
 */
export const articlesWithExhibitionViewsSql = articlesWithPicturesViewsSql
  .replace(
    " AS cover_picture\n",
    () => ` AS cover_picture,\n  ${exhibitionJsonSql} AS exhibition\n`,
  )
  .replace(
    " AS image_picture\n",
    () => ` AS image_picture,\n  ${workJsonSql} AS work\n`,
  );
