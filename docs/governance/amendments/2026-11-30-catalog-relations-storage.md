# Owner Amendment — Catalog relations, photo roles, evidence and private objects

- Status: Signed by the Owner on 2026-11-30 (「两个都签」: the signature of this
  amendment and the acceptance, for now, of the derived filter view's read cost
  in section 5, item 4, answered together). Production release authority was not
  given with it.
- Effective date: at the merge of the `catalog-relations-storage-v1` PR.
- Authority: the Owner's decisions of 2026-11-29 recorded in Issue #430 (section
  1), the Owner's 「全部推进」 of 2026-11-30 for #429, and the task record Issue
  #438 r1 (`catalog-relations-storage-v1`, step B of #429).
- Applies to: Admin (Payload CMS), the CMS database, the Public read path and
  Web, in Development and Production. This amendment authorizes code, two CMS
  migrations, the runtime grants on the new tables, one optional public field
  and the derived Web filters below. Each Production deployment, migration and
  grant run stays a separate Owner approval under the 2026-08-24 amendment.

## 1. Owner decisions (Issue #430, 2026-11-29)

1. Relations between Catalog records are stored on the server as structured
   data: record A, relation type, record B, queryable from both records; not in
   prose, not as a JSON
   document. 「用最干净和合适的方式，主要是为了以后的算法铺路」.
2. Photo roles in two layers, both optional (empty = 未指定): 拍摄范围 from
   fixed options (环境 / 整体 / 局部 / 展签或说明牌 / 其他), and 物件部位 as
   free tags (碑阳, 碑阴, 碑额, 志盖, 卷首, 题跋, 印章 …) with no fixed list
   yet.
3. Uploaded content is the Owner's final content; the server stores no certainty
   tiers. 「我确认上传的时候肯定都是我认为不用再改的时候」.
4. Evidence (依据) is uploaded and stored privately, never public.
5. Objects without a Catalog entry (environment views, paintings, stone animals)
   are stored too, not public at first.
6. 「传某某」 enters the filters: filtering by a person also finds records
   traditionally attributed to that person, and the record still shows 传.
7. PR #269 is closed, not merged (2026-11-29); its branch is kept.

Also recorded in #430, under 发现的问题 and 仍待处理 rather than as a decision:
`filterMetadata` is empty on published records even when 朝代 has a value; the
cause is to be found and fixed.

The vocabulary is the intake manifest's (`scripts/intake/manifest.py`, `SCOPES`
and `RELATIONS`, format version 1), so the later upload (#429 step D) maps one
to one.

## 2. What the writer decided under those decisions (the signature confirms them)

These are design choices, not the Owner's words.

1. **Relations** are a new Admin-only Payload collection `catalog-relations`
   (table `catalog_relations`): `source` and `target` are foreign keys to two
   Catalog records, `type` is one of the six manifest types, `note` is optional
   text (≤ 4,000 UTF-16 units). Both endpoints are indexed, so either record
   finds its relations. Database constraints: no self relation; one row per
   (source, type, target); the four symmetric types
   (同文异载体, 同一件的不同部分, 同处, 相关) are stored once with the smaller
   record id first. A directed type reads "source is the rubbing / copy of
   target". The Owner writes relations; a reviewer (the 2026-11-30 read-only
   Admin reviewer amendment) reads them like every Catalog record and writes
   none; automation accounts neither read nor write them. No relation is public
   in this step. No further types are proposed now; a
   directed 子件→整体 or 志盖→志石 can be added later by migration when a real
   case needs one.
2. **Photo roles** are two optional fields on each image row of a record:
   `scope` (the five options) and `parts` (up to 20 tags, each one line of at
   most 80 UTF-16 units; an empty list clears them). They are part of the
   record's editorial content, so they are versioned with the record. No public
   view, API or page reads them.
