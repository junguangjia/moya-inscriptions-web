# HarmonyOS native client v1

ArtVenn HarmonyOS (`apps/harmony/ArtVenn`) is a pure-native HarmonyOS 6
(`API 26`, compatible with `6.1.1(24)`) client written in ArkTS, ArkUI State
Management V2, and the Stage model. The existing Backend Public API
(`services/public-api/openapi/openapi.json`, 145 paths / 159 operations) owns
all contracts and formal data. The
[HarmonyOS native client amendment](../governance/amendments/2026-12-25-harmony-native-client.md)
records the Owner decisions referenced as `HD1–HD12`.

## 1. Visual authority and HarmonyOS 6 HDS design system

ArtVenn HarmonyOS adopts the Owner's iOS 0.2 aesthetic and information
architecture expressed natively through HarmonyOS 6 HDS (`@kit.UIDesignKit`),
never porting Web DOM widgets or Android visual styling (HD2):

- **Spatial law**: works and vertical colophons travel horizontally right to
  left (RTL); words about a work rise from below (`bindSheet`); everything else
  uses native HarmonyOS system controls and lists.
- **Cardless whitespace (`计白当黑`)**: feeds and lists have no card borders,
  color bands, drop shadows, or hard solid top strips; posts are separated by
  `36 vp` (max `56 vp`) of paper whitespace; horizontal page margin is `16 vp`,
  with `12 vp` below the bar.
- **Frameless square works**: artwork frames have `0 vp` radius, zero border,
  and nothing overlaid on the image except the official Catalog province label
  (and static Live badge where applicable), resting on `mat` ground.
- **9-slot seal-red rationing**: seal red (`#B34A32` light / `#CE6F54` dark;
  small text `#DD866B` in dark mode for `>=4.5:1` contrast) is reserved strictly
  for (1) active tab & `3 vp` stretch-and-release indicator, (2) one primary
  action per page (`＋` or finishing verb), (3) liked/active toggles, (4) seals
  and badges, (5) unread dots, (6) error states, (7) timeline `异说` hollow
  circle, (8) text caret, and (9) `回复某某：`. Everything else uses ink tiers.
- **Typography split (HD3)**: editorial reading copy uses Source Han Serif SC
  through `ArtVennFontRegistry` (single-point swappable seam) with `0.003 em`
  stroke spread as the sole bolding; all UI controls, bars, and factual metadata
  use `HarmonyOS Sans`.
  - Scale: page title `28 fp`, work title `24 fp`, section `22 fp`, feed title
    `24 fp` / excerpt `16 fp`, card title `15 fp`, colophon `22 fp` on `42 vp`
    columns, colophon reply `16 fp` on `30 vp` columns, body `16 fp` (`1.75`
    line height), article line heights `1.5 / 1.9 / 2.2`.
- **Geometry & avatars**: works `0 vp`, seal stamp `2 vp`, filter word cell
  `10 vp`, reply banner `16 vp`, text input `22 vp`, pill/capsule buttons
  `999 vp`; avatars are always circular (`22 / 36 / 44 / 72 vp`).
- **HDS Material, zero toast, motion & haptics (HD11)**:
  - `HdsNavigation` + `bindToScrollable` soft scroll edge; prominent seal-red
    material for `＋` and finishing verbs; automatic
    `BLUR -> FALLBACK -> HIGH_CONTRAST` degradation.
  - Pre-baked `384x512` opaque paper tiles (`<=6.8%` grain) generated from
    `packages/ui/src/assets/textures/paper*-visible.svg`.
  - Native `Swiper` physics for all horizontal rolls and page turns; spring
    transitions (`0.25–0.30 s`), fading when system reduced-motion is enabled.
  - Zero floating toast spam: states render in place; tiered
    `@kit.SensorServiceKit` `vibrator` feedback (selection tick, light toggle,
    rigid send/stamp, success/error).

## 2. Layered modular architecture (Products -> Features -> Engines -> Common)

