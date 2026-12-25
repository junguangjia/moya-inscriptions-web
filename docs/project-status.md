> 2026-09-11 update: T09-F1、Search V1、P2-04 Payload editorial/MCP
> automation 与 P2-R2A 均已合入 `main`。P2-R2B Stage
> B 目标环境已装载 3 条批准资料与 20 个媒体对象并在目标内发布，但公开入口、媒体自定义域名、Production 启动与发布仍未完成，该云端轨道明确 parked。当前没有公开的 Production
> release。Public
> user/community 开发可独立于 parked 的 Production-release 轨道继续，但须先通过其自身的 Owner
> amendment（Community V1）冻结范围。

# 当前项目状态

## HarmonyOS native client v1 — 2026-12-25

On 2026-12-25 the Owner signed the
[HarmonyOS native client amendment](governance/amendments/2026-12-25-harmony-native-client.md)
(HD1–HD12) and approved the full pure-native HarmonyOS 6 (`API 26`) plan in
[HarmonyOS native client v1](development/harmony-native-client-v1.md)
(`H0.5–H7`, covering all 159 published Public API operations, iOS 0.2 aesthetic
translated into HarmonyOS 6 HDS, pure-native `vertical-text`, `photo-edit`, and
`article-editor` HAR engines, and Phone/Foldable/Tablet adaptation). Increment
`H0.5` (`harmony-foundation-tokens-parity-v1`, Issue #531) establishes the
zero-drift generators, parity matrix, local verification runner, and shared
`common/design-system` and `common/core-model` HAR modules. Hosted HarmonyOS CI
remains `HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED`; `S1` (production
ingress), `S3` (native analytics), `S4` (host App Linking), and AppGallery
release publication remain separate Owner authorities. This entry records
authorization and plan only; it claims no deployment or acceptance.

## Upload timing instrumentation — 2026-10-18

Task `upload-timing-instrumentation-v1` (Issue #291 r1, Owner-approved) records
content-free server-side upload and processing times for every upload: a claim
time on jobs, Backend first and last byte and attempt counts per component,
resends refused after a commit (lost answers), per-role render times in one
media worker log line, an nginx upload log template and an Owner-run read-only
report. The delivery stop is a Draft PR with independent review; the Owner
decides when it merges. Once merged, `main` carries the unapplied migration
`20261019020000`, and any Backend or worker release from `main` applies it and
the runtime grants first. See the
[task record](development/upload-timing-instrumentation-v1.md). This entry
records authorization and plan only; it claims no deployment.

## Upload lost-answer recovery — 2026-10-18

Issue #292 (`upload-lost-answer-recovery-v1`, Web client only): a fully sent
photo whose upload answer is lost is confirmed by re-reading the item for up to
30 s and resent at most once per user action, within the Owner-approved INV-1
bounds; otherwise today's failure stays. Draft until Owner real-device
acceptance; nothing is deployed.

## Media pipeline increment 3a — 2026-10-13

Issue #206 r21 splits increment 3 of the unified media pipeline. 3a "profile
renditions" (task `profile-media-renditions-v1`, Issue #270 r1) makes avatars
and covers a third rendition subject keyed by the unchanged user-media id: four
WebP roles rendered from the stored PNG in the media-worker sandbox, queued only
by a paced worker sweep and served through an authorized origin route. 3b keeps
direct upload and moving profile bytes out of PostgreSQL; until 3b is deployed,
avatar and cover bytes stay in PostgreSQL.

3a is merged to `main` as one PR after the Owner accepted a Development preview
on a phone (2026-10-14); nothing is deployed. Until the 3a release, `main`
carries the unapplied migration `20261014010000`, so a Backend release from
`main` follows the 3a runbook and no Web-only release is cut from `main`. Its
release is one late-night window from the tag `media-pipeline-inc3a` with both
switches off. `MEDIA_PROFILE_RENDER` (worker) is turned on in that window and
starts the paced backfill. `MEDIA_PROFILE_RENDITIONS` (Backend) follows at least
72 h later, after at least 95% coverage and the Owner's checks. The same release
removes the once-per-New-York-day avatar-change limit. Every Production
operation, reads and probes included, needs the Owner's per-action "run". See
the [task record](development/profile-media-renditions-v1.md) and the
[release runbook](deployment/media-profile-renditions-inc3a.md). This entry
records authorization and plan only; it claims no deployment or acceptance.

## Media pipeline Increment 2 checkpoint — 2026-10-08

Issue
[#206 r15](https://github.com/junguangjia/moya-inscriptions-web/issues/206)
records the Owner's choice A: prepare publication and EdgeOne delivery now;
activate unsigned direct delivery only during an intentional public-mode
transition. Closed Beta retains the existing relays and Catalog's short-lived
bearer URLs. Code preparation defaults to publication off and relay delivery.

The 2026-10-08 16:41 UTC read-only Production checkpoint found Web/current at
`db63dadf426773a0fa5d205709da0dc41dea3a23`, four other service bindings at
`466b6bf74b87efa6526f19dd782f932e16f74abe`, and all five services active with
Closed Beta enabled. These are timestamped observations, not Increment 2
deployment acceptance. Increment 2 still requires exact-candidate validation,
independent review, required CI and release/deployment gates. Public CDN
activation and real CDN acceptance remain deferred. See the
[Increment 2 runbook](deployment/media-publication-inc2.md).

能力基线审计：2026-09-04；本轮有限事实更新：2026-09-17

本文件是 current project status、active Phase 2 work、Production
gaps 与远端 lineage disposition 的唯一动态来源。历史实现过程保留在 PR、ADR 与
`docs/history/`，不作为当前任务状态。

## 基线读取规则

```text
Shared development branch:
main

Audited capability baseline:
14ee3c0c57a73ee3a3995e9d64c698243c0a2447
feat(import): add Catalog import v2 (#86)
```

该 SHA 是本次全仓审计所依据的不可变能力基线，不是一个会自动更新的“current
head”字段。每个新任务开始前必须 fetch 并实时解析最新
`origin/main`；不得复制本文件中的历史审计 SHA 作为分支起点。

`main` 是唯一长期 shared branch、默认分支和当前开发主线。

## 当前完整发布集成

2026-10-02 Owner 已选择一次完整发布现有 Web/Backend 业务，任务
[`full-release-runtime-v1` #191](https://github.com/junguangjia/moya-inscriptions-web/issues/191)
正在准备 Production runtime、真实业务入口与本地 Production
build 验收。范围与 Development/Production 行为矩阵见
[`full-release-runtime-v1`](production/full-release-runtime-v1.md)。此次明确授权仅替代已实现业务的 Development-only 可用性限制；UI、数据身份、权限、审核规则与 QA 隔离不变。Owner 的2026-10-02续行授权在同一 PR195 中补齐 Production
auth factory/provider/config、B 已合入的 COS/worker，以及原 Article
AI/MCP/OAuth 正式接线。C196 已合入；Owner 已授权合并前向环境约束修复197，并从 main
6e7b30fbae09715609d3faa521401f0484c09970 整合。其合并后 CI 的随机测试目录碰撞失败已保留并修复，最终候选仍须重新通过全部适用门槛。模拟 provider、真实服务与最终共同候选验收分别记录，未执行项不得记为通过。PR195 交付停在 Draft 与 Owner 视觉验收；尚未授权或执行公开部署、流量变更、PR195
Ready 或合并。

PR195 的 r4 补齐现有 Article 待审队列、精确版本预览和 Owner 审核入口，并修复 r3 云端累计测试超时的重复依赖构建；测试与时间门槛不变。真实 HTTP、受限角色和桌面/手机共同候选验收仍在执行，模拟 provider/COS 不代表真实外部服务已验证。

## 先前只读阶段基线（完整发布选择前）

```text
Phase 2 — trustworthy read-only digital Catalog MVP
```

目标是发布具有受治理内容、真实媒体、正式搜索、最小 Operator
governance 和可恢复 Production operations 的只读 Catalog。

Phase 2 的 Production-release critical path 不包含普通 public-user
identity、favorites/likes、comments、posts、user upload、social
following、messaging、native mobile apps、transactions、AI
recommendation、OCR 或 knowledge graph。自 2026-09-11 起，public
user/community 开发作为独立轨道进行，不以 Production
release 为前提，也不阻塞 Production release；其第一步是 Community V1
scope/architecture
amendment，在该 amendment 获批前不得实现 community 持久化、身份或 API。

## 已完成的 Formal Web

### Formal root

```text
apps/web/app/page.tsx
  → request-rendered Production states
  → T02pProductPreview
  → ProductShell
```

Formal `/` 已完成 React cutover。旧 static T02 document 不再是 Formal
runtime；它只保留为 direct Prototype 和 legacy regression evidence。

### Product Shell

当前正式 React Product 包含：

- Home、Inscriptions、Calligraphy；
- Settings、theme 与 feed-layout preference；
- platform/orientation handling；
- Back/Forward 与 canonical query/history；
- per-destination scroll restoration；
- Detail scroll restoration；
- opener focus restoration；
- mutually exclusive Topic、Detail、Viewer 与 Settings layers；
- Search V1 presentation（fullscreen search、Search → Detail → Back）；
- QA long-press quick actions（Development/QA only）；
- Development/QA 与 Production isolation。

### Home and Browse

```text
Home Discover:
real Public Catalog first page

Home Timeline:
read-only rows; the first come with the page, the whole list in parts
(/v1/community/timeline/manifest and /v1/community/timeline/parts/{partId});
truthful unavailable when the read fails or returns no rows

Home Topics:
truthful unavailable in Production

Inscriptions:
kind=inscription + explicit progressive loading

Calligraphy 全部:
kind=calligraphy + explicit progressive loading

Calligraphy 墨迹 / 拓本:
truthful classification-unavailable
```

Initial server page is `page=1&pageSize=24`. Later pages use explicit
“继续加载”, preserve existing records on failure, support same-page retry, and
retain mounted list/scroll/opener state across Detail/Viewer journeys. Home
Discover does not yet progressively load; this remains a separate known product
gap (see “下一步任务”).

No canonical `ink/rubbing` field exists. Formal UI must not infer classification
from titles, aliases, summaries, periods, media, or hard-coded IDs.

### Detail and media

One shared Catalog Detail and Viewer currently support:

- truthful loading/not-found/unavailable/unexpected-error states；
- Catalog Content V1 Detail presentation（contributors、script
  style、transcription、historical context、scholarly research、scoped
  citations；PR #89）；
- no-media、single-media、multiple-media and failed-media states；
- bounded Detail Carousel；
- full-screen Viewer；
- fit、zoom、pan、pinch and media paging；
- owned-media validation；
- direct Detail/Viewer query entry；
- Back/Forward、scroll and focus restoration。

## Backend, data, and import capabilities

Completed foundation includes:

- strict Public Catalog list/detail Contracts；
- `CatalogKind = inscription | calligraphy`；
- page-based list query and error contracts；
- Public Catalog list/detail HTTP API；
- Public Search API（`GET /v1/catalog-search`）；
- backend application boundary and `CatalogQueryPort`；
- PostgreSQL adapter、queries、migrations and readiness ledger（18.4 local
  development；18.6 verified remote target）；
- backend-owned `StorageUrlResolver` boundary；
- the controlled CSV/XLSX importer and `catalog-import/v1`/`v2` were retired on
  2026-11-29（[amendment](governance/amendments/2026-11-29-catalog-import-retirement.md)）；
- Payload CMS editorial source（native draft/version/media、Owner
  approval、published-only public reads、editorial MCP automation）；
- deterministic JSON Schema and OpenAPI generation；
- format、lint、typecheck、unit/integration、PostgreSQL、CMS、build and browser
  E2E CI。

## P2-01 — Catalog Content V1

```text
T09-C0:  CLOSED / PASS
Contract, roles, content fields, citation scopes, JSON Schema, OpenAPI, ADR

T09-B1A: CLOSED / PASS
PostgreSQL persistence, ordered contributors, citation scopes, read projection,
explicit Public mapping and Detail API readback

T09-B1B: CLOSED / PASS (retired 2026-11-29)
catalog-import/v2 XLSX/CSV, canonical hash, dry-run, approval, transactional
apply, rollback, replay and v1 compatibility

T09-F1:  CLOSED / PASS
React Detail presentation for all Content V1 fields and scoped citations
(PR #89, merged 2026-09-04)
```

Current Content V1 fields are:

- `contributors`;
- `scriptStyle`;
- `transcription`;
- `historicalContext`;
- `scholarlyResearch`;
- source-citation `appliesTo`.

Backend 与 React
Detail 均已支持这些字段（importer 曾支持，已于 2026-11-29 退役）。P2-01 整体 CLOSED。

## Production gaps

The repository now contains the P2-R2A production topology (three loopback
services behind Nginx, distinct service users, env templates and systemd units)
and the necessary IP-identity TLS fix for a literal-IP PostgreSQL endpoint (PR
#107). Backup/restore and rollback guidance is still the pre-existing
provider-neutral rollback plan and the P2-04 CMS recovery notes; P2-R2A defers
backup/restore execution to a separately approved production operation. The
repository still does not contain, and no public environment yet provides:

- a public Production release or release tag；
- an Owner-controlled media custom domain bound to the private COS bucket and a
  configured `COS_MEDIA_ORIGIN`；
- a public protected HTTPS entry serving Web and Backend；
- Production real-device smoke, logs or monitoring evidence for a public entry。

The P2-R2B Stage B target environment (new CVM, TencentDB PostgreSQL 18.6 with
`verify-full` TLS, private COS with two least-privilege identities) has been
prepared and loaded with the 3 approved Catalog records and 20 hash-verified
media objects; the 3 records are published on that target, a formal backup and
an isolated restore were verified, and a real Payload Owner account exists. Web
and Backend are not started there because the media domain is unresolved. This
is deployment-candidate evidence, not a Production release. The old personal
server, old COS and the isolated restore database remain unchanged pending Owner
acceptance.

## Remaining Phase 2 roadmap

### P2-01 — CLOSED

All four P2-01 tasks are closed; see above.

### P2-02 — Production Data and Media Pilot

Delivered as the bounded remote HTTPS Pilot (PR #97; protected IP entry, three
real records, twenty verified COS objects). It remains non-production evidence
and was superseded as a data source by the P2-R2B Stage B export and target
load.

### P2-03 — Search V1

已实现并合入主干（PR #101）；保留其已验收前端与公共 API 行为。已交付范围：

- governed Search Contract；
- Chinese normalization；
- PostgreSQL search/ranking；
- deterministic pagination；
- Golden Query Set；
- Public Search API；
- frontend Search presentation。

Local array filtering is not Search V1. Elasticsearch, vector databases, and AI
embeddings are not pre-authorized.

### P2-04 — Payload editorial workflow and Codex automation

The Owner-approved P2-04 amendment replaces the earlier minimal-operator-only
scope with self-hosted Payload Admin, official MCP/REST, PostgreSQL and COS. It
includes native draft/version/media editing, scoped automated batches,
exact-revision Owner approval and published-only public reads. It does not add
ordinary public-user accounts or community features.

Payload Admin、editorial MCP automation 与 published-only 数据读取已合入主干（PR
#102、#104），Stage A 已完成。P2-R2B Stage
B 已在目标环境执行正式 migrations、导入并发布 3 条资料，但正式内容源切换、traffic
cutover 仍未执行；XLSX/CSV 导入入口已于 2026-11-29 退役（Issue
#426）。历史验证与实施过程见
[implementation and evidence](cms/p2-04-implementation.md) and the
[single operations guide](cms/operations.md).

### P2-R2 — Production Release Gate

```text
P2-R2A  Production topology & development readiness   CLOSED / PASS (PR #105)
P2-R2B  Tencent Stage B transfer                      IN PROGRESS — PARKED
```

P2-R2B completed on the target: database identity/TLS/migrations/role
separation, media transfer 20/20 hash-verified, 3 records published, backup and
isolated restore, real Owner account. Parked until explicit Owner instruction:
media custom domain and `COS_MEDIA_ORIGIN`, public protected HTTPS entry,
Web/Backend Production start, real-device Production smoke, release tag, GitHub
Release, ICP/domain work. Do not resume these without explicit instruction.

## Apple bootstrap and validation profiles

2026-09-17 limited factual update:

Apple Multiplatform bootstrap is delivered to `main` (Issue #145 / PR #146,
merge `20425a22a62a6bfec222f741f7c085b7367b9bd1`). Local released Xcode 27 / iOS
27 Simulator and physical-iPhone bootstrap acceptance are complete. Issue #142
remains the historical LOCAL-ONLY Apple baseline record and is not extended.

Validation profiles are delivered (amendment
[2026-09-16 validation profiles](governance/amendments/2026-09-16-validation-profiles.md);
Issue #148 / PR #149, merge `81c819df782e5f83cf8761fe19a81468bf19e07c`): fast
feedback is separated from full acceptance for Apple, Web, and CMS. Hosted
released-Xcode-27 CI remains pending and nonblocking. No native product feature
has yet been implemented.

## HarmonyOS repository foundation

2026-09-18 limited factual update:

HarmonyOS is authorized as an independent native ArtVenn client domain
(`apps/harmony/**`). The repository foundation and partner handoff are delivered
by this task. Native Harmony product implementation has not started. Real DevEco
project generation remains for the partner bootstrap task (Harmony Multidevice
Bootstrap V1). No AppGallery publication authority and no Production deployment
authority have been granted. Apple and Harmony remain independently developed
native clients. The existing Backend / Public API remains the intended shared
service boundary. Hosted Harmony native CI is
`HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED`.

## Android native client

2026-12-01 authorization:

The
[Android native client amendment](governance/amendments/2026-12-01-android-native-client.md)
authorizes an independent Kotlin and Jetpack Compose client. The
[A0 foundation and increment plan](development/android-native-client-v1.md)
defines its scope, verification and performance gates. A0 covers the foundation.
Each user-visible increment requires a separate scope revision and Owner
real-device acceptance.

2026-12-02 increment A1 (revision r5 of Issue #447):

A0 merged on 2026-12-02. A1, "Shell and reading", delivers the signed-out
reader's shell and navigation, device preferences, 发现, 碑刻, 书帖, Catalog
Search, Catalog Detail, the Viewer, the image pipeline and caches, cache-first
cold start, the link router, navigation glass, the paper texture, the launcher
identity and the Development QA entry, as a Draft PR. Independent review,
required CI and the Owner's real-device acceptance (P1 to P3 and the `pair` and
`device` rows) remain before merge.

2026-12-02 increment A2a (revision r6 of Issue #447):

A2 is split. A2a, "Signed-out social reading", adds the post author header, the
author profile with its tabs and people lists, a work's Detail, share, device
favorites and history on the 用户 guest page, and the product-access notice, as
a Draft PR stacked on A1. A2b (accounts) waits for the Shared task
`native-session-api-v1`, which publishes native session issuance and the sign-in
operations.

2026-12-03 increment A2b (revision r7 of Issue #447):

The Shared task `native-session-api-v1` merged as #468 and publishes native
sessions for Development. A2b, "Accounts and social state", delivers sign-in,
registration and password reset; up to three accounts with switching and
sign-out; likes, server favorites with the device-favorites merge, quick actions
and the double-tap like; follow and block; the signed-in 用户 page and Settings
with factor changes; and avatar and background upload. It is delivered as a
Draft PR stacked on A2a. Independent review, required CI and the Owner's
real-device acceptance together with A1 and A2a (the signed-in P1, the
own 用户 grid P2 and the `pair` and `device` rows) remain before merge.
Production stays untouched until S1.

## 下一步任务

```text
Required branch origin for every task:
fresh latest origin/main
```

Active development tracks (independent of the parked cloud track):

1. **Community V1** — the
   [Community V1 scope amendment](governance/amendments/2026-09-11-community-v1-scope.md)
   is Active (Owner-approved 2026-09-11) and records the product decisions:
   Owner-controlled publication setting (`DIRECT_PUBLICATION` initial default
   since the 2026-09-12 scope amendment, which also adds the small hot-comment
   section above the latest roots), Development test-account sign-in,
   system-assigned handles, Payload Admin moderation over a Backend operator
   boundary, text comments first, flat paginated replies, Production deferred.
   PR #106's comment UI was accepted at `8e7d12a` and merged as `b27c85c`.
   Implementation ran in three separately reviewable stages, all complete:
   identity/session foundation → comment contract, persistence, API and
   moderation → connecting the merged #106 UI seam to the real API. Mission 2A
   (public-user identity, Backend-owned sessions, `GET /v1/me`, the
   Development-only test-account sign-in and the `/dev/community` entry) is
   merged as `4077aef` after the Owner's Development acceptance at `76655ff`.
   Mission 2B (Catalog comments with one reply level, bounded reply pagination,
   hot-first listing, the Owner-controlled publication setting defaulting to
   direct publication, the same-origin comment routes and the Backend operator
   boundary) is merged as `3d0f69e`; its Development acceptance preview
   (`/dev/community/preview`) as `9c75964`; the revised moderation workspace in
   Payload Admin, visually accepted by the Owner on 2026-09-12, as `0fa6d5e`.
   Mission 2C (the Formal root, `/dev/t02p` and the preview composing the real
   comment client through the frozen seam, Development runtime only) passed
   Owner acceptance on 2026-09-12 at `8f5e7b3` and is merged as `5aefc25`; its
   frozen Behavior Matrix and the acceptance record are in
   `docs/community/mission-2c-formal-comments.md`. Community features stay
   unavailable in Production: outside the Development runtime the Formal
   composition resolves to no comment section and no Development sign-in link,
   and opening any Community surface in Production still requires decision 7 of
   the amendment, the P2-R2 release gates and separate Owner Production
   authority.

   **Community V1's currently authorized Development implementation is closed.**
   Missions 2A, 2B and 2C are merged and verified at their merged heads; no
   further work in this track is authorized without a new Owner decision. Two
   maintenance pull requests closed with the milestone: PR #115, which makes the
   PostgreSQL suites refuse a non-synthetic `TEST_DATABASE_URL` before their
   first database access, merged as `7700341`; and PR #111, which makes the
   editorial batch budget expiry deterministic through an injectable clock,
   merged as `702a168`.

   This closure is about the Community V1 Development implementation only. The
   Phase 2 Catalog software and its still-incomplete Production release remain
   separate status dimensions, tracked above and in the Production gaps section;
   closing Community V1 changes neither.

   Development database incident of 2026-09-12, recorded factually: a PostgreSQL
   integration run was pointed at the live `yoyi_dev` database, and its
   `community` rows were deleted. The synthetic acceptance data was re-created
   from `infra/development/community-acceptance-comments.sql` and
   `community-acceptance-queue.sql` — that is re-creation of synthetic fixtures,
   not recovery. The Development comments, moderation history and sessions from
   the earlier acceptance session were not recovered, and no backup of them
   existed; a restricted-permission local dump of the `community` schema, held
   outside the repository, was taken during this closure. PR #115 now refuses
   such a target inside the suites, and both Development seed files refuse any
   database but `yoyi_dev`. The guard reads the database name only and covers
   those suites only: `node scripts/verify.mjs test` still runs
   `pnpm db:migrate` against `TEST_DATABASE_URL` before them, and
   `pnpm test:cms` runs through `scripts/editorial/verify-cms.mjs` under its own
   separate check, so test preparation must still be aimed at a disposable
   target such as the isolated `compose.postgres.yml` container. The
   `wf-test-target-safety` task closes that gap at the preparation entry points:
   `verify.mjs test`, the migration it runs and `test:cms` now refuse any target
   that does not carry the explicit `yoyi-disposable-test-target` database
   comment (see [Local development](development.md)); a hand-run
   `pnpm test:postgres` keeps the suites' name rule only, and a hand-run
   `pnpm db:migrate` keeps only its existing content-source probe.

   Deferred recommendations, recorded as recommendations only — not implemented,
   not started, and not closure gates: the audit-transaction and data-model
   improvements discussed while building the moderation workspace, a guard for
   the migration runner itself, and the known product limitations recorded on
   the merged pull requests (among them the reply load-more in-flight guard and
   the composer draft cleared by a submission that succeeds while new text is
   being typed).

2. **Phase 4 author/community** — Owner-accepted on 2026-09-13, including the
   final comment-avatar synchronization correction. The approved Development
   scope adds discovery, author profiles, relationships, saved lists,
   discussions and Admin existing-work management. Accepted presentation
   includes shared author bars, inscription rows, long-press actions, My
   display/account settings, icon-only Detail actions, direct avatar cropping
   and Save recovery after Back or refresh. Comment and reply avatars follow the
   saved profile; since the Owner's 2026-09-25 phone acceptance the composer has
   no avatar
   ([decision](community/content-community-completion-v1.md#11-owner-phone-acceptance-decisions-2026-09-25)).
   Work creation/editing/deletion entrances remain frozen; favorites/likes list
   filters remain hidden. Backend authorization and media ownership remain in
   force. The America/New_York avatar-change rule was removed on 2026-10-13 at
   the Owner's request (`profile-media-renditions-v1`). The
   [Behavior Matrix](community/phase4-author-community-v1.md) preserves scope
   and acceptance history;
   [PR #126](https://github.com/nontwo/moya-inscriptions-web/pull/126) records
   the exact delivery head, independent reviews, CI outcomes and merge
   verification. Owner acceptance does not waive failed checks. This is a
   Development milestone, with no Production deployment or release authority.

3. **Work publishing and draft editing (`work-publishing-v1`)** — Draft PR #138,
   r6 implements the Owner's explicit Save Draft model: no cloud autosave or
   autosave option, one latest ordinary saved draft, local interruption recovery
   and unsaved-change exit prompts. Targeted regressions, mobile Chromium with
   two independent browser contexts, and the complete local verification entry
   pass. Exact-head CI and the final independent review are recorded in PR #138;
   Owner physical-device acceptance remains pending. Historical local failures
   and timeouts are preserved. r5 adds whole-card media drag/selection and bulk
   removal, automatic photo upload after selection, an in-place public switch
   and icon-based comment actions with entry-to-reply activation. r4 adds the
   Owner-requested current-recommendation list/order, selected-work bulk
   management, public-user details and automatic recommendation of a selected
   user's eligible public works. Web photo selection is static-only; existing
   Live playback and backend compatibility remain. The author header, compact
   actions and phone ordering follow the latest Owner feedback. r3 discussion,
   album, profile/settings, draft, search and spacing refinements remain; Admin
   content management does not edit authors' title/body/images. The PR records
   exact validation and independent final-head review status. Owner
   visual/real-device acceptance remains pending. Owner-approved on 2026-09-13:
   album-style works (new and edited), static and complete Live Photo media in
   Standard and Original modes, private media storage with derivatives,
   account-scoped background uploads, optional persistent drafts and no-save
   sessions, version conflicts and history, public/self-only visibility with an
   independent work publication policy, a recycle bin, bounded cleanup, quotas
   and essential Admin controls; the dock action becomes a plus and Search moves
   to the upper-left. Scope, Behavior Matrix, feasibility note and proof limits
   are in [work-publishing-v1](community/work-publishing-v1.md); the Draft PR
   records the exact base/head, checks and review state. The 2026-09-14 Owner
   correction makes complete Live Photo import an iPhone PhotosUI/PhotoKit
   dependency in a separate Apple task, including third-party camera content
   recognized by Photos. Web image/text/drafts and backend paired-media/playback
   evidence are assessed separately. Missing importer, hardware and complete
   motion samples remain pending dependencies, not waivers. This is a
   Development milestone with no Production deployment or release authority. PR
   #138 was merged as `30deb84` on 2026-09-16 after Owner acceptance; Issue #137
   is closed.
   - **Data and administration hardening (`data-admin-hardening-v1`)** — Draft
     PR #143, Issue #141 (r2), from `30deb84`. An independent audit of the
     community data model, grants, migrations, adapters and the Payload Admin
     community workflow with reproduced defects repaired: App-role privilege
     convergence (`grant-runtime.sql` now revokes the earlier table-level grants
     before re-granting; `dev:migrate` applies it; a same-role upgrade test),
     profile totals computed with the list predicates, discovery page reads and
     expired-sequence cleanup bounded, three access indexes, batched works /
     people / discussion / My Comments / Admin queue reads, conflict copies of
     new-work drafts bound to their work so purges release their media, atomic
     suspension and policy audits, receipt timestamps, and targeted Admin
     usability fixes (unresolved bulk items block leaving the view and can be
     discarded explicitly, truthful refusals, no-op skips, labels, small-screen
     detail focus). Findings, Owner decisions, the extension note and the
     retained-target application plan are in
     [data-admin-hardening-v1](community/data-admin-hardening-v1.md). Retained
     databases were inspected read-only only; nothing was applied to them. Owner
     visual acceptance of the Admin changes is pending. Phase A closure (r3)
     added atomic grant convergence, a projection-kind-aware profile regression
     and per-target retained plans (`641220a`). Phase B (Agent Administration
     V1, Development only) adds machine principals, bounded delegations,
     prepared durable operations, ten `artvenn_*` MCP tools, an Owner-only
     operations view and the `artvenn-admin` skill; record in
     [agent-admin-v1](community/agent-admin-v1.md). Retired on 2026-11-29 by
     Owner decision (code removed; tables and migrations kept).
   - **Content, Threads and Direct Messages
     (`content-community-completion-v1`)** — Draft PR #163, Issue #160 (r1),
     from `0a55227`; track C of the three-track parallel plan (A
     `email-auth-v1`, N `messaging-notification-foundation-v1`). Development
     software, not an audit: Payload `articles` / `article-collections` with the
     existing exact-revision approval, published-only SQL views read by the
     Backend (`/v1/community/editorial/**`) and the Web 近闻 / 专题 tabs and
     readers; operator-created Threads as an association over existing Works
     (quick composer text + ≤3 static images through the accepted editor,
     deterministic heat `Σ weight·2^(-age_days/7)`, per-user read state);
     Article discussion through the existing root/reply tables (`target_type`
     gains `article`, no renames); real 1:1 plain-text direct messages
     (canonical pair, immutable per-conversation sequence, one-first-message
     request gate, per-participant hide/mute/read, 2,000 code points, 20 new
     pairs per UTC day, 20 messages per minute, 10 s foreground polling) in the
     message center's 私信 tab with the profile's 私信 action; Owner-only Thread
     and DM moderation views over the Backend operator boundary with
     content-free audit. Frozen decisions, Behavior Matrix, path inventory, the
     A/N interface checkpoint and the retained-environment plan are in
     [content-community-completion-v1](community/content-community-completion-v1.md).
     Everything is composed under `NODE_ENV=development` only; no retained
     database was inspected or modified; Owner visual and device acceptance, the
     independent review and the joint A/N/C QA assembly are pending.
4. **Home Discover progressive loading** — NOT STARTED. Small product task using
   the established explicit “继续加载” pattern; not mixed into Community work
   and not begun by the Community V1 closure.
5. **Editorial hardening on the local P2-R2A environment** — NOT STARTED.
   Independent of Community work.
6. **Content growth** — NOT STARTED. Separately scoped research delivery through
   the Admin or Admin MCP (`catalog-import/v2` was retired on 2026-11-29);
   parallel, non-blocking.

## Current remote lineage disposition

No historical feature branch is an active implementation base.

| Branch                                                |   PR | Current disposition                                                                                                                                           |
| ----------------------------------------------------- | ---: | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `codex/comment-feature-main`                          | #106 | MERGED as `b27c85c` (2026-09-12) after Owner real-device visual acceptance at `8e7d12a` (identical patch rebased as `f48ee2f`); QA-only comment presentation. |
| `ops/p2-r2b-tencent-stage-b`                          | #107 | MERGED; necessary PostgreSQL IP-identity TLS fix and guarded remote 18.6 verification only.                                                                   |
| `codex/t02-adaptive-quick-actions`                    |  #94 | CLOSED; superseded by the merged minimal quick actions (#95). Reference only.                                                                                 |
| `fix/t02-development-composition`                     |  #54 | MERGED HISTORY; squash result is already in the current `main` lineage.                                                                                       |
| `feat/catalog-detail-ui-t09-2`                        |  #52 | SUPERSEDED; closed unmerged and replaced by the current React Detail/MIG lineage.                                                                             |
| `feat/t02p-12-react-detail-gallery-viewer-acceptance` |  #69 | SUPERSEDED REFERENCE; closed unmerged after bounded concepts were reimplemented.                                                                              |
| `feat/t02-petal-quick-actions-rebuild`                |  #72 | CLOSED DESIGN REFERENCE ONLY; never merge, retarget, rebase, or bulk cherry-pick.                                                                             |

Remote refs may remain for traceability. Their existence does not grant
implementation authority. PR #72 is closed, and obsolete Issue #11 is closed as
completed. #106 is not an implementation base for Community persistence; its QA
data seam is the integration point defined in section 6 of the Community V1
amendment.

## Research relationship

`moya-catalog-research` remains an independent private research/evidence system.

Its P5 software delivery is CLOSED / PASS:

- 1658 immutable SourceRecords were ingested and validated；
- the Pilot resolved and researched a bounded subset；
- 28 canonically ready records were exported；
- 5 title-blocked PART records were safely excluded；
- 28 records passed disposable PostgreSQL import and Public API readback；
- zero silent loss and zero silent invention were recorded。

The Research export targeted `catalog-import/v1`, which was retired on
2026-11-29. A future research delivery goes through the Admin or Admin MCP.

## Discover personal feed

[Issue #445](https://github.com/junguangjia/moya-inscriptions-web/issues/445)
implements rotation and optional interests for the Web Discover tab in a
separate Community track. Catalog records and posts share the feed. The
[design record](community/discover-personal-feed-v1.md) specifies the two later
tasks. Phone acceptance, policy confirmation, amendment signature and Production
release are separate gates.

## Explicitly deferred

Phase 2 Production-release critical path excludes:

- public-user authentication；
- favorites、likes、comments and posts；
- user uploads and social graph；
- notifications and messaging；
- native iOS、HarmonyOS or visionOS apps；
- transactions；
- OCR and recommendation；
- knowledge graph；
- generic taxonomy framework；
- broad Prototype/static-seam cleanup；
- cosmetic directory or component renaming。

Public-user identity and comments are no longer deferred: they form the
independent Community V1 track above, authorized by the active
[Community V1 scope amendment](governance/amendments/2026-09-11-community-v1-scope.md).
The other items remain deferred unless separately authorized. The Apple
Multiplatform bootstrap is on `main`; that delivery is not a native product
feature. The HarmonyOS repository foundation is also on `main`; native Harmony
product implementation, AppGallery publication, and Production deployment have
not been authorized.

## Branch and release policy

- `main` is the sole long-lived, default, and shared development branch；
- task branches start from a freshly fetched latest `origin/main`；
- each task uses an isolated worktree and bounded branch；
- each task returns to `main` through Draft PR、CI、actual-diff
  review、expected-head squash merge and merged-head verification；
- no direct push to `main`；
- no force-push or history rewrite；
- a stable milestone uses a verified `main` commit, explicit Owner decision,
  annotated tag, and GitHub Release；
- Production release requires an approved tag and the P2-R2 protected
  environment, deployment, smoke, and rollback gates。