3. **Evidence** is an optional list of up to 200 short texts (≤ 8,000 UTF-16
   units each; an empty list clears it) on the record, next to the existing
   private 内部备注. No public view, API or page reads it. An Admin MCP read
   (`admin_get`) shows it to the Owner and the operator AI; text read that way
   reaches that AI client's model provider, as the 2026-11-03 amendment states
   for MCP reads. The text limits here are at least twice the manifest's
   code-point limits, so every manifest that passes `intake.py validate` fits
   even when every character is outside the BMP (common in inscription names).
   The manifest also accepts empty and untrimmed texts and any number of them;
   the upload (#429 step D) trims each text, drops empty ones, and refuses a
   record with more than 200 rather than cut the list.
4. **Objects without a Catalog entry** are Catalog records of a new private kind
   `object` (物件，未入目录). Such a record has the same images, roles, evidence
   and relations as any record, so one table holds every node of the relation
   graph. It can never be published: the publish path and the publish approval
   refuse it (`OBJECT_NOT_PUBLISHABLE`), the draft preview refuses it
   (`PREVIEW_OBJECT_NOT_PUBLIC`), and a database CHECK forbids a published
   `object` row or version. Public views read only published rows, so no public
   view, API, search, sitemap or page can show it. Making such a thing public
   later is a kind change on that record under its own decision. The public
   `CatalogKind` stays `inscription | calligraphy`. Alternative considered: a
   separate private collection for objects. It would need polymorphic relation
   endpoints and a second home for images (a media master today belongs to one
   Catalog record), so it was not chosen.
5. **传** is an optional `attribution: "traditional"` on a contributor. Web
   Detail shows 「传张旭」 under 书者 or 撰文者; the name itself is stored
   without 传. Existing names that contain 传 in their text are not rewritten.
6. **Filters.** The root cause of item 7: Phase 4 made `filterMetadata` a
   separate hand-entered group (「仅录入资料证实的值；不从标题或名字猜测」) and
   no import, editor, MCP or publish path fills it, so every record published
   through the normal flow keeps all five dimensions 未提供. The published
   `catalog_discovery` view now derives each dimension from the record's own
   structured fields when that dimension was left 未提供: 朝代 → dynasty;
   contributors by role, 传 included → textAuthor and calligrapher; 省级地域 →
   originalRegion; 书体 → script. A field that is 未知 gives 未知. A value
   longer than 80 characters or on several lines gives no token. A dimension
   filled by hand still wins. Nothing is copied into stored rows, so the fix
   applies to every published record as soon as the migration runs, with no
   backfill.

## 3. Rule classification (Constitution section 20)

The rationale for every MODERNIZE is section 1.

| Rule                                                                                                 | Citation                                                                       | Class                  | Effect                                                                                                                                                                                                                                                                                                                                                                                                                                          | What stays                                                                                                                 |
| ---------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------ | ---------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| Approved formal Catalog kinds are `inscription` and `calligraphy`; future kinds need their own scope | Constitution section 19, "Product, scope, and delivery"                        | MODERNIZE, narrow      | One private editorial kind `object` that can never be published                                                                                                                                                                                                                                                                                                                                                                                 | Public kinds unchanged; no public kind, page or route is added                                                             |
| Do not prematurely build future domains (knowledge graph, painting domain expansion)                 | Constitution section 6                                                         | MODERNIZE, narrow      | Typed relations between records and private object records, on the Owner's explicit decision                                                                                                                                                                                                                                                                                                                                                    | No Person, Place or Institution domain; no graph engine; no public relation surface                                        |
| Unapproved Public Contract expansion is a STOP                                                       | Constitution section 17, item 2                                                | MODERNIZE              | `CatalogContributor.attribution?: "traditional"` (optional, additive)                                                                                                                                                                                                                                                                                                                                                                           | Every other public DTO and route unchanged                                                                                 |
| Unapproved DB migration is a STOP                                                                    | Constitution section 17, item 3                                                | MODERNIZE              | Two CMS migrations: the `object` enum value alone, then the rest                                                                                                                                                                                                                                                                                                                                                                                | Database changes only through migrations; no existing row rewritten                                                        |
| Filter metadata is hand-entered verified values only                                                 | Phase 4 (`apps/admin/src/fields/editorial-fields.ts`, field 经核实的筛选信息)  | MODERNIZE              | Derived from the record's own structured fields when a dimension is 未提供                                                                                                                                                                                                                                                                                                                                                                      | A hand-filled dimension wins; token rules (NFKC, one line, ≤ 80) unchanged; options still from published inscriptions only |
| Draft → approval → publish; revisions; delivery intents                                              | 2026-09-07 P2-04 amendment                                                     | PRESERVE               | New fields are versioned editorial content; empty new lists are omitted, so existing content fingerprints and approvals stay valid                                                                                                                                                                                                                                                                                                              | No new publish path                                                                                                        |
| T02 current UI authority                                                                             | Constitution section 2                                                         | PRESERVE               | Detail presentation mapping prefixes 传 to an attributed name                                                                                                                                                                                                                                                                                                                                                                                   | No layout or interaction change                                                                                            |
| Public reads only through published views; runtime roles get explicit grants                         | `apps/admin/src/published/views.ts`; `infra/development/grant-cms-runtime.sql` | PRESERVE, scope stated | The CMS runtime role gets the usual grants on the five new tables and their sequences; the public reader gets none                                                                                                                                                                                                                                                                                                                              | No public view selects evidence, roles, relations or `object` rows                                                         |
| MCP reads reach the AI client's model provider                                                       | 2026-11-03, section 2                                                          | PRESERVE, scope stated | `admin_get` shows evidence, roles and the `object` kind like other private fields. The existing `editorial.save-draft` (MCP and REST) now also writes evidence, scope, parts and 传 and can create `object` drafts, automation accounts included within their scope. A save writes each top-level field it names; a media list replaces the whole list, so a photo sent without scope or parts loses them, and a left-out evidence list is kept | No new Admin MCP op (those are #355's, later)                                                                              |