```text
apps/harmony/ArtVenn/
├── entry/                      # Single HAP (Phone/Foldable/Tablet adaptive shell, 5 fixed HdsTabs, App Linking)
├── common/
│   ├── design-system/          # HAR (H0.5): generated tokens, icons, paper tiles, FontRegistry, Material, Haptics
│   ├── core-model/             # HAR (H0.5): OpenAPI SHA-256 lock, 159 routes, D24 codec, text limits, D25 URLs, PNG sanitizer, opaque credentials
│   ├── core-network/           # HAR (H1): single rcp.Session pool, interceptors, SSE, direct multipart upload
│   ├── core-security/          # HAR (H2): AssetStoreKit + HUKS AES-256-GCM (3 accounts, PENDING_SIGN_OUT, AppealCredential)
│   ├── core-storage/           # HAR (H1): account-isolated RDB (Discover cache, passed, LRU details, WAL, drafts) + PersistenceV2
│   └── core-media/             # HAR (H1): ImageKit rendition picker, slow-net degrade/upgrade, prefetch, 1024px zoom tiles
├── engines/
│   ├── vertical-text/          # HAR (H1/H3): Drawing/Canvas OpenType vert/vrt2, tate-chu-yoko, strict kinsoku, 「界栏」 colophon & vertical input
│   ├── photo-edit/             # HAR (H4): 4-corner crop, rotate/straighten, 4-point keystone (Matrix.setPolyToPoly), 7 light controls, 6 paper/rubbing looks, #341 feed & cover framing, MovingPhoto
│   └── article-editor/         # HAR (H6): pure-native BlockNote v1 editor (9 blocks, inline styles/4 colors, body image crop & 15–100% width drag, 20-step undo, HUKS drafts)
└── features/
    ├── feature-discover/       # H1: d1 queue, passed resume, interest card, calligraphy/normal modes
    ├── feature-catalog/        # H1: stele-wall rows/grid, title-bar search, single-page word-cell filters
    ├── feature-workpage/       # H1/H3/H5: 4-in-1 viewer + zoom/40x tiles + MovingPhotoView + bindSheet archive + 「界栏」 colophon
    ├── feature-timeline/       # H5: 22 independent dynasties (#526), 隔 N 年, YearSheet, 9° mounted fan card deck
    ├── feature-discussion/     # H3/H5: News, Threads (hotness/read/propose/participate), Articles (native BlockNote + Dock rail)
    ├── feature-profile-auth/   # H2: 2-screen Profile, Avatar & Cover editors, social lists, 1-question-per-page auth, Settings
    ├── feature-messaging/      # H3: 3-bucket Inbox + RCP SSE + locate, 1:1 DMs, reporting/evidence privacy, 30m appeals, immediate deletion
    ├── feature-publishing/     # H4: single-page inline-picker Composer, RTL strip, seal stamp, unified drafts, 1 MiB resumable upload
    └── feature-qa/             # H1 (debug-only): generated QA fixtures & 「由于艺 QA」 entry (zero release leakage)
```

Dependencies strictly flow downward (`entry -> features -> engines -> common`).
`common/core-model` has zero UI/Ability dependencies and runs under local Hypium
unit tests in milliseconds.

## 3. Contract discipline, text limits and security boundaries

- **Zero-drift generation**:
  - `node scripts/harmony-tokens.mjs --check` verifies
    `GeneratedHarmonyTokens.ets` and
    `entry/src/main/resources/{base,dark}/element/color.json` against
    `packages/design-tokens/src`.
  - `node scripts/harmony-assets.mjs --check` verifies the baked `384x512`
    opaque paper PNG pixel hashes, brand geometry, and generated icon paths.
  - `node scripts/harmony-parity.mjs --check` verifies 100% coverage of all 159
    operations in `services/public-api/openapi/openapi.json` and valid heading
    citations.
