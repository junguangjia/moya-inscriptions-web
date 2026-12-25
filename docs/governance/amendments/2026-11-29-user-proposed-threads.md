# Owner Amendment — Threads proposed by users

- Status: Signed by the Owner on 2026-11-29 (「四项都确认，merge」: the
  signature, the approval of section 9 of the 2026-11-07 amendment, the policy
  wording and the Behavior Matrix of Issue #390 r2, confirmed together after the
  Owner's device acceptance on a phone and the request to merge). Production
  release authority was not given with it.
- Effective date: at the merge of the `contextual-publish-entry-v1` PR.
- Authority: the Owner's decisions of 2026-11-29, quoted in section 1, recorded
  as Issue #390 r2 (`contextual-publish-entry-v1`).
- Applies to: Backend, Admin, Admin MCP and Web, in Development and Production,
  for the rows of `community.threads` that a signed-in user proposes. This
  amendment authorizes code and one migration. It changes no grant. Each
  Production deployment, migration and configuration change, the publication of
  the policy text, the registration agreement version and the notice to users
  stay separate Owner approvals under the 2026-08-24 amendment.
- Record: `docs/community/contextual-publish-entry-v1.md`. Scope and the
  Behavior Matrix, frozen by the writer from the decisions of section 1, are in
  Issue #390 r2; the Owner confirmed that matrix on 2026-11-29 with the
  signature. The Web-only parts of #390 r2 (the contextual ＋, its 讨论 glyph,
  the 讨论 and desktop choices) need no amendment; the Home 时间轴 start point
  is section 9 of the 2026-11-07 amendment.

## 1. Owner decisions

Issue #390 r1 recorded that
on 讨论 the ＋ offers 「提出话题」 and 「写专题」 and left open
what 提出话题 does. Creating a Thread was operator-only: the 2026-09-22
amendment authorizes Thread posts associated to an operator-created Thread. The
plan put two rounds of choices to the Owner on 2026-11-29. The questions are
shortened here; the answers are the Owner's, verbatim.

First round:

> 「提出话题」怎么做？ — 新建话题，立即显示可撤回
>
> 首页 ＋ 里的「时间轴」点下去做什么？ — 同上，但只在时间轴 tab 生效
>
> 切到讨论页时，＋ 变成哪个符号？ — A 气泡 + 加号 (Recommended)
>
> 桌面端（PC 右侧 rail、宽平板）也按页面切换吗？ — 桌面也按页面切换 (Recommended)

The option chosen
for 提出话题 read 「同样新建话题，但发出后立即公开，运营在 Admin 或 MCP 里可以隐藏。」

Second round:

> 政策文字（注销后话题怎么处理；话题文字会被境外 AI 工具读取）怎么定？ — 保留话题，两处都加一句 (Recommended)
>
> 每个账号发起话题的频率上限？ — 暂不设上限

The option chosen for the policy text read: after deletion a Thread keeps its
title, its description and other people's posts in it, as comments are kept; a
sentence goes into the policy's 「注销后的数据」 and one into the deletion
screen, and 「话题的标题和说明」 joins the policy's list of what AI tools read;
the agent drafts the wording and the Owner confirms it in the PR; the
registration agreement version rises and users are notified at the release.

So:

1. **D1.** A signed-in user can create a real Thread (提出话题). A new Thread is
   visible at once, with no review before it shows. The Owner and the AI
   withdraw it through the existing Admin and Admin MCP path.
2. **D2 to D4** are Web presentation, recorded in Issue #390 r2; D2 is also
   section 9 of the 2026-11-07 amendment.
3. **R7.** A proposer's Threads stay after account deletion, and the policy text
   says so in two places, in the Owner's confirmed wording (section 7).
4. **R1.** No frequency limit in r2 (Owner 2026-11-29); the Owner may add one
   later.

Settled by the agent under D1, reported to the Owner as the implementer
decisions of Issue #390 r2. These are design choices, not the Owner's words, and
the signature confirms them:

1. A proposal creates the same `community.threads` row an operator creates:
   status `open`, position 0, no tags. Users never set tags, position, status or
   visibility. A user Thread's `created_by` is the fixed label `user`, and the
   new column `proposer_id` names the account. The proposer is never rewritten.
