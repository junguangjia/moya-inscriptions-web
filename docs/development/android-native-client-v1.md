# Android native client v1

ArtVenn Android uses native Kotlin and Jetpack Compose. The existing Backend
Public API owns contracts and formal data. The
[Android native client amendment](../governance/amendments/2026-12-01-android-native-client.md)
records the Owner decisions referenced as D1–D26.

A0 covers governance, an isolated Gradle project, two contract fixtures, token
generation, parity evidence, a diagnostic screen, and the verification and
performance harnesses. It was merged into `main` on 2026-12-02. Revision r5
starts A1, "Shell and reading", under the A1 execution rules below; Issue #447
holds the frozen r5 record. Revision r6 starts A2a, "Signed-out social reading",
under the A2a execution rules below; A2b (accounts) waits for the Shared task
`native-session-api-v1`. Separate Shared tasks own native production ingress,
embedded editor integration, analytics admission and link association.

## 4. Architecture rules (all increments)

- **Location.** Gradle project root `apps/android/ArtVenn`, mirroring
  `apps/apple/ArtVenn`. No nested Git repository.
- **Modules.** `app` (Compose shell, navigation, wiring); `design-system`
  (generated tokens, theme, Yoyi components); plain Kotlin/JVM core modules
  (`core-model`, `core-network`, later `core-publishing` for the upload protocol
  state machine, Standard profile math and text rules, and `core-drafts`);
  Android implementation and `feature-*` modules; `macrobenchmark` and
  `baselineprofile`. Create a module only in the increment that needs it. Core
  modules never depend on Android modules.
- **Networking.** One HTTP stack shared by API calls and image loading, with one
  connection pool. Use opaque Backend-resolved runtime URLs under D3. JSON
  through kotlinx.serialization. DTOs are generated from `openapi.json` or
  hand-written and checked for compatibility against the published contract.
- **Sessions.** The Bearer credential is stored encrypted with a Keystore-held
  key, excluded from backups and never logged. Multi-account storage mirrors the
  Web's account-switching limits.
- **Development and Production (Constitution section 3).** Development is the
  debug build against the Development runtime and shows QA fixtures and the
  Development missing-data presentation exactly as the Web does. Production is
  the release build: truthful formal data only. No Production host, key or CDN
  address is committed; base URLs come from untracked local configuration. Debug
  builds allow cleartext to loopback only.
- **Threads and state.** Unidirectional data flow with immutable UI state. No
  blocking I/O, decoding, hashing or JSON parsing on the main thread. Stable
  keys and content types in lazy lists; scroll-linked effects run in the draw
  phase.
- **Cache first.** The last successful page of each primary list and opened
  details are stored locally, so a cold start renders cached content before the
  network answers.
- **Lazy features.** Nothing outside the shell and the first screen initializes
  at process start.
- **Versions.** Never pin a tool or library version from memory. Check the
  official release page or documentation at execution time, use current stable
  releases, and record exact versions in the version catalog and the dependency
  ledger. No dynamic versions and no snapshot repositories.
- **Hygiene.** No process outlives a full verification run. Never run a global
  daemon stop that could end another task's work. No build scans and no
  telemetry upload. Disable usage metrics for Android tooling locally and in CI.

## 5. Consistency model and design mapping

Three layers:

1. **Identical.** The feature set; contract rules, limits, states and error
   meanings; information architecture and naming as the Web has them when an
   increment is frozen; product copy; content rendering semantics (Article
   blocks, mentions, authorship labels); the Development and Production
   presentation rules.
2. **Generated from one source.** Colors, type scale, spacing, radii, elevation,
   material tiers, motion durations and easings, breakpoints. Android values are
   generated from `packages/design-tokens` (Constitution section 19 forbids
   local duplication). A hand-copied token value in `apps/android` is a defect.
3. **Intentionally native.** Back navigation and predictive back, scroll
   physics, text input and IME behavior, selection, pickers, share, permissions,
   haptics, system bars and insets. Do not port DOM structure, CSS techniques or
   the Web's history mechanics.

The parity reference is the Web's phone presentation, below the 896 px
navigation breakpoint.

Mapping rules:

- **Units.** 1 CSS px maps to 1 dp for layout and 1 sp for type sizes; unitless
  line heights stay multiples.
- **Type.** `interface` maps to the platform default sans-serif and `editorial`
  to the platform serif. Respect the system font scale.
- **Navigation.** Bottom Tab Bar with 首页, 讨论 and 用户. Home feeds
  are 发现, 时间轴, 碑刻 and 书帖. Discussion tabs are 近闻, 话题 and 专题.
  Minimize on scroll with transform and alpha only. These are the r2 Web
  references.
- **Preferences.** Save theme and feed layout on the device. Theme supports
  light, dark and system and defaults to light. Feed layout supports single
  (书法模式) and double (正常模式) and defaults to single.
- **Glass, texture, motion.** Per D8, with values from the tokens.
- **Touch targets.** At least 48 dp.
- **Images.** Aspect ratios, framing and placeholder colors come from the API;
  never crop an image the Web shows whole.
- **Links.** From A1, the app router accepts the Web's URL shapes, so a shared
  link resolves to the same content. Associating links with the Web host is
  Shared task S4.

## 6. Phone and server split

On the phone:

- Photo selection through the system photo picker with no storage permission,
  with a tested fallback where the picker is unavailable; local preview.
- Standard preparation that conforms to `standard-image-v1`: sampled decoding,
  no allocation above the profile ceiling, a lower ceiling on low-memory devices
  in the manner of the Web's constrained-canvas ceiling. Measure WebP against
  JPEG encoding time on the acceptance device and choose within the outputs the
  profile allows.
- Rotate, crop and cover as edit intents with a GPU preview; no re-encoded
  pixels are sent for an edit.
- The upload queue: persisted, surviving process death, per-component state and
  progress, under the rules of D12.
- Text editing with the shared code-point counting rule, mentions and undo.
- A local recovery copy of drafts and the conflict-choice interface.
- Rendition selection, placeholders, caching, and local sub-sampling for zoom.

On the server, unchanged and never duplicated on the device: authorization,
quotas, limits, readiness, validation of every upload, all renditions and motion
transcodes, metadata stripping, publication and withdrawal, moderation, Article
schema validation, search and ranking.

The phone never produces bytes for other readers, trusts a client-declared type
or dimension, handles storage keys or bucket names, or makes moderation
decisions.

Request frugality (these protect the server budget):

- Image cache keys derive from stable identity (the URL without its query, or
  media id plus rendition), excluding volatile signatures. Use the original
  opaque URL for each fetch. Published versioned URLs are treated as immutable.
  Relay-era caches are per account and are cleared on sign-out and on account
  switch.
- Request the smallest listed rendition that covers the slot in physical pixels.
  Request `full` only from the Viewer on zoom.
- No speculative prefetch of detail renditions. List prefetch is limited to the
  next page of card renditions.
- The notification stream and any polling run only while the app is in the
  foreground, at the Web's cadence.

## 7. Performance gate

Measure these budgets with the release-like, baseline-profiled build on the
phone the Owner connects over adb. Record the model, Android version and RAM
privately. Report if it falls outside 4 to 6 GB and continue. With no phone,
device gates remain pending. Emulator measurements are development evidence.

- **P1 Cold start.** First frame showing cached content within 1200 ms (median
  of 10 cold starts).
- **P2 Scrolling and paging.** At most 1 percent of frames miss their deadline
  on the Discover feed, Catalog lists, profile grids, the timeline deck and
  Viewer paging.
- **P3 Opening Detail.** First frame within 150 ms of the tap, showing the
  placeholder or a cached rendition.
- **P4 Image requests.** One rendition request per visible image slot on first
  view, none on a warm revisit, and `full` only from the Viewer on zoom.
  Verified by a request-counting test.
- **P5 Startup isolation.** Process start initializes nothing beyond what the
  first frame needs; the composer, the editor host, messaging and reporting
  initialize on first use. Verified by a test or a startup trace.
- **P6 Memory.** Preparing a 50-item Standard batch completes without an
  out-of-memory failure, and no decode allocates above the profile ceiling in
  force for the device.

Measure P1 to P5 on the acceptance device at the end of A1 and report the
results; P6 is measured in A4, where its feature lands. Budget changes require
an Owner revision.

Fallback rule: when a feature still misses a budget after the finite repair
rounds, deliver its documented fallback form (opaque surface, cross-fade,
reduced effect), say so in the report, and leave the budget unchanged.

## 8. Parity matrix

One tracked JSON file, `apps/android/parity/parity.json`, is the list of
everything the Web product does and where Android stands.

- **Row fields.** `id`; `kind` (`api` or `behavior`); `source` (for `api`: the
  method and path; for `behavior`: a document path with heading, or an Issue
  reference); `summary` (one line); `status` (`pending`, `native`, `embedded` or
  `not-applicable`); `increment`; `reason` (required for `not-applicable` and
  `embedded`); `decision` (the Owner decision id whenever Android deviates from
  the Web); `evidence` (a PR or test reference once delivered).
- **API rows.** One per operation in `openapi.json`, counted from the file.
  Under D10, the PR that adds or removes an operation also updates its row, and
  a PR that moves a cited documentation heading updates that reference. Use the
  checker-printed `pending` row for a new operation. Its `unassigned` increment
  remains open for a later Android task.
