# ArtVenn HarmonyOS

This directory is the HarmonyOS native-client domain for 由于艺 / ArtVenn.

The official HarmonyOS multidevice bootstrap project is generated at:

```text
apps/harmony/ArtVenn/
```

It is a single native ArkTS + ArkUI (State Management V2) + Stage-model
application (`entry` HAP, non-production development `bundleName`:
`com.artvenn.dev`) supporting Phone and Tablet from the same source, with
Foldable form factors served through container-width adaptive layout and
official HarmonyOS five-tier `WidthBreakpoint` (`xs` / `sm` / `md` / `lg` /
`xl`). Do not add a nested Git repository.

## A. Product direction

ArtVenn HarmonyOS is one native client:

- ArkTS
- ArkUI (State Management V2: `@ComponentV2`, `@ObservedV2`, `@Trace`, `@Local`,
  `@Computed`, `AppStorageV2`)
- Stage model
- Phone + Tablet from the same app (`deviceTypes: ["phone", "tablet"]`,
  `orientation: "auto_rotation_restricted"`,
  `supportWindowMode: ["fullscreen", "split", "floating"]`,
  `metadata: avoid_cutout=true`)
- Foldable through real-time container-width adaptive layout aligned with
  HarmonyOS `WidthBreakpoint` (`xs`/`sm` `<600vp` compact single-column, `md`
  `600–839vp` medium split-pane, `lg`/`xl` `>=840vp` wide split-pane)
- later 2in1 / Wearable expansion

Do not use Flutter, React Native, ArkUI-X, or a WebView shell as the primary
implementation.

Apple (`apps/apple/**`), Android (`apps/android/**`), HarmonyOS
(`apps/harmony/**`), and Web (`apps/web/**`) are independent presentation
clients. They may share Backend / Public API contracts. They do not share
native UI implementation.

## B. Verified local toolchain baseline

Verified on Windows 11 Pro x64 (`10.0.26300.0`, Intel x64):

- **DevEco Studio**: `26.0.1.450` Release (`DS-261.23567.138.36.2601450`)
- **HarmonyOS SDK**: `HarmonyOS 26.0.1` Release (`API 26`, version `26.0.1.130`,
  `targetSdkVersion: "26.0.1"`, `compatibleSdkVersion: "6.1.1(24)"`)
- **ohpm**: `26.0.1.220`
- **hvigorw**: `6.26.22` (`modelVersion: "26.0.1"`)
- **hdc**: `3.2.0f`
- **HarmonyOS Emulator**: `26.0.1.200` (`HarmonyOS 7.0.0(26.0.1)` / `7.0.0.130`
  official Phone, Tablet, and Foldable images)
- **JDK**: OpenJDK `21` LTS (required by `hvigorw` `MIN_JAVA_VERSION=21`)

## C. Local build, test, run, and profiling commands

Run all commands from `apps/harmony/ArtVenn/` inside an isolated task worktree
with `DEVECO_SDK_HOME`, `OHPM_HOME`, `JAVA_HOME` (JDK 21+), and DevEco CLI
tools (`ohpm`, `hvigorw`, `hdc`, `Emulator`) on `PATH`:

```powershell
# 1. Install OHPM dependencies
ohpm install

# 2. Build debug HAP (unsigned works on a clean checkout; signed HAP requires local DevEco signing)
hvigorw assembleHap --mode module -p product=default -p buildMode=debug --no-daemon

# 3. Run local Hypium ArkTS unit tests
hvigorw test --mode module -p module=entry@default -p product=default --no-daemon
```

### Local debug signing hygiene (never commit signing material)

Running on official simulators or a real HarmonyOS device requires local debug
signing:

1. Sign in with a verified Huawei Developer account inside DevEco Studio.
2. Open `File -> Project Structure -> Signing Configs` and enable
   **Automatically generate signature**.
3. DevEco Studio `26.0.1` writes local signing metadata to `.sign/sign-config.json5`
   and certificates under `~/.ohos/config/`. Both `.sign/` and certificate files
   (`*.p12`, `*.p7b`, `*.cer`, `*.csr`, `*.pem`, `*.key`) are gitignored.
4. Never commit `signingConfigs`, `.sign/`, certificates, Huawei account info,
   or raw device identifiers into Git, Issues, or PRs.

### Simulator and device verification

```powershell
# Install and launch signed debug HAP on a connected simulator or USB-debugging device
hdc install -r entry/build/default/outputs/default/entry-default-signed.hap
hdc shell aa start -a EntryAbility -b com.artvenn.dev

# Bounded local profiling snapshot (memory PSS, CPU usage, and cold-launch Ability logs)
hdc shell pidof com.artvenn.dev
hdc shell hidumper --mem <pid>
hdc shell hidumper --cpuusage <pid>
hdc shell hilog -x -T ArtVennBootstrap
```

For full interactive profiling, open `apps/harmony/ArtVenn/` in DevEco Studio
and use **Profiler** (Launch / Frame / Allocation) or **AppAnalyzer**.

## D. Repository workflow

```text
origin/main
  → Task Issue
  → isolated worktree
  → task branch
  → implementation
  → applicable validation
  → Draft PR
  → independent review
  → merge
  → cleanup
```

Use the shared workflow in [`docs/development/task-workflow.md`](../../docs/development/task-workflow.md)
and the root [`AGENTS.md`](../../AGENTS.md). One mutable worktree has one writer.
DevEco Studio and the editor/agent must use the same task worktree.

Scope follows the task and the actual changed paths. It does not follow the
name of a person or tool.

## E. Platform isolation and hosted CI status

A Harmony-only change under `apps/harmony/**` must not invoke Apple full
validation, Web complete validation, or CMS / browser / database integration.

Shared contract or shared-path changes require a separate Shared task and
validation of every actually affected client. Do not edit Apple, Android, Web,
Admin, or Backend as a convenience.

Current hosted native status:

```text
HARMONY_NATIVE_VALIDATION_NOT_YET_CONFIGURED
```

Local DevEco / `hvigorw` / simulator / real-device evidence must be reported as
local verification, never as hosted CI, and no green no-op Harmony CI job may
be added.

## F. Future network and media direction (next task: `harmony-native-catalog-read-v1`)

Not implemented in the bootstrap shell. Product tasks will follow:

```text
ArkUI
  → feature state
  → Repository
  → API client
  → reusable HarmonyOS Remote Communication Kit session
  → existing ArtVenn Public API
```

- Never connect Harmony directly to TencentDB or embed COS / Tencent secrets.
- Use HarmonyOS-native image APIs, asynchronous loading, lazy collection
  rendering, cancellation, bounded prefetch, target-size decoding, and
  backend-provided media URLs. Do not construct provider-specific object URLs
  in UI code.