2. Route `POST /v1/community/threads`, with a session and the confirmed account
   (`x-author-account`), as other author commands. Body
   `{ requestId, title, description? }`. Title 1–120 and description 0–2,000
   UTF-16 units after trimming, CRLF read as LF; the title is one line. NUL,
   lone surrogates, control characters other than the description's line breaks,
   the zero width space, direction marks, bidi embeddings, overrides and
   isolates, and the line and paragraph separators are refused; a title of
   nothing but joiners is empty. The answer is the existing `ThreadSummary`
   (201).
3. Idempotent per account and `requestId` through the existing author command
   receipts (`community.author_command_receipts`) with one author event
   `thread.propose`: the same text answers the stored Thread, other text
   answers 409. The receipt keeps only the new Thread's id, and every answer, a
   replay included, reads the Thread again, so no copy of the text lives in
   receipts. A replay of a Thread hidden since answers 201 to its proposer;
   opening it shows the unavailable state.
4. Eligibility: an active account whose comments are not restricted. The Backend
   checks the restriction under the account lock, and a `BEFORE INSERT` guard on
   `community.threads` refuses the same write in the database, as the comment
   guard does. Suspended, deleted or unknown accounts answer 404. No frequency
   limit in r2 (Owner 2026-11-29); the Owner may add one later. The abuse levers
   are: the comment restriction, with its database guard; reports naming an
   active proposer as the affected user; operator hide; the operator filter by
   proposer (`proposerId`); and suspension. Refusals ride `INVALID_INPUT` (422)
   with exactly two codes, `thread_text_invalid` and
   `thread_proposal_restricted`; any other unusable body answers the generic
   `INVALID_INPUT` message.
5. Visibility and ranking: public at once; ranked by the existing heat rule with
   no boost. Its proposer lands on its detail.
6. Withdrawal: `community.update-thread` with `hidden: true`. `hidden: false`
   restores a Thread an operator hid; a report-decision hide is reversed only
   through its case (appeal or overturn), and an operator un-hide of it answers
   409 `STATE_CONFLICT`. `status: closed` keeps it readable and closes it to
   posts. No Thread delete exists or is built. `community.remove-thread` removes
   a comment and its replies; it is not a Thread op. Operators may also edit,
   close, reorder and tag a user Thread as they do an operator Thread.
7. A report on a user Thread names its proposer as the affected user while the
   proposer is active, so warn, comment restriction and suspension apply as for
   Works and comments; a suspended or deleted proposer is not named. The
   report's snapshot never carries the proposer id. A suspended proposer's
   Thread stays public, as a suspended author's comments stay readable
   (2026-09-11 section 5).
8. Public Thread reads are unchanged: no strict public response gains a field
   and no proposer is shown. Operators see the proposer (`proposer` on the
   operator Thread, only for user Threads) and filter by `origin` and by
   `proposerId`; Admin 话题管理 shows 发起人, a 来源 filter, a filter by
   proposer and paging. Admin MCP gains no op.
9. Account deletion: a Thread the account proposed keeps its title, description
   and other users' posts; the purge does not touch it; operators see the
   proposer as 已注销. This matches the retained comments of 2026-10-27.

Not decided here: the release day. The registration agreement version rises and
users are notified at the release, as the Owner answered; doing it is an Owner
and Production action (section 6).

## 2. Rule classification (Constitution section 20)

The rationale for every MODERNIZE is decision D1 in section 1.