- **Dual text-length rules** (enforced in `common/core-model/TextLimits.ets`):
  - **Unicode code points (`Array.from(s).length`)**: work title `<=200`, work
    body `<=10000`, DM text `1–2000`, password `6–20` (uppercase + digit),
    studio name `<=7` (`5+2`), article title `<=120`, article total text
    `<=40000`, article caption/alt `<=200`, mention query `2–40`, feedback body
    `<=5000`.
  - **UTF-16 code units (`s.length`, never splitting surrogate pairs)**:
    comment/reply body `<=1000`, inline comment image offset `0..1000`, mention
    `start`/`end` ranges, proposed thread title `1–120` & description `0–2000`,
    catalog search query `1–200`.
- **Strict PNG ancillary-chunk whitelist (`PngChunkSanitizer.ets`)**:
  `POST /v1/community/media` accepts only 8-bit non-interlaced RGB
  (`colorType=2`) or RGBA (`colorType=6`) PNGs (`<=4 MiB`, `<=16 MP`) whose
  ancillary chunks belong strictly to `{sRGB, gAMA, pHYs, cHRM}`. Any `eXIf`,
  `iCCP`, `tEXt`, `zTXt`, or `iTXt` chunk is stripped prior to upload so exports
  never fail with HTTP `422`.
- **Signing & privacy hygiene**: `.sign/`, certificates, Huawei account info,
  device IDs, Bearer/Appeal credentials, and private photos are never committed
  or logged. Private report evidence screens enable
  `window.setWindowPrivacyMode(true)` and zero buffers after use.

## 4. Performance gates (HP1–HP6)

Measured on the acceptance HarmonyOS build (see
[`apps/harmony/PERFORMANCE.md`](../../apps/harmony/PERFORMANCE.md)):

| Gate                         | Budget                                                                             | Verification                                                                            |
| ---------------------------- | ---------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------- |
| **HP1** Cold start           | Median `<=1200 ms` to first cached Discover frame                                  | DevEco Profiler Launch + `hiTraceMeter` cold-start benchmark (guest & signed-in)        |
| **HP2** Scroll & paging      | Dropped frames `<=1%`, `p99 <= 1 frame` (8.3 ms @ 120 Hz / 16.6 ms @ 60 Hz)        | DevEco Frame Profiler across Discover, Stele-Wall, WorkPage `Swiper`, Profile, Timeline |
| **HP3** WorkPage open        | Median `<=150 ms` tap to first rendered frame                                      | `hiTraceMeter` `WorkPageOpen` async trace                                               |
| **HP4** Image requests       | 1 rendition request per visible slot, 0 on warm revisit, `full`/tiles only on zoom | Hypium unit tests on `core-media` request counter                                       |
| **HP5** Startup isolation    | First frame runs zero network, zero HUKS, zero non-first-screen init, zero QA      | Hypium startup isolation tests                                                          |
| **HP6** Publish batch memory | Peak PSS bounded across 50-item Standard batch, zero OOM / leaked `PixelMap`       | `hidumper --mem` + `PixelMap.release()` lifecycle audit (H4)                            |

## 5. Frozen Behavior Matrix (HM01–HM15)

