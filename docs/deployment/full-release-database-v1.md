# Full-release database preparation

This is the database handoff for `full-release-runtime-v1` and
`full-release-media-v1`. Commands below require a separately authorized target
and protected connection configuration. This task executed only disposable
synthetic databases; retained Development, Owner-QA, staging and Production
state remain unchecked. Merging this code does not authorize applying SQL.

## Schema and runtime inventory

The release uses the existing PostgreSQL families. Legacy and Payload are
alternative content sources with overlapping physical names; never install both
in the same content database. Community is independent of that choice.

| Domain                                                   | Migration family and principal objects                                                                                                              | Runtime configuration                                                                                                          |
| -------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------ |
| Legacy Catalog/import/search                             | 7 `database/migrations` files; Catalog tables/search and legacy ledger                                                                              | `DATABASE_URL` for published reads; separate controlled migration/import identity                                              |
| Payload Catalog/media, editorial Articles/collections    | 10 official `apps/admin/src/migrations` entries; native tables/versions/child arrays, approvals, receipts, published views                          | `CMS_DATABASE_URL` for CMS DML; `DATABASE_URL` for published projections                                                       |
| Public users, sessions, email/phone identities/passwords | Community identity/session, auth and password migrations                                                                                            | `APP_DATABASE_URL`; immutable identity/provenance and named mutable fields                                                     |
| Profiles, follows, blocks, favorites, likes, discovery   | Community foundations, profile media, featured and studio migrations                                                                                | Same App role                                                                                                                  |
| Comments/replies/moderation                              | Community comments, discussion lifecycle and Article target migrations                                                                              | Same App role; append-only audit                                                                                               |
| Works/revisions/media/jobs/capacity                      | Community work-publishing storage, revision, backfill/bridge and authorship migrations                                                              | Same App role for existing Backend and media worker operations                                                                 |
| Notifications, Threads, direct messages                  | Community `20260922020000`, `20260922030000`, `20260922032000`                                                                                      | Same App role; existing immutable bodies and narrow delivery/read/moderation columns                                           |
| Native Article authoring/publication/deletion            | Community `20260930020000` through consent corrections and `20261001020000`                                                                         | App DML; public role reads only `community.published_authored_articles`                                                        |
| Article human control and delegation                     | Community Article connection/consent/approval/provider objects                                                                                      | Distinct `ARTICLE_AUTHORING_CONTROL_DATABASE_URL`, `ARTICLE_AUTHORIZATION_DATABASE_URL` and App/resource identity              |
| Agent connections (login door)                           | Existing Community Agent migration range through `20260921010000`; the Agent administration tables in it are history only (code retired 2026-11-29) | App plus separately configured `AGENT_AUTHORIZATION_DATABASE_URL`, `AGENT_CONSENT_DATABASE_URL`, `AGENT_RESOURCE_DATABASE_URL` |

Community now contains 44 forward files, ending at
`20261002020000_article_connection_environments.sql`. The manifest pins exact
SHA-256 bytes; no historical migration or ledger row was rewritten. Current
sibling records require the existing queue, media references, business tables
and human Article paths. A additionally requires Production Article connections;
the new forward file permits only `development` and `production`, preserving
existing connection rows, immutable environment/identity and per-environment
uniqueness. It adds no objects or grants and does not activate a runtime. Agent
and external Article protocol activation remains governed by their runtime
tasks.

## Exact preparation order

Use the intended checkout and its pinned toolchain. Shell variables below are
role **names** or private environment-file paths, never connection strings or
credential literals. The operator supplies protected files directly to the
process; do not echo, record or publish their contents.

1. Provision distinct migration/setup, CMS runtime, public-read and Community
   App logins for the authorized database. Runtime roles must have no superuser,
   BYPASSRLS, CREATEDB, CREATEROLE, replication, persistent schema CREATE or
   migration-owner membership. Provision `CONNECT` explicitly. An existing
   schema-owning `yoyi_dev_payload` cannot become a limited runtime by applying
   grants: use a distinct runtime identity. This task performs no retained
   ownership transfer or credential change.
2. Build the existing packages; install required extensions with setup
   authority. Payload search requires `pg_trgm`; the new Community forward
   migration explicitly installs bundled `btree_gist`. Runtime does no DDL.