- **Behavior rows.** Curated from the Web's own records:
  `docs/project-status.md` (Formal Web sections), `docs/architecture.md`, ADR
  0007, `docs/design-system/*.md`, `docs/community/*.md`,
  `docs/development/home-timeline-v1.md`, the viewer, delivery and zoom sections
  of `unified-media-pipeline-v1.md`, and the publishing records. Every row cites
  its source. Use the Web code at the freeze under D21. Record discrepancies and
  continue. Keep rows pending where the corresponding Web operation is absent
  from the published API. Name that operation in the reason. List questions the
  Web code cannot settle at delivery.
- **Checker.** `scripts/android-parity.mjs` with
  `scripts/android-parity.test.mjs`, dependency-free. It fails when an operation
  has no row, a row names an unknown operation, a status is invalid, a required
  `reason` or `decision` is missing, or ids collide, and it prints the exact row
  to add. It runs in the script-test suite and in the Android check. Its failure
  message directs the same-PR companion edit. A summary mode prints counts by
  status and increment.
- **Routing.** `apps/android/parity/parity.json` routes as lightweight; editing
  it alone does not select the Android build.

## 9. Increment roadmap (semantic level)

The Owner starts each increment with its Behavior Matrix or asks for a draft
from the Web code under D21. Present any draft once for approval before
implementation. `$yoyi-task change` freezes the approved Behavior Matrix
(`| Scenario | Development | Production | Must Preserve |`), allowed paths,
acceptance criteria and budgets. Every user-visible increment needs Owner
real-device acceptance, and delivers side-by-side evidence for it: the Web's
phone presentation at 390 px beside the Android screen, one pair per frozen
Behavior Matrix row. JVM screenshot tests guard against regression; they are not
acceptance. The Owner may reorder increments by revision.

- **A0 Foundation.** The foundation task described above.
- **A1 Shell and reading.** App shell and navigation; theme and feed-layout
  preferences; Discover feed; Inscriptions and Calligraphy lists; Catalog Detail
  with every Content V1 field; Carousel and Viewer (fit, zoom, pan, pinch,
  paging, restoration, progressive display to `viewer` and `full` with local
  sub-sampling); Catalog Search; the image pipeline and cache rules; cache-first
  cold start; the link router; navigation glass with its fallback and the paper
  texture. Gates P1 to P5. Launcher label 由于艺 uses the existing brand mark in
  its approved colorless debossed treatment centered in the adaptive-icon safe
  zone on the light page token. Use the silhouette for monochrome and rasterize
  the effect at build time if needed. Measure P1 to P5 at the end of A1; P6 is
  measured in A4, where its feature lands. After A1 begins, public-contract
  changes select hosted Android CI. Report the measured cost. Local Android
  selection remains based on Android paths.
- **A2 Accounts and social state.** The sign-in methods the Backend reports;
  session storage; account switching; closed-beta access states; sign-out;
  profile editing including avatar and background with crop; privacy settings;
  likes; favorites including the signed-out merge; follow; block; author
  profiles.
- **A3 Discussion and messaging.** Catalog comments and community discussions
  with replies, inline images, mentions and likes; notifications and the message
  center; direct messages with the Web's limits and cadence; Threads; reports,
  appeals, decisions, feedback and account deletion.
- **A4 Publishing.** The composer per section 6; drafts; submissions;
  visibility; editing existing works; timeline-entry attachment; Live Photo
  playback; processing progress and retry. Standard only, using
  `standard-image-v1` under D13. Gate P6.
- **A5 Timeline, editorial reading and deep zoom.** Home 时间轴 with the card
  deck; native reading of editorial Articles and Collections; Catalog zoom
  blocks.
- **A6 Article authoring.** The embedded Web editor under D7 (needs S2) and the
  agent-connection consent flows as Web flows.
- **A7 Large screens and release hardening.** Tablet and foldable layouts on the
  token breakpoints; an accessibility pass; baseline profiles from real
  journeys; code shrinking; size tracking; host association; a release
  checklist. Store submission is outside scope.

## 10. Shared prerequisite tasks

Finish the independent Android work when a Shared prerequisite is reached. Leave
dependent rows pending and present the Shared plan read-only at delivery.
Backend, Web, contracts, infrastructure and Production edits belong to their own
tasks. Use Development over adb reverse for Android implementation and
acceptance.

- **S1 Native API ingress.** A Production path to the Backend Public API for
  native clients on the existing host: Bearer session, the trusted client-source
  assertion for auth rate limits, body-size and streaming limits equal to
  today's, the closed-beta gate unchanged, no new instance or product. The
  hostname and edge routing are Owner decisions. S1 is needed for Production
  release only.
- **S2 Embedded Article editor.** The Web adds the existing editor without shell
  chrome. Android hands off the active Backend session through the WebView
  cookie store for the Web origin using the Web session cookie attributes.
  Restrict the WebView to that origin and clear the cookie at sign-out or
  account switch. Keep credentials out of URLs and logs. The Web browser
  baseline applies. The proposed change uses the existing Backend and contract.
- **S3 Native analytics admission.** The Web's event semantics for native
  clients. Until it exists, Android sends no analytics.
- **S4 Link association.** Host association is planned in A7. Use verified links
  where the system verifies them and an explicit open-in-app action elsewhere.
  The in-app router belongs to A1.
- **External dependency.** #206 increment 3b (direct multipart upload) unlocks
  Original on Android.

## A1 execution rules (r5)

Authority: Owner instruction: Android native client, r5 (2026-12-02), recorded
as revision r5 in Issue #447. A1 delivers the first product increment for a
signed-out reader against the Development runtime, inside gates P1 to P5. It
adds no Backend subsystem, public contract, migration or Production change.
Claude Code is the writer; an independent review runs on the exact head and the
Owner accepts on a real device. Delivery stops at one Draft PR from
`claude/android-native-client-v1-a1`.

### Owner rulings for A1

1. **Interim surfaces and controls.** A destination or panel whose content
   belongs to a later increment shows one neutral state: title "尚未开放", text
   "这部分内容将在后续版本中提供。". A control, entry or layer that belongs to a
   later increment is absent in A1. Nothing is shown disabled and nothing is
   faked. Known omissions: the author header on posts; like, favorite, comment
   and long-press quick actions; colophons; opening a work's Detail from its
   title or body (the text is shown, it is not an opener); the message entry in
   headers; the create action in the dock; sign-in entries and rows that need an
   account. List every omission in the record with the increment that restores
   it, and make sure each has a parity row.
2. **Development and Production.** Development is the debug build against the
   Development runtime. Production is the release build type; it cannot reach a
   Production runtime before S1, so its column in the A1 Behavior Matrix is
   verified by tests and by inspecting the release variant. Missing-data
   presentation follows the merged Web code. Constitution section 3 names the
   strings 内容待接入 and 资料待接入; no such string was found in the formal Web
   code at `168ced12`. Verify this. Under D21 the merged Web code decides;
   report what you found.
3. **Development QA scenarios.** The debug build has a second launcher entry
   labeled "由于艺 QA". It shows the Web's Catalog QA scenarios through the same
   screens the product uses, from a debug-only in-process source. Sources:
   `apps/web/qa/home-catalog-scenarios.ts`,
   `apps/web/qa/detail-catalog-scenarios.ts`,
   `apps/web/qa/calligraphy-category-scenarios.ts` and
   `apps/web/features/qa/search-scenarios.ts`. Generate the fixtures ahead of
   time from those modules with a script that has a `--check` mode, as the
   tokens are generated. Generation may use repository tooling when a module
   needs a loader; the check must run without installing the Web workspace. If
   the modules cannot be imported after two attempts, hand-author equivalent
   JSON in the debug source set, cite the Web source of each scenario, and
   record the choice. QA records keep their own identities and media and never
   mix into runtime lists. The demo media they need live only in the debug
   source set.
4. **Android-only copy (D20).** Approved here: the two interim strings of rule
   1; the QA launcher label; and "立即生效，保存在当前设备。" in place of the
   Web's "立即生效，保存在当前浏览器。". Any other Android-only string goes into
   a copy ledger at `apps/android/COPY.md` with its location and reason, for
   Owner review at acceptance. Every other string is the Web's, and the ledger
   or a comment names its Web source file.
5. **Cold start.** Use the system splash screen with the brand mark and no
   minimum hold time. The Web's 720 ms loading-logo minimum is not
   ported. 发现 renders from the device the delivered cards that the stored
   passed state does not cover, in ordinal order. The first response then
   reconciles by identity: it drops cards the response omits and appends new
   ones.
6. **Refresh without jumps.** A refreshed list replaces the visible one only
   while the list is untouched at its top. Otherwise reconcile by identity and
   never move content under the reader's finger.
7. **Links.** A1 delivers the router as a pure, tested function. The debug build
   registers a Development-only scheme so that `adb` can deliver a link in
   tests. The release build registers no link intent filter; host association is
   S4 and A7.
8. **Access refusals.** A1 targets a Development runtime in public access mode.
   If the Backend refuses a read with 401 or 403, show that surface's
   unavailable state. The access notice and sign-in belong to A2.
