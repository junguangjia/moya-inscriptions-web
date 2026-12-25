# HarmonyOS performance harness

ArtVenn HarmonyOS measures performance gates `HP1–HP6` defined in
[`docs/development/harmony-native-client-v1.md`](../../docs/development/harmony-native-client-v1.md#4-performance-gates-hp1hp6)
against the Development runtime (loopback forwarded via `hdc rport`). Local
emulator numbers are development evidence only; acceptance measurements run on
the Owner's HarmonyOS device with DevEco Profiler and `hidumper`.

## Budgets and measurement method

| Gate | Budget | Measurement |
| --- | --- | --- |
| **HP1** Cold start | Median `<= 1200 ms` from process start to first cached Discover frame (10 cold starts, guest and signed-in) | DevEco Profiler Launch + `hiTraceMeter` section `ArtVennColdStart` completed in the frame that first paints cached Discover items. |
| **HP2** Scrolling & paging | Dropped frames `<= 1%`; `p99` frame time within display frame budget (`<= 8.3 ms` @ 120 Hz, `<= 16.6 ms` @ 60 Hz) | DevEco Frame Profiler over Discover (calligraphy & normal), Stele-Wall Catalog, WorkPage `Swiper`, Profile shelves, and 22-dynasty Timeline scrub. |
| **HP3** WorkPage open | Median `<= 150 ms` from tap to first rendered WorkPage frame | `hiTraceMeter` async trace `WorkPageOpen` from tap dispatch to first painted WorkPage frame. |
| **HP4** Image requests | 1 rendition request per visible slot on first view; 0 on warm revisit; `full` and `1024 px` tiles only on zoom | Local Hypium unit tests on `common/core-media` request counter (`H1`, `H5`). |
| **HP5** Startup isolation | Process launch initializes only first-frame dependencies (zero network, zero HUKS, zero non-first-screen features, zero QA) | Local Hypium startup isolation tests (`H1`, `H2`). |
| **HP6** Publish batch memory | Bounded peak PSS during 50-item Standard preparation; zero OOM and zero leaked `PixelMap` handles | `hdc shell hidumper --mem <pid>` during 50-photo Standard batch + explicit `PixelMap.release()` assertions (`H4`). |

## Local profiling and loopback commands

```powershell
# Map Development Backend (3001), Admin media (3002), and Web policy origin (3000)
hdc rport tcp:3001 tcp:3001
hdc rport tcp:3002 tcp:3002
hdc rport tcp:3000 tcp:3000

# Install signed debug HAP on connected emulator or real device
hdc install -r entry/build/default/outputs/default/entry-default-signed.hap
hdc shell aa start -a EntryAbility -b com.artvenn.dev

# Bounded runtime snapshot (never commit raw device IDs or private traces)
hdc shell pidof com.artvenn.dev
hdc shell hidumper --mem <pid>
hdc shell hidumper --cpuusage <pid>
```

## Glass material budget decision (HD11)

`ArtVennMaterialPolicy` selects `BLUR`, `FALLBACK`, or `HIGH_CONTRAST` through
one centralized policy switch in `common/design-system`. Eligible devices use
HarmonyOS 6 HDS blur (`BLUR`); reduced-transparency, high-contrast
accessibility, low-RAM devices, or any device class that fails `HP2` with blur
enabled fall back to the opaque token surface (`FALLBACK` / `HIGH_CONTRAST`)
while keeping `HP2` unchanged.
