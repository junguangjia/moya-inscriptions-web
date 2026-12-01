# Android native client v1

ArtVenn Android uses native Kotlin and Jetpack Compose. The existing Backend
Public API owns contracts and formal data. The
[Android native client amendment](../governance/amendments/2026-12-01-android-native-client.md)
records the Owner decisions referenced as D1–D20.

A0 covers governance, an isolated Gradle project, two contract fixtures, token
generation, parity evidence, a diagnostic screen, and the verification and
performance harnesses. It stops at a Draft PR with the Owner amendment approval
and independent exact-head review still due. The first product implementation
requires the A1 scope revision. Separate Shared tasks own native production
ingress, embedded editor integration, analytics admission and link association.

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
  connection pool. JSON through kotlinx.serialization. DTOs are generated from
  `openapi.json` or hand-written and pinned by a contract test; never
  hand-copied without that test.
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
  telemetry upload.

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
- **Navigation.** Bottom Tab Bar with the Web's destinations and assets;
  minimize-on-scroll uses transform and alpha only.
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

Never on the phone: producing bytes other readers will see; trusting a
client-declared type or dimension; storage keys or provider URLs; moderation
decisions.

Request frugality (these protect the server budget):

- Image cache keys derive from stable identity (the URL without its query, or
  media id plus rendition), never from a signed URL. Published versioned URLs
  are treated as immutable. Relay-era caches are per account and are cleared on
  sign-out and on account switch.
- Request the smallest listed rendition that covers the slot in physical pixels.
  Request `full` only from the Viewer on zoom.
- No speculative prefetch of detail renditions. List prefetch is limited to the
  next page of card renditions.
- The notification stream and any polling run only while the app is in the
  foreground, at the Web's cadence.

## 7. Performance gate

Budgets, measured on the acceptance device (an Owner-chosen mid-range phone with
4 to 6 GB of RAM, release-like benchmark build with its baseline profile).
Emulator numbers are never acceptance.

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

The values are Owner-set proposals. They are calibrated once on the acceptance
device at the end of A1, and any change is an Owner decision recorded by
revision.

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
- **Behavior rows.** Curated from the Web's own records:
  `docs/project-status.md` (Formal Web sections), `docs/architecture.md`, ADR
  0007, `docs/design-system/*.md`, `docs/community/*.md`,
  `docs/development/home-timeline-v1.md`, the viewer, delivery and zoom sections
  of `unified-media-pipeline-v1.md`, and the publishing records. Every row cites
  its source. Do not invent a behavior. Where sources conflict or are stale, put
  the item on a "needs Owner ruling" list in the task record instead of
  guessing.
- **Checker.** `scripts/android-parity.mjs` with
  `scripts/android-parity.test.mjs`, dependency-free. It fails when an operation
  has no row, a row names an unknown operation, a status is invalid, a required
  `reason` or `decision` is missing, or ids collide, and it prints the exact row
  to add. It runs in the script-test suite, so a task that adds an operation
  must add its `pending` row, and in the Android check. A summary mode prints
  counts by status and increment.
- **Routing.** `apps/android/parity/parity.json` routes as lightweight; editing
  it alone does not select the Android build.

## 9. Increment roadmap (semantic level)

Before an increment starts, `$yoyi-task change` records a revision that freezes
its Behavior Matrix (`| Scenario | Development | Production | Must Preserve |`),
allowed paths, acceptance criteria and budgets. Every user-visible increment
needs Owner real-device acceptance, and delivers side-by-side evidence for it:
the Web's phone presentation at 390 px beside the Android screen, one pair per
frozen Behavior Matrix row. JVM screenshot tests guard against regression; they
are not acceptance. The Owner may reorder increments by revision.

- **A0 Foundation.** The foundation task described above.
- **A1 Shell and reading.** App shell and navigation; theme and feed-layout
  preferences; Discover feed; Inscriptions and Calligraphy lists; Catalog Detail
  with every Content V1 field; Carousel and Viewer (fit, zoom, pan, pinch,
  paging, restoration, progressive display to `viewer` and `full` with local
  sub-sampling); Catalog Search; the image pipeline and cache rules; cache-first
  cold start; the link router; navigation glass with its fallback and the paper
  texture. Gates P1 to P5.
- **A2 Accounts and social state.** The sign-in methods the Backend reports;
  session storage; account switching; closed-beta access states; sign-out;
  profile editing including avatar and background with crop; privacy settings;
  likes; favorites including the signed-out merge; follow; block; author
  profiles; preference sync.
- **A3 Discussion and messaging.** Catalog comments and community discussions
  with replies, inline images, mentions and likes; notifications and the message
  center; direct messages with the Web's limits and cadence; Threads; reports,
  appeals, decisions, feedback and account deletion.
- **A4 Publishing.** The composer per section 6; drafts; submissions;
  visibility; editing existing works; timeline-entry attachment; Live Photo
  playback; processing progress and retry. Standard only (D13). Gate P6.
- **A5 Timeline, editorial reading and deep zoom.** Home 时间轴 with the card
  deck; native reading of editorial Articles and Collections; Catalog zoom
  blocks.
- **A6 Article authoring.** The embedded Web editor under D7 (needs S2) and the
  agent-connection consent flows as Web flows.
- **A7 Large screens and release hardening.** Tablet and foldable layouts on the
  token breakpoints; an accessibility pass; baseline profiles from real
  journeys; code shrinking; size tracking; a release checklist. No store
  submission.

## 10. Shared prerequisite tasks

When an Android increment reaches one of these, run `$yoyi-task plan` for it and
stop for its own Owner decision. Never edit Backend, Web, contracts, infra or
Production as a convenience inside an Android increment.

- **S1 Native API ingress.** A Production path to the Backend Public API for
  native clients on the existing host: Bearer session, the trusted client-source
  assertion for auth rate limits, body-size and streaming limits equal to
  today's, the closed-beta gate unchanged, no new instance or product. The
  hostname, its relation to the existing edge subscription and its request quota
  are Owner decisions.
- **S2 Embedded Article editor.** A Web editor route without page chrome and a
  session handoff from the native Bearer session to the WebView that puts no
  credential in a URL or a log. The minimum WebView version is the Web's browser
  baseline.
- **S3 Native analytics admission.** The Web's event semantics for native
  clients. Until it exists, Android sends no analytics.
- **S4 Link association.** The association file on the Web host and its behavior
  on devices without Google Play services.
- **External dependency.** #206 increment 3b (direct multipart upload) unlocks
  Original on Android.

## Owner decisions for later increments

- Select the launcher label and icon, and the Android phone for visual and
  performance acceptance. Calibrate P1–P6 at the end of A1.
- Decide whether Public Contract changes should trigger Android builds after the
  first API consumer is introduced. Use measured cost from that increment.
- Record the S1 hostname and edge routing, and resolve Catalog media transport
  against D3. The same boundary applies to any Android Original upload transport
  enabled after multipart upload lands.
- Choose the S2 editor-session handoff and S4 link association behavior on
  devices without Google Play services.
- Decide whether the Backend needs an Android-specific Standard profile name and
  approve Android-only system copy as its increments require it.