9. **Configuration.** The Backend origin and the Web origin come from untracked
   local configuration. The debug and benchmark variants default to
   `http://127.0.0.1:3001` and `http://127.0.0.1:3000`. The release variant has
   no committed default. Cleartext traffic is allowed to loopback only, and only
   in the debug and benchmark variants. In Development, media may live on
   loopback hosts of the Backend and Admin ports; reach them through
   `adb reverse` for 3001, 3002 and, for policy links, 3000.

The Web reference for A1 is the formal root `apps/web/app/page.tsx` in its phone
presentation at 390 px, in the composition that
`apps/web/features/product-application/product-application.tsx` renders when the
community surface is configured. From A1, a diff that touches
`services/public-api/openapi/openapi.json` selects the hosted Android job; local
selection is unchanged.

### A1 Behavior Matrix

"Same" in the Production column means the same behavior on formal data, with no
QA entry and HTTPS only.

| Scenario                                  | Development                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      | Production                                                                               | Must Preserve                                                                                                                                                                                                             |
| ----------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| M01 Cold start                            | System splash with the brand mark. First frame shows the cached 发现 cards that the stored passed state does not cover; with no cache, the Web loading state. Launch sends only the requests the first screen needs.                                                                                                                                                                                                                                                                                                                                                                             | Same.                                                                                    | P1 and P5. Theme and layout apply before the first frame, with no flash of the other theme.                                                                                                                               |
| M02 Primary navigation                    | Bottom bar with 首页, 讨论, 用户 in the Web's order, with the Web's icon paths, labels and selected indicator. It minimizes on scroll with transform and alpha. Switching keeps each destination's state and scroll position. The app opens on 首页.                                                                                                                                                                                                                                                                                                                                             | Same.                                                                                    | Regular Functional Glass on eligible devices and the opaque token fallback otherwise (D8). No dock action in A1. Targets of at least 48 dp.                                                                               |
| M03 Home feeds                            | Top tabs 发现, 时间轴, 碑刻, 书帖 with the Web's animated indicator. Horizontal paging between feeds follows the finger. 发现 is the default. Each feed keeps its scroll position. The header starts with the search action; its end is empty in A1. 时间轴 shows the interim state.                                                                                                                                                                                                                                                                                                             | Same.                                                                                    | Feed order and labels. A feed other than 发现 loads when first opened, not at launch.                                                                                                                                     |
| M04 讨论                                  | Top tabs 近闻, 话题, 专题 with the same tab and paging behavior. Each panel shows the interim state. The header has the search action.                                                                                                                                                                                                                                                                                                                                                                                                                                                           | Same.                                                                                    | Labels and order. These panels send no request in A1.                                                                                                                                                                     |
| M05 用户                                  | A header with the 设置 entry. The body shows the interim state.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  | Same.                                                                                    | No account read and no sign-in entry in A1.                                                                                                                                                                               |
| M06 Back, layers and restoration          | System back and predictive back close the top layer first (Viewer, then Detail, Search or Settings), then return to 首页 from another destination, then leave the app. Returning restores the opener's scroll position and focus. Rotation and process death restore the destination, the tabs, the open layers with their identities, and the scroll anchors.                                                                                                                                                                                                                                   | Same.                                                                                    | Search, Settings and Detail never overlap one another, except that a search result opens Detail and Back returns to Search. The Viewer opens only over Detail or a feed post.                                             |
| M07 Settings panel                        | A full-screen layer opened from 用户. The root shows what the Web shows a signed-out reader, limited to: 偏好 with 外观; 推荐; 帮助与规则 with 服务条款与社区规则 and 举报与申诉说明, which open under D26. Child views enter from the right and return to the left with the 200 ms standard token. Child Back restores the root's scroll position.                                                                                                                                                                                                                                              | Same.                                                                                    | Rows that need an account are absent in A1. Reduced motion switches views without animation.                                                                                                                              |
| M08 Theme                                 | 外观 offers 跟随系统, 浅色 and 深色 under 主题. The default is 浅色. A change applies at once without a restart and persists on the device. 跟随系统 follows the system setting live.                                                                                                                                                                                                                                                                                                                                                                                                            | Same.                                                                                    | Colors come only from generated tokens. No dynamic color.                                                                                                                                                                 |
| M09 Feed layout                           | 首页布局 offers 书法模式 (single) and 正常模式 (double) with the Web's layout preview. The default is 书法模式. A change applies at once to 发现 and persists on the device. The help line reads "立即生效，保存在当前设备。".                                                                                                                                                                                                                                                                                                                                                                   | Same.                                                                                    | 碑刻 and 书帖 stay two-column whatever the setting.                                                                                                                                                                       |
| M10 Recommendation settings               | 推荐 shows the 个性化推荐 switch, on by default, and 兴趣方向, which expands the Web's editor: options grouped as 类别, 书体, 时代, with 完成 and 清空, and 重试 when the options fail to load.                                                                                                                                                                                                                                                                                                                                                                                                  | Same.                                                                                    | Choices, the switch and the dismissal live only on the device. At most 12 interest values, each at most 32 characters. With the switch off, the next request sends `personalization: "off"` and no interests.             |
| M11 发现: loading and states              | 发现 requests the queue with page size 12, using the stored progress or a new queue. It shows "正在加载…" while loading and renders the returned order unchanged. A loaded empty list shows "没有符合条件的内容". A failure shows the error line with 重试.                                                                                                                                                                                                                                                                                                                                      | Same.                                                                                    | Catalog records and posts share one list. The resume token travels only in the request body.                                                                                                                              |
| M12 发现: card forms                      | 书法模式 renders each item as a post: an image stage that pages right to left with dots for a gallery of up to 10 images, the province badge on Catalog items, the title or the opening text, a work's body with the in-place expand action, and the publication day (with the year only when it is not the current year). 正常模式 renders two-column masonry cards with the Web's cover framing (`contain`, or `cover` with its `y`), the title or excerpt, text-only works without an invented cover, and the 实况照片 badge on live items over the still image. A Catalog item opens Detail. | Same.                                                                                    | Aspect ratios, framing and placeholder colors come from the API. Missing media shows "暂无公开图像" and failed media "图像无法加载". The omissions of A1 ruling 1 apply.                                                  |
| M13 发现: paging, passed state and resume | The next page loads automatically near the end. A card counts as passed once half of it has been inside the viewport, or once it has scrolled above the top. After a relaunch, delivered cards that were not passed come first in order, passed cards do not return, and new cards follow.                                                                                                                                                                                                                                                                                                       | Same.                                                                                    | A passed prefix plus at most 200 sparse ordinals, monotonic, written off the main thread. A repeated request returns the same cards. No analytics (S3).                                                                   |
| M14 发现: refusal and storage failure     | A stored queue that the Backend refuses at load (409) is replaced once by a fresh queue, without an error. A refusal during a session shows the error with "重新加载内容（顺序将更新）". If device storage is unavailable, every load starts a new queue and the feed still works.                                                                                                                                                                                                                                                                                                               | Same.                                                                                    | The reader is told nothing about why a queue was refused.                                                                                                                                                                 |
| M15 发现: end of content                  | When the Backend reports no more rows, automatic loading stops. Once every card has been passed, the app sends one confirming request. If nothing returns, it shows "已看完全部内容" with "再看一轮", which starts a new queue. At load, an exhausted stored queue restarts once; an empty new queue shows the empty state and starts nothing.                                                                                                                                                                                                                                                   | Same.                                                                                    | At most one confirming request per boundary.                                                                                                                                                                              |
| M16 发现: interest card                   | After the sixth card, while personalization is on, no interest is chosen, the card was not dismissed and at least 4 options exist, a full-width card appears: "想多看些什么？", the Web's explanatory line, the option chips, 完成 (disabled until something is chosen), 跳过, and the 隐私政策 link, which opens under D26.                                                                                                                                                                                                                                                                     | Same.                                                                                    | Options are requested only when the card can be offered.                                                                                                                                                                  |
| M17 Card revalidation                     | When 发现 or 碑刻 becomes active again with cards on screen, the shown cards are re-read in batches of 12. A card that no longer exists is removed. A network failure removes nothing.                                                                                                                                                                                                                                                                                                                                                                                                           | Same.                                                                                    | It runs off the main thread and never blocks scrolling.                                                                                                                                                                   |
| M18 碑刻                                  | The scoped Discover read with kind `inscription`, page size 12 and the Backend's sequence and cursor. Two columns whatever the layout setting, in the card form of M12 with the province badge. An ultra-wide image spans both columns. Loading, empty and failure states are those of M11.                                                                                                                                                                                                                                                                                                      | Same.                                                                                    | The inscription filter stays hidden, as on the Web, and its options are never requested.                                                                                                                                  |
| M19 书帖                                  | Categories 全部, 墨迹, 拓本 with the Web's category pager. 全部 lists `kind=calligraphy` in pages of 24. 墨迹 and 拓本 show "墨迹分类数据尚未接入" and "拓本分类数据尚未接入" with "当前公开目录尚未提供规范分类。". Empty, unavailable and unexpected-error states use the Web copy.                                                                                                                                                                                                                                                                                                            | Same.                                                                                    | Never infer 墨迹 or 拓本 from titles, aliases, summaries, periods, media or ids. Two columns whatever the layout setting.                                                                                                 |
| M20 List paging and retry                 | The next page loads automatically near the end in 碑刻 (12 per page), 书帖 全部 (24) and Search results (20), under D11. A failed page keeps the records already shown and offers a retry of that same page: "加载失败，重新加载" in 书帖 and Search, the feed's error line with 重试 in 碑刻. Loading shows "正在加载…".                                                                                                                                                                                                                                                                        | Same.                                                                                    | No duplicate records across pages. The server's order is unchanged.                                                                                                                                                       |
| M21 Search                                | The header action opens fullscreen Search with the field focused and the placeholder "搜索碑刻、书帖……". Idle, loading, results, empty, invalid-query and failure states use the Web copy. Results show "找到 N 条资料", each result's match label and inscription-style cards, 20 per page. Closing Search returns to the opener.                                                                                                                                                                                                                                                               | Same.                                                                                    | The query is sent only on submit, validated by the Web's rule (1 to 200 characters). A new submit cancels the previous request. Search, then Detail, then Back returns to the same results and scroll position.           |
| M22 Detail: opening and states            | A Catalog card, a search result or a link opens Detail as a full-screen layer. Its first frame shows the placeholder color or a cached rendition, then the loading skeleton, then the content. Not-found, unavailable and unexpected-error states use the Web's titles and descriptions.                                                                                                                                                                                                                                                                                                         | Same.                                                                                    | P3. A cached Detail renders at once and refreshes in the background. A 404 on refresh replaces it with the not-found state.                                                                                               |
| M23 Detail: Content V1                    | The kind label (碑刻 or 书帖), the title, 又名, 基本资料 (朝代, 年代, contributors as 撰文者 or 书者 with the 传 prefix where attributed, 书体, 地区, 现址, 现藏单位), the sections 简介, 释文, 历史背景 and 学术研究, and 资料来源 with each citation's label, text, 查看来源 link and 适用于 scopes. Section navigation and the 详情 collapse behave as in the Web's phone layout. Absent optional fields and sections are handled exactly as the merged Web handles them.                                                                                                                     | Same.                                                                                    | A transcription of up to 100,000 characters scrolls inside P2. Comments and Detail actions are omissions of A1 ruling 1.                                                                                                  |
| M24 Detail: media and Carousel            | No media shows the truthful missing-media presentation. One image shows without paging controls. Several images page in a bounded Carousel with the Web's dot window and keep the active image. A failed image shows "图像无法加载" without breaking paging. Tapping an image opens the Viewer on that image.                                                                                                                                                                                                                                                                                    | Same.                                                                                    | An image the Web shows whole is never cropped. One rendition request per visible slot.                                                                                                                                    |
| M25 Viewer                                | A full-screen Viewer with fit, pinch zoom up to the Web's maximum scale, pan, paging between images, and the pager and dots that hide after 2 s as on the Web, with the Web's labels (上一张图像, 下一张图像, 第 n 张图像). Display starts from the best cached or listed rendition, upgrades to `viewer`, and requests `full` only when zoom needs it, with local sub-sampling. Back returns to the same image in the Carousel or post.                                                                                                                                                         | Same.                                                                                    | P2 during paging. Rotation and process death restore the image, fitted. Deep-zoom blocks are A5. Double-tap zoom is an Android convention for the same zoom; decide it under D22 and record it.                           |
| M26 Feed viewer                           | In 书法模式, tapping a post's image opens the Viewer directly over the feed. It pages right to left through that post's gallery and returns to the same image of the same post.                                                                                                                                                                                                                                                                                                                                                                                                                  | Same.                                                                                    | For a work, A1 requests only the renditions that the card lists.                                                                                                                                                          |
| M27 Renditions and media sources          | Each slot requests the smallest listed rendition that covers it in physical pixels and shows the placeholder color first. Absolute URLs are fetched exactly as returned, including Development loopback hosts. Sources that begin with `/api/community/` follow D25.                                                                                                                                                                                                                                                                                                                             | Same, HTTPS only.                                                                        | P4. `full` is requested only from Viewer zoom. Cache identity is the URL without its query, or the media id plus rendition. No speculative Detail prefetch; list prefetch is limited to the next page of card renditions. |
| M28 Caches                                | The device stores the unpassed delivered 发现 cards, the last successful first page of 碑刻 and of 书帖 全部, and opened Details, and renders them before the network answers. Content and image caches are scoped to the reader identity (`guest` in A1) and expose one clear operation.                                                                                                                                                                                                                                                                                                        | Same.                                                                                    | A1 ruling 6. Cache writes happen off the main thread. Sizes are bounded and recorded in the Decision log.                                                                                                                 |
| M29 Link router                           | `/?catalogId=<id>#detail` and `/catalog/<id>` open Detail. Adding `image=<mediaId>` with `#viewer` opens the Viewer on that image. `/?feed=discover`, `timeline`, `inscriptions` or `calligraphy` selects the Home feed, and `nearby` means `timeline`. `#settings` opens Settings. Shapes that belong to later increments open 首页. The debug build accepts links through its Development-only scheme.                                                                                                                                                                                         | The router ships. No link intent filter is registered.                                   | Identifier validation equals the Web's: `catalogId` and `image` are single values of 1 to 128 non-space characters.                                                                                                       |
| M30 Glass, texture, motion, touch         | Navigation glass uses real blur on API 31 and above, unless the device is low-RAM, the high-contrast text setting is on, or blur misses P2; then the opaque fallback. The paper texture is part of the opaque window background, in light and dark. Motion uses token durations and easings on transform and alpha only and follows the system animator scale. TalkBack labels reuse the Web's aria labels.                                                                                                                                                                                      | Same.                                                                                    | No translucent texture over content. No blur anywhere else in A1. Touch targets of at least 48 dp.                                                                                                                        |
| M31 Launcher identity                     | Label 由于艺. An adaptive icon with the existing brand mark in the approved colorless debossed treatment, centered in the safe zone on the light page token, and the silhouette as the monochrome layer.                                                                                                                                                                                                                                                                                                                                                                                         | Same label and icon.                                                                     | applicationId `com.artvenn.app` with the debug suffix `.dev`.                                                                                                                                                             |
| M32 Development QA scenarios              | The "由于艺 QA" entry of A1 ruling 3: visual, small-populated, empty, unavailable and unexpected-error lists; Detail records with no, one, several and failing media; the synthetic classified 墨迹 and 拓本 categories; the Search scenarios.                                                                                                                                                                                                                                                                                                                                                   | Absent. The release variant contains no QA code, data or media.                          | Constitution sections 3 and 4: QA records never mix with runtime records.                                                                                                                                                 |
| M33 Failure and offline                   | Without network, cached content stays visible, and every list, Detail and Search shows the Web's failure state with its retry. Nothing is fabricated and nothing retries in a loop. A 401 or 403 follows A1 ruling 8.                                                                                                                                                                                                                                                                                                                                                                            | Same.                                                                                    | Tolerant reading under D24. A payload that lacks a required field shows the Web's invalid-response presentation.                                                                                                          |
| M34 Interim surfaces                      | A1 ruling 1.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     | Same until the owning increment lands. A public release requires that none remain (D10). | Each omission is listed in the record with its increment and has a parity row.                                                                                                                                            |

