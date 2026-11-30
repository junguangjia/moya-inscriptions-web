# Contextual publish entry V1 — Issue #390 r2

Task: `contextual-publish-entry-v1`, Issue
[#390](https://github.com/junguangjia/moya-inscriptions-web/issues/390) r2, base
`origin/main` `18a28f8a`. The dock **+** follows the page: on Home's 时间轴 tab
it starts a post for a timeline entry, and on 讨论 it becomes a speech bubble
that offers 提出话题 (a signed-in user proposes a Thread) and 写专题. Delivery
stops at an independently reviewed Draft PR; Owner device acceptance, where the
Owner is asked to confirm the frozen Behavior Matrix; the Owner's signature of
the
[2026-11-29 amendment](../governance/amendments/2026-11-29-user-proposed-threads.md),
approval of section 9 of the
[2026-11-07 amendment](../governance/amendments/2026-11-07-timeline-posts.md)
and confirmation of the policy wording; then a pinned merge. The Owner gave all
of these on 2026-11-29 (「验证完毕」 after the phone check,
then 「四项都确认，merge」). The Production release is a separate Owner gate.

The Behavior Matrix frozen in Issue #390 r2 wins over tests and code; the Owner
confirmed it on 2026-11-29 (see Decisions). This record states the decisions,
what a user sees, the interface, the operator side and the release.

## Decisions

The Owner's decisions of 2026-11-29, given in two rounds of questions (quoted
verbatim in section 1 of the 2026-11-29 amendment):

- **D1 提出话题.** 「新建话题，立即显示可撤回」: a signed-in user creates a real
  Thread, visible at once with no review; operators withdraw it in Admin or
  Admin MCP.
- **D2 时间轴.** 「同上，但只在时间轴 tab 生效」: only while Home shows
  its 时间轴 tab, the start screen's third tile is 时间轴 instead of 专题; it
  opens the entry picker, the photos follow as usual and the post is attached to
  that entry through the existing 关联词条. 发现, 碑刻 and 书帖 keep 专题.
- **D3 glyph.** 「A 气泡 + 加号」: on 讨论 the **+** turns into a speech bubble
  with a small plus; the bubble's stroke draws in and the plus shrinks into it.
- **D4 desktop.** 「桌面也按页面切换」: the PC rail and the wide tablet follow
  the same pages.
- **R7 policy.** 「保留话题，两处都加一句」: a proposer's Threads stay after
  account deletion; the policy's 「注销后的数据」 and the deletion screen each
  gain a sentence, and the policy's list of what AI tools read
  gains 「话题的标题和说明」. The Owner confirmed the drafted wording on
  2026-11-29. The registration agreement version rises and users are notified at
  the release.
- **R1 frequency.** 「暂不设上限」: no frequency limit in r2; the Owner may add
  one later.

Issue #390 r2 froze the scope and the Behavior Matrix from these decisions
before any code was written. The writer froze them; the Owner was not asked to
approve the frozen Behavior Matrix before implementation began, as Constitution
section 7 requires (see Recorded deviations). What the Owner was asked for, all
given on 2026-11-29:

