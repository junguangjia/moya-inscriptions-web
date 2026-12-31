# article-exhibition-v1

A news Article that reports on an exhibition says first what a visitor needs to
know, then shows the most important works large, then the rest.

- Task record: Issue #555.
- Authority:
  [`2026-12-31 exhibitions in news`](../governance/amendments/2026-12-31-article-exhibition.md).

## 1. The page, from top to bottom

1. Title, byline, then a few short lines: 展期, 地点, 开放时间, 票价, 预约, and
   under them one button to the museum's own page for tickets or booking.
2. The introduction, if there is one.
3. 重点藏品: one to three works, first, each with a large picture, its name, its
   artist and date, and why it is worth seeing.
4. 其他看点: the other works in order. One that is on view for a part of the run
   says when.
5. Sections that are not about one work, such as 参观提醒, then the sources.

Everything is open: nothing is folded away behind a control. Picture credits
stay under each picture.

## 2. Interface for clients

`GET /v1/community/editorial/articles/{articleId}` with the request header

```http
x-yoyi-article-exhibition: 1
```

answers `ArticleDetailWithExhibition`. It is `ArticleDetailWithCredits`
(`coverCredit`, and `imageCredit` on each section) and two fields more, always
present and possibly null:

```jsonc
{
  // … every field of ArticleDetailWithCredits …
  "exhibition": {
    "opensOn": "2026-06-27", // YYYY-MM-DD, a day at the museum, no zone
    "closesOn": "2027-01-03", // or null: the museum has published no last day
    "venue": "大都会艺术博物馆第五大道主馆", // the museum alone
    "hall": "210至216展厅", // floor or room, or null
    "hours": "…", // or null
    "admission": "…", // or null
    "booking": {
      "need": "none", // none | optional | required, or null: museum does not say
      "note": "…", // or null
      "link": { "label": "官网购票", "url": "https://…" }, // or null
    },
  },
  "sections": [
    {
      "heading": "《…》", // the work's name when `work` is there
      "paragraphs": ["…"],
      "image": {}, // PublicMedia or null, as before
      "imageCaption": null,
      "imageCredit": {}, // as before
      "work": {
        "role": "highlight", // highlight | more
        "artist": "王铎（1592—1652）", // or null
        "date": "1641年", // or null
        "onView": "2月9日至2月28日展出", // or null: the whole run
      },
    },
    { "heading": "参观提醒", "paragraphs": ["…"], "work": null },
  ],
}
```

Rules a client can rely on:

- `sections` is already in reading order. Works with `role: "highlight"` come
  first, there are at most three, and each was published with a picture. Do not
  sort. Show 「重点藏品」 before the first of them and 「其他看点」 before the
  first `more`.
- `image` can still be null, as everywhere: a picture with no complete rendition
  is left out. Then the work shows without it.
- `exhibition` is null on every other Article, and `work` on every section that
  is not about one work. Show those as today.
- Leave out a line whose value is null. Do not write 「未知」.
- 地点 is `venue`, then `hall` after a 「，」. A card, a map or a calendar takes
  `venue` alone.
- The lines are short: `venue` has at most 80 characters, `hall` 60, `hours`
  120, `admission` 100, `note` 100 and the button 20.
- 展期 is written `2026年6月27日至2027年1月3日`; within one year the second year
  is left out; without `closesOn` it is `2026年11月27日起`. In TypeScript this
  is `exhibitionDatesText`.
- 预约 is written from `need` as `none` 不用预约, `optional`
  不用预约，可提前购票, `required` 需要预约 (`ARTICLE_BOOKING_NEED_LABELS`),
  then `note`. With both null there is no line.
- `booking.link` is always https and always the museum's own. Open it in the
  system browser or an in-app browser sheet. Once `closesOn` has passed, do not
  show the button; the page says 「已闭幕」 beside the dates.
- When the cover is the same picture as one in `sections` (same media `id`), do
  not show it a second time above the text.
- Accept unknown keys, so that a later field does not break a released app.

**In a list**, `GET /v1/community/editorial/articles` with the same header
answers `ArticlePageWithExhibitions`: each item is an `ArticleSummary` with the
whole `exhibition` object above, or null. An exhibition that cannot be read is
null there and does not cost the other items. Without the header the list is
`ArticlePage`, unchanged. An Article Collection's members carry no exhibition.

**Clients that do not send the header** get the shape they get today, and the
same facts as text: a line such as 「王铎 · 1641年 · 2月9日至2月28日展出」 opens
the section of a work, and a section 「参观信息」 with one paragraph for each
fact closes the Article. A client that starts to send the header must therefore
show `exhibition` itself, because that section is then not there.

`x-yoyi-article-credits: 1` keeps its meaning. With both headers the answer is
the one above. A Backend that does not know the new header answers as if it were
not sent, so a client can send both from now on and read the two fields as
optional.

## 3. Where it is kept

`articles.exhibition` and `articles.sections[].work` are groups of plain columns
in the CMS, empty for every Article that exists. The views `article_entries` and
`article_sections` append one jsonb column each, in the public shape.

Through the Admin MCP, `editorial.save-article-draft` takes `exhibition` and
`work` in the shape above, whole or null. By hand they are the
tab 「展览信息」and the group 「展品」 in a section.

A publish is refused, with a sentence in Chinese, when the exhibition has no
first day or no venue, ends before it starts, or has half a link; when a work
has no name or no place; when there are more than three highlights, one without
a picture, or one that is not at the front; and when an academic Article has
either.

An Article without them keeps its fingerprint, so an approval given earlier
still names the same content.

## 4. Release

1. CMS migration `20261231_220346_article_exhibition`: adds columns and appends
   to two views. No new table, so no grant changes.
2. Backend, after the migration: it reads the new columns.
3. Admin.
4. Web, after the Backend. An earlier Web keeps working and reads the facts as
   text.
5. The content of the news items, through the Admin MCP.

Going back: an earlier Backend, Admin and Web run on the new schema. While an
earlier Backend answers, an Article that has an exhibition shows neither the
facts of the visit nor the artist and date of its works, because no text it
knows holds them. An earlier Admin does not know the new fields, so do not edit
an Article that has them with it. The migration's `down` refuses while any
Article, draft or kept version has them.