Row to parity rows, Web reference (paths under `apps/web/` unless they start
with `docs/` or `packages/`) and evidence. `pair` is a side-by-side screenshot
of the Web at 390 px and the Android screen, `test` is an automated test,
`device` is a measurement or check on the acceptance device.

| Row | Parity rows                                                                                                     | Web reference                                                                                                                                                                                                                                          | Evidence           |
| --- | --------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------ |
| M01 | behavior-primary-feed-cache                                                                                     | `features/product-shell/product-boot.ts`                                                                                                                                                                                                               | device, test       |
| M02 | behavior-shell-bottom-navigation, behavior-navigation-functional-glass                                          | `features/shell/primary-bottom-navigation.tsx`, `features/shell/primary-shell.tsx`                                                                                                                                                                     | pair               |
| M03 | behavior-home-feeds                                                                                             | `features/home/home-screen.tsx`, `features/home/home-feed.ts`, `features/shell/animated-top-tabs.tsx`, `features/shell/horizontal-pager.tsx`                                                                                                           | pair               |
| M04 | behavior-discussion-tabs                                                                                        | `features/home/discussion-screen.tsx`                                                                                                                                                                                                                  | pair               |
| M05 | behavior-shell-bottom-navigation                                                                                | `features/product-application/product-application.tsx`                                                                                                                                                                                                 | pair               |
| M06 | behavior-shell-navigation-history, behavior-shell-modal-focus                                                   | `features/product-shell/product-history.ts`, `features/product-shell/product-shell.tsx`, `features/shell/utility-modal-isolation.ts`                                                                                                                   | test               |
| M07 | behavior-settings-panel, behavior-policy-links                                                                  | `features/settings/product-settings-host.tsx`, `features/authors/profile-settings.tsx`, `docs/community/settings-ui-redesign-v1.md`                                                                                                                    | pair               |
| M08 | behavior-theme-device-preference                                                                                | `features/product-shell/preferences.ts`                                                                                                                                                                                                                | pair, test         |
| M09 | behavior-feed-layout-device-preference                                                                          | `features/product-shell/preferences.ts`, `features/settings/feed-layout-preview.tsx`                                                                                                                                                                   | pair, test         |
| M10 | behavior-discover-recommendation-settings, behavior-discover-queue-data-boundary                                | `features/settings/discover-recommendations.tsx`, `features/product-shell/preferences.ts`                                                                                                                                                              | pair, test         |
| M11 | behavior-discover-feed, behavior-discover-ranked-page, serveDiscoverQueue                                       | `features/authors/discovery-feed.tsx`, `features/authors/discover-queue-state.ts`                                                                                                                                                                      | pair, test         |
| M12 | behavior-discover-feed                                                                                          | `features/authors/content-card.tsx`, `features/authors/feed-post.tsx`, `features/authors/feed-post-stage.tsx`, `features/authors/feed-post-body.tsx`, `features/home/catalog-card.tsx`, `features/home/catalog-masonry.tsx`                            | pair               |
| M13 | behavior-discover-queue-resume, behavior-discover-ranked-page                                                   | `features/authors/discover-passed.ts`, `features/authors/discover-queue-state.ts`, `docs/community/discover-personal-feed-v1.md` (4.6, 4.7)                                                                                                            | test               |
| M14 | behavior-discover-queue-recovery                                                                                | `features/authors/discover-queue-state.ts`, `features/authors/discovery-feed.tsx`                                                                                                                                                                      | test, pair         |
| M15 | behavior-discover-queue-exhaustion                                                                              | `features/authors/discovery-feed.tsx`, `docs/community/discover-personal-feed-v1.md` (4.7)                                                                                                                                                             | test, pair         |
| M16 | behavior-discover-interest-card, behavior-policy-links, getDiscoverInterestOptions                              | `features/authors/discover-interest-card.tsx`, `features/settings/discover-recommendations.tsx`                                                                                                                                                        | pair, test         |
| M17 | readContentCard                                                                                                 | `features/authors/discovery-feed.tsx`                                                                                                                                                                                                                  | test               |
| M18 | behavior-catalog-inscription-list, behavior-discover-scoped-feed, discoverContent, readInscriptionFilterOptions | `features/authors/discovery-feed.tsx`                                                                                                                                                                                                                  | pair, test         |
| M19 | behavior-catalog-calligraphy-list, listCatalog                                                                  | `features/calligraphy/calligraphy-category.ts`, `features/calligraphy/calligraphy-category-screen.tsx`, `features/calligraphy/calligraphy-category-pager.tsx`                                                                                          | pair, test         |
| M20 | behavior-list-paging-and-retry                                                                                  | `features/catalog-paging/catalog-paging.ts`, `features/catalog-paging/catalog-paging-control.tsx`                                                                                                                                                      | test, pair         |
| M21 | behavior-catalog-search, searchCatalog                                                                          | `features/search/catalog-search.tsx`, `features/search/search-presentation.tsx`                                                                                                                                                                        | pair, test         |
| M22 | behavior-catalog-detail-states, getCatalogById                                                                  | `features/detail/catalog-detail-screen.tsx`, `features/detail/catalog-detail-experience.tsx`                                                                                                                                                           | pair, test, device |
| M23 | behavior-catalog-detail-content-v1                                                                              | `features/detail/catalog-detail-presentation.ts`, `features/detail/catalog-detail-screen.tsx`, `features/detail/catalog-detail-reading-strip.tsx`, `features/detail/catalog-detail-content-pager.tsx`, `features/detail/calligraphy-detail-layout.tsx` | pair               |
| M24 | behavior-catalog-detail-media-states, behavior-catalog-carousel                                                 | `features/detail/catalog-media-carousel.tsx`, `features/detail/media-dot-window.ts`                                                                                                                                                                    | pair, test         |
| M25 | behavior-catalog-viewer                                                                                         | `features/detail/catalog-viewer.tsx`, `features/media/responsive-media.ts`                                                                                                                                                                             | pair, test, device |
| M26 | behavior-catalog-viewer                                                                                         | `features/product-shell/feed-viewer-host.tsx`, `features/authors/feed-post-stage.tsx`                                                                                                                                                                  | pair               |
| M27 | behavior-catalog-media-renditions, readPublishingMedia, readEligibleOwnedMedia                                  | `features/media/responsive-media.ts`, `features/detail/local-catalog-media.ts`                                                                                                                                                                         | test               |
| M28 | behavior-primary-feed-cache, behavior-account-bounded-media-cache                                               | record section 6                                                                                                                                                                                                                                       | test               |
| M29 | behavior-link-router                                                                                            | `features/product-shell/product-history.ts`, `app/catalog/[catalogId]/route.ts`, `features/home/home-feed.ts`                                                                                                                                          | test               |
| M30 | behavior-navigation-functional-glass, behavior-opaque-paper-texture, behavior-motion-and-hit-targets            | `docs/adr/0007-yoyi-progressive-web-glass.md`, `docs/design-system/visual-foundations.md`, `docs/design-system/motion-and-accessibility.md`, `packages/ui/src/assets/textures/`                                                                        | pair, device       |
| M31 | behavior-launcher-brand                                                                                         | `docs/design-system/assets-manifest.md`                                                                                                                                                                                                                | pair               |
| M32 | behavior-formal-development-presentation                                                                        | the four sources of A1 ruling 3, `app/dev/t02p/qa/page.tsx`                                                                                                                                                                                            | pair, test         |
| M33 | every read operation of A1                                                                                      | the state code of each surface                                                                                                                                                                                                                         | test               |
| M34 | behavior-home-feeds, behavior-discussion-tabs                                                                   | A1 ruling 1                                                                                                                                                                                                                                            | pair               |

