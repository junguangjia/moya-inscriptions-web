# admin-mcp-full-control-v1

The gap audit of the Admin MCP against everything the site stores, and the
slices that close it. The earlier programme is
[`admin-mcp-completion-v1`](admin-mcp-completion-v1.md) (Issue #355); its
technical design and frozen Behavior Matrix stay in force, and this page only
adds. How to add an op is in [`admin-mcp-extending`](admin-mcp-extending.md).

Read from the code at `6f421a84` and from the live op index of contract version
2026-12-25, reads only. No Production figure is recorded here. Sections 1 and 2
say what was missing then; slice F1 closes gaps 1 to 5.

- Task record: the `admin-mcp-full-control-v1` Issue.
- Authority:
  [`2026-12-30 Admin MCP full control`](../governance/amendments/2026-12-30-admin-mcp-full-control.md).
  What the Owner decided about private content, accounts, deletion and server
  operations is recorded there, and each waits for its own slice and signature.

## 1. What exists, by kind of record

- **yes**: an op does it now.
- **backend**: an Owner route, a CLI or a stored state does it already; only the
  op is missing.
- **new**: neither exists; it needs Backend or CMS work first.
- **owner**: reserved to the Owner or excluded by the 2026-11-03 amendment.
- **-**: the record has no such state.

| Record                                             | Find           | Read in full          | Create         | Edit             | Publish | Withdraw or hide  | Restore          | Delete                 | Feature  | Queue or list |
| -------------------------------------------------- | -------------- | --------------------- | -------------- | ---------------- | ------- | ----------------- | ---------------- | ---------------------- | -------- | ------------- |
| Catalog record                                     | yes            | yes                   | yes            | yes              | yes     | yes               | yes              | owner                  | yes      | yes           |
| Catalog relation                                   | by record      | yes                   | yes            | -                | -       | -                 | -                | yes                    | -        | yes           |
| Editorial Article                                  | yes            | yes                   | yes            | yes              | yes     | yes               | yes              | owner                  | new      | yes           |
| Article picture of its own                         | new            | new                   | new            | new              | new     | new               | new              | new                    | -        | new           |
| Article collection                                 | yes            | yes                   | yes            | yes              | yes     | yes               | yes              | owner                  | new      | yes           |
| Media (Catalog)                                    | yes            | metadata and image    | yes            | alt              | -       | with its record   | with its record  | owner                  | -        | yes           |
| Deep zoom master                                   | new            | backend               | backend        | backend          | -       | backend (detach)  | backend          | backend (erase)        | -        | backend       |
| **Member Article, live**                           | **by id only** | **new**               | -              | -                | -       | **new**           | **new**          | new                    | new      | **new**       |
| Member Article, pending                            | by id only     | yes                   | -              | -                | yes     | reject            | through its case | -                      | -        | yes           |
| Member work                                        | yes            | yes                   | -              | -                | yes     | yes               | through its case | author only            | yes      | yes           |
| Comment, reply, Thread reply                       | yes            | yes                   | -              | -                | yes     | yes               | through its case | backend (body, thread) | -        | yes           |
| Thread (topic)                                     | yes            | yes                   | yes            | yes              | yes     | yes               | yes              | new                    | by order | yes           |
| Home timeline entry                                | by list        | yes                   | yes            | yes              | yes     | yes               | yes              | new                    | -        | yes           |
| Post on a timeline entry                           | by list        | yes                   | yes            | -                | -       | yes               | yes              | -                      | -        | yes           |
| Member account                                     | yes            | yes, no contact       | owner          | new              | -       | suspend           | through its case | member only            | yes      | yes           |
| Beta access                                        | new            | backend               | -              | -                | -       | backend           | backend          | -                      | -        | new           |
| Registration invitation                            | new            | backend               | backend        | -                | -       | backend           | -                | -                      | -        | backend       |
| Report, notice, appeal                             | yes            | yes, no evidence file | new (by staff) | yes              | -       | decide            | review           | -                      | -        | yes           |
| Direct message                                     | owner switch   | backend, switched off | -              | -                | -       | backend, off      | -                | backend, off           | -        | -             |
| Feedback                                           | by id          | yes                   | -              | new              | -       | -                 | -                | new                    | -        | yes           |
| Publishing job                                     | by id          | yes                   | -              | retry            | -       | backend (abandon) | -                | -                      | -        | yes           |
| Site message to members                            | new            | -                     | new            | -                | new     | -                 | -                | -                      | -        | new           |
| Discover ranking and labels                        | -              | new                   | -              | new              | -       | -                 | -                | -                      | -        | -             |
| Catalog search index                               | -              | backend               | -              | rebuild: backend | -       | -                 | -                | -                      | -        | -             |
| Analytics                                          | -              | yes, raw IP off       | backend        | backend          | -       | -                 | -                | backend                | -        | yes           |
| Policies and limits                                | -              | yes                   | -              | yes              | -       | -                 | -                | -                      | -        | -             |
| Admin account, MCP key, control page, audit record | owner          | owner                 | owner          | owner            | -       | owner             | owner            | owner                  | -        | owner         |

"Through its case" is as designed: a hide with a reason opens a staff case, and
the database refuses to lift it while that case stands
(`community.guard_reporting_restriction`). Today the caller has to know that,
because the refusal answers a bare `STATE_CONFLICT`.

## 2. Gaps, ranked by how often the Owner would need them

Risk: **low** reads or reversible with a receipt; **medium** reversible but seen
by members or many rows; **high** cannot be undone, or carries private data.

| #   | Gap                                                                                              | Where it stands                                                                                                                                                                                         | Risk   | Slice |
| --- | ------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------ | ----- |
| 1   | List, find and read published member Articles                                                    | Backend new. `admin_find` has no text source for them, `admin_get` reads only a pending candidate, and the one list is the pending queue                                                                | low    | F1    |
| 2   | Hide a published member Article and bring it back                                                | Backend half there: `article_documents.reporting_hidden`, its guard trigger and the App role's column grant exist, but only a report's decision sets it, and no op opens a report                       | medium | F1    |
| 3   | The same for an Article whose author has deleted the draft                                       | Needs a migration: `reject_deleted_article_update` refuses every change to such a row, so today not even a report's `hide` takes it down, although the public page stays up                             | medium | F1    |
| 4   | `admin_find` and `admin_get` offer `community.moderate-article-submission` on any member Article | Admin only. It can succeed on a pending candidate alone                                                                                                                                                 | low    | F1    |
| 5   | `admin_preview` seals a run whose content is then refused                                        | Admin only. Its schema marks no field as required, and a preview never asked the collection's own validation                                                                                            | low    | F1    |
| 6   | An editorial Article cannot carry a picture of its own                                           | New: section 4                                                                                                                                                                                          | medium | F3    |
| 7   | Lift one's own hide in one call: work, comment, account                                          | Backend new, small. Meanwhile the refusal can name the case to review                                                                                                                                   | medium | F2    |
| 8   | Delete a comment's body, remove a comment thread                                                 | Backend there; irreversible, so through the run engine                                                                                                                                                  | high   | F2    |
| 9   | Abandon a stopped publishing job; forward a report's text                                        | Backend there; irreversible                                                                                                                                                                             | high   | F2    |
| 10  | Act on every matching record: a list filter as the target of a run                               | `ai/select` is there; the preview answers `NOT_AVAILABLE` to a selector                                                                                                                                 | medium | F2    |
| 10a | Find or preview an answer to a Thread and its replies                                            | Backend new, small: they live in tables of their own since 2026-12-27, which the comment queue reads and `ai/find` and `ai/select` do not                                                               | low    | F2    |
| 11  | Duplicate a Catalog record, an Article, a collection                                             | New in the CMS; Payload's own duplicate is switched off because it would copy a permanent identity                                                                                                      | low    | F4    |
| 12  | Rebuild the Catalog search index and read its state                                              | Backend there as a script                                                                                                                                                                               | low    | F4    |
| 13  | Invitations: list, create, revoke; beta access: revoke, restore                                  | CLI there. Needs the fixed database functions the 2026-11-03 amendment approved                                                                                                                         | medium | F4    |
| 14  | Deep zoom masters: list, status, attach, requeue, limit, detach, erase                           | CLI there (`catalog-master`)                                                                                                                                                                            | medium | F5    |
| 15  | Clear an offensive member name, bio, avatar or cover without suspending the account              | New                                                                                                                                                                                                     | medium | F5    |
| 16  | Open a case as staff, with no member's report behind it                                          | New for a warning; F1 and the works op already open one by hiding                                                                                                                                       | medium | F5    |
| 17  | Feature a member Article, an editorial Article or a collection                                   | New: the featured list holds Catalog records and works alone                                                                                                                                            | low    | F5    |
| 18  | Mark feedback handled                                                                            | New: feedback has no state                                                                                                                                                                              | low    | F5    |
| 19  | Analytics: save and delete a definition, run the prune                                           | Backend there; the prune's own timer is a separate fault (Issue #425)                                                                                                                                   | medium | F6    |
| 20  | Upload cleanup: plan and run                                                                     | CLI there; the run is irreversible                                                                                                                                                                      | high   | F6    |
| 21  | Direct messages, report evidence files, raw IP records, self-only works                          | Each waits for its Owner-only switch, and the first three have no op behind the switch yet                                                                                                              | high   | F7    |
| 22  | A message from the site to its members; Discover ranking control                                 | New product features, not a missing op                                                                                                                                                                  | medium | none  |
| 23  | Byte channel: original download, canonical export, report CSV, rendered preview, local import    | Withdrawn with the transfer door on 2026-11-29. `admin_view_media` answers images, and uploads go by a signed address. Proposed: stay withdrawn, except a bounded report CSV as text if it is asked for | medium | none  |

## 3. Slice F1: member Articles

One new Owner route family on the existing operator boundary, three reads and
one write, and the two corrections in the Admin MCP.

| Route                                                         | Op                                                | Class      |
| ------------------------------------------------------------- | ------------------------------------------------- | ---------- |
| `GET /internal/community/articles`                            | `list.member_articles`, `community.read-articles` | read       |
| `GET /internal/community/articles/:id`                        | `community.read-article`, `admin_get`             | read       |
| `POST /internal/community/articles/:id/visibility`            | `community.moderate-article`                      | reversible |
| `GET /internal/community/ai/find`, source `article_documents` | `admin_find`                                      | read       |
| `GET /internal/community/ai/count`, source `articles`         | `view: "count"` of the list                       | read       |

Behavior Matrix:

| Case                                                 | Behaviour                                                                                                                                                                                                      | Must stay                                                                                                                                     |
| ---------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------- |
| List member Articles                                 | Submitted ones only, newest publication or submission first, by state (`published`, `hidden`, `pending`, `withdrawn`), author, id or words of the title and author; totals and counts by state; numbered pages | A draft never submitted, or taken back into one, is not listed, counted or named; nor is anything of a deleted account                        |
| Read one                                             | Its public revision, hidden or not, with title and document; the pending candidate beside it as today                                                                                                          | The author's working copy is never read. A withdrawn Article answers its facts and no document                                                |
| `admin_find` by a word of the title                  | Finds published, hidden and pending ones by the revision's title                                                                                                                                               | A working title of a live draft matches nothing                                                                                               |
| Hide                                                 | The public page, lists, discussion entry and media leave public reads; a staff case with the reason opens; the author is told and can appeal                                                                   | The author's draft, the revisions and the published pointer are untouched                                                                     |
| A candidate waits beside a public revision           | `document` is the public text and `candidateDocument` the candidate's, each named; a long submission's way on leads to the candidate's                                                                         | A decision on a candidate is never offered the public text in its place                                                                       |
| Restore                                              | Public again when only staff hides stood; those cases close as overturned with the reason, and the author is told                                                                                              | A decision on a member's report is never lifted here: `STATE_CONFLICT`, and `restrictions` on the Article's own read names the case to review |
| An appeal overturns the hide                         | Public again once no decision stands, even where the author has submitted or edited since; the same for a report's hide                                                                                        | Another decision that still stands keeps it hidden                                                                                            |
| What the receipt and the audit row keep              | Id, state, version and the closed cases: no title and no name                                                                                                                                                  | They outlive a deleted account                                                                                                                |
| Hide or restore again                                | `ALREADY_SET`: no new version, case or message                                                                                                                                                                 | -                                                                                                                                             |
| Same request again after a lost answer               | The stored receipt, `replayed`                                                                                                                                                                                 | Another command under the same key is refused                                                                                                 |
| Version moved                                        | `STATE_CONFLICT`, nothing written                                                                                                                                                                              | -                                                                                                                                             |
| Never published, or withdrawn by its author          | Refused, nothing written                                                                                                                                                                                       | Nothing here publishes what the author took back                                                                                              |
| The author publishes again while hidden              | Stays hidden                                                                                                                                                                                                   | -                                                                                                                                             |
| The author has deleted the draft of a public Article | Hide and restore work as on any other                                                                                                                                                                          | The ended draft stays ended: no other change to the row is admitted                                                                           |
| A waiting candidate uses an item of a self-only work | The write answers `SELF_ONLY_OWNER_REVIEW`, as a decision on that candidate does; once the Owner decides it, the page can be hidden                                                                            | Reads name no item address                                                                                                                    |
| `admin_find` and `admin_get` actions                 | Pending: decide the submission. Published: hide. Hidden: restore. Withdrawn: none                                                                                                                              | An op that cannot succeed is never offered                                                                                                    |
| `admin_preview` of an Article or collection save     | Runs the collection's own field rules on each target; a refused field answers `INPUT_INVALID` by its path, `required` or `content_invalid`, and no run is written                                              | A preview writes no record; no value leaves; the save keeps its own checks; a Catalog's content is checked by its contract as before          |
| Owner's credential and AI credential                 | The same routes; the audit row names `owner` or `ai-admin`                                                                                                                                                     | `automation` reaches none of them; a reviewer only reads                                                                                      |

## 4. Proposal: pictures of an Article's own

Today `coverCatalog` and `sections[].imageCatalog` name a published Catalog
record, and `media.ingest_*` always asks for a `catalogId`, so a news item shows
a stand-in picture or none. The proposal keeps both and adds a third source.

1. A picture is a row of the existing `media` collection with a use of its own,
   `article`, so storage, hashing, the size limits, the renditions worker and
   the signed upload address stay one system. It holds no `catalogId` and never
   shows in the archive, search or deep zoom.
2. It is refused without its rights: `credit` (who made it, shown on the page),
   `licence` from a fixed list (own work, permission given, CC BY, CC BY-SA, CC0
   or public domain, press picture), and `sourceUrl` where it came from
   elsewhere. CC BY and CC BY-SA also need the licence's address.
3. An Article's cover and each section take either a Catalog record, as today,
   or one such picture, never both. Publishing checks that it is ready, as
   Catalog media is checked, and withdrawing the Article withdraws it when no
   other Article uses it.
4. `media.ingest_start` takes `use: "article"` in place of `catalogId`. The
   public Article answer gains the credit and licence beside the image, as an
   optional field, so clients that do not know it keep working.
5. Order: contracts and CMS migration, worker and publication, public answer and
   Web credit line, then the ops. Android, iOS and HarmonyOS show the credit in
   their own tasks.

It needs a CMS migration and changes a public contract, so it is its own slice
and its own Owner approval.