| Rule                                                                                                                                       | Citation                                                                                            | Class                     | Effect                                                                                                                                                                                                                                                                                                            | What stays                                                                                                                                     |
| ------------------------------------------------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------- | ------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------- |
| Thread posts as existing UserWorks associated to an operator-created Thread                                                                | 2026-09-22, rule classification, lines 17-24                                                        | MODERNIZE, narrow         | A Thread may also be proposed by a signed-in user, with a title and a description only                                                                                                                                                                                                                            | A Thread post is still an existing Work submitted with `threadId`; everything else in that list stays deferred                                 |
| Groups stay deferred                                                                                                                       | 2026-09-22, rule classification, line 22                                                            | PRESERVE                  | A user Thread is not a group: it has no membership, no member list, no roles and no ownership surface; its proposer gains no right over it                                                                                                                                                                        | Groups stay deferred                                                                                                                           |
| Thread = `community.threads` (operator-managed); Thread create, edit, close and hide are Owner moderation; Thread management is Owner-only | `docs/community/content-community-completion-v1.md`:90 and :114-116; 2026-11-03 section 2, line 125 | MODERNIZE, narrow         | Creation is also open to signed-in users through the Backend's public route                                                                                                                                                                                                                                       | Management stays with the Owner and the AI through the operator routes and `community.update-thread`, with version check, event and receipt    |
| Public Contract expansion needs Owner approval                                                                                             | Constitution section 17, item 2                                                                     | MODERNIZE                 | One public route and `proposeThreadCommandSchema` with two refusal codes in `INVALID_INPUT`                                                                                                                                                                                                                       | Existing Thread reads answer as before; no existing strict response gains a field; no new `ApiErrorCode`; the Community V1 freeze guard stands |
| Publication policy and moderation of user content                                                                                          | 2026-09-11 section 5; section 11, decision 1                                                        | MODERNIZE, narrow         | A user Thread is visible at once, whatever the comment or work publication setting; withdrawal is by hiding                                                                                                                                                                                                       | Both settings keep governing comments and works, including posts inside a user Thread                                                          |
| Anti-abuse controls decided before a public release                                                                                        | 2026-09-11 section 10                                                                               | PRESERVE, decided         | No frequency limit in r2 (Owner 2026-11-29, 「暂不设上限」); the Owner may add one later. The levers: the comment restriction (Backend check under the account lock and a database guard), reports naming an active proposer as the affected user, operator hide, the operator filter by proposer, and suspension | No other limit changes                                                                                                                         |
| Backend is the sole writer of community data                                                                                               | 2026-11-03 section 2, line 129; 2026-09-11 section 5                                                | PRESERVE                  | One transaction: the row, one author event, one author receipt                                                                                                                                                                                                                                                    | Admin calls the Backend only                                                                                                                   |
| The App role's grants on `community.threads`                                                                                               | `infra/development/work-publishing/grant-runtime.sql`:306-308                                       | PRESERVE, exposure stated | No grant changes. Table-level `INSERT` covers `proposer_id`; the column `UPDATE` list omits it. Wider use, stated: signed-in users now cause inserts through the public route; the App role already held that `INSERT` for the operator path                                                                      | No `DELETE` or `TRUNCATE`                                                                                                                      |
| Receipt tables and scopes                                                                                                                  | 2026-09-22, lines 40-41                                                                             | PRESERVE                  | Author command receipts, the scope of a user's own commands; the receipt holds the Thread id only                                                                                                                                                                                                                 | No new receipt table                                                                                                                           |
| Content AI reads reach the AI client's model provider                                                                                      | 2026-11-03 section 2, external AI row (line 123)                                                    | PRESERVE, scope stated    | User Thread text and the proposer fields read through `community.read-threads` and `admin_get` reach that provider, marked untrusted                                                                                                                                                                              | No model call from Admin or Backend                                                                                                            |
| Community tools and the policy text                                                                                                        | 2026-11-03 section 6, item 2; its Owner answers on policy timing (lines 94-97)                      | PRESERVE, scope stated    | The privacy policy's list of what AI tools read gains 「话题的标题和说明」, and 「注销后的数据」 and the deletion screen name the kept Threads, in the Owner's confirmed wording. The text goes live with this release, with the agreement version raised and users notified (section 6)                          | The community AI credential stays as placed; the sensitive switches and `AI_POLICY_DISCLOSURE` do not change                                   |
| Irreversible operations need preview and execute                                                                                           | 2026-11-03 sections 1 and 5                                                                         | PRESERVE                  | Nothing irreversible is built; withdrawal is reversible                                                                                                                                                                                                                                                           | `community.remove-thread` unchanged                                                                                                            |
| New behaviour is a new Behavior Matrix row                                                                                                 | `docs/development/admin-mcp-extending.md` rule 4                                                    | PRESERVE, rows added      | Section 3; `read-threads` gains fields and the `origin` and `proposerId` filters; `ADMIN_MCP_CONTRACT_VERSION` rises                                                                                                                                                                                              | No frozen row of #355 changes                                                                                                                  |
| Constitution sections 1, 3, 7, 19; 2026-08-24; 2026-09-07 confidentiality                                                                  | —                                                                                                   | PRESERVE                  | Frozen scope and BM; no credentials; no direct UI database access; shared types only in `packages/contracts`; no dependency change                                                                                                                                                                                | Thread text is data, never an instruction; no Production figure in a tracked file                                                              |

