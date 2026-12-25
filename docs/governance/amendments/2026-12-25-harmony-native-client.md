# Owner Amendment — HarmonyOS native client

- Status: Signed by the Owner on 2026-12-25 (「批准，开工」, approving the full
  HarmonyOS native design blueprint, HD1–HD12 decisions, HM01–HM15 Behavior
  Matrix, and H0.5–H7 incremental plan).
- Effective date: 2026-12-25
- Authority: Owner instruction: HarmonyOS native client full design and
  development authorization, 2026-12-25 (Issue #531 r1)
- Applies to: H0.5–H7
- Record:
  [HarmonyOS native client v1](../../development/harmony-native-client-v1.md)

## 1. Scope

The Owner authorizes the full pure-native HarmonyOS client under
`apps/harmony/ArtVenn` targeting HarmonyOS 6 (`API 26`, compatible with
`6.1.1(24)`) across Phone, Foldable, and Tablet form factors, delivering 100%
functional parity across all 157 published Public API operations in
`services/public-api/openapi/openapi.json` through ordered increments `H0.5–H7`.

`H0.5` establishes the governance amendment, full specification, zero-drift
design-token/asset/parity generators (`scripts/harmony-*.mjs`), local bounded
verification (`scripts/verify-harmony.mjs`), copy and performance ledgers, and
the shared `common/design-system` and `common/core-model` HAR modules. `H1–H7`
deliver all product domains strictly inside `apps/harmony/**` and HarmonyOS
parity records. Cross-client/production prerequisites (`S1` production ingress,
`S3` native analytics admission, `S4` host App Linking association, and
AppGallery release signing/publication) retain separate Owner authority.

## 2. Rule classification (Constitution §20 audit)

| Existing rule                                                                                                                                                                                                                                                                     | Class     | Application                                                                                                                                                                                                                                                       |
| --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| HarmonyOS product work deferred after bootstrap in [project status](../../project-status.md)                                                                                                                                                                                      | MODERNIZE | Authorizes full pure-native HarmonyOS product development through `H0.5–H7`.                                                                                                                                                                                      |
| HarmonyOS visual & information architecture vs Web 390 px layout                                                                                                                                                                                                                  | MODERNIZE | HD2 aligns HarmonyOS aesthetics and information architecture with the Owner's latest iOS 0.2 design language expressed natively via HarmonyOS 6 HDS (`@kit.UIDesignKit`) while preserving 100% Backend/Public API contract and domain-rule parity.                |
| Native rendering boundary ([apps/harmony/README.md](../../../apps/harmony/README.md))                                                                                                                                                                                             | PRESERVE  | Pure ArkTS + ArkUI State Management V2 + Stage model. Flutter, React Native, ArkUI-X, and WebView primary shells remain excluded.                                                                                                                                 |
| Embedded article authoring (Android D7 / Web editor)                                                                                                                                                                                                                              | MODERNIZE | HD7 implements `BlockNote v1` article authoring 100% natively in `engines/article-editor`; only public-user AI Agent OAuth 2.1 consent/approval uses an isolated, origin-restricted `ArkWeb`.                                                                     |
| Serif editorial typography                                                                                                                                                                                                                                                        | MODERNIZE | HD3 uses free-commercial Source Han Serif SC behind a single-point `ArtVennFontRegistry` seam (swappable if another serif license is later confirmed), paired with `HarmonyOS Sans` for all UI controls and facts.                                                |
| Photo editing pipeline ([work-publishing-v1.md](../../community/work-publishing-v1.md))                                                                                                                                                                                           | MODERNIZE | HD8 preserves non-destructive `MediaEdit` (`rotation`/`crop`/`feed`/`cover`) and permits local high-res baking for pixel-level enhancements (keystone perspective, light/tone, paper/rubbing looks) while keeping lossless original + parameters in local drafts. |
| Timeline dynasty headings (`#526` independent dynasties)                                                                                                                                                                                                                          | PRESERVE  | HD10 uses the 22 independent dynasty headings alongside the redesigned YearSheet and 9° mounted fan card deck.                                                                                                                                                    |
| Constitution §§1, 3, 4, 5, 6, 7, 12, 17, 18, 19                                                                                                                                                                                                                                   | PRESERVE  | Preserve Backend sole-writer authority, Development/Production isolation, QA data identity, frozen scope, Behavior Matrix (`HM01–HM15`), single-source tokens, independent exact-head review, and Owner visual/device acceptance gates.                           |
| Unified media pipeline ([2026-10-04](2026-10-04-unified-media-pipeline.md)), Community/Threads ([2026-09-22](2026-09-22-content-community-completion-scope.md), [2026-11-29](2026-11-29-user-proposed-threads.md)), Discover ([2026-12-01](2026-12-01-discover-personal-feed.md)) | PRESERVE  | Preserve all media rendition rules, PNG ancillary-chunk whitelist, 1 MiB resumable upload, 30 s lost-answer recovery, 1024 px deep-zoom bounds, thread proposal rules, immediate account deletion retention rules, and Discover `d1` queue semantics.             |
| [Validation profiles](2026-09-16-validation-profiles.md) and hosted CI truthfulness                                                                                                                                                                                               | PRESERVE  | HD12 defines local `harmony-full` (600 s) and `harmony-feedback` (120 s) profiles in `scripts/verify-harmony.mjs`; hosted CI stays `HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED` until separately configured.                                                    |
| Constitution §19 supporting-file rule                                                                                                                                                                                                                                             | PRESERVE  | Updating matching rows in `apps/harmony/parity/parity.json` when an API operation or cited heading changes is a necessary companion edit in scope for that PR.                                                                                                    |

## 3. Owner decisions recorded

1. **HD1. Native Stack, Modules & Identity.** Pure ArkTS, ArkUI State Management
   V2 (`@ComponentV2`, `@ObservedV2`, `@Trace`, `AppStorageV2`,
   `PersistenceV2`), and Stage model under `apps/harmony/ArtVenn`
   (`targetSdkVersion: "26.0.1"`, `compatibleSdkVersion: "6.1.1(24)"`,
   non-production development `bundleName: "com.artvenn.dev"`). Follow official
   HarmonyOS layered modularization: `entry` (Products) -> `features/*`
   (Features) -> `engines/*` (`vertical-text`, `photo-edit`, `article-editor`)
   -> `common/*` (`design-system`, `core-model`, `core-network`,
   `core-security`, `core-storage`, `core-media`). Create each HAR module in the
   increment that requires it.
2. **HD2. Visual Authority & HarmonyOS 6 HDS Expression.** Business contracts,
   limits, validation rules, and state machines match the published Backend
   Public API and repository domain specs. Visual presentation and interaction
   architecture adopt the Owner's iOS 0.2 aesthetic translated natively via
   HarmonyOS 6 HDS (`@kit.UIDesignKit`):
   - Spatial rule: works and vertical colophons scroll horizontally (RTL), words
     about a work rise from below (`bindSheet`), and everything else uses native
     HarmonyOS system controls and lists.
   - 5 fixed bottom tabs (`发现 · 近闻 · 碑帖 · 时间轴 · 我`) via `HdsTabs` that
     never minimize on scroll, adapting to `HdsSideBar` / split-pane on
     `md`/`lg`/`xl` widths (`WidthBreakpoint`) and `FolderStack` /
     `FoldSplitContainer` in foldable half-fold hover posture.
   - Cardless, shadowless feeds separated solely by `36 vp` (max `56 vp`) paper
     whitespace; square (`0 vp` radius) frameless artworks on `mat` ground;
     strict 9-slot seal-red rationing; zero floating toast spam (in-place state
     feedback); tiered `vibrator` haptics; native `Swiper` paging physics.
   - 4-in-1 WorkPage (viewing + zoom/deep-zoom + side-by-side reading +
     colophons), pure two-screen Profile (full-screen cover + compact lower-left
     identity group, no frosted card, no oversized name), and single-page
     seal-stamped Composer.
3. **HD3. Editorial Serif Font Seam.** Editorial and reading copy uses
   free-commercial Source Han Serif SC registered through the single-point
   `ArtVennFontRegistry` seam (allowing one-point replacement if a commercial
   license for another serif typeface is later confirmed), with `0.003 em`
   hairline stroke emphasis as the sole editorial bolding. All controls, bars,
   and factual metadata use `HarmonyOS Sans`.
4. **HD4. Backend Boundary & Hardware-Encrypted Multi-Account Isolation.** The
   published Backend Public API is the sole server interface. Never access
   databases directly, embed cloud/COS credentials, or construct provider object
   URLs. Store up to 3 signed-in sessions using `@kit.AssetStoreKit` and HUKS
   AES-256-GCM (excluded from `EntryBackupAbility` backups). Enforce
   `x-author-account` fencing on all writes and private reads,
   `PENDING_SIGN_OUT` retry queue on unconfirmed sign-outs, `SessionEpoch` shell
   rebuild on account switch/sign-out, and compile-time separated
   `AppealCredential` for 30-minute restricted-account appeal sessions.
5. **HD5. Installed-Client Tolerant Compatibility.** Decode Backend JSON
   tolerantly: ignore unknown properties, treat explicit `null` on optional
   fields as absent, map unfamiliar enum values to an explicit unknown variant,
   and omit unfamiliar polymorphic list item kinds. Enforce strict backend
   Unicode code-point vs UTF-16 code-unit limits on writes. Pin the reconciled
   OpenAPI SHA-256 hash inside `common/core-model`.
6. **HD6. Same-Origin Media Path Mapping.** Where the Public API returns a media
   source beginning with `/api/community/`, HarmonyOS requests the exact same
   path under `/v1/community/` on the configured Backend origin. Every other
   backend-resolved URL is fetched verbatim over HTTP(S). No other URL rewriting
   is permitted.
7. **HD7. Pure-Native Article Editor & Isolated Agent OAuth WebView.** Both
   Article reading and `BlockNote v1` authoring are implemented 100% natively in
   `engines/article-editor` (宣纸 blank canvas + 6-icon keyboard toolbar,
   9-block subset, inline styles/4-color palette, direct crop and 15%–100%
   width-drag on body images, 20-step undo/redo, HUKS-encrypted local drafts,
   CAS autosave, dual cover previews, and mandatory
   `validate -> preview -> publish` flow). Only public-user AI Agent OAuth 2.1
   - PKCE consent and candidate approval pages use an isolated, origin-locked
     `ArkWeb` whose session storage/cookies clear on account switch or sign-out.
8. **HD8. Photo Editing Studio, Profile Media & Unified Media Pipeline.**
   `engines/photo-edit` delivers full native crop/free-4-corner handles/rotate/
   straighten, 4-point keystone perspective correction (`Matrix.setPolyToPoly`),
   7 light/tone controls (`effectKit` color matrix), 6 restrained paper &
   rubbing looks (`原图/素宣/清墨/乌金拓/蝉翼拓/朱拓`), tall-work `#341` `feed`
   framing, and independent cover framing. Non-destructive `MediaEdit` remains
   authoritative for rotation/crop/feed/cover; pixel-level edits bake high-res
   in `TaskPool` while local drafts retain the original photo and parameters for
   lossless re-editing or reset. Avatar (`512x512`) and cover
   (`[1600, 1440, 1280, 1024]`) PNG exports must pass `PngChunkSanitizer` (8-bit
   non-interlaced RGB/RGBA with only `sRGB/gAMA/pHYs/cHRM` ancillary chunks).
   Standard/Original 1 MiB resumable direct upload, 30 s lost-answer recovery,
   MovingPhoto/LivePhoto import and `MovingPhotoView` playback, and
   `1024 px + 2 px` Catalog deep zoom (up to 40x) are all in scope.
9. **HD9. Vertical Colophon Engine & Full Community Scope.** Calligraphy mode
   renders Layout A 「界栏」 vertical colophons via `engines/vertical-text` with
   in-place vertical writing on paper; normal mode renders horizontal comments.
   Both modes support 0–6 inline comment images (UTF-16 offsets, surrogate-pair
   safe, `x-yoyi-comment-images: 1`), `@`mentions (<=20), cascade branch
   deletion (`DELETE .../branch`), user-proposed threads, 1:1 DMs, RCP SSE
   foreground notifications, reporting/privacy evidence
   (`window.setWindowPrivacyMode(true)`), and 6-step immediate account deletion.
10. **HD10. Timeline Dynasties & Mounted Fan Card Deck.** Adopt the 22
    independent dynasty headings (`#526`), `隔 N 年` gaps, group folding,
    `年代不详` dashed spine, hollow seal-red `异说` marker, throttled year
    button opening the redesigned YearSheet, and full-screen 9° mounted fan card
    deck.
11. **HD11. Material, Performance & Parity Matrix.** Use HarmonyOS 6 HDS glass
    with automatic `BLUR -> FALLBACK -> HIGH_CONTRAST` degradation, pre-baked
    opaque `384x512` light/dark paper tiles (`<=6.8%` grain), and performance
    gates `HP1–HP6`. `apps/harmony/parity/parity.json` is the completeness
    record covering all 157 OpenAPI operations and all HarmonyOS behavior rows.
12. **HD12. Validation, Policy Links & Release Boundaries.** Local HarmonyOS
    verification runs via `scripts/verify-harmony.mjs` with explicit profiles
    `harmony-full` (600 s) and `harmony-feedback` (120 s). Hosted CI remains
    `HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED` with no green no-op CI job.
    Policy and rule pages open in the system browser on the configured Web
    origin. Production ingress (`S1`), native analytics (`S3`), host App Linking
    association (`S4`), and AppGallery signing/submission remain separate Owner
    authorities.

## 4. What stays as it was

- The Constitution, all unrelated active amendments, and Web, Admin, Backend,
  Database, Apple, and Android behavior, authority, and CI routing.
- All 157 published Public API contracts, backend validation limits, and
  production/cloud boundaries.
- Signing hygiene (`.sign/`, certificates, Huawei account info, device IDs,
  tokens, and private photos are never committed).
- Independent exact-head actual-diff review and Owner visual/real-device
  acceptance gates.

This amendment records authorization and boundaries. Completion and acceptance
are recorded in each increment's delivery evidence.
