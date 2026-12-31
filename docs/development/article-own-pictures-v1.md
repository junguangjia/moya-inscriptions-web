# article-own-pictures-v1

An editorial Article, news or academic, carries pictures of its own: official
ones, pictures from other material, or the house's. It is slice F3 of
[`admin-mcp-full-control-v1`](admin-mcp-full-control-v1.md) and replaces the
proposal in section 4 there.

- Task record: Issue #553.
- Authority:
  [`2026-12-31 pictures of an Article's own`](../governance/amendments/2026-12-31-article-own-pictures.md).

## 1. Design

**One image system.** A picture is a row of the `media` collection whose `use`
is `article`. Upload, hashing, size limits, the signed staging address, the
renditions worker and the published store are the ones a Catalog original uses.
The worker and the Backend's image path are not changed: they read three CMS
views by media id and object key, and the pictures join those views.

| View                                                                                     | What a picture adds                                                                                                                                                                  |
| ---------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `catalog_media` (what is public)                                                         | One row while a published Article shows it. `catalog_id` is NULL and it is never representative, so no reader by record, which is every archive, search and deep zoom read, meets it |
| `catalog_delivery_prepare_media`, `catalog_delivery_live_prepare_media` (what to render) | One row per request, from the table `article_picture_requests`; an ended one is a header with no picture                                                                             |
| `article_entries`, `article_sections`                                                    | `cover_picture` / `image_picture` (image facts, credit, source, licence) and the title of a lending Catalog record                                                                   |

**Rights.** `credit` (who made or holds it) and `source` (where it was taken
from: a site, a book and page) are required, `sourceUrl` is optional, and
`rightsState` is one of: `own_work`, `permission_given`, `cc_by`, `cc_by_sa`,
`cc0`, `public_domain`, `press_picture`, `official_unconfirmed`,
`other_unconfirmed`. The last two are for an official picture and for one from
other material whose permission nobody has confirmed; they are accepted.
`licenceUrl` is required for CC BY and CC BY-SA and refused where there is no
licence. An address that carries a credential or a signature is refused, because
readers follow it. These facts can be corrected later with
`media.update_metadata`, and a published page shows the correction at once; the
image itself never changes.

**The way to readers.** A draft save by the Owner or the operator AI that shows
a picture asks for its public copy (a request, good for 7 days, renewed by a
later save, and asked again when a release has changed the render recipes,
because the worker takes no request of others). The worker's next pass renders
it and copies it to the published store under an address nobody has been told.
An Article is published only once every picture it shows is `ready`, so a
published page never waits for one. When no published Article shows a picture
any more, its request ends and the worker takes the copy back.

A picture's state is `ready`, `preparing` (asked for, not done), `not_requested`
(after a withdrawal, or once a request lapsed: save the draft again, or run
`article.prepare_pictures`) or `unavailable` (the Backend did not answer). The
worker looks every five minutes, so a new picture usually takes five to ten.

**The public answer.** `GET /v1/community/editorial/articles/{articleId}` with
the request header `x-yoyi-article-credits: 1` answers
`ArticleDetailWithCredits`: `coverCredit`, and `imageCredit` on each section.
Without the header it answers `ArticleDetail`, unchanged. The released Web reads
that shape strictly and would refuse the whole Article over one more key, so the
new fields are asked for by name instead of being added. A cover reaches every
client in the `cover` it reads today.

## 2. Doing it

Through the Admin MCP:

1. `media.ingest_start` with `use: "article"` and
   `picture: {credit, source, sourceUrl?, rightsState, licenceUrl?}` in place of
   `catalogId`; PUT the bytes to the address it answers; `admin_preview` and
   `admin_execute_irreversible` of `media.ingest_complete`. Its answer names the
   row `id`.
2. `editorial.save-article-draft` with `coverImage: <id>`, or `image: <id>` in a
   section. Replace with another id; remove with `null`. To take over from a
   Catalog record's picture send `coverCatalog: null` in the same save.
3. `article.picture_status` until `ready` is true.
4. `article.publish`. On an Article that is already public, 2 to 4 change its
   picture with no withdrawal: readers keep the old one until the publish.

By hand in the Admin the same works: 图片素材 → 新建, 用途「文章配图」,
with 图片说明, 署名, 来源 and 权利状态; then 封面图片 or 插图图片 in the
Article, chosen from the list or uploaded there. Once one of a place's two
fields is filled the other is hidden. A refusal is a sentence in Chinese with
its code in brackets. Publishing before the picture is ready is refused with
`ARTICLE_PICTURE_NOT_READY`; wait and publish again, or, after a withdrawal,
save the draft first. A thumbnail shows once the worker has rendered the
picture; until then the list shows its description.

