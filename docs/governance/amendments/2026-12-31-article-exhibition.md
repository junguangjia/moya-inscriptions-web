# Owner Amendment — Exhibitions in news

- Status: Draft for the Owner. It takes effect with the merge of the PR that
  carries it, on the Owner's word.
- Authority: the Owner's instruction of 2026-12-31 that settles the design of
  the news Article page, quoted in section 1.
- Applies to: Admin (Payload CMS), the CMS database, Admin MCP and its
  contracts, the Backend's editorial reads, two public reads and the Web reader.
  It authorizes code and one CMS migration. The merge, the Production migration,
  each release and any change to Production content stay separate Owner
  approvals.
- Record: `docs/development/article-exhibition-v1.md`, Issue #555.

## 1. Owner instruction

> 版式，从上到下：1. 顶部短短几行：展期、地点、开放时间、票价，下面放购票或预约入口。2. 重点藏品：最重要的 1 到 3 件排在最前，每件配大图，写清名称、作者、年代、为什么值得看。3. 其他看点接在后面，有换展的写明日期。
>
> 介绍不要收起来，全部直接展开。……链接和二维码只用馆方自己发布的，找不到就不放。不用预约的馆直接写明。图片出处保留。

## 2. What this authorizes

1. A news Article carries the facts of the exhibition it reports on, and a
   section can be about one exhibited work, as a highlight or as one of the
   others.
2. The entry for tickets or booking is an address the museum itself publishes.
3. A client that asks by request header gets both in fields of their own. Every
   other client gets today's shape, with the same facts in the text.

## 3. Rule classification (Constitution section 20)

| Rule                                                                          | Citation                               | Class     | Effect                                                                                      | What stays                                                    |
| ----------------------------------------------------------------------------- | -------------------------------------- | --------- | ------------------------------------------------------------------------------------------- | ------------------------------------------------------------- |
| Unapproved DB migration, and unapproved Public Contract expansion, are a STOP | Constitution section 17, items 2 and 3 | MODERNIZE | One CMS migration that only adds; two public reads answer more fields to a client that asks | Migrations only; the answer to every other client keeps shape |
| Drafts, versions, exact-revision approval, published-only reads               | 2026-09-07 P2-04                       | PRESERVE  | —                                                                                           | An approval given before the release names the same content   |
| Picture credits and rights                                                    | 2026-12-31 pictures of an Article      | PRESERVE  | —                                                                                           | Credit and source under every picture                         |