If the merged Web code differs from a cell of the matrix in a detail of copy,
order or state, follow the Web code under D21, record the difference in the
Decision log and report it at delivery. If the difference would add or remove a
scenario, or contradicts a "Must Preserve" cell, that is ambiguity over frozen
behavior: collect it for the delivery report under D23 and keep working on
everything it does not block.

### A1 slices

1. **Record and routing.** r5 in the Issue and the record; the amendment
   wording; the r5 parity edits; the checker's decision range; the hosted
   Android selection; `verify-android.mjs` ready for new modules.
2. **Contracts and client.** DTOs, tolerant codecs, compatibility checks, the
   API client, the error mapping, the configuration of A1 ruling 9, the D25
   mapping.
3. **Core logic.** Queue progress and passed state, paging, search state, the
   link router, rendition selection, preferences, cache identity, with the
   ported Web test cases.
4. **Design-system components.** Theme application, the paper background, the
   glass surface with its fallback, tabs, the bottom bar, state messages, card
   and post frames, the launcher assets.
5. **Shell.** Destinations, tabs and pagers, layers, back handling, restoration,
   interim panels, the splash.
6. **Images and caches.** The image pipeline, the request-counting hook, content
   snapshots, cache scope and the clear operation.
7. **碑刻 and 书帖.** Lists, categories, paging and retry.
8. **发现.** The queue-driven feed in both layouts, passed tracking, resume,
   refusal, exhaustion, the interest card, revalidation.
9. **Detail.** States, Content V1, media states, the Carousel.
10. **Viewer.** The Viewer and the feed viewer.
11. **Search.**
12. **Settings.** The panel, theme, feed layout, recommendation settings, policy
    links.
13. **QA entry.** Fixtures, the debug launcher entry, the proof that release
    contains none of it.
14. **Performance.** Benchmark journeys, the startup isolation check, the
    baseline profile and the device measurements when a device is present.
15. **Integration and delivery.** Parity statuses and evidence fields, the
    ledger, the copy ledger, the record, the status entry, evidence pairs, full
    verification, the Draft PR, the handoff checkpoint, the report.

### A1 interim omissions

Each omission is absent in A1, never shown disabled, and returns with its
increment (ruling 1). Each has a parity row.

| Omission                                                       | Restored in | Parity row                                                        |
| -------------------------------------------------------------- | ----------- | ----------------------------------------------------------------- |
| Author header on feed posts                                    | A2          | `behavior-feed-post-author`                                       |
| Like and favorite on posts, cards and Detail                   | A2          | `behavior-likes`, `behavior-favorites-including-guest-merge`      |
| Share on posts and Detail                                      | A2          | `behavior-content-share`                                          |
| Long-press quick actions on cards and posts                    | A2          | `behavior-card-quick-actions`                                     |
| A work's Detail from its title, body or card                   | A2          | `behavior-work-detail-reading`                                    |
| Sign-in entries, the 用户 profile and account rows in Settings | A2          | `behavior-supported-sign-in`, `behavior-author-profile-and-grids` |
| Comments and the Calligraphy Detail 评论 control               | A3          | `behavior-catalog-comments`                                       |
| Colophons and the seal on posts and in Detail                  | A3          | `behavior-feed-colophons`                                         |
| The 消息 entry in headers                                      | A3          | `behavior-message-center`                                         |
| The 讨论 panels' content (近闻, 话题, 专题)                    | A3 and A5   | `behavior-discussion-tabs` (tabs delivered) and the content rows  |
| The create action in the dock                                  | A4          | `behavior-composer-entry`                                         |
| 时间轴 and the Detail 帖子 section                             | A5          | `behavior-timeline-home-feed`, `behavior-timeline-entry-posts`    |
| Full work text in the post body (A1 expands the excerpt)       | A2          | `behavior-work-detail-reading`                                    |