- at device acceptance, confirmation of the whole frozen Behavior Matrix,
  together with the implementer decisions below (Issue #390 r2, change note 7);
- at the merge of this task's PR, the signature of the 2026-11-29 amendment,
  approval of section 9 of the 2026-11-07 amendment and confirmation of the
  policy wording (Issue #390 r2, delivery stop 4).

Implementer decisions, reported to the Owner and not asked; the Owner confirms
them with the Behavior Matrix:

| ID  | Decision                                                                                                                                                                                         |
| --- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| R2  | A comment-restricted account cannot propose                                                                                                                                                      |
| R3  | No public proposer: no public response names one                                                                                                                                                 |
| R4  | No ranking boost; the composer opens the new Thread                                                                                                                                              |
| R5  | Operators may edit a user Thread's text as they edit an operator Thread                                                                                                                          |
| R6  | A report on a user Thread names an active proposer as the affected user                                                                                                                          |
| R8  | A proposer editing or withdrawing their own Thread is deferred                                                                                                                                   |
| R9  | No Production on/off switch                                                                                                                                                                      |
| R10 | Withdrawal is `community.update-thread` `hidden: true`, and `hidden: false` restores an operator hide; a report-decision hide is reversed only through its case                                  |
| R11 | The composer is a full-screen `AuthorDialog` on both layouts                                                                                                                                     |
| R12 | The plus's scale and the bubble's stroke draw are an Owner-directed exception to the motion rule (`docs/design-system/motion-and-accessibility.md`, small colour, opacity and 1–4 px moves only) |
| R13 | On desktop, 写专题's Back returns to 讨论 (no profile step)                                                                                                                                      |
| R14 | After an entry is chosen, the system album does not open by itself                                                                                                                               |
| R15 | A new work that already carries an entry shows 时间轴 as chosen on every tab                                                                                                                     |
| —   | The desktop 讨论 dialog is titled 「发起讨论」                                                                                                                                                   |

## What a user sees

Layouts follow `editor-layout.ts`: the **phone editor layout** is a phone, a
tablet under 896 px and a desktop-class browser of 768–895 px; the **desktop
editor layout** is the PC rail and a tablet of 896 px or wider. Development and
Production behave the same.

- **Home 发现, 碑刻, 书帖 and 用户.** Unchanged. The **+** is named 发布内容.
  The phone start screen
  offers 选择照片 · 拍照 · 专题, 先写标题和正文 and 草稿箱; the
  desktop 发布内容 dialog offers 作品 · 专题文章 · 草稿箱.
- **Home 时间轴.**
  - Phone: the start screen's third tile reads 时间轴 (the timeline icon). It
    opens the 关联词条 sheet over the start screen (local search, every word
    must match, at most 50 results). A choice sets the work's 关联词条, closes
    the sheet and returns the focus to the tile, which turns to the chosen look
    and shows the entry's title on its caption line; screen readers
    hear 「关联词条 · 题名」 as the tile's description, its name
    staying 时间轴. 不关联词条 clears it and 取消 changes nothing. An entry that
    can no longer be chosen drops the chosen look and shows 「词条已不可用」;
    screen readers hear 「关联词条 · 已不可用，请重新选择」. Every start tile
    keeps that caption line at its foot, sized with the text, so the row does
    not move when an entry is chosen and large text grows the tiles instead of
    overlapping. The author then goes on with 选择照片, 拍照 or 先写标题和正文,
    and 发布 shows the entry with 清除. The tile waits while photos are read.
  - Desktop: 发布内容 offers 作品 · 时间轴 · 草稿箱. 时间轴 closes the dialog
    and opens the entry picker in the timeline's sheet; a choice opens the
    desktop new-work editor with 关联词条 set, exactly as the
    deck's 上传新帖子 does; 取消 or 不关联词条 opens nothing.
  - A reload into the start screen offers 时间轴 only when the restored Home
    feed is 时间轴 (`?feed=timeline`). An entry alone is not content: ‹ leaves
    without asking and no draft is made.
- **A new work that already carries an entry** (the deck's 上传新帖子,
  the 词条卡) shows 时间轴 as chosen, with the entry's title on its caption
  line, on every tab, never 专题. When 不关联词条 clears it on a tab that
  offers 专题, the tile turns back into 专题 and keeps the focus.
- **讨论.** The **+** morphs into the bubble glyph and is named 发起讨论 on all
  three sub-feeds (近闻, 话题, 专题).
  - Phone: a floating two-item menu above the
    **+**: 提出话题 · 写专题 (`aria-haspopup="menu"`, focus on the first item, ↑
    ↓ Home End; Escape, Tab, the veil or the **+** close it and return the
    focus). It closes on a destination change, an opened overlay or an account
    change. It has no history entry, so system Back while it is open closes it
    and moves the shell.
  - Desktop: the 发起讨论 dialog offers the same two choices with a notice line.
  - 写专题 creates an empty 专题文章 draft (idempotent) and opens the article
    editor over 讨论; Back returns to 讨论. While it creates, the menu or dialog
    stays with 正在创建…; an unknown outcome offers 重试确认创建 with the same
    request.
  - 提出话题 opens the composer (below).
- **Motion.** A committed switch to or from 讨论 after boot plays the morph with
  the `--yoyi-duration-*` and `--yoyi-easing-*` tokens only. Boot, a reload or a
  deep link into 讨论 shows the bubble at once: the morph arms two frames after
  `html[data-yoyi-boot="ready"]`. `prefers-reduced-motion: reduce` swaps
  instantly. The minimized dock, the PC rail and the wide-tablet dock behave the
  same; minimizing plays no glyph motion.
- **Unchanged guards.** A kept editor session or background publication still
  resumes first on every page, with the ring over the current glyph; a guest
  reaches sign-in; the button is disabled while the account is checked; with
  articles off the **+** is the plain 发布作品 everywhere.

## 提出话题

**Composer.** A full-screen `AuthorDialog` titled 提出话题 on both
layouts: 标题 (required, at most 120) and 说明 (optional, at most 2,000),
counters from 80 %, the
hint 「发布后立即公开，不显示发起人，暂不能修改或撤回。」 and 发布. Back, Escape
or 返回 with typed text asks before discarding. It cannot be closed while
publishing, and it saves no draft. The proposal is held above the dock entry
(`ThreadProposalProvider` in the author composition), not by the dialog, so an
unknown outcome survives both closing it and the dock entry's remount when a
desktop window crosses the wide-layout width: the text stays read-only
with 重试确认发布, and only an explicit 放弃, after a confirm saying the topic
may already be published, drops it. On success the composer closes, the new
Thread opens on 讨论 and the 话题 list re-reads its first page.

**Route.** `POST /v1/community/threads` (`operationId` `proposeThread`), reached
from the Web through the same-origin relay `POST /api/community/threads`. It
takes a session and the confirmed account (`x-author-account`), as other author
commands do; the proposer is always the session account, never a body field. The
body is `ProposeThreadCommand` (`proposeThreadCommandSchema` in
`packages/contracts`): `{ requestId, title, description? }`, strict.

**Text rule.** Title 1–120 and description 0–2,000 UTF-16 code units after CRLF
and CR become LF and outer whitespace is trimmed; the title is one line. NUL,
lone surrogates, C0 and C1 controls other than the description's line breaks,
the zero width space, the direction marks, bidi embeddings, overrides and
isolates, and the line and paragraph separators are refused; the zero width
joiner and non-joiner stay allowed, but a title of nothing else is empty. The
bound is in UTF-16 units because `threadSummarySchema` and the operator Thread
schemas bound the text with `.max()`. The Web composer applies the same rule
(`checkProposedThreadText`) before it sends.

**Answers.**

| Case                                                                                                                | Answer                                                                                                                     |
| ------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| Accepted                                                                                                            | 201 `ThreadSummary`: an open Thread at position 0, no tags, public at once, ranked by the existing heat rule with no boost |
| Same `requestId`, same text                                                                                         | 201 with the same Thread, also after an operator hid it; opening a hidden one shows the unavailable state                  |
| Same `requestId`, other text                                                                                        | 409; the composer shows 「这次提交与之前的请求不一致，请重新发布。」                                                       |
| Title or description breaks the rule                                                                                | 422 `INVALID_INPUT`, message `thread_text_invalid`                                                                         |
| Comments restricted                                                                                                 | 422 `INVALID_INPUT`, message `thread_proposal_restricted`                                                                  |
| Any other unusable body (not JSON, another content type, over the size bound, a bad `requestId`, an operator field) | 422 with the generic `INVALID_INPUT` message                                                                               |
| No session, or `x-author-account` names another account                                                             | 401                                                                                                                        |
| Closed beta, not admitted                                                                                           | 403                                                                                                                        |
| Suspended, deleted or unknown account                                                                               | 404                                                                                                                        |

No new `ApiErrorCode` is added. Network loss, a timeout or a 5xx keeps the
`requestId` for 重试确认发布.

**Eligibility and abuse.** An active account whose comments are not restricted.
The Backend checks the restriction under the account lock, and the migration's
`BEFORE INSERT` guard refuses the same write in the database. No frequency limit
in r2 (Owner 2026-11-29); the Owner may add one later. Concurrent proposals from
one account are serialized by the account lock. The abuse levers are the comment
restriction with its database guard, reports naming an active proposer as the
affected user, operator hide, the operator filter by proposer (`proposerId`),
and suspension. A suspended proposer's Thread stays public, as a suspended
author's comments stay readable.

**Idempotency and records.** The proposal is an author command
(`community.author_command_receipts`, one `community.author_events` row with
action `thread.propose`, subject `new-thread`, audit subject the new Thread's
id). The receipt keeps only the new Thread's id; every answer, a replay
included, reads the Thread again, so no copy of the text lives in receipts. The
text is stored and fingerprinted normalized, so whitespace variants of one
request replay instead of conflicting.

## Operator side

- **Withdraw.** `community.update-thread` with `hidden: true`
  (Admin 话题管理隐藏, or Admin MCP): the Thread leaves the lists and answers
  404 for everyone, its proposer included, at the next read. `hidden: false`
  restores a Thread an operator hid; a report-decision hide is reversed only
  through its case (appeal or overturn), and an operator un-hide of it answers
  409 `STATE_CONFLICT`. `status: closed` keeps it readable and refuses new
  posts. There is no Thread delete. `community.remove-thread` removes a comment
  and its replies; it is not a Thread op.
- **Edit.** Title, description, tags, status, hidden and position apply to a
  user Thread as to an operator Thread.
- **Read.** The operator Thread gains an optional
  `proposer { id, handle, displayName, status }`, only on user Threads, and the
  operator query gains `origin` (`user` or `operator`) and `proposerId`, in both
  the count and the page. Admin MCP `read-threads` and `list.threads` rows carry
  `proposerId`, and the fields `proposerHandle`, `proposerName` and
  `proposerStatus`; `createdBy` reads `user`. `admin_get` on a thread answers
  the same fields. Thread text stays untrusted. Admin MCP gains no op.
- **Admin 话题管理.** Each user Thread shows a 发起人 line: the display name and
  handle, with the account state when it is not active (for example 已注销). The
  name filters the list to that account's Threads (「只看此账号发起的话题」),
  shown as a chip that clears it. A 来源 filter
  offers 全部, 用户发起 and 运营创建, and the page now pages through every
  Thread (上一页, 下一页) instead of loading the first page only.
- **Reports.** A report on a user Thread names its proposer as the affected user
  while the proposer is active, so hide, warn, restrict comments and suspend
  apply; a suspended or deleted proposer is not named. The report's snapshot
  never carries the proposer id.
- **Account deletion.** A proposer's Threads keep their title, description and
  other people's posts; the purge does not touch `community.threads`; operators
  see the proposer as 已注销.

## Migration and grants

Community `20261129010000_user_proposed_threads.sql`, additive and forward-only:

- `community.threads.proposer_id text REFERENCES community.public_users(id)`,
  nullable;
- check `threads_proposer_labelled`: `proposer_id` is set exactly when
  `created_by` is `user`, so an operator Thread (`owner`, `ai-admin`) never
  carries one;
- partial index `threads_proposer_idx (proposer_id, created_at DESC)` where
  `proposer_id` is set, for the operators' filter by proposer;
- `BEFORE INSERT` trigger `reporting_thread_proposal_write`, whose function
  `community.enforce_reporting_thread_proposal_restriction()` refuses a `user`
  row whose proposer's comments are restricted, under the constraint name
  `report_thread_proposal_restricted`, as `reporting_comment_write` does for
  comments (`20261025010000`).

Locks are taken first under a five-second lock timeout: SHARE ROW EXCLUSIVE on
`community.public_users`, then ACCESS EXCLUSIVE on `community.threads`. The
checksum joins `services/community-postgres/src/migrations/manifest.ts`.

No grant changes. `grant-runtime.sql` changes only its comment: the App role's
table-level `INSERT` on `community.threads` covers the new column, and its
column `UPDATE` list (`title`, `description`, `tags`, `status`, `hidden_at`,
`position`, `version`, `updated_at`) leaves `proposer_id` and `created_by` out,
so a proposer is never rewritten. The receipt and the author event use the App
role's existing grants.

## App-role preflight

Read-only, after the migration. Every column must be true:

```sql
SELECT
  has_table_privilege(:'app_role', 'community.threads', 'SELECT') AS reads,
  has_table_privilege(:'app_role', 'community.threads', 'INSERT') AS creates,
  NOT has_column_privilege(:'app_role', 'community.threads', 'proposer_id', 'UPDATE') AS proposer_fixed,
  NOT has_column_privilege(:'app_role', 'community.threads', 'created_by', 'UPDATE') AS label_fixed,
  NOT has_table_privilege(:'app_role', 'community.threads', 'DELETE') AS no_delete,
  NOT has_table_privilege(:'app_role', 'community.threads', 'TRUNCATE') AS no_truncate,
  has_column_privilege(:'app_role', 'community.author_events', 'action', 'INSERT') AS events,
  has_table_privilege(:'app_role', 'community.author_command_receipts', 'SELECT')
    AND has_table_privilege(:'app_role', 'community.author_command_receipts', 'INSERT') AS receipts;
```

## Release order and rollback

One release carries the Backend, the Admin and the Web; the media worker, the
issuer and Payload/CMS are unchanged.

1. **Pre-check.** The private boolean
   `SELECT NOT EXISTS (SELECT 1 FROM community.threads WHERE created_by = 'user')`
   must be true; its answer stays in private evidence.
2. **Migrate.** `pnpm db:migrate:community` applies
   `20261129010000_user_proposed_threads.sql` with the migration authority. The
   running release starts with it applied: it never writes `created_by` `user`
   and reads no new column.
3. **Preflight.** Run the App-role preflight above. Re-applying the runtime
   grants is not needed and changes nothing if done.
4. **Restart** the Backend, then the Admin, then the Web. The Owner routes parse
   the operator Thread strictly, so the Backend and the Admin ship and roll back
   together: a new Backend answering `proposer` to an old Admin
   breaks 话题管理 once a user Thread exists. The Web goes last: a Web ahead of
   its Backend would offer 提出话题 to a route that is not there yet.

The commit merged for the release sets `ADMIN_MCP_CONTRACT_VERSION` to the
planned release day (`YYYY-MM-DD`, or `YYYY-MM-DD.2` for a second release that
day), re-dated if the release slips.

**Policy, agreement and notice.** The policy sentences, the registration
agreement version and the notice to users are an Owner and Production action at
the release, not part of the merge. The Web of this release serves the new text
of `apps/web/app/policies/content.ts`; the Owner raises the agreement version
and existing users are notified, as the 2026-11-03 policy change was handled.
Between the Backend's and the Web's restart the route exists but no screen
offers it.

An older Web tab shows no 提出话题, and every response parses as before.

**Rollback.** Return the Backend, the Admin and the Web together. The column,
its check, index and guard stay; user Threads stay as ordinary Threads, and the
previous Backend ignores `proposer_id`. Nothing is undone in the database. A Web
rolled back to a build without the new policy sentences also serves the older
policy text while user Threads stay public, so the Owner decides how the
published policy stays accurate in that case.

## Not built

The same list as section 5 of the amendment:

- a frequency limit on proposals (Owner: 「暂不设上限」); the Owner may add one
  later;
- a proposer editing, closing or deleting their own Thread;
- a public 发起人 line, or a list of my Threads;
- telling a proposer, outside the reporting path, that an operator hid the
  Thread;
- review before a user Thread shows;
- tags, images, links or mentions written by users;
- a Thread delete (irreversible; #355 S8b and its own amendment).

## Recorded deviations

- The writer froze the Behavior Matrix in Issue #390 r2 from the Owner's
  decisions above, and implementation began without the Owner's approval of that
  matrix (Constitution section 7). The Owner is asked to confirm it, with the
  implementer decisions R2–R15, at device acceptance and before signing; until
  then the matrix stands as the writer's freeze.
- `tests/unit/contracts/admin-mcp.test.ts` was outside the Approved module scope
  of Issue #390 r2 as first frozen. It changes only its sha256 pin of
  `apps/web/app/policies/content.ts`, with a comment naming the reason; the
  policy edit the Owner decided (R7) requires it. After review the Issue added
  it to the allowed paths (r2 change note 7). If the Owner changes the policy
  wording, the pin moves with it.
- `apps/web/features/home/home-screen.integration.test.tsx` tests the
  out-of-scope `home-screen.tsx`; it is in scope only through the Issue's clause
  for unit tests in the same directory as a listed file
  (`active-home-feed.tsx`).
- The task text's "public pages use `packages/data-access`" names no existing
  package; the enforced equivalent is `apps/web/lib/public-api`, fenced by
  `tests/unit/architecture/dependency-boundaries.test.ts`.
- The motion exception of R12.
- Issue #390 r2's Behavior Matrix first said the start-screen 时间轴 tile
  "shows 「关联词条 · 题名」". After the visual review the tile draws the
  entry's title alone on its caption line, its name staying 时间轴, and screen
  readers hear 「关联词条 · 题名」 as its description; a gone entry
  draws 「词条已不可用」. The Owner is asked to confirm this wording with the
  matrix.
- Only the Thread OpenAPI block's stale "Development only" text is corrected;
  other stale strings in `services/public-api/src/author-community-openapi.ts`,
  `apps/web/features/threads/threads-feed.tsx` and the header of the Content,
  Threads and Direct Messages section of `docs/development.md` stay.
