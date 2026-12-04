# Owner Amendment — Catalog intake upload: part-of, shared images, relation and upload ops

- Status: Signed by the Owner on 2026-12-02 (「签字」). Merges, Production
  releases, configuration changes and any upload to Production stay separate
  approvals.
- Effective date: at that merge.
- Authority: the Owner's decisions of 2026-12-02 on Issue #429 step D, quoted in
  section 1, and the task record Issue #454 r1 (`catalog-intake-upload-v1`).
- Applies to: Admin (Payload CMS), the CMS database, Admin MCP and its
  contracts, the local intake tool `scripts/intake`, tests and documentation, in
  Development and Production. It authorizes code, two CMS migrations and the
  Admin MCP ops below. Each Production deployment, migration and configuration
  change (including turning on `CMS_CATALOG_INGEST`, its signer and the staging
  lifecycle) stays a separate Owner approval under the 2026-08-24 amendment, and
  so does any upload to Production.

## 1. Owner decisions (2026-12-02)

Asked as options with consequences and a recommendation; the answers are final.

1. The intake manifest's `parent` (a sub-object inside a site, such as one
   inscription on a cliff face): **a new directed relation type**, added by
   migration.
2. A photo that shows several objects: **change the server so one image can
   belong to several Catalog records** (not one copy per record, not the main
   object only).
3. The write channel for the upload: **new Admin MCP ops** for writing relations
   and for uploading image bytes, not the Admin REST routes with a key.
4. The byte path: **direct to storage with a signed, single-use staging
   address** (the existing Catalog ingest path), not the chunked upload through
   the Admin.
5. Photo-level text: **visible text (可见文字) is uploaded** as evidence of each
   record that shows the photo; AI observations stay local.
6. Scope: 「注意我们现在做的是工程和流程，不需要真的把本地的内容全部上传，可以用一次跑测试」.
   This amendment and its task build the engineering and the process; one test
   run on a small subset proves them. Uploading the whole local batch is not
   part of it.

Applied from earlier Owner words and not asked again: uploads are compressed
copies (「40M以上都太大了」, 「做一下压缩，在不影响移动端可察觉的画质」), with
HEIC converted and orientation fixed; certainty tiers never leave the machine
(2026-11-30 amendment, section 1 item 3); everything uploaded is the Owner's
final content.

## 2. What the writer decided under those decisions (the signature confirms them)

These are design choices, not the Owner's words.

1. **`part-of`** (是…的一部分 / 有部分) is a seventh relation type, directed:
   the source is the sub-object, the target is the whole. A record has at most
   one whole (a unique index on the source for this type), and a chain of
   `part-of` never loops back (`RELATION_CYCLE`, checked under a lock when a
   relation is written). It is private like every relation. The intake manifest
   keeps `parent` as its own field and its format version 1; the upload writes
   each `parent` as one `part-of` relation. This amends the 2026-11-30
   amendment, section 2 item 1, which left such a type for "when a real case
   needs one": the first intake batch has hundreds.
2. **Shared images.** A record's own image list (`catalogs_media`, already
   indexed by media id) is the link between records and images, and it already
   carries each record's position, representative flag, alt text, scope and
   parts. The image row's `catalogId` now means the record the image was first
   uploaded under (its home); its storage key, upload session and automation
   scope keep using it. Another record may list the image when the saving actor
   may edit the home record (the Owner and the operator AI may edit every
   record; an automation account only within its scope). Consequences:
   - An image is public only through a published record that lists it. A private
     `object` record that lists the same image is never shown, and its scope,
     parts and alt text are never read publicly.
   - Withdrawing one record removes only that record's public rows. The image
     stays public while another published record lists it.
   - A deep-zoom master belongs to the image. Detaching or erasing it affects
     every record that shows the image, and its preview lists those records.
   - Images still cannot be deleted. No new table and no migration are needed
     for this item. This rewrites the 2026-11-30 amendment's remark that "a
     media master today belongs to one Catalog record".
3. **Relation ops** for the Owner and the operator AI only (reviewers and
   automation accounts are refused):
   - `relation.create`, reversible: an identical existing relation is returned
     unchanged;
   - `relation.delete`, irreversible, because relations have no versions and the
     note is lost;
   - `list.relations`, a read by record.
4. **Upload ops** wrap the existing Catalog ingest path; the bytes go from the
   caller's machine straight to the staging store and never pass through the
   Admin or the MCP connection:
   - `media.ingest_start`, reversible and binding nothing, returns the image
     when it is already registered, or an upload ticket: one staging address
     bound to one key, the exact length and checksum, no overwrite, valid for
     minutes;
   - `media.ingest_complete`, irreversible: one new media id is one target,
     under the 2026-11-03 rules (preview, then execution; above the threshold,
     one Owner confirmation per run);
   - `media.ingest_abandon`, reversible;
   - `media.ingest_verify`, a read. Every upload op answers `NOT_AVAILABLE`
     while `CMS_CATALOG_INGEST` is off. The ingest limits stay as they are (file
     size, hourly budgets, open uploads). `admin_whoami` reports an upload-only
     byte channel. Download stays off.