### A1 measured results

- Local Android full (`node scripts/verify-android.mjs --profile full`), warm,
  after each slice from slice 5: 103 to 153 s, inside the 600 s ceiling and
  below the 420 s reduction threshold. No reduction was needed.
- Hosted Android job on the A1 branch: preparation 502 s within its 600 s
  containment and timed validation 360 s within 600 s (slice 10 head).
- Decode cost of a 24-item queue page on the JVM: under 1 ms.
- P4 and P5 are proved by JVM tests (`ImageRequestCountTest`, `ImageViewerTest`,
  `StartupIsolationTest`). P1 to P3, the baseline profile and the blur decision
  await the Owner's device session; emulator numbers would be development
  evidence only.

## A2a execution rules (r6)

Status: approved by the Owner on 2026-12-02 (「可以按照你的建议做」) after one
presentation of the writer's draft from the merged Web code under D21 (record
section 9). Authority: that Owner approval. This is revision r6 of Issue #447;
it is mirrored in the record.

### Part 1. Context and split

- On 2026-12-02 the Owner split A2: **A2a** (this revision) covers what a
  signed-out reader can do through operations that are already published;
  **A2b** (accounts: sign-in, sessions, account switching, likes, server
  favorites and the guest merge, follow, block, profile editing, privacy,
  account security) waits for a Shared task that publishes native session
  issuance and the sign-in challenge, registration and sign-out operations. That
  Shared task is being planned separately and needs its own Owner approval.
- Base: A1 is not merged yet. A2a starts from the A1 head `237b3244` on a new
  branch `claude/android-native-client-v1-a2a`, delivered as a second Draft PR
  stacked on the A1 branch, so the Owner can accept A1 and A2a together. After
  A1 merges, the A2a PR is retargeted to `main`.
- Everything in the amendment, the record and r1 to r5 that this revision does
  not change stays in force, including the A1 rulings, the performance gates P1
  to P5 and the Draft delivery stop.

### Part 2. Task record fields (A2a)

**Goal.** For a signed-out reader: the author header on feed posts; the author
profile with its content tabs and people lists; a published work's Detail;
share; favorites kept on the device; the 用户 destination's guest page with
device favorites and device history; the product-access notice.

**Non-goals.** Everything that needs a session (A2b): sign-in and every sign-in
entry, sessions, account switching, sign-out, likes, server favorites and the
guest-favorites merge, follow, block, reporting, profile editing, avatar and
background upload, privacy settings, account security. Also comments and
colophons (A3), Live Photo playback (A4, as the record freezes it), the timeline
deck and the 收录于 entry (A5), long-press quick actions (moved to A2b, see Part
3), and every non-Android change (Web, Admin, Backend, contracts, migrations,
`packages/**`, lockfile, Production).

**Approved module scope.** As r5 Part 2 (`apps/android/**` freely; the record, a
dated status entry, the verify and parity scripts and their tests, new
dependency-free generators). No new dependency categories beyond D16.

**Observable acceptance criteria.**

1. The Android full profile passes within 600 s; the hosted Android job passes
   on the exact head.
2. Every matrix row marked `test` has automated tests that fail when broken; Web
   unit tests in scope are ported as JVM cases.
3. The A2a parity rows are `native` (or keep `pending` naming the A2b operation
   they wait for); new operations have tolerant codecs and compatibility checks;
   the client-callable set equals the checked set.
4. P4 holds for profile grids and work media; P5: nothing new initializes at
   launch; the access read happens only after a refusal (see N16).
5. Device favorites and device history exist only on the device, are bounded,
   and are cleared by the reader-identity clear operation.
6. Owner gates (pending until done): device acceptance of the `pair` and
   `device` rows, together with A1.

### Part 3. Owner rulings for A2a (the Web cannot settle these for a native guest)

1. **Sign-in entries stay absent** in A2a (the
   Web's 登录, 登录后关注, 登录后管理账户设置, the access notice's 登录, and
   every like that routes a guest to /login). They arrive with A2b. Nothing is
   shown disabled.
2. **Like is absent** in A2a (row buttons, Detail actions, double tap). Its
   counts are not shown either.
3. **Long-press quick actions move to A2b**: two of their three targets (like,
   and the server side of favorite) need a session, and a reduced fan would
   differ from the Web.
4. **Share** uses the Android share sheet with the Web link
   `<Web origin>/?catalogId=<id>#detail` or `<Web origin>/?workId=<id>#detail`;
   no toast (the share sheet is the feedback). With no configured Web origin the
   share action is absent.
5. **Device favorites** follow the Web guest store: newest first, at most 500,
   toggled from the post row, the Catalog and work Detail actions, with the Web
   toasts 已收藏在本机；登录后可合并到账户 / 已取消本机收藏 and 撤销取消收藏 for
   6 s. The merge into an account is A2b.
6. **Device history** records opened Catalog and work Details (not provisional
   ones), newest first, at most 200, as the Web guest history.
7. **Android-only copy for approval (D20)**: the 用户 收藏 note
   becomes 收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。 (the
   Web says 此浏览器 and 清除浏览器数据).
8. **Work Detail layouts** follow the Catalog Detail decisions of
   A1: 书法模式 shows the image stage and the vertical reading
   strip; 正常模式 shows the Hero composition (the Web's paged composition needs
   comments). The 评论 control is absent. The 收录于 line is absent (its read
   and its deck are A5).
9. **Live works** show the LIVE badge (实况照片) as in A1; playback stays in A4
   as frozen.
10. **Product access** is read only after a read is refused with 401 or 403
    (public mode never asks, as the Web mounts no watcher there): closed beta
    shows 网站施工中 without its 登录 action; unavailable
    shows 暂时无法访问 with 重试; a different answer reloads the shell.

### Part 4. A2a Behavior Matrix

"Same" in the Production column means the same behavior on formal data, HTTPS
only, no QA entry.

| Scenario                            | Development                                                                                                                                                                                                                                                                                                                                                                | Production                                  | Must Preserve                                                                                                              |
| ----------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------- |
| N01 Post author header              | A work post shows the Web author header: 36 dp avatar (avatar rendition, else the name's first character), name and studio plaque; tapping opens the author profile. Label 查看 {name} 的主页, or 查看作者 while unreadable. While the author read is pending the header keeps its height.                                                                                 | Same.                                       | No follow button (A2b). Catalog posts have no author header.                                                               |
| N02 Author profile: open and header | A full-screen profile layer from a post header, a work Detail author row or a link `?authorId=<id>#profile`: back, avatar, name, plaque, @handle, bio, IP 属地, and the 关注 / 粉丝 counts only when that list is public. Cover stages, snapping and the compact summary as the Web phone.                                                                                 | Same.                                       | No 登录后关注, no ⋯ menu (举报 is A3). Layer rules of M06: Back closes it; Detail can open over it and Back returns to it. |
| N03 Author profile: content tabs    | Tabs 作品 / 收藏 / 喜欢 with the Web grids in both feed layouts, 12 per page with near-end loading and same-page retry; empty and private states with the Web copy (内容不可用或此列表未公开 with 重试).                                                                                                                                                                   | Same.                                       | Server order; no duplicates; a private list never shows records.                                                           |
| N04 People lists                    | 关注 / 粉丝 open the people lists (20 per page, near-end loading, retry); a row opens that author's profile. A private list shows the Web's private state.                                                                                                                                                                                                                 | Same.                                       | No follow controls in rows (A2b).                                                                                          |
| N05 Work Detail: open and states    | A work card, post, profile grid item or link `?workId=<id>#detail` opens the work Detail layer: first frame from the cached card (placeholder or rendition), then content; 未找到这项资料 for 404; 暂时无法加载资料 with 重试 for 401, 403, 5xx, network and invalid payloads.                                                                                             | Same.                                       | P3. Cached work Details render at once and refresh in the background; a 404 replaces it.                                   |
| N06 Work Detail: content            | 书法模式: image stage then the reading strip; 正常模式: Hero composition. Title (or the hidden 未命名作品 heading), body, publication date (long zh-CN form, device time zone) with 已编辑 when edited, 作品性质 (原创 / 临摹或练习 / 素材分享 with 参考作品 / 原作者 / 来源) when declared, the author row opening the profile. A work without images has no image block. | Same.                                       | Absent fields are omitted as the Web omits them. No 评论, no 收录于, no 作品管理.                                          |
| N07 Work media and Viewer           | The work's images page in the stage or Carousel and open the A1 Viewer; LIVE works show 实况照片 on the still image.                                                                                                                                                                                                                                                       | Same.                                       | P4: renditions the work lists; `full` only from zoom. No Live playback (A4).                                               |
| N08 Feed post body                  | A work post's title and body now open the work Detail; its full text comes from the work read when the body first becomes visible (the Web's behavior), with 正文加载中… / 正文暂时无法加载 and 重试; expand reveals the full text. The trailing 查看详情 opens Detail for a work without body text.                                                                       | Same.                                       | One body read per work while visible; a failed read keeps the excerpt.                                                     |
| N09 Share                           | 分享 on posts and on Catalog and work Detail opens the Android share sheet with the Web link of that record.                                                                                                                                                                                                                                                               | Same, with the configured HTTPS Web origin. | No share action without a Web origin. Links carry only the record id.                                                      |
| N10 Device favorites: toggle        | 收藏 on posts and on Catalog and work Detail toggles a device favorite with the Web toasts and the 6 s 撤销取消收藏.                                                                                                                                                                                                                                                       | Same.                                       | At most 500, newest first, stored only on the device; no server write.                                                     |
| N11 用户: guest page                | The 用户 destination shows the guest identity (访客, the 访 avatar, the Web explanation line), 设置 and search in the header, and tabs 作品 / 收藏 / 喜欢 / 历史: 作品 and 喜欢 show the Web empty state, 收藏 the device favorites with the note of ruling 7, 历史 the device history.                                                                                    | Same.                                       | No 登录 button (A2b). Device lists resolve cards 12 at a time; a 404 entry is skipped.                                     |
| N12 Device history                  | Opening a Catalog or work Detail records it in the device history (not while provisional).                                                                                                                                                                                                                                                                                 | Same.                                       | At most 200, newest first, device only, cleared with the reader identity.                                                  |
| N13 Detail actions row              | Catalog and work Detail show the actions the guest can use: 收藏 (device) and 分享, with the favorite count from the state read the Web makes for guests.                                                                                                                                                                                                                  | Same.                                       | No 喜欢 and no like count (ruling 2).                                                                                      |
| N14 Links                           | `?authorId=<id>#profile` opens the profile; `?workId=<id>#detail` opens the work Detail; the A1 shapes are unchanged.                                                                                                                                                                                                                                                      | Router ships; no link intent filter.        | Identifier validation equals the Web (author `^user-[0-9a-f]{32}$`, work `^work-[0-9a-f]{32}$`).                           |
| N15 Restoration                     | Profile and work Detail layers restore their identity, tab and scroll after rotation and process death, as M06.                                                                                                                                                                                                                                                            | Same.                                       | Search, Settings and Detail exclusivity of M06; profile and Detail may stack as on the Web.                                |
| N16 Product access                  | Only after a read is refused (401/403): read the access state; closed beta shows 网站施工中 without 登录; unavailable shows 暂时无法访问 with 重试; a changed answer reloads the shell.                                                                                                                                                                                    | Same; public mode never shows it.           | No access read at launch (P5).                                                                                             |