3. Apply exactly the chosen content family through the existing dispatcher. For
   Payload, the one-shot protected migration environment supplies migration
   authority under the dispatcher's existing `CMS_DATABASE_URL` key. The Admin
   service environment instead supplies its limited runtime login under that
   key. The legacy dispatcher's migration key is `DATABASE_URL`; it is also
   replaced with the limited read login in the Backend service environment.
4. Apply Community through its independent `APP_MIGRATION_DATABASE_URL`.
5. Apply named grants after **both** required schemas exist, then verify with
   independent runtime connections before starting listeners.

```sh
/opt/homebrew/bin/mise exec -- pnpm exec turbo run build --filter=admin^... --filter=@moya/community-postgres
# CONTENT_MIGRATION_ENV privately sets MOYA_CONTENT_SOURCE and migration settings.
/opt/homebrew/bin/mise exec -- node --env-file="$CONTENT_MIGRATION_ENV" scripts/migrate.mjs --expect=payload
# For an explicitly selected legacy target, use --expect=legacy instead.
/opt/homebrew/bin/mise exec -- node --env-file="$COMMUNITY_MIGRATION_ENV" scripts/migrate-community.mjs
```

In a protected setup-role `psql` session (credentials provided through the
approved environment/service configuration), execute the following named files.
Do not use these Payload grants on a legacy-only target.

```sh
psql -X -v ON_ERROR_STOP=1 --single-transaction \
  -v cms_role="$CMS_RUNTIME_ROLE" \
  -f infra/development/grant-cms-runtime.sql
psql -X -v ON_ERROR_STOP=1 --single-transaction \
  -v public_read_role="$PUBLIC_READ_ROLE" \
  -f infra/development/grant-public-read.sql
psql -X -v ON_ERROR_STOP=1 --single-transaction \
  -v app_role="$APP_RUNTIME_ROLE" \
  -f infra/development/work-publishing/grant-runtime.sql
psql -X -v ON_ERROR_STOP=1 --single-transaction \
  -v public_read_role="$PUBLIC_READ_ROLE" \
  -f infra/development/article-authoring/grant-public-read.sql
psql -X -v ON_ERROR_STOP=1 --single-transaction \
  -v public_read_role="$PUBLIC_READ_ROLE" \
  -f infra/development/catalog-media/grant-public-read.sql
```

`grant-public-read.sql` preserves the existing `yoyi_dev_public` default for the
Development caller. Native authored Article reading is a separate **post-
Community** phase; the early Payload read grant does not grant that view. The
consolidated App grant already replaces the older Community baseline grant; keep
its named columns, receipt privileges and function permissions intact.

