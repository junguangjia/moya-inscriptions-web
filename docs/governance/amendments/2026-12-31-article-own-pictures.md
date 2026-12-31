# Owner Amendment — Pictures of an Article's own

- Status: Active for the code on the Owner's words of 2026-12-31. The Owner's
  signature is asked for at the merge of the PR that carries it.
- Effective date: at that merge.
- Authority: the Owner's instruction of 2026-12-31, quoted in section 1, and the
  Owner's answer of 2026-12-30 that Claude Code writes the Backend part of the
  Admin MCP task, migrations included. Recorded in the `article-own-pictures-v1`
  Issue (#553).
- Applies to: Admin (Payload CMS), the CMS database, Admin MCP and its
  contracts, the Backend's editorial reads, one public read and the Web reader,
  in Development and Production. It authorizes code and one CMS migration. The
  merge, the Production migration, each release and any change to Production
  content stay separate Owner approvals under the 2026-08-24 amendment.
- Record: `docs/development/article-own-pictures-v1.md`.

## 1. Owner instruction

> 配图功能肯定要做好啊，肯定不能只用 catalog 的图呀。catalog 能做辅助，但是像这种资讯类的，它肯定有一些采用官方的图或者是其他资料的图，肯定要允许它放入。

The Owner was asked whether an Article's own pictures come before the next slice
of the Admin MCP task, and answered yes with these words.

## 2. What this authorizes

1. An editorial Article, news or academic, carries pictures of its own on its
   cover and in its sections. A published Catalog record's picture stays
   possible in the same places; one place takes one or the other.
2. Official pictures from a museum or organiser, and pictures from other
   material such as books, catalogues and web pages, are accepted. Credit and
   source are required. The rights state is recorded as it is known, also as
   "permission not confirmed", and never as a licence nobody gave.
3. Readers see the credit, the source, and a licence where there is one. An
   unconfirmed rights state stays in the Admin.
4. The Owner and `ai_operator` upload, attach, replace, remove and publish them.
   A reviewer does not. `automation` does not either, except that it publishes
   the exact revision the Owner approved for it, as it does any Article.

## 3. Rule classification (Constitution section 20)

| Rule                                                                          | Citation                                      | Class             | Effect                                                                                                  | What stays                                                                                         |
| ----------------------------------------------------------------------------- | --------------------------------------------- | ----------------- | ------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------- |
| Unapproved DB migration, and unapproved Public Contract expansion, are a STOP | Constitution section 17, items 2 and 3        | MODERNIZE         | One CMS migration that only adds; one public read may answer picture credits to a client that asks      | Migrations only; the answer to every other client is unchanged                                     |
| An Article's image is a published Catalog record's                            | 2026-09-22 content scope; the CMS field rules | MODERNIZE         | A second source, the Article's own                                                                      | A Catalog reference must be published; no external image address is ever loaded                    |
| An image has one home Catalog record                                          | 2026-12-02 intake upload, section 2 item 2    | MODERNIZE, narrow | A picture of an Article's own has none                                                                  | Images immutable, content-addressed and never deleted; a Catalog lists Catalog originals alone     |
| A public copy is made on an explicit release request                          | 2026-10-04 media pipeline; Catalog delivery   | MODERNIZE, narrow | For such a picture the request is the Owner's or the operator AI's draft save that shows it, for 7 days | Nothing public names it before its Article is published; Catalog releases keep their own two steps |
| No provider address, object key or credential reaches a frontend              | Constitution section 19; ADR 0003             | PRESERVE          | —                                                                                                       | All                                                                                                |
| Drafts, versions, exact-revision approval, published-only reads               | 2026-09-07 P2-04                              | PRESERVE          | An approval given before the release still names the same content                                       | All                                                                                                |
| Irreversible operations: preview, threshold, one Owner confirmation per run   | 2026-11-03 sections 1 and 5                   | PRESERVE          | `media.ingest_complete` stays irreversible for a picture                                                | Threshold and confirmation unchanged                                                               |