Row to parity rows and evidence (`pair` = Web 390 px vs Android screenshot,
`test` = automated test, `device` = acceptance device):

| Row | Parity rows                                                                              | Evidence           |
| --- | ---------------------------------------------------------------------------------------- | ------------------ |
| N01 | behavior-feed-post-author, readAuthor                                                    | pair, test         |
| N02 | behavior-author-profile-and-grids, readAuthor, readProfileMediaRendition                 | pair, test         |
| N03 | behavior-author-profile-and-grids, readAuthorWorks, readAuthorFavorites, readAuthorLikes | pair, test         |
| N04 | behavior-author-profile-and-grids, readFollowers, readFollowing                          | pair, test         |
| N05 | behavior-work-detail-reading, readExistingWork                                           | pair, test, device |
| N06 | behavior-work-detail-reading                                                             | pair               |
| N07 | behavior-work-detail-reading, behavior-catalog-viewer                                    | pair, test         |
| N08 | behavior-work-detail-reading, readExistingWork                                           | test, pair         |
| N09 | behavior-content-share                                                                   | test               |
| N10 | behavior-favorites-including-guest-merge (guest part; the merge stays A2b)               | test, pair         |
| N11 | behavior-author-profile-and-grids (guest page), readContentCard                          | pair, test         |
| N12 | behavior-author-profile-and-grids (history)                                              | test               |
| N13 | behavior-favorites-including-guest-merge, readOwnContentState                            | pair, test         |
| N14 | behavior-link-router                                                                     | test               |
| N15 | behavior-shell-navigation-history                                                        | test               |
| N16 | behavior-product-access, getProductAccess                                                | test               |

A row whose summary also names an A2b surface becomes `native` when its A2a part
is delivered; the A2b part stays tracked by its own rows.
`behavior-card-quick-actions` moves to A2b.

### Part 5. Slices (one commit each)

1. Record r6 in the Issue and the record; parity increments; routing if needed.
2. Contracts: tolerant DTOs and compatibility checks for readAuthor,
   readAuthorWorks, readAuthorFavorites, readAuthorLikes, readFollowers,
   readFollowing, readExistingWork, readOwnContentState, getProductAccess;
   readProfileMediaRendition through the image pipeline.
3. Core logic: device favorites and history stores, share links, profile paging,
   router shapes, access state, with ported Web tests.
4. Post author header and the work-post openers and body read.
5. Work Detail.
6. Author profile, tabs and people lists.
7. 用户 guest page with device favorites and history.
8. Share and device favorites in rows and Detail actions.
9. Product access notice.
10. Performance (P2 profile grid journey, P4/P5 tests), integration, parity,
    ledgers, Draft PR, handoff, report.

### Part 6. Stop conditions

As r5 Part 10. In particular: any need for an unpublished operation (sign-in,
session, sign-out, challenges, registration) is A2b and must not be worked
around.

### A2a delivery notes

Restored from the A1 omissions: the author header on feed posts, a work's Detail
from its title, body or card, the full work text in the post body, share, and
the 用户 guest page (with device favorites and history instead of the interim
state).

Still absent in A2a, each restored by its increment and tracked by its parity
row: sign-in entries, sessions and account rows (A2b,
`behavior-supported-sign-in`); like (A2b, `behavior-likes`); server favorites
and the guest merge (A2b, `mergeGuestFavorites`); follow and block (A2b,
`behavior-follow-and-block`); long-press quick actions (A2b,
`behavior-card-quick-actions`); reporting (A3); comments and colophons (A3,
`behavior-feed-colophons`); Live Photo playback (A4); the 收录于 entry and the
Detail 帖子 section (A5, `behavior-timeline-entry-posts`).

Measured: the local Android full profile stayed inside 600 s after every A2a
slice (109 to 312 s; the higher values were taken while the workstation carried
a load average of 30 to 60 from other work, with every phase slowed alike). One
run failed on a startup test's 10 s wait under that load, passed in isolation
three times and on one unchanged retry; the test now waits up to 30 s. The A2a
Draft is stacked on the A1 branch, so hosted CI runs only after it is retargeted
to `main`.

## A0 execution rules

Slice 5 and acceptance criterion 8 cover a tolerant Health and Catalog GET codec
and a JVM compatibility check under D24. Compare the consumed request and
response shapes and mapped statuses. Print unmodeled response properties,
unmodeled enum values and any version or document hash drift. Refresh
`public-api.properties` when the Android task reconciles the DTOs.

A0 keeps the Draft mergeable until independent review begins. If main advances
and a conflict or parity failure returns, integrate that baseline and rerun
focused checks under the shared workflow. Verify a hosted run exists before
reporting its state.

Compare canonical TypeScript and CSS tokens semantically. The rendered CSS wins
when they differ. Report differences and omit and list CSS values that cannot be
evaluated deterministically. Reuse repository tooling when an import needs a
loader. Component-local geometry follows Constitution section 19.

D16 covers Gradle, AGP, Kotlin, Compose and KSP Gradle plugins, benchmark and
baseline-profile plugins, a JDK resolver and the permitted OpenAPI generator.
Shipped dependencies use Apache-2.0, MIT, BSD or ISC. Build and test tools can
use other open-source licenses. Choose an in-scope alternative or record the
affected row as pending. Report local Web checks blocked by environment as NOT
TESTED and use hosted evidence on the exact head.

Keep the Constitution and workflow STOP conditions, finite repair rounds and
Draft delivery stop. Stop on a needed scope extension, Production or cloud
operation, spending, store, signing or publication operation, system-wide
installation or global Git or shell change, or a warm Android full run that
cannot fit its profile. Ordinary Draft delivery and A0 disposable debug signing
for the benchmark variant follow the existing task authorization.

## Decision log