## 4. Behavior Matrix

| Scenario                                         | Development                                                                           | Production                       | Must preserve                                                                                                                                            |
| ------------------------------------------------ | ------------------------------------------------------------------------------------- | -------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Web filter by 朝代 / 撰文者 / 书者 / 地区 / 书体 | Published inscriptions with those structured fields appear in the options and results | Same after the release           | Hand-filled dimensions win; 未知 / 未提供 keep their meaning. A structured 不适用 or cleared field derives nothing, so it counts as 未提供 in the filter |
| A contributor marked 传                          | Detail shows 「传张旭」; filtering by 张旭 finds the record                           | Same                             | An unmarked contributor shows exactly as today                                                                                                           |
| An `object` record                               | Visible and editable in Admin; publish, approval and preview refused                  | Never visible publicly           | No public view, API, search or page changes                                                                                                              |
| Photo roles, evidence, relations                 | Editable in Admin, stored                                                             | Stored, Admin and Admin MCP only | Not in the Public API or Web                                                                                                                             |

## 5. Release notes for the later Production step (not authorized here)

1. Order: the CMS migrations, then the CMS runtime grant script for the new
   tables, then Web, then Backend and Admin. Web goes no later than Backend and
   Admin, because an older Web parses Detail strictly and would reject a
   contributor that carries `attribution`; no contributor is marked 传 until
   both are live. The Public API query works before the migrations (a missing
   column reads as no attribution).
2. Rollback of the second migration keeps `catalog_contributors` and its grants
   (the column reads NULL); the new tables and their grants go away. The
   `object` enum value stays after a rollback (PostgreSQL cannot drop one
   value), and the first migration adds it with `IF NOT EXISTS`, so both run
   again after a rollback. Rollback refuses while a record uses `object`, and it
   does so before the second migration drops anything. A CMS test runs this
   down-and-up sequence on the real schema in a transaction it rolls back.
3. Open coordination with #355: Draft PR #413 adds a test that requires every
   later migration to be plain extractable SQL with no `.json` snapshot. This
   PR's second migration adds a Payload collection, which needs its `.json`
   snapshot for later `migrate:create` diffs, and installs two views from shared
   SQL constants. Whichever of the two PRs merges second must settle this (an
   exemption for collection migrations, or inlined view SQL); it is not settled
   here. Draft PR #412's release tool refuses the second migration (it uses
   `sql.raw`), so the release carrying this PR uses the ordinary
   `payload migrate` path unless #412 changes. PR #442 merged first; this PR's
   migrations were renamed to `20261130_130000_catalog_object_kind` and
   `20261130_130022_catalog_relations_storage`, so they sort after its
   `20261130_120000_reviewer_role`, and the `.json` snapshot was regenerated on
   top of it. The release must also raise `ADMIN_MCP_CONTRACT_VERSION`, because
   the save-draft input and the `admin_get` output change.
4. The derived `catalog_discovery` view costs more per full read than the
   hand-entered one: about 170 ms against 33 ms per scan of 10,000 synthetic
   records on PG16. The Owner accepted this for now on 2026-11-30; storing the
   derived tokens at publication instead is an allowed follow-up if the cost
   shows in practice.
