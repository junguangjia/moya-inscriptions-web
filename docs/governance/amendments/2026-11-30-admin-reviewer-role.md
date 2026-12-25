# Owner Amendment — a read-only Admin reviewer

- Status: Signed by the Owner on 2026-11-30 (「两个都签」, answering a summary
  that put this amendment to the Owner together with one other: the signature
  confirms the decisions of section 1, the implementer decisions of section 6,
  I8 included, and the delivery of section 7). Production release authority and
  the first reviewer account were not given with it. Root `AGENTS.md` lists it
  with the other active amendments.
- Effective date: at the merge of the `admin-reviewer-role-v1` PR, once signed.
- Authority: the Owner's decisions of 2026-11-30, quoted in section 1, recorded
  as Issue #441 r1 (`admin-reviewer-role-v1`, item E of #429).
- Applies to: Admin, in Development and Production, for Payload `users` rows
  with role `reviewer`. This amendment authorizes code and one CMS migration. It
  changes no grant, no Backend code and no Backend credential. Each Production
  deployment and migration stays a separate Owner approval under the 2026-08-24
  amendment.
- Record: Issue #441 r1, with its Behavior Matrix.

## 1. Owner decisions

Issue #429 item E: colleagues who want to look at Catalog drafts before the
Owner publishes them should do so in the Admin instead of receiving files, which
needs a role that can look and not publish. The plan put three questions to the
Owner on 2026-11-30, shortened here. The Owner answered 「CAB」:

> 审核员能看到什么？ — C：后台全部只读（会看到用户的私信、举报和访问 IP）
>
> 审核员能不能留意见？ — A：只看不写
>
> 密码怎么管？ — B：审核员可以在「我的账号」里自己改密码

So:

1. **D1.** A reviewer sees every Admin area the Owner sees, read-only, including
   community moderation data (comments, submissions, reports and appeals with
   their materials, feedback, private messages) and analytics with IP records.
2. **D2.** A reviewer writes nothing: no comment or annotation feature exists or
   is built.
3. **D3.** The Owner creates a reviewer's account with an initial password; the
   reviewer can then change their own password, and nothing else.

## 2. What a reviewer is

- A `users` row with role `reviewer` (审核员), created and changed only by an
  Owner browser session, as every account is (2026-11-03 section 4).
- Authority only through a browser session: the Payload session cookie and no
  `Authorization` header, the same test as an Owner browser session. A reviewer
  JWT sent in a header, a REST key or an MCP key grants nothing. A reviewer row
  cannot hold an enabled REST key; a row with one cannot become a reviewer.
- Reads: Catalog records with drafts, versions, images, thumbnails and the draft
  preview; Articles and Collections with versions; Catalog and Article approval
  batches and receipts; the batch review page; every community moderation page
  through an explicit list of read routes; analytics status, IP records and the
  read-only analytics workspace; the dashboard.
- Writes: only the reviewer's own password on 个人账号, recorded like any
  account change. Everything else is refused on the server, whatever the client
  sends: collection access, the editorial and community route gates, Payload's
  Admin server functions and the document-lock collection. The Admin also hides
  the controls, which is presentation only.
- Opening a page never blocks the Owner: a reviewer takes no document lock and
  leaves no editorial receipt.
- Stopping a reviewer: the Owner sets a new random password on the row, and
  every session the reviewer has open ends at once. Accounts are not deleted
  (unchanged). Every other role grants more than a reviewer, so changing the
  role is not a way to stop one; if the Owner does change it, the sessions end
  too.

## 3. Rule classification (Constitution section 20)

Every entry is scoped to role `reviewer` in a browser session. Nothing is
widened for any other role or credential.

