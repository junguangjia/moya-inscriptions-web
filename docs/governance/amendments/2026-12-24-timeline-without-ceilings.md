# Owner Amendment — The Home timeline without ceilings

- Status: Signed by the Owner on 2026-12-25 (「都同意」: the signature, the
  merge of PR #537 and the release of the Backend, the Admin, the Web and the
  compression of the public lists, answered together). The question named the
  two changes a reader or operator can notice: how soon the public list follows
  a change, and what a device may keep (section 2, items 4 and 5).
- Effective date: at the merge of PR #537.
- Authority: the Owner's instructions of 2026-12-24, quoted in section 1 and
  recorded as Issue #530 r2 (`timeline-fast-load-v1`).
- Applies to: the public contract, the Backend, Admin with its MCP, and the
  timeline import, in Development and Production, for the rows of
  `community.timeline_entries` and their public reads, in a closed beta as in
  public. It authorizes code and documentation: no migration, no grant and no
  data change. Each Production deployment and configuration change stays a
  separate Owner approval under the 2026-08-24 amendment.
- Record: `docs/development/home-timeline-v1.md`, "How the list travels". Scope
  and the Behavior Matrix are in Issue #530 r2.

## 1. Owner instruction

On the timeline opening slowly as its rows grew:

> 实际分析这种应该怎么设计才能够大幅度改善

On the ceilings: a response estimate that refuses operator writes, a maximum
number of rows, and a size limit on the phone's copy:

> 这是什么情况，我不要这种限制

On the proposed design:

> 可以 但是确保你是最优方案

## 2. What changes

1. The timeline has no maximum number of rows and no maximum size.
   `TIMELINE_ENTRIES_MAXIMUM`, `TIMELINE_RESPONSE_BYTES_MAXIMUM` and the
   response estimate leave the contract, both adapters, the import and the
   operator summary. They are removed, not raised.
2. The refusals `TIMELINE_FULL` and `TIMELINE_TOO_LARGE` no longer exist.
3. What made the ceilings necessary goes with them: one answer that had to pass
   the Web's relay whole and was assembled on every read. The Backend keeps the
   finished list in memory, and two new public reads,
   `GET /v1/community/timeline/manifest` and
   `GET /v1/community/timeline/parts/{partId}`, carry the same rows in parts.
4. The public list therefore follows a change after a short, stated time instead
   of at the next read.