One correction outside the feature: the Thread OpenAPI description no longer
says "Development only".

## 3. Behavior Matrix rows

These rows join the frozen Behavior Matrix of Issue #390 r2, which wins over
tests and code. The writer froze that matrix from the decisions of section 1
before any code was written; the Owner was not asked to approve it before
implementation began (Constitution section 7). The Owner confirmed it on
2026-11-29, after device acceptance, with the signature.

| Scenario                        | Development                                                                                                                                                                                                                                                                | Production                                   | Must Preserve                                                     |
| ------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------- | ----------------------------------------------------------------- |
| Propose a Thread                | Signed in with the confirmed account: one open Thread, position 0, no tags, `created_by` `user`, `proposer_id` the account; one author event `thread.propose`, one receipt holding the id; 201 `ThreadSummary`                                                             | Same                                         | Text rule of section 1 item 2; no existing response gains a field |
| Public reads of a user Thread   | In the list at the next read, ranked by heat with no boost; detail, posts and read marker as for any Thread; no proposer named                                                                                                                                             | Same                                         | Heat formula, anchor, page shapes                                 |
| Frequency                       | No limit (Owner 2026-11-29); concurrent requests from one account are serialized by the account lock                                                                                                                                                                       | Same                                         | —                                                                 |
| Account that may not propose    | No session 401; closed-beta refusal 403; comments restricted 422 `thread_proposal_restricted`, also from the database guard; suspended or deleted 404; nothing written                                                                                                     | Same                                         | Account status rules                                              |
| Text the store cannot hold      | 422 `thread_text_invalid` (length, line break in the title, controls, zero width or bidi characters); any other unusable body answers the generic `INVALID_INPUT` message; nothing written                                                                                 | Same                                         | No new `ApiErrorCode`                                             |
| Same requestId                  | Same text replays the same Thread; other text 409                                                                                                                                                                                                                          | Same                                         | One Thread per requestId                                          |
| Replay of a Thread hidden since | 201 with the summary; opening it shows the unavailable state                                                                                                                                                                                                               | Same                                         | —                                                                 |
| Withdraw                        | `update-thread` `hidden: true`: leaves lists, 404 for everyone at the next read. `hidden: false` restores an operator hide; a report-decision hide is reversed only through its case (operator un-hide 409 `STATE_CONFLICT`). `closed` keeps it readable and refuses posts | Same; AI needs `COMMUNITY_OPERATOR_AI_TOKEN` | Version check, event, receipt; no delete                          |
| Operator edit                   | Title, description, tags, status, hidden and position apply as for operator Threads                                                                                                                                                                                        | Same                                         | Operator Threads unchanged                                        |
| Operator read                   | `proposer` (id, handle, display name, status) on user Threads; `origin` and `proposerId` filters; Admin 发起人, 来源, filter by proposer, paging                                                                                                                           | Same                                         | Text untrusted                                                    |
| Report on a user Thread         | An active proposer is the affected user: hide, warn, restrict comments, suspend. A suspended or deleted proposer is not named                                                                                                                                              | Same                                         | Snapshot never carries the proposer id                            |
| Proposer suspended              | The Thread stays public                                                                                                                                                                                                                                                    | Same                                         | Comment rule of 2026-09-11 section 5                              |
| Proposer deletes the account    | Thread, text and others' posts stay; Admin shows 已注销; the policy and the deletion screen carry the Owner-confirmed sentence                                                                                                                                             | Same                                         | Other people's posts and counts                                   |
| Older Web tab                   | No 提出话题; responses parse as before                                                                                                                                                                                                                                     | Same                                         | —                                                                 |
| Rollback                        | User Threads stay as ordinary Threads; previous Backend ignores `proposer_id`                                                                                                                                                                                              | Same                                         | Additive column                                                   |

## 4. Migration approved (Constitution section 17, item 3)