| ID       | Surface / Domain                              | Development Behavior                                                                                                                                                                                                                                                                                                    | Production Behavior                   | Must Preserve                                                                                                                     |
| -------- | --------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------- |
| **HM01** | Cold start & isolation                        | Uncolored embossed paper splash; cached Discover first frame `<=1200 ms`; zero network/HUKS/QA before first frame                                                                                                                                                                                                       | Same, formal cache only               | HP1 `<=1200 ms`, HP5 zero eager init, zero theme/layout flash                                                                     |
| **HM02** | 5 fixed tabs & multi-device shell             | Phone 5 fixed `HdsTabs` (`发现·近闻·碑帖·时间轴·我`); `md`/`lg`/`xl` `HdsSideBar`/Split; half-fold `FolderStack`; haptic tick                                                                                                                                                                                           | Same                                  | Strictly driven by `WidthBreakpoint` (never device model); `AppStorageV2` continuity                                              |
| **HM03** | Tokens & HDS materials                        | Paper + pre-baked grain, `mat` ground, square frameless works, 36–56 vp gaps, 9-slot seal red, soft scroll edge, zero toast                                                                                                                                                                                             | Same                                  | Generated tokens pass `--check`; reduced-transparency/high-contrast opaque `>=4.5:1`                                              |
| **HM04** | Discover (`d1` queue + interests)             | Calligraphy single-col (RTL roll, trailing colophon preview, tall-work framing) & normal 2-col `WaterFlow`; `passed` resume, 409 rebuild, interest card after card 6                                                                                                                                                    | Same, no analytics until S3           | `resumeToken` body-only; slow-net 1200 ms degrade / 1000 ms upgrade; HP2 `<=1%`                                                   |
| **HM05** | Catalog stele-wall, filters & search          | Uncropped stele-wall rows/grid; honest `墨迹/拓本` states; title-bar search (1–200 UTF-16, 6-tier badge); single-page word-cell filters                                                                                                                                                                                 | Same                                  | Never infer ink/rubbing from title/image; cancel stale searches; restore scroll/focus                                             |
| **HM06** | 4-in-1 WorkPage & 40x deep zoom               | `geometryTransition` zoom from card; tap clears chrome; swipe-up `bindSheet` Content V1 (`传` attribution); `图 2/5 ▾` menu; 5 bottom actions; `>1.15x` 1024 px tiles (40x); `MovingPhotoView`                                                                                                                          | Same                                  | HP3 `<=150 ms`, HP4 1 req/slot; `<=24` tiles, `<=4` concurrent, 3-fail breaker, `PixelMap.release()`                              |
| **HM07** | 「界栏」 vertical colophon & comments         | Layout A vertical colophons (`22 fp/42 vp`, replies 2 chars lower `16 fp/30 vp`, side like/flag/wood plaque/date, in-place vertical write); horizontal in normal mode; 0–6 inline images + `@`mentions (`<=20`) + branch delete                                                                                         | Same                                  | Smooth at 100k chars; never split UTF-16 surrogates; always `x-yoyi-comment-images: 1` & `DELETE .../branch`                      |
| **HM08** | 22-dynasty Timeline & 9° fan deck             | 22 independent dynasties (`#526`), `隔 N 年`, group folding, `年代不详`, hollow red `异说`, dynasty index scrub, throttled year -> YearSheet; full-screen 9° fan card deck                                                                                                                                              | Same                                  | Blur snapshot only on public pages; no upload/attach button inside Catalog Detail; no `暂无`                                      |
| **HM09** | 2-screen Profile & Avatar/Cover editors       | Two full-height pages (full cover + compact lower-left identity, no frosted card, no oversized name; pull down on shelf returns); Avatar 1:1 editor + 512 px PNG + resumable runner; Cover 4:3 + phone/desktop guides + 4-step receipt                                                                                  | Same                                  | Back closes without confirmation dialog; PNG whitelist prevents 422; bulk follow/follower & immediate block purge                 |
| **HM10** | Single-page Publishing & PhotoEdit            | Single-page inline `PhotoViewPicker` (`<=50`), RTL drag reorder, seal-stamped confirm; full `photo-edit` (4-corner crop, rotate, keystone `setPolyToPoly`, 7 light sliders, 6 paper/rubbing looks, `#341` feed & cover framing); explicit/unified drafts, 1 MiB resumable upload, 30 s recovery, MovingPhoto            | Same                                  | HP6 zero OOM; WAL idempotency; presigned PUT carries zero Bearer/`x-author-account`; HEIC explicit switch; no pre-selected nature |
| **HM11** | Pure-native BlockNote v1 Article Editor       | Blank paper sheet + 6-icon keyboard bar: 9 blocks, inline styles/4 colors/alignment/3 line heights, body image crop & 15–100% width drag, 20-step undo, 400-block/40k-cp validation, HUKS drafts, CAS save, `validate->preview->publish`, dual cover previews; native reader + Dock rail; isolated Agent OAuth `ArkWeb` | Same                                  | Byte-compatible with `BlockNote v1` JSON; publish gated on exact preview; WebView clears cookies on switch/sign-out               |
| **HM12** | Threads (list, propose & participate)         | Threads board under `近闻` (hotness + `anchor` + `latestActivityAt` read); `提出话题` (1–120/0–2000 UTF-16, control-char rejection, shell-lifted uncertain retry); `参与话题` (`<=3` static images)                                                                                                                     | Same                                  | Anonymous proposer, no draft, preserved after account deletion, scroll/focus restored on return                                   |
| **HM13** | Inbox, 1:1 DMs, Reporting & Appeals           | 3 buckets + RCP SSE + 30 m signed read observation + `locate` highlight; 1:1 DMs (1–2000 cp, first-message gate, 20/day, 20/min, quote reply, pull-left times, swipe hide/mute); 7-reason & copyright reports (`<=10` private evidence) + 30 m `AppealCredential`                                                       | Same                                  | Private evidence sets `setWindowPrivacyMode(true)` & wipes memory; `AppealCredential` compile-time isolated                       |
| **HM14** | Multi-account Auth, Beta, Deletion & Settings | 1-question-per-page auth; `AssetStoreKit`+HUKS (`<=3` accounts, no backup), `x-author-account`, `PENDING_SIGN_OUT`, `SessionEpoch`; beta 403 gate; 6-step immediate deletion; 5-group Settings + browser policy links                                                                                                   | Same (S1 gates production auth)       | Zero secrets in logs/URLs/backups; unconfirmed sign-out retained; deletion isolates other signed-in accounts                      |
| **HM15** | Debug QA isolation & offline honesty          | Debug build exposes 「由于艺 QA」 synthetic scenarios; offline retains cache and shows honest zh-Hans error + manual retry                                                                                                                                                                                              | Release zero QA code/data; HTTPS only | Never mix real `CatalogId` with QA titles/media (Constitution §4); zero raw English errors                                        |