Two older faults of the Admin stood in the way and are repaired here, for a
Catalog original as well: the Owner could not open the empty upload form,
because the create rule asked for a record nobody had chosen yet, and a click on
a title in the picture picker opened that picture and lost the form that asked.

## 3. Behavior Matrix

Development and Production behave the same, except that
`CMS_CATALOG_DIRECT_PUBLISH=on`, a Development switch, lets a person publish
ahead of the pictures as it does for a Catalog record.

| Scenario                                                          | Behaviour                                                                                                                                                                                                                                                                            | Must preserve                                                |
| ----------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------ |
| Upload without credit, source or rights state                     | Refused by field, before an address is signed                                                                                                                                                                                                                                        | A Catalog original's upload is unchanged                     |
| Official picture or one from other material, permission not known | Accepted as `official_unconfirmed` / `other_unconfirmed`                                                                                                                                                                                                                             | Readers are told no licence                                  |
| The Owner opens the empty upload form                             | Opens; saving it without a record, or without the use and its facts, is refused                                                                                                                                                                                                      | `automation` and a reviewer are still not offered it         |
| `automation` or a reviewer                                        | Cannot create a picture, attach, replace or remove one, or ask for its copy; a reviewer sees the row in the Admin. `automation` still edits the text around pictures, moves sections and their pictures about, and publishes a revision the Owner approved for it, pictures included | Their existing access                                        |
| A description typed with a space at either end                    | Stored without it; a row that still breaks the readers' rule is not published                                                                                                                                                                                                        | One Article never fails the public list for the others       |
| A picture in a Catalog record                                     | Refused                                                                                                                                                                                                                                                                              | Archive, search and deep zoom hold Catalog originals alone   |
| Draft save that shows a picture                                   | Asks for its public copy once; a save that changes only text asks for nothing                                                                                                                                                                                                        | Nothing public names it                                      |
| Backend unreachable at a save                                     | The draft is saved and nothing is asked; the next save asks                                                                                                                                                                                                                          | A draft is never lost to it                                  |
| Preview of a save                                                 | Refuses a missing row, a Catalog original as an own picture, and two sources for one place, by path                                                                                                                                                                                  | A preview writes nothing                                     |
| Preview of a publish, and the publish                             | Refuse while a picture is not ready, by path; the same requestId works later                                                                                                                                                                                                         | A published page never lacks its picture                     |
| Picture of a published Article changed or removed                 | No withdrawal; readers keep the old one until the publish, then the old copy goes                                                                                                                                                                                                    | —                                                            |
| An earlier version with a picture restored                        | The restored draft asks for the picture's copy like a save                                                                                                                                                                                                                           | A restore never publishes                                    |
| Two Articles show one picture                                     | It stays public until both let go                                                                                                                                                                                                                                                    | —                                                            |
| Withdrawal                                                        | The picture leaves public reads at once and the copy a minute or two later                                                                                                                                                                                                           | The row and the original stay                                |
| Credit, source or rights corrected                                | Published pages say it at once; an edit on facts read before is refused                                                                                                                                                                                                              | The image, its id and its use never change                   |
| Reader on Web                                                     | 「图：署名 · 来源：来源」 under a cover or section picture, with a licence where there is one; 「图片来自本站资料：题名」 under a Catalog one                                                                                                                                        | An academic Article's Catalog cover stays on its card alone  |
| Client that does not ask for credits                              | Today's answer, key for key                                                                                                                                                                                                                                                          | Released Web, Android, iOS and HarmonyOS keep showing covers |
| News card without a cover on Web                                  | The text alone, as tall as its text; no grey box. A topic card keeps its dark ground                                                                                                                                                                                                 | Cards with a cover and their large and compact order         |
| Approval given before the release                                 | Still names the same content                                                                                                                                                                                                                                                         | The fingerprint of an Article without own pictures           |

## 4. What it costs to release

1. **CMS migration** `20261231_100000_article_own_pictures`: adds columns, one
   table, and appends to five views. It rewrites no row and drops nothing. Then
   `infra/development/grant-cms-runtime.sql` for the new table; the views keep
   their grants.
2. **Backend**, after the migration: it reads the new columns. The media worker
   does not change; its own release is not needed.
3. **Admin**, after the Backend.
4. **Web**, whenever: until then covers show and credits do not.

`CMS_CATALOG_INGEST` has to be on for an upload through MCP; an upload by hand
does not need it.

Going back: an earlier Backend and Admin run on the new schema. An earlier Admin
does not know the picture fields, so do not edit an Article that has one with
it.

## 5. Not done here

- The Android, iOS and HarmonyOS readers show the picture without its credit
  until each asks for it with the header.
- An Article Collection's cover is still a Catalog record's.
- A list answer carries no credit.
- Uploading by hand goes through the Admin (40 MiB); the signed address is for
  MCP and the REST route.