Community `20261129010000_user_proposed_threads.sql` (renumbered to sort after
main's newest if needed), additive: `community.threads.proposer_id` (text,
nullable, references `community.public_users`); check
`threads_proposer_labelled` (`proposer_id` set exactly when `created_by` is
`user`); partial index `threads_proposer_idx` on
`(proposer_id, created_at DESC)` where `proposer_id` is set, for the operators'
filter by proposer; and the `BEFORE INSERT` trigger
`reporting_thread_proposal_write` on `community.threads`, whose function
`community.enforce_reporting_thread_proposal_restriction()` refuses a `user` row
whose proposer's comments are restricted, under the constraint name
`report_thread_proposal_restricted`, copying the comment guard of
`20261025010000`. Locks are taken first under a five-second lock timeout: SHARE
ROW EXCLUSIVE on `community.public_users`, then ACCESS EXCLUSIVE on
`community.threads`. Its checksum joins
`services/community-postgres/src/migrations/manifest.ts`. No grant changes;
`grant-runtime.sql` changes only its comment. Before it runs, no stored Thread
may carry `created_by` `user`.

No other migration is approved. A later change, a frequency limit included, is a
new additive migration where it needs one.

## 5. Deferred

- A frequency limit on proposals (Owner: 「暂不设上限」); the Owner may add one
  later.
- A proposer editing, closing or deleting their own Thread.
- A public 发起人 line, or a list of my Threads.
- Telling a proposer, outside the reporting path, that an operator hid the
  Thread.
- Review before a user Thread shows.
- Tags, images, links or mentions written by users.
- A Thread delete (irreversible; #355 S8b and its own amendment).

## 6. Delivery

Independent review of the exact HEAD, required CI green, Owner device acceptance
of what no design drew together with the Owner's confirmation of the frozen
Behavior Matrix, then, at the merge, this signature, the Owner's approval of
section 9 of the 2026-11-07 amendment and confirmation of the policy wording in
the PR, then a pinned merge. The Owner gave device acceptance, the matrix
confirmation, this signature, the section 9 approval and the policy wording on
2026-11-29. PostgreSQL 16. No dependency is added or upgraded.

The release carries the Backend, the Admin and the Web together; the media
worker, the issuer and Payload/CMS are unchanged. Order: the private boolean
pre-check (no Thread labelled `user`), apply the migration, run the App-role
preflight, then restart the Backend, the Admin and the Web. Re-applying the
runtime grants is not needed and changes nothing if done. The Owner routes parse
the operator Thread strictly, so the Backend and the Admin ship and roll back
together.

The commit merged for the release sets `ADMIN_MCP_CONTRACT_VERSION` to the
planned release day (`YYYY-MM-DD`, or `YYYY-MM-DD.2` for a second release that
day) and is re-dated if the release slips.

The policy sentences, the registration agreement version and the notice to users
are an Owner and Production action at the release, not part of the merge: the
Web of this release serves the new text, the Owner raises the agreement version
and existing users are notified, as the 2026-11-03 policy change was handled.

A rollback returns the runtimes only; the column and the user Threads stay.

## 7. Documents to correct with this work

`docs/community/contextual-publish-entry-v1.md` (new);
`docs/community/content-community-completion-v1.md` (a pointer and a closing
section); `docs/community/media-composer-v1.md` (the start screen and two
Behavior Matrix rows); `docs/community/account-deletion-v1.md` (retained data);
`docs/development.md` (Threads paragraph);
`docs/development/home-timeline-v1.md` (a new Home ＋ bullet, the Catalog Detail
and Publishing bullets and the Behavior Matrix note);
`docs/development/admin-mcp-completion-v1.md` (one change note);
`docs/deployment/full-release-database-v1.md`;
`docs/community/admin-mcp-capabilities.md` (re-verified, unchanged);
`services/public-api/openapi/openapi.json` (regenerated) and the Thread
description in `services/public-api/src/author-community-openapi.ts`; the Thread
comments in `grant-runtime.sql`, in the migration and in
`services/community-postgres/src/publishing/account-purge.ts`; root `AGENTS.md`
active list with its cap in `scripts/agent-workflow.test.mjs`. In the agent's
drafted wording, confirmed by the Owner on 2026-11-29:
`apps/web/app/policies/content.ts` (the AI list
in 服务提供方 and 「注销后的数据」), the effects list of
`apps/web/features/auth/account-deletion.tsx`, and the policy-text pin in
`tests/unit/contracts/admin-mcp.test.ts`. That test changes only its sha256 pin
of `content.ts`, which the policy edit requires; Issue #390 r2 added it to the
allowed paths after review, and the pin moves again if the wording changes.