## 6. Phased roadmap (H0.5 -> H7)

- **H0.5 (`harmony-foundation-tokens-parity-v1`)**: Governance amendment, master
  spec, zero-drift token/asset/parity/verify scripts, `COPY.md`,
  `PERFORMANCE.md`, `common/design-system` & `common/core-model` HARs.
- **H1 (`harmony-native-catalog-read-v1`)**: 5-tab HDS multi-device shell,
  `core-network` (RCP), `core-storage` (RDB), `core-media`, Discover `d1`,
  Stele-Wall Catalog + word-cell filters + search, 4-in-1 WorkPage v1 +
  `vertical-text` v1, Debug QA.
- **H2 (`harmony-native-auth-profile-social-v1`)**: `core-security` (3-account
  `AssetStoreKit`+HUKS), 1-question auth & beta gate, 2-screen Profile, Avatar &
  Cover upload editors, social lists & blocks, 5-group Settings.
- **H3 (`harmony-native-colophon-threads-messaging-v1`)**: 「界栏」 vertical
  colophon + inline images + `@`mentions + branch delete, Threads
  propose/participate, Inbox + RCP SSE + `locate`, 1:1 DMs, Reporting/privacy
  evidence + 30 m Appeals, 6-step deletion.
- **H4 (`harmony-native-publishing-photo-edit-v1`)**: Single-page seal-stamped
  Publishing, full `photo-edit` HAR (crop/rotate/keystone/light/6
  looks/tall-work/cover), unified drafts, 1 MiB resumable upload + 30 s
  recovery, MovingPhoto/LivePhoto.
- **H5 (`harmony-native-timeline-editorial-zoom-v1`)**: 22-dynasty Timeline +
  YearSheet + 9° mounted fan card deck, News & native `BlockNote v1` Article
  reader + Dock rail, Catalog 1024 px deep zoom.
- **H6 (`harmony-native-article-editor-v1`)**: Pure-native `article-editor` HAR
  (`BlockNote v1`), HUKS encrypted drafts, `validate->preview->publish`,
  isolated Agent OAuth `ArkWeb`.
- **H7 (`harmony-native-multidevice-polish-v1`)**: Phone/Foldable/Hover/Tablet
  polish, screen-reader accessibility pass, HP1–HP6 benchmarks, App Linking
  (`S4`), release hardening.
