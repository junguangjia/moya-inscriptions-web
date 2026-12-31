# Owner Amendment — Admin MCP full control

- Status: Active for section 2 on the Owner's answers of 2026-12-30. Section 3
  records decisions of the same day that take effect only with the slice that
  carries each of them, after the Owner has seen and signed that slice's design.
- Effective date: at the merge of the PR that carries it.
- Authority: the Owner's instruction and answers of 2026-12-30, quoted in
  section 1, recorded in the `admin-mcp-full-control-v1` Issue.
- Applies to: Admin, contracts, Backend and the community database, for the
  `ai_operator` identity on `/api/mcp` and for the Owner's own operator routes,
  in Development and Production. It authorizes code and one migration. Each
  Production deployment, migration and configuration change stays a separate
  Owner approval under the 2026-08-24 amendment.
- Record: `docs/development/admin-mcp-full-control-v1.md`.
- Adds to the
  [2026-11-03 Admin MCP completion](2026-11-03-admin-mcp-completion.md), whose
  text and frozen Behavior Matrix are unchanged except where section 3 says so.

## 1. Owner instruction and answers

> 新开一个 thread 来专门处理 MCP 这个工具，因为我的 MCP 肯定是最高权限、最高级别、站长级别和管理员级别的。这个 MCP 工具应该全面到能够控制一切才对，说明做的还不够完备、不够完全，缺了很多很多的东西。

The Owner then answered four questions, each put with a recommendation and with
what could go wrong. The words are the options the Owner chose.

1. Who writes the Backend part, and whether one small migration may go with
   it:「Claude Code 写，含 migration」.
2. Which private content AI may read through MCP, several answers
   allowed:「都先关着」,「举报的证据文件」,「私信 DM」,「仅自己可见的作品」.
   Every option was chosen, the one that keeps all of them off included.
3. Which of the Owner's own controls to open, several answers
   allowed: 「开放 Admin 账号和 key」,「开放确认上限和隐私开关」. Reading the
   audit records and letting AI pause itself were offered and not chosen.
4. Which operations outside the MCP to bring in, several answers
   allowed:「永久删除 Catalog 和图片」,「重启、部署、改配置、SQL」. Plaintext
   phone, email and IP were offered and not chosen.

## 2. What this authorizes now

1. Claude Code writes the Backend part of this task, an exception to the
   standing split for this task alone.
2. `ai_operator` and the Owner's operator routes may list, find and read
   members' submitted Articles, hide a public one and bring it back. A hide
   opens a staff case, tells the author and can be appealed, as for a work. A
   decision on a member's report is still lifted by its own case's review only.
3. The author's working copy is never read, listed, matched or named. That rule
   of the 2026-11-03 record stands.
4. One community migration, `20261230010000`: the trigger that ends a deleted
   Article draft also admits an operator's hide or restore of its public page,
   and nothing else. It changes no row.
5. `admin_preview` checks the content of an editorial Article or collection
   against the collection's own field rules before it seals.

## 3. Recorded, not in force yet

Each waits for its slice. Until then the 2026-11-03 amendment holds as written:
sections 4, 6, 7 and 8 there are unchanged.

1. Report evidence files, direct messages and self-only works: their tools are
   to be built behind the switches that exist. The answers name both keeping
   them off and opening them, so no switch is opened by this amendment. The
   public policy text comes first, as section 6 of that amendment requires.
2. Admin accounts and MCP keys, the confirmation threshold and the sensitive
   switches: to be opened to AI.
3. Permanent deletion of Catalog records and media: to be opened.
4. Restart, deploy, configuration change and SQL: to be opened.

What this task's record keeps whatever section 3 becomes: previews, receipts,
the separate audit identity `ai-admin`, and a confirmation of an irreversible
run above the threshold. Audit records, the pause switch, and plaintext phone,
email and IP stay as the 2026-11-03 amendment has them, because the Owner did
not choose to open them.