| Choice                                                                                                                                                                                                                                                                                                              | Reason                                                                                                                                                          | How to reverse                                                                                                              |
| ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------- |
| Pin hand-written Health and Catalog DTOs with a JVM schema test.                                                                                                                                                                                                                                                    | The [evaluated Kotlin generator](https://openapi-generator.tech/docs/generators/kotlin/) does not model the OpenAPI 3.1 composition used by Catalog media URLs. | Regenerate these DTOs once a generator reproduces the two pinned shapes and passes the existing fixtures.                   |
| Configure Ktor Client Core with an injected engine and run the test client against a synthetic loopback server.                                                                                                                                                                                                     | One connection pool is available for a future shared client, while the current diagnostic app has no network path.                                              | Replace the engine or client inside the JVM module behind the two contract tests.                                           |
| Use generated palettes for a single scrollable diagnostic screen and a synthetic request counter.                                                                                                                                                                                                                   | The screen and local fixture exercise the same compile paths used by the performance harness without introducing product behavior.                              | Replace the diagnostic journeys and synthetic routes with frozen product journeys in their increments.                      |
| Project the received JSON onto the DTO descriptors before using generated serializers.                                                                                                                                                                                                                              | This retains wire-type checks for modeled fields, ignores additive fields, and distinguishes optional null from malformed required values.                      | Replace the projection with serializer support that passes the same wire fixtures.                                          |
| Keep explicit unknown cases for presentation enums and omit unfamiliar Catalog item kinds.                                                                                                                                                                                                                          | Existing cards remain readable and aggregate pagination metadata stays intact. The request enum exposes only the two supported filters.                         | Reconsider each enum policy when its Web behavior and installed-client compatibility are reviewed.                          |
| Compare the schemas of the two consumed GET operations in both directions and print additions and pin drift.                                                                                                                                                                                                        | Runtime readability and accepted outbound values determine compatibility, while the pin records the last reconciliation.                                        | Extend the check with a new consumed operation or adopt a compatible verifier with the same positive and breaking fixtures. |
| A1: hosted Android selection uses a separate `androidHosted` flag (Android paths or the published OpenAPI document).                                                                                                                                                                                                | Local selection stays on Android paths (r5 item 6).                                                                                                             | Condition the job on `android` again and drop the flag.                                                                     |
| A1: card target types decode an unfamiliar value as UNKNOWN; the reading layer omits the card and counts its ordinal as passed.                                                                                                                                                                                     | Queue ordinals stay aligned with their items.                                                                                                                   | Omit in the codec if the queue page carries per-item ordinals.                                                              |
| A1: card media sources stay raw strings and resolve at use time through D25; an unusable source shows 图像无法加载.                                                                                                                                                                                                 | The published schema leaves card `src` unconstrained.                                                                                                           | Validate in the codec once the schema guarantees a URI.                                                                     |
| A1: one OkHttp client backs the Public API client and the Coil image client; retry on connection failure is off in both; OkHttp's startup initializer is removed and Coil's service loader is off.                                                                                                                  | One stack and pool, no automatic retry, nothing at process start.                                                                                               | Re-enable the initializer or loader; the retry flag stays off by contract.                                                  |
| A1: cache bounds: image memory 20% of the memory class; image disk 128 MiB per reader identity; prefetch at most 24 card renditions; 发现 snapshot 240 entries and 2 MiB; each first page 1 MiB; Details 60 files, 512 KiB each, 8 MiB in all.                                                                      | Bounded storage with cache-first rendering (M28).                                                                                                               | Change the constants in the image pipeline and snapshot store.                                                              |
| A1: the splash waits only for stored preferences, the shell state and the 发现 snapshot, at most 400 ms; the saved shell state is decoded off the main thread.                                                                                                                                                      | Theme before the first frame without a minimum hold (ruling 5).                                                                                                 | Change the first-frame bound.                                                                                               |
| A1: only the active destination is composed; the others keep their saveable state. Layers are modal state over the shell.                                                                                                                                                                                           | Hidden lists are not measured; data lives in ViewModels.                                                                                                        | Compose all destinations and hide the inactive ones.                                                                        |
| A1: glass blur through Haze capture and a RenderEffect on API 31+, otherwise the opaque fallback; one switch (`ArtVennTheme(glassBlurAllowed)`), and the benchmark build alone can build the fallback.                                                                                                              | D8; the device session decides blur against the fallback.                                                                                                       | Flip the switch or replace the renderer with an official blur artifact.                                                     |
| A1: the bottom bar minimizes with clip, translation, scale and alpha and token motion, not the Web's size morph.                                                                                                                                                                                                    | M02 and M30 limit motion to transform and alpha.                                                                                                                | Restore a size animation.                                                                                                   |
| A1: 书帖 shows 全部 / 墨迹 / 拓本 with the category pager as frozen in M19, although the formal Web mounts only 全部.                                                                                                                                                                                               | Constitution section 7: the matrix wins; reported under D23.                                                                                                    | Drop the pager to match the Web.                                                                                            |
| A1: near-end loading in 碑刻, 书帖 and Search keeps the Web's explicit continue and retry controls; no duplicate records across pages.                                                                                                                                                                              | D11 and M20.                                                                                                                                                    | Remove the explicit controls.                                                                                               |
| A1: Detail and 书帖 first-page failures offer 重试 (one read per tap), which the Web lacks.                                                                                                                                                                                                                         | M33 requires the failure state with its retry.                                                                                                                  | Remove the retry control.                                                                                                   |
| A1: the post body expands the card excerpt; the full work text is not read.                                                                                                                                                                                                                                         | `readExistingWork` belongs to A2 (r5).                                                                                                                          | Read the full text once A2 adds the operation.                                                                              |
| A1: the 发现 interest options are requested when the reader nears the interest card's position, not at launch.                                                                                                                                                                                                      | Acceptance criterion 6 and M01; the Web requests them as soon as the card is offerable.                                                                         | Request them when the card becomes offerable.                                                                               |
| A1: Viewer: no double-tap zoom and a single unmoved tap closes, as on the Web; the counter hides 2 s after paging; the stage and Carousel follow the Viewer's image.                                                                                                                                                | M25 and M26; D22 asks for the double-tap decision.                                                                                                              | Enable Telephoto's double-tap zoom and delay tap-to-close.                                                                  |
| A1: the Calligraphy Detail strip renders vertical text as lazy right-to-left columns of upright cells with strict-like breaking; Hero text is split into lazy chunks.                                                                                                                                               | Compose has no vertical writing mode; P2 for long transcriptions.                                                                                               | Replace the strip renderer.                                                                                                 |
| A1: QA fixtures are generated from the Web QA modules with Node type stripping and a resolve hook; QA media render through a debug-only SVG decoder.                                                                                                                                                                | Ruling 3; no SVG library is approved.                                                                                                                           | Hand-author the fixtures or add an SVG library.                                                                             |
| A1: post dots keep Web-sized visuals with 48 dp touch targets.                                                                                                                                                                                                                                                      | M30 touch targets.                                                                                                                                              | Restore the Web's 22 dp targets.                                                                                            |
| A2a: device lists (用户 收藏 and 历史) resolve cards page by page, up to 12 reads per page, skipping 404 entries.                                                                                                                                                                                                   | The backend cost boundary; the Web resolves the whole stored list on each activation.                                                                           | Resolve the whole list on page 1 and slice it.                                                                              |
| A2a: device favorites (500) and history (200) are snapshot files under the reader identity, cleared by its clear operation; toggles run inside the store lock, one at a time.                                                                                                                                       | One clear per identity; the Web's single in-flight guard.                                                                                                       | Move them to DataStore and clear them from the reader caches.                                                               |
| A2a: the share action sends the record's Web link through the Android share sheet without a toast; it is absent without a Web origin.                                                                                                                                                                               | Ruling 4; the share sheet is the feedback.                                                                                                                      | Add the Web toasts after the share sheet.                                                                                   |
| A2a: the favorite toast follows the Web feedback region (6 s, 撤销取消收藏 inline) instead of a Material snackbar.                                                                                                                                                                                                  | Token colors and the Web's 6 s duration.                                                                                                                        | Use a snackbar.                                                                                                             |
| A2a: profile and Detail layers stack with one layer per identity (reopening returns to it); the people list is shell state so Back closes it first and it survives process death.                                                                                                                                   | M06 and restoration; duplicate identities would collide in saved state.                                                                                         | Push duplicates with unique keys.                                                                                           |
| A2a: the author profile cover is approximated (no color sampling from the photo, the reduced-transparency glass card).                                                                                                                                                                                              | No blur outside navigation in A1 rules; no image color analysis.                                                                                                | Sample colors and use the glass card.                                                                                       |
| A2a: a work's cover source keeps absent and explicit null apart (`@KeepExplicitNull`).                                                                                                                                                                                                                              | The Web's work-card mapping treats them differently.                                                                                                            | Read null as absent.                                                                                                        |
| A2a: after a refused read, a failed or unfamiliar access answer shows 暂时无法访问 with 重试; a changed answer reloads the product with a fresh ViewModel store, keeping the shell's place and disk caches.                                                                                                         | N16; the Web watcher keeps the page when the question fails.                                                                                                    | Keep the product on a failed question.                                                                                      |
| A2a: the 发现 work post body reads the full text once when it first becomes visible.                                                                                                                                                                                                                                | N08 and the Web; it resolves the A1 excerpt-only question.                                                                                                      | Read on expand only.                                                                                                        |
| A2a (review #460 F1): profile avatars and the cover request the smallest listed rendition that covers their slot in physical pixels (record section 6), not the Web's single `avatarThumbSrc` (smallest) or `coverSrc` (largest); P4 request-counting tests cover the profile grid, avatars, cover and work Detail. | Record section 6 binds: request frugality is a native mapping rule kept by D21.                                                                                 | Request the Web's single rendition (the smallest avatar, the largest cover).                                                |

At A0, Web calls for sending and verifying sign-in challenges, registration,
sign-out, and completing and unlinking authentication factors lack published
operations. The parity matrix records the six paths and the affected rows.

## Remaining Owner decisions

- S1 hostname and edge routing.
- Start a separate Shared task to document operations missing from the Public
  API.
- Review the measured P1–P6 budgets.
- Decide whether to permit any contract break to released clients reported under
  D24.
