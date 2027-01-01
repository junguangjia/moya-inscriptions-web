# ArtVenn HarmonyOS

This directory is the HarmonyOS native-client domain for 由于艺 / ArtVenn,
governed by the
[HarmonyOS native client amendment](../../docs/governance/amendments/2026-12-25-harmony-native-client.md)
(`HD1–HD12`) and specified in
[`docs/development/harmony-native-client-v1.md`](../../docs/development/harmony-native-client-v1.md).

The official HarmonyOS multidevice project lives at:

```text
apps/harmony/ArtVenn/
```

It is a single pure-native ArkTS + ArkUI (State Management V2) + Stage-model
application (`entry` HAP, non-production development `bundleName`:
`com.artvenn.dev`) supporting Phone, Foldable (including half-fold hover), and
Tablet from the same source via HarmonyOS `WidthBreakpoint` (`xs` / `sm` /
`md` / `lg` / `xl`) and layered HAR modules (`common/*`, `engines/*`,
`features/*`). Do not add a nested Git repository.

## A. Product direction & visual authority

- **Stack (HD1)**: ArkTS, ArkUI State Management V2 (`@ComponentV2`,
  `@ObservedV2`, `@Trace`, `AppStorageV2`, `PersistenceV2`), Stage model,
  HarmonyOS 6 HDS (`@kit.UIDesignKit`: `HdsNavigation`, `HdsNavDestination`,
  floating optical-material `HdsTabs`, foldable/tablet `HdsSideBar` +
  `HdsSideMenu`, `HdsActionBar`, `HdsListItemCard`, and universal
  `SymbolGlyph`), Remote Communication Kit (`rcp`), ImageKit, ArkGraphics2D
  (`drawing`, `effectKit`), AssetStoreKit + HUKS, RDB. Do not use Flutter,
  React Native, ArkUI-X, or a WebView primary shell.
- **Aesthetic & IA (HD2)**: Business contracts, limits, and rules follow the
  159 published Public API operations (`apps/harmony/parity/parity.json`); UI
  and interactions are built natively in HarmonyOS 6 HDS while preserving
  ArtVenn's Xuan-paper (`paper` / `raised`) + vermilion-seal (`seal`) +
  editorial serif visual grammar (5 primary destinations `发现 · 近闻 · 碑帖 ·
  时间轴 · 我`, 4-in-1 WorkPage with `HdsActionBar`, 「界栏」 vertical
  colophons, 2-screen Profile, single-page seal-stamped Composer with full
  native `photo-edit`, pure-native `BlockNote v1` `article-editor`, and
  22-dynasty Timeline + 9° mounted fan card deck).
- **Zero-drift sources**: Tokens, opaque paper tiles, icons, and API parity are
  generated and drift-checked by `scripts/harmony-{tokens,assets,parity}.mjs`.
  Never hand-copy design token hex values in `apps/harmony/`.

## B. Verified local toolchain baseline

Verified on Windows 11 Pro x64 (`10.0.26300.0`, Intel x64):

- **DevEco Studio**: `26.0.1.450` Release (`DS-261.23567.138.36.2601450`)
- **HarmonyOS SDK**: `HarmonyOS 26.0.1` Release (`API 26`,
  `targetSdkVersion: "26.0.1"`, `compatibleSdkVersion: "6.1.1(24)"`)
- **ohpm**: `26.0.1.220`
- **hvigorw**: `6.26.22` (`modelVersion: "26.0.1"`)
- **hdc**: `3.2.0f`
- **HarmonyOS Emulator**: `26.0.1.200` (`HarmonyOS 7.0.0(26.0.1)` Phone,
  Foldable, and Tablet images)
- **JDK**: OpenJDK `21` LTS

## C. Local generation, verification, build, and test commands

From the task worktree root:

```powershell
# 1. Regenerate or verify tokens, rasterized paper tiles/icons, and 159-API parity
node scripts/harmony-tokens.mjs --check
node scripts/harmony-assets.mjs --check
node scripts/harmony-parity.mjs --check

# 2. Bounded local verification (generators + ohpm + hvigorw assembleHap + Hypium tests)
node scripts/verify-harmony.mjs --profile full --output <private-unique-dir>
node scripts/verify-harmony.mjs --profile feedback --output <private-unique-dir>
```

From `apps/harmony/ArtVenn/` directly:

```powershell
ohpm install
hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon
hvigorw test --mode module -p module=entry@default -p product=default --no-daemon
```

### Local debug signing hygiene (never commit signing material)

Running on official simulators or a real HarmonyOS device requires local debug
signing via DevEco Studio (`File -> Project Structure -> Signing Configs` ->
**Automatically generate signature**). `.sign/` and certificate files
(`*.p12`, `*.p7b`, `*.cer`, `*.csr`, `*.pem`, `*.key`) are gitignored and must
never be committed or pasted into Issues or PRs.

## D. Platform isolation and hosted CI status

A Harmony-only change under `apps/harmony/**` does not invoke Apple, Web, CMS,
browser, or database checks. Shared contract changes require a separate Shared
task and validation of every affected client.

Current hosted native status:

```text
HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED
```

Local DevEco / `hvigorw` / emulator / real-device runs must always be reported
as local verification, never as hosted CI, and no green no-op Harmony CI job
may be added.

See [`apps/harmony/COPY.md`](COPY.md) for product copy governance and
[`apps/harmony/PERFORMANCE.md`](PERFORMANCE.md) for `HP1–HP6` measurement.
