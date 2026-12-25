# Owner Amendment — Retirement of the catalog-import protocol

- Status: Signed by the Owner on 2026-11-29 (「可以签」). The signature covers
  this amendment only; the merge of the `catalog-import-retirement-v1` PR and
  any release stay separate approvals. It takes effect when that PR merges.
- Effective date: at that merge.
- Authority: the Owner's instruction of 2026-11-29, quoted in section 1 and
  recorded as Issue #426 r1 (`catalog-import-retirement-v1`).
- Applies to: contracts, the Backend composition, tests, CI routing and
  documentation, in Development and Production. It authorizes code and
  documentation removal only: no migration, no data change. The Backend change
  reaches Production only with a later release, which stays a separate Owner
  approval under the 2026-08-24 amendment.

## 1. Owner instruction

> xlsx直接废弃，相关代码和协议去掉

The xlsx workbook is one of two file formats, with the CSV bundle, of a single
protocol, `catalog-import/v1` and `v2`. Removing "the related code and
protocols" therefore removes that protocol as a whole: its engine, its CLIs
(xlsx validation, the P5 commands and the Pilot) and its contracts. Issue #426
states this reading.

## 2. Facts this rests on

- Production reads Catalog content from Payload. The importer writes only the
  legacy content tables, so it cannot change what Production shows.
- No current Catalog record entered Production through the importer. The P5 run
  (2026-08-15) used a disposable database; the Pilot (2026-09-07) loaded three
  records into a non-production database, and those reached Payload through the
  separate one-time `cms:legacy` migration.
- The 2026-09-07 P2-04 amendment already retired mandatory XLSX/CSV editing
  after cutover. Catalog content is now written only through the Admin, the
  editorial API and the Admin MCP.

## 3. What changes

1. `services/catalog-importer`, the contracts subpath
   `@moya/contracts/internal/catalog-import`, the import template generator, the
   two committed `.xlsx` templates, the Pilot CLI with its Backend
   configuration, their tests and the `exceljs` dependency are removed.
2. The field rules the editorial contract shared with the import protocol (the
   field-state model, the stateful field schemas, `sourceIdSchema`, alias and
   provenance shapes and the citation scope order) move to
   `@moya/contracts/internal/editorial` unchanged in what they accept and
   refuse.
3. The Backend refuses to start when `MOYA_PILOT_SCOPE_FILE` or
   `MOYA_PILOT_MEDIA_FILE` is set, instead of entering Pilot mode.
4. Community V1 freeze row 1 (2026-09-11 amendment, section 9) changes to:
   `packages/contracts/src/internal` holds exactly `admin-mcp`,
   `community-operator` and `editorial`. The contracts export list in section 2
   of that amendment loses `./internal/catalog-import`.
5. The 2026-11-03 Admin MCP amendment no longer promises "Catalog import and
   validation; the P5 and pilot CLIs" (sections 3 and 8), and the matching rows
   of its Behavior Matrix and the `catalog_bundle` and `pilot` modes of
   `files_import` are withdrawn. `files_import` remains for `cms:legacy`.
6. ADR 0006's treatment of XLSX as the Owner's working format and of CSV as the
   bulk interchange format is superseded; the ADR keeps that text as history.

## 4. What stays

- The two applied migrations that created the `catalog_import_*` tables, their
  checksums in the required ledger, and the tables themselves. Migrations are
  append-only and the P2-04 amendment advises against dropping old tables.
- `cms:legacy` and its tests.
- The Constitution's generic rules on importers and raw source access. The
  architecture allowlist of raw-source importers becomes empty.
- Historical records (milestones, audits, task records and earlier amendments'
  history) keep their text.

## 5. Not covered

`infra/pilot/` (files of the retired remote Pilot host) and the external
research repository's `catalog-import/v1` exporter are not changed here. Either
may be removed later under its own task.