5. **The upload command** is `python3 scripts/intake/intake.py upload <batch>`.
   - Dry-run by default; writing needs `--execute`, and Production also needs an
     explicit flag naming the Owner's approval.
   - It may be limited to a subset of objects.
   - It reads only an Owner-accepted export, keeps a local journal and resumes
     from the server's state.
   - It creates drafts only: it never publishes, approves or prepares delivery.
   - Each object becomes a private `object` draft, unless a later manifest names
     a Catalog kind.
   - Each record's `catalogId` and `sourceId` are derived from the batch id and
     the object key by a domain-separated hash, and each `mediaId` from the
     photo's content hash, so the same photo in a later batch is shared rather
     than uploaded again. The `sourceId` field's rule against ids derived from
     names does not apply to these: they come from stable keys, not from names.
   - Evidence lines come from the object's evidence, known facts and sources,
     plus the visible text of its photos. Each line is trimmed by JavaScript
     rules, empty lines are dropped, and an object with more than 200 lines or a
     line over the limit stops the whole run before any write. Candidates and
     open questions go to the private 内部备注 (at most 2,000 UTF-16 units; any
     overflow becomes evidence lines with the same prefixes).
   - Certainty, certainty reasons and AI observations are not uploaded.
   - No key, password or staging address is ever printed or written to the
     journal.

## 3. Rule classification (Constitution section 20)

The rationale for every MODERNIZE is section 1.

| Rule                                                                                                   | Citation                                                                             | Class                  | Effect                                                                                    | What stays                                                                                            |
| ------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------ | ---------------------- | ----------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------- |
| No further relation types until a real case needs one                                                  | 2026-11-30 catalog relations, section 2 item 1                                       | MODERNIZE              | One directed type `part-of`, at most one whole, no cycles                                 | The six types and their rules unchanged; no public relation surface                                   |
| A media master belongs to one Catalog record                                                           | 2026-11-30 catalog relations, section 2 item 4; `apps/admin/src/media/validation.ts` | MODERNIZE              | One image may be listed by several records; `catalogId` is its home                       | Images immutable and content-addressed; no image deletion; automation scope by home                   |
| Unapproved DB migration is a STOP                                                                      | Constitution section 17, item 3                                                      | MODERNIZE              | Two CMS migrations: the `part-of` enum value alone, then the one-whole index              | Database changes only through migrations; no existing row rewritten                                   |
| Relation writes are outside MCP parity until #355 adds them                                            | 2026-11-29 consolidation; `apps/admin/src/admin-mcp/surfaces.ts`                     | MODERNIZE              | `relation.create`, `relation.delete`, `list.relations`                                    | Owner and operator AI only; reviewers read relations in the Admin as before                           |
| No local companion; file work uses the existing upload paths and MCP keeps reading and writing records | 2026-11-29 consolidation, section 2 item 3                                           | MODERNIZE, narrow      | The existing ingest path gains four MCP ops; the upload command calls them                | No transfer door, no companion, no `files_*` tools, no download channel                               |
| Signed or token URLs never reach logs or agent context                                                 | 2026-10-04 line 81; 2026-11-03 Behavior Matrix                                       | MODERNIZE, narrow      | A short-lived, single-key staging address appears only in the `media.ingest_start` result | It never reaches audit rows, receipts, logs or the journal; every other signed address rule unchanged |
| Irreversible operations: preview, threshold, one Owner confirmation per run                            | 2026-11-03 sections 1 and 5                                                          | PRESERVE               | `media.ingest_complete` and `relation.delete` follow them                                 | Threshold and confirmation unchanged                                                                  |
| Draft → approval → publish                                                                             | 2026-09-07 P2-04 amendment                                                           | PRESERVE               | The upload creates drafts only                                                            | No new publish path                                                                                   |
| MCP reads reach the AI client's model provider                                                         | 2026-11-03 section 2                                                                 | PRESERVE, scope stated | `list.relations` and the upload results are read like other private fields                | No model call from Admin or Backend                                                                   |

## 4. Behavior Matrix

| Scenario                                                  | Development                                                                                                                     | Production             | Must preserve                                 |
| --------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------- | ---------------------- | --------------------------------------------- |
| `intake.py upload <batch>` without `--execute`            | Lists what would be created and every refusal; writes nothing                                                                   | Same                   | —                                             |
| Test run with `--execute` on a small subset               | Private `object` drafts with images, scope, parts and evidence; `part-of` and typed relations; a second run creates nothing new | Not run in this task   | No public change                              |
| One photo in two objects                                  | One image, listed by both records                                                                                               | Same after the release | Public only through a published record        |
| A `part-of` cycle or a second whole                       | Refused                                                                                                                         | Same                   | Other relation rules unchanged                |
| Relation or upload op as a reviewer or automation account | Refused                                                                                                                         | Same                   | Owner and operator AI only                    |
| Upload op while `CMS_CATALOG_INGEST` is off               | `NOT_AVAILABLE`                                                                                                                 | Same                   | —                                             |
| Staging address                                           | Only in the `media.ingest_start` result                                                                                         | Same                   | Never in audit, receipts, logs or the journal |

## 5. Release notes for a later Production step (not authorized here)

1. Order: the B (#440), E (#442) and #355 releases this builds on; then the two
   migrations, each in its own call; then Admin with the new ops and contract
   version.
2. The upload ops stay `NOT_AVAILABLE` until the Owner approves turning on
   `CMS_CATALOG_INGEST` with its signer and the staging lifecycle in Production.
3. The `part-of` enum value stays after a rollback (PostgreSQL cannot drop one
   value); the first migration adds it with `IF NOT EXISTS`, and the rollback
   refuses while a relation uses it.