Catalog discovery through the public read role
(catalog-delivery-release-hardening-v1, Issue #317): since `0a4ab863` (#312) the
Backend's discovery (home feed browse, collections, cards and filter options)
reads the published-only Payload view `public.catalog_discovery` through
`DATABASE_URL`, the public read role, instead of the App role.
`grant-public-read.sql` now gives that role `SELECT` on the view and nothing
else: not the `catalogs` or `catalog_first_publications` tables beneath it, no
write and no wildcard. Production step, before starting a Backend at or after
that commit: in the protected setup-role `psql` session, re-apply
`grant-public-read.sql` as above (idempotent), or only its new statement:

```sql
GRANT SELECT ON TABLE public.catalog_discovery TO "<public read role>";
```

Then confirm with
`SELECT has_table_privilege('<public read role>', 'public.catalog_discovery', 'SELECT')`
(`true`). Backend startup checks it and refuses with
`Catalog discovery view is not readable: grant SELECT on public.catalog_discovery to the public read role`;
without the grant `0a4ab863` started cleanly and then failed every discovery
read with `42501`, so the home feed answered 503. The App role keeps its own
`SELECT` on the view from `grant-runtime.sql` (reaction state, operator and
notification reads).

Catalog rendition delivery (unified-media-pipeline-v1, PR 1b) is a second
post-Community public read phase: after community migration `20261004020000`,
`infra/development/catalog-media/grant-public-read.sql` grants the public read
role `USAGE` on schema `community` and `SELECT` on the published-only
`security_barrier` view `community.catalog_media_delivery`, and nothing else
(amendment entry 8). `grant-runtime.sql` grants the same view to the App role
for discovery cards. Apply both before starting a Backend of that release: its
Catalog readers and discovery cards join the view, and startup stops when the
public read connection or the App connection cannot read it.

Catalog deep zoom (catalog-deep-zoom-v1, community migration `20261020010000`,
the expand release) adds three named grants and nothing else.
`grant-runtime.sql` gives the App role `SELECT` and `INSERT` on
`community.catalog_display_masters` with `UPDATE` only on `ended_at` and
`end_reason` (no table-level `UPDATE`), `UPDATE` on the nullable usage columns
`day_start`, `day_requests`, `day_bytes` and `day_observed_at` of
`community.media_request_usage` beside its existing column list, and `SELECT` on
the `security_barrier` view `community.catalog_media_zoom_blocks`.
`infra/development/catalog-media/grant-public-read.sql` gives the public read
role `SELECT` on that view only. Block renditions, block publications and master
blobs need no new privilege: the existing table-level `INSERT` and named column
`UPDATE` lists cover them. Apply both files after the migration and before
starting a Backend or media worker of that release.

CMS grants name current native tables, child/version tables, sequences and
published views. They permit native child replacement and version retention,
without primary content/user hard deletion, ledger mutation, sequence reset,
persistent DDL or Community access. Reapplying grants is idempotent and extends
an existing non-owner role with an older subset. Unknown inherited/excess
privileges require an explicit operational disposition; additive grants do not
prove arbitrary old roles least-privileged.

The current Article catalog-reference check is the named SECURITY DEFINER
function `community.article_catalog_references_published(TEXT[],TEXT[],TEXT[])`;
its fixed search path and revoked PUBLIC execution remain unchanged. App gets
only its named EXECUTE grant. For a separately enabled Article control/issuer
surface, use `infra/development/article-authoring/grant-delegation.sql` with
transaction-local `article_authoring.issuer_role`, `.control_role` and
`.resource_role` set to three distinct pre-provisioned roles. In Development,
Agent protocol roles use
`infra/development/agent-connections/grant-authorization.sql` under that
surface's separate authority; that file creates missing roles with fixed
synthetic passwords, so it never runs against Production. The Production login
door's three roles are provisioned separately and use
`infra/production/sql/admin-mcp-oauth-grants.sql` (amendment 2026-11-05, section
5), run by the migration/setup login. These scripts are not activation
permission. No Production-specific database privilege is needed for the Article
environment correction; the existing named issuer/control/resource grants apply.
Runtime must use its actual environment, with separately configured issuer,
resource and consent/token fences. Native Catalog editorial MCP is already
enabled in Payload and uses the CMS role and native API-key authorization.
Agent/external Article activation and their final Production composition remain
the runtime task's responsibility.

## Identity rotation correction

The old row trigger rejects a multi-identity whole-table version update, yet
allows racing first writes to commit different versions. The forward migration
replaces it with a deferrable GiST exclusion constraint enforcing one version,
including across READ COMMITTED and REPEATABLE READ transactions. Existing
`(kind, lookup_digest)` and `(user_id, kind)` uniqueness, last-factor
protection, verification provenance and identity IDs remain intact. The database
adapter maps only the new named exclusion error to the existing conflict result.

A controlled rotation is an explicit offline data migration, not startup work:

1. Stop/drain identity writes and old-version challenge/handoff/reset-proof
   issuance; resolve or invalidate outstanding proofs using the existing
   lifecycle. Do not run two active lookup versions side by side.
2. Under migration authority, begin a transaction and lock
   `community.user_login_identities` against writes. Verify the source key
   version and immutable identity/provenance set before writing.
3. For multiple update statements, explicitly defer only
   `community.user_login_identities_one_lookup_key_version`. Recompute every
   normalized contact digest and **re-encrypt its ciphertext** using the new
   version: AES-GCM associated data includes the version, even when the
   encryption key itself is unchanged. Preserve IDs, ownership, verification
   mode/environment and verified timestamps. No rotation program is added by
   this task; it must receive an exact authorized target and keys privately.
4. Set that constraint `IMMEDIATE`, verify complete counts, unique contacts and
   decryptability, then commit. A partial rotation or existing mixed-version
   dataset fails closed. The forward schema migration never silently repairs
   such rows; prepare a separate controlled data correction if encountered.
5. Start the existing runtime with the selected `AUTH_KEY_VERSION`,
   `AUTH_LOOKUP_KEY`, `AUTH_ENCRYPTION_KEY`, `AUTH_OTP_KEY` only after the data
   transaction succeeds. Keep provider verification provenance and environment
   distinctions unchanged.

The owner-level user DELETE/CASCADE hypothesis reproduces a last-identity
rejection, and there is still no hard-delete path or broad cascade. Account
deletion (`account-deletion-v1`, migration `20261027010000_account_deletion`)
keeps the `public_users` row as a terminal `deleted` tombstone. The
last-identity trigger allows removing identities only for a `deleted` owner; for
every other account the last-factor rule is unchanged. The same migration
replaces `community.reject_deleted_article_update()` (same identity, owner and
privileges) so the account purge can empty an article draft the author had
deleted, only while the owner is `deleted`. That release adds runtime DELETE on
`user_password_credentials`, `auth_challenges`, `auth_handoffs` and
`profile_ip_locations`, and SELECT, INSERT and UPDATE(purge_state,
purge_completed_at) on `account_deletions`; `public_users` keeps no DELETE.
Apply the migration, re-apply the runtime grants, then start the new builds (see
[`docs/community/account-deletion-v1.md`](../community/account-deletion-v1.md)).

The Home timeline (`home-timeline-v1`, Issue #384 r3, community migration
`20261105235900`) adds the table `community.timeline_entries`. Besides the entry
columns it holds `version` (at least 1), `hidden_at`, `created_by` and
`updated_by`, and `created_at` and `updated_at`. The named check
`timeline_entries_actors_valid` allows only `import`, `owner` and `ai-admin` as
writers, so a new operator label needs a migration. The Backend's operator
routes create and edit rows for the Owner and the AI
([`docs/development/home-timeline-v1.md`](../development/home-timeline-v1.md)).

`grant-runtime.sql` gives the App role, inside the block that skips an earlier
phase without the table: `SELECT`; `INSERT` on the columns a new row names (the
entry fields, `created_by` and `updated_by`), so `version`, `hidden_at`,
`created_at` and `updated_at` come from their defaults; `UPDATE` on every column
except `entry_id`, `created_by` and `created_at`; no `DELETE` or `TRUNCATE`. It
first revokes any table-level `INSERT` or `UPDATE`, so a re-run converges on the
column grants. The App role is shared with the operator bridge and the worker,
so they could write these columns too. Writes also use the App role's existing
grants on `content_operator_events` and `content_operator_receipts`. The design
doc gives a read-only preflight for these grants; run it after the grants and
before the AI credential is relied on.

Rows are not migration data. The first set arrives from a private file,
validated against `timelineImportFileSchema` and the whole-set check
`checkTimelineEntrySet`, through `scripts/import-timeline.mjs` with the
migration role (`APP_MIGRATION_DATABASE_URL`). Build `@moya/contracts` and
`@moya/catalog-postgres` first, then run
`node scripts/import-timeline.mjs --file <absolute path>`, a dry run that opens
no connection and prints counts only, and add `--apply` once those counts are
approved. `--apply` takes the shared content-operator lock, refuses when the
ledger lacks the migration, and replaces every row in one transaction, so it can
run again. Once an operator has created, edited or hidden a row, it refuses with
counts only, unless `--replace-operator-edits` is also given, which discards
those edits. Each apply records one `content_operator_events` row with label
`import`, action `timeline.import` and counts only. An id it replaces comes back
one version past the row it replaces, so a version read before the import never
matches after it; a new id starts at version 1. The order is: apply the
migration, re-apply the runtime grants, import, then start the new builds. With
an empty table the feed reads as unavailable.

Timeline posts (`timeline-posts-v1`, community migration `20261107010000`) add
`community.timeline_entry_posts`, one row per work: the entry it is attached to,
its state (`attached`, `detached` or `withheld`), the entry an operator last
withheld it from, who attached it (`author`, `owner` or `ai-admin`) and its
version. The entry key is checked at commit, so the import's delete and
re-insert keeps the posts of every id it keeps. `grant-runtime.sql` gives the
App role, in guarded blocks after revoking any table-level `INSERT` or `UPDATE`:
`SELECT`; `INSERT` on `work_id`, `entry_id`, `attached_by`, `updated_by`,
`attached_at` and `updated_at`; `UPDATE` on every column except `work_id`; no
`DELETE` or `TRUNCATE`. The Backend writes the table for the author command, the
submission, an author's deletion of a work and the operator routes; the media
worker will write it, once it runs this code, when the account purge or the
recycle bin's purge detaches a deleted work's row. The order is: apply the
migration, re-apply the runtime grants, run the App-role preflight for timeline
posts in
[`docs/development/home-timeline-v1.md`](../development/home-timeline-v1.md),
then start the new builds: the Backend, the Admin and the Web; the media worker
stays on its build. No import is needed. A later import refuses, with counts
only, a file that drops a row holding attached posts. A rollback first takes
`timelineEntryId` out of stored drafts and their history, with the statement in
that document's release section, because the previous Backend parses them
strictly.

Threads proposed by users (`contextual-publish-entry-v1`, Issue #390 r2,
community migration `20261129010000`) add to `community.threads` a nullable
`proposer_id` that references `community.public_users`, the check
`threads_proposer_labelled` (set exactly when `created_by` is `user`), the
partial index `threads_proposer_idx` and the `BEFORE INSERT` guard
`reporting_thread_proposal_write`, which refuses a user Thread from an account
whose comments are restricted. The migration takes SHARE ROW EXCLUSIVE on
`community.public_users` and ACCESS EXCLUSIVE on `community.threads` under a
five-second lock timeout, and its check reads every stored Thread, so first run
the private boolean pre-check
`SELECT NOT EXISTS (SELECT 1 FROM community.threads WHERE created_by = 'user')`
and keep its answer in private evidence; it must be true. No grant changes: the
App role's table-level `INSERT` covers the new column and its column `UPDATE`
list leaves it out, so re-applying the runtime grants is not needed and changes
nothing if done. The order is: the pre-check, apply the migration, run the
App-role preflight in
[`docs/community/contextual-publish-entry-v1.md`](../community/contextual-publish-entry-v1.md),
then start the new builds: the Backend, the Admin and the Web, together; the
media worker, the issuer and Payload stay on their builds. The Owner routes
parse the operator Thread strictly, so the Backend and the Admin ship and roll
back together. The commit merged for this release sets
`ADMIN_MCP_CONTRACT_VERSION` to the planned release day (`YYYY-MM-DD`, or
`YYYY-MM-DD.2` for a second release that day), re-dated if the release slips.
The policy sentences, the registration agreement version and the notice to users
are an Owner and Production action at the same release. A rollback returns the
runtimes only; the column and the user Threads stay, and the previous Backend
ignores `proposer_id`.

## Readiness and verification

Community startup validates every required ledger filename/checksum read-only;
legacy startup checks its own ledger; Payload readiness checks published views
and required migration names. A matching ledger is necessary but not sufficient:
run actual published Catalog queries, CMS edits/publications, App DML and
expected denials. `/health` database readiness does not install extensions,
migrate, grant or establish permission for live operations.

Disposable preparation and cumulative verification use existing tooling:

```sh
/opt/homebrew/bin/mise exec -- pnpm dev:task:prepare --task full-release-database-v1 --manifest "$RESOURCE_MANIFEST"
/opt/homebrew/bin/mise exec -- pnpm dev:task:inspect --task full-release-database-v1 --manifest "$RESOURCE_MANIFEST"
/opt/homebrew/bin/mise exec -- node scripts/verify-task.mjs --base origin/main --resources "$RESOURCE_MANIFEST" --output "$PRIVATE_OUTPUT"
```

With that verified resource environment loaded privately:

```sh
/opt/homebrew/bin/mise exec -- pnpm test:postgres
/opt/homebrew/bin/mise exec -- pnpm test:cms --profile complete
```

The dedicated `login-identity-rotation.test.ts` covers old failure reproduction,
upgrade/repeat/checksum preservation, complete/deferred/partial rotation,
concurrent snapshot isolation, invalid-data migration rollback and last-factor
behavior. `tests/cms/runtime-role.test.ts` exercises fresh and pre-existing
non-owner CMS roles with real Payload writes and published reads, plus DDL,
ledger, Community and private-content denials. This role-creation suite is local
only and skips the existing remote synthetic CMS mode; remote role provisioning
is not exercised. Existing PostgreSQL suites cover Work/publication/media
ownership, capacity races/reconciliation, retained Article snapshots/media,
notifications, Threads/DM, blocking/suspension and distinct Article
control/issuer roles. `article-connection-migration.test.ts` reproduces the old
Production rejection and verifies upgrade/repeat, retained rows/checksums, exact
environment values, uniqueness and immutable environment. The limited-role
Article suite verifies Production connection DML and issuer/resource denials.
These database checks do not establish final mounted Production OAuth/MCP. Final
acceptance must bind A/B and all enabled MCP paths to one frozen candidate and
execute actual business operations and refusals, including native Catalog MCP
key/tool calls. Exact command outcomes, skipped live-only cases, commit and
migration hashes are recorded in the task's private handoff and PR.