| Rule                                                                                                                                             | Citation                                                                                                                     | Class                          | Effect                                                                                                                                                                                                                                                            | What stays                                                                                              |
| ------------------------------------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------------------------------------------- | ------------------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------- |
| Payload `users` role values are exactly `owner`, `automation`, `ai_operator`                                                                     | 2026-09-11 section 9 row 6 (as changed by 2026-11-03); 2026-11-03 section 2 row on Payload users; `docs/architecture.md`:286 | MODERNIZE                      | A fourth value `reviewer`. Row 6 changes to four values in the same PR                                                                                                                                                                                            | Payload users never become public users; public users never obtain Admin, REST, MCP or Local API access |
| Admin access is Owner-only                                                                                                                       | 2026-09-11 lines 31-32; `apps/admin/src/users.ts` `access.admin`                                                             | MODERNIZE, narrow              | A reviewer's browser session enters the Admin and reads                                                                                                                                                                                                           | Every write keeps its current gate; `automation` and `ai_operator` still cannot enter                   |
| The Owner is the only V1 moderator; `automation` never moderates                                                                                 | 2026-09-11 line 303; 2026-11-03 section 2                                                                                    | PRESERVE                       | A reviewer sees the moderation pages and decides nothing                                                                                                                                                                                                          | Moderation by the Owner and by `ai_operator` as authorized                                              |
| DM moderation: Owner-only, explicitly selected conversation, purpose required, content-free audit                                                | `docs/community/content-community-completion-v1.md`:116-119; 2026-09-22 track C                                              | MODERNIZE, narrow              | A reviewer may read one selected conversation with a stated purpose. The Admin puts 「审核员 #<account id>」 at the start of that purpose, so the Backend's audit row names the reviewer                                                                          | No listing or search of messages; every read audited; removal stays with the Owner and AI               |
| Reserved to an Owner browser session: accounts, MCP keys, pause switch, audit records, threshold, sensitive switches, AI connections and consent | 2026-11-03 section 4; 2026-11-05                                                                                             | PRESERVE                       | Hidden from a reviewer's navigation and refused: a reviewer reads only its own account row and no MCP key, MCP audit record, control page or connection                                                                                                           | Unchanged for the Owner                                                                                 |
| Least privilege                                                                                                                                  | 2026-09-07 P2-04 line 29                                                                                                     | PRESERVE                       | Browser session only, no key, reads only                                                                                                                                                                                                                          | Runtime database roles and credentials unchanged                                                        |
| Admin is a client of the Backend operator boundary; the acting identity is the server-side operator label                                        | `apps/admin/src/community/endpoints.ts` header comment; 2026-11-03 section 2                                                 | PRESERVE, with stated exposure | Reviewer reads use the same Owner operator credential, so the Admin is the only place a reviewer is told apart. Stated: the Backend records a reviewer's reads, where it records reads at all, under the label `owner`; the DM purpose above is the one exception | Backend code, credentials and labels unchanged                                                          |

## 4. Policy text

The public policy says 「管理员按职责访问」 for report materials and states that
private messages are not sent to AI providers. A reviewer is staff reading by
duty in the Admin, and nothing a reviewer reads goes to an AI provider through
this work. Whether the colleagues the Owner appoints fit the published wording
is the Owner's judgment; this amendment does not supply a legal assessment.

## 5. Migration approved (Constitution section 17, item 3)

CMS: `enum_users_role` value `reviewer`, alone in its migration
(`20261130_120000_reviewer_role`). Rollback recreates the three earlier values
and fails while any row holds `reviewer`. No other migration is approved.

## 6. Implementer decisions confirmed by the signature

1. **I1.** Reviewer authority only through a browser session (section 2).
2. **I2.** Owner-reserved surfaces stay the Owner's (section 3).
3. **I3.** The Development-only AI 操作 page stays the Owner's; it is being
   retired by #355.
4. **I4.** A reviewer's DM read names the reviewer in the audit purpose instead
   of a Backend change.
5. **I5.** A reviewer's device is not excluded from analytics; only the Owner's
   is.
6. **I6.** A reviewer's own Payload interface preferences and session refresh
   are saved as for anyone. They are not content. A reviewer cannot change
   another account's preferences.
7. **I7.** A reviewer cannot read other Admin accounts: not their rows; not
   their fields through a relationship filter or sort (for example
   `lastEditedBy.email` or `actor.apiKeyIndex` on a Catalog or receipt query),
   Payload's hidden auth fields and the accounts' timestamps included; and not
   through Payload's internal lookups such as a version diff naming its editor.
   A reviewer can still name an account by its id. Those rows carry e-mail
   addresses, roles, sign-in state and REST keys that Payload returns decrypted
   to any reader.
8. **I8.** When the Owner changes a reviewer's password or role, the reviewer's
   open sessions end. This applies to reviewer rows only; other accounts keep
   today's behaviour.

## 7. Delivery

Draft PR, independent review of the exact head, then Ready and merge after this
signature under the 2026-08-24 amendment. Deployment, the migration in
Production and creating the first reviewer account are separate Owner steps. No
dependency is added or upgraded.

## 8. Documents corrected with this work

`docs/governance/amendments/2026-09-11-community-v1-scope.md` section 9 row 6;
`docs/architecture.md` role paragraph; `docs/cms/operations.md` account roles
and how to create a reviewer account; root `AGENTS.md` active amendment list, on
signature.