5. A reader's device may keep what it has read of the timeline, and use a part
   for 30 days without asking, so that a later visit fetches only what changed
   (Issue #530, design item 3). In that time the rows stay readable on that
   device after sign-out, after its account is removed from a closed beta and
   after a row is hidden, and nothing can recall them (section 3).

## 3. Rule classification (Constitution section 20)

The rationale for every MODERNIZE is section 1.

| Rule                                                                         | Citation                                                                                                                                                 | Class             | Effect                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         | What stays                                                                                                                                                                                                                                                                                                                                   |
| ---------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| A write that grows the timeline past a limit is refused                      | 2026-11-06 section 2, the App role row; section 3, "Write refused by rule" and "Stored row that fails the contract"                                      | MODERNIZE         | No write is refused for how many rows there are or how large the list is                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       | `ENTRY_EXISTS`, `CATALOG_ALREADY_LINKED`, `ENTRY_INVALID` and `SET_CHANGED`; versions, receipts, events and the shared lock; a write is refused only for what it makes worse                                                                                                                                                                 |
| The summary carries the row and size limits                                  | 2026-11-06 section 3, "Timeline counts"                                                                                                                  | MODERNIZE         | `community.read-timeline-summary` reports no limits                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            | Every count; counts only, no row text                                                                                                                                                                                                                                                                                                        |
| The import holds its whole file to the row and whole-set checks              | 2026-11-06 section 2, the sole writer row; section 3, "Import while operator-written or hidden rows exist"                                               | MODERNIZE, narrow | The file has no maximum number of rows and no size check                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       | Every row passes the contract, each id and Catalog record appears once; dry run by default; refusals with counts only; never a tool                                                                                                                                                                                                          |
| A hidden row is absent from the public read at the next read                 | 2026-11-06 section 3, "Hidden row on the public timeline"                                                                                                | MODERNIZE         | An operator's change shows within about two seconds, a hidden row included. A Catalog change or an import shows within about a minute of the next read. A linked image that a fault keeps from resolving holds nothing back: it is taken from the last list for ten minutes at most, and then its row shows as text. When no list can be assembled, because the database fails or no image resolves at all, the last good one stays for ten minutes at most, and a change made meanwhile waits with it; then the read fails as it did before                                                                                   | The eligibility and delivery rules of linked records stay the only authority on what is public: an image is taken over only while its published record still names it. The Backend keeps no replaced part, so a hidden or withdrawn row cannot be fetched from it under an old name                                                          |
| No protected Production answer may be stored: the Backend answers `no-store` | `docs/production/closed-beta-access-v1.md` (Issue #212), "Where it is enforced"; its first exception, profile images, is an Owner decision of 2026-10-13 | MODERNIZE, narrow | The reader's own browser or app may keep the three timeline reads, in a closed beta as in public. The whole list and the manifest are asked for again on every load. A part is used for 30 days without asking, and then asked for again. So for that long the parts a device has read stay readable in its browser cache after sign-out, after its account is removed from the closed beta and after a row in them is hidden or withdrawn, unless the browser evicts them sooner. The page shows only what the Backend still answers, but whoever uses that browser can open a part by its address, and nothing can recall it | Never a shared cache. The three reads hold the rows every admitted reader gets and nothing about an account. The Backend decides access on every request that reaches it: it refuses a removed account the manifest and every part, and a refusal is never stored. Every other protected answer, apart from profile images, stays `no-store` |
| `GET /v1/community/timeline` is unchanged                                    | 2026-11-06 section 2, first row                                                                                                                          | PRESERVE          | It answers from the kept list, with an entity tag, and compressed to a client that accepts it                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | Its path, body and meaning, for every installed app; the product access gate                                                                                                                                                                                                                                                                 |
| Unapproved Public Contract expansion is a STOP                               | Constitution section 17, item 2                                                                                                                          | MODERNIZE, narrow | The two public reads named in section 2 are approved                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                           | They carry the rows that `GET /v1/community/timeline` answers, behind the same gate; no other expansion                                                                                                                                                                                                                                      |
| Constitution sections 1, 3, 7 and 19; 2026-08-24; 2026-09-07 confidentiality |                                                                                                                                                          | PRESERVE          | Frozen scope and Behavior Matrix; shared types only in `packages/contracts`; no direct UI database access; no migration; no dependency change                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | Unchanged                                                                                                                                                                                                                                                                                                                                    |

Every other row of the 2026-11-06 amendment, and the 2026-11-07 amendment on
posts, stand as signed.

## 4. What stays bounded

The limits that protect a single request: pages of 50 rows, 100 `ids`, 100
targets in one `admin_execute` call, text lengths, and one start year in a
reorder.

## 5. Not covered

The Android app still refuses a list of more than 5,000 rows, until its own task
removes that. A size limit on the device's copy exists only in Android work that
is not merged yet; the same task removes it there. No edge caching rule and no
object storage is part of this.

## 6. Documents corrected with this work

`docs/development/home-timeline-v1.md`;
`docs/production/closed-beta-access-v1.md`, what a device may keep;
`docs/deployment/full-release-database-v1.md`, the timeline part;
`docs/architecture.md` and `docs/project-status.md`, the Home timeline lines;
`infra/production/README.md`, compression of the public JSON lists and the
uncached public responses; `services/public-api/openapi/openapi.json`,
regenerated; the head of the 2026-11-06 amendment; root `AGENTS.md` active list,
with its line cap in `scripts/agent-workflow.test.mjs`.
