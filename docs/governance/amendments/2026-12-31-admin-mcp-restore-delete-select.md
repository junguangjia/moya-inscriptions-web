# Owner Amendment — Admin MCP: restore, delete, select

- Status: Active for the code on the Owner's words of 2026-12-31. The Owner's
  signature is asked for at the merge of the PR that carries it.
- Effective date: at that merge.
- Authority: the Owner's instruction of 2026-12-31, quoted in section 1, and the
  Owner's answer of 2026-12-30 that Claude Code writes the Backend part of the
  Admin MCP task.
- Applies to: Admin, contracts, Backend and the community PostgreSQL adapters,
  for the `ai_operator` identity on `/api/mcp` and for the Owner's own operator
  routes, in Development and Production. It authorizes code and no migration.
  The merge and each release stay separate Owner approvals under the 2026-08-24
  amendment.
- Record: section 5 of `docs/development/admin-mcp-full-control-v1.md`, slice F2
  of Issue #551.
- Adds to the
  [2026-12-30 Admin MCP full control](2026-12-30-admin-mcp-full-control.md) and
  the [2026-11-03 Admin MCP completion](2026-11-03-admin-mcp-completion.md),
  whose text and frozen Behavior Matrix are unchanged.

## 1. Owner instruction

The Owner was shown this message for the task and answered with the line under
it.

> 开始 F2。范围就是你上次列出的那一批：一步恢复自己下架的作品、评论和账号；删除评论正文和整串讨论；按筛选条件批量处理；让搜索能找到 Thread 回答。你说过要先给我看设计的那几项权限（Admin 账号和 key、永久删除、SQL 等），仍然先给我看设计。

> 这个任务我授权

## 2. What this authorizes

1. **Restore in one command.** Setting a work visible, unhiding a comment, a
   reply or an answer to a Thread, and reinstating an account also close the
   staff cases that alone kept it down, as a review that overturns each would:
   its author is told, and the history names who did it. It holds for the
   Owner's own page as for AI, because both use one operation. A decision on a
   member's report or a rights notice is lifted by its own case's review only,
   and such a restore answers `HELD_BY_REPORT` and writes nothing.
2. **Two irreversible community writes through the run engine.**
   `community.delete-body` and `community.remove-thread` are built as sections 2
   and 5 of the 2026-11-03 amendment authorize them: preview, then AI executes,
   and above the threshold one Owner confirmation.
3. **Selection by a list's filter**, for `ai_operator`, as the 2026-11-03
   amendment authorizes it, and a run drawn from an earlier run's targets, so
   its inverse op undoes it. An undo takes back that run alone: what anyone
   decided since stands, and nothing becomes public that was not public before.
   Members' Articles and accounts join the lists named there.
4. **Answers to a Thread** and their replies are found, previewed and moderated
   as any comment is.

## 3. What stays

- Section 3 of the 2026-12-30 amendment is still not in force: Admin accounts
  and keys, the threshold and the switches, permanent deletion of Catalog
  records and media, and server operations each wait for a design the Owner has
  seen and signed. Deleting a comment's text is none of these.
- Self-only works, and what stands under them, stay with the Owner on every path
  here.
- Forwarding a report's text and abandoning a publishing job are not part of
  this.
- `automation` reaches none of it, and a reviewer only reads.
