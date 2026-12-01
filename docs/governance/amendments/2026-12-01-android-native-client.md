# Owner Amendment — Android native client

- Status: Proposed for Owner wording approval
- Effective date: 2026-12-01
- Authority: Owner instruction: Android native client, 2026-12-01
- Applies to: A0–A7
- Record:
  [Android native client v1](../../development/android-native-client-v1.md)

## 1. Scope

The Owner authorizes an independent native Android client using the existing
Backend Public API. Fluency and speed take priority, followed by Web parity, the
existing backend cost boundary, and the option of future iOS reuse. A0
establishes the repository domain, diagnostic build, contract and token
fixtures, parity matrix, benchmark harness and validation. Later increments
require frozen scope and behavior, performance evidence and real-device
acceptance. Shared tasks retain authority for cross-client and production
changes.

## 2. Rule classification (Constitution §20 audit)

| Existing rule                                                                                                                                                               | Class     | Application                                                                                                                                              |
| --------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | --------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Native Android deferred in [project status](../../project-status.md#explicitly-deferred)                                                                                    | MODERNIZE | Establishes the Android track with A0 foundation scope and separately authorized product increments.                                                     |
| Shared contracts and material and component semantics in [HarmonyOS guidance](../../../apps/harmony/README.md) and [ADR 0007](../../adr/0007-yoyi-progressive-web-glass.md) | PRESERVE  | Extend the shared semantics and independent rendering rule to Android.                                                                                   |
| Native rendering boundary                                                                                                                                                   | PRESERVE  | Kotlin and Compose deliver the Android client. Flutter, React Native and a WebView shell remain outside its stack.                                       |
| Embedded article authoring                                                                                                                                                  | MODERNIZE | D7 admits the existing Web editor alone, through the separately scoped S2 handoff.                                                                       |
| Constitution §§2, 3, 4, 6, 7 and 12                                                                                                                                         | PRESERVE  | Preserve Web authority, environment fidelity, QA data identity, frozen scope, the Behavior Matrix and independent and Owner review.                      |
| Constitution §19, [ADR 0002](../../adr/0002-public-contracts-and-openapi.md) and [ADR 0003](../../adr/0003-inscription-first-public-archive-boundary.md)                    | PRESERVE  | Preserve the history and current contract boundary, canonical tokens and Backend-resolved delivery. D16 records the bounded Android dependency approval. |
| Paper and [visual foundations](../../design-system/visual-foundations.md)                                                                                                   | PRESERVE  | D8 renders unchanged source tiles into the opaque window background and preserves the texture content rules.                                             |
| Functional Glass scope and fallback in ADR 0007                                                                                                                             | PRESERVE  | Reuse semantic tiers and opaque fallbacks. Android rendering follows D8 and the performance gates.                                                       |
| [Validation profiles](2026-09-16-validation-profiles.md)                                                                                                                    | MODERNIZE | Add an Android full profile and Android feedback profile with separate explicit preparation.                                                             |
| Task workstream form, root instruction cap and positive Claude allowlist                                                                                                    | MODERNIZE | Register Android, allow only the two equivalent Android verification entries, and account for the two added root instruction lines.                      |
| [Publishing execution and retry](../../community/work-publishing-v1.md)                                                                                                     | PRESERVE  | Use user-triggered retry for failed components, with the existing bounded lost-answer recovery.                                                          |
| Web continue-loading control                                                                                                                                                | PRESERVE  | The Web keeps its explicit continue-loading action.                                                                                                      |
| Android list paging                                                                                                                                                         | MODERNIZE | D11 permits near-end loading on Android with the existing page sizes and same-page retry behavior.                                                       |
| [Unified media pipeline](2026-10-04-unified-media-pipeline.md)                                                                                                              | PRESERVE  | Shared media scope and existing delivery exceptions retain their authority. Multipart increment 3b remains in its own task.                              |

## 3. Owner decisions recorded

1. **D1. Stack.** Kotlin and Jetpack Compose in one Gradle project under
   `apps/android/ArtVenn`. Kotlin Multiplatform setup, Rust, NDK, and
   cross-platform or Web rendering shells are outside the stack.
2. **D2. Identity.** Namespace and application ID `com.artvenn.app`, debug
   suffix `.dev`, minSdk 29, current stable compile and target API. Phone first.
   Devices without Google Play services have full access to critical paths.
3. **D3. Backend boundary.** The Backend Public API is the Android interface and
   issues opaque Bearer sessions. Android receives no storage credentials,
   object keys, buckets or provider URLs, and makes no provider or database
   calls. Development uses local loopback through adb reverse. S1 owns
   production ingress.
4. **D4. Future reuse.** Keep reusable non-UI code in Kotlin/JVM modules with no
   Android SDK. Core dependencies publish iOS artifacts. The iOS kickoff owns
   any reuse decision.
5. **D5. Consistency.** Share behavior, contracts, information architecture,
   product copy, tokens and component semantics. Each client owns rendering.
6. **D6. Processing.** Android owns selection, capped Standard preparation, edit
   intents and transfer state. The server owns validation, publication and every
   published rendition.
7. **D7. Articles.** Reading is native. The existing Web editor is the only
   approved WebView flow and needs S2. Record Owner decisions for any exception.
8. **D8. Material and motion.** Functional Glass follows the design system and
   uses API 31+ blur where supported within budget. Provide the opaque fallback
   for lower API levels, low RAM, high-contrast text or a budget miss. Cache
   static backdrop blur, rasterize canonical texture sources into tiles, and
   restrict motion to transform and alpha using token timings and system
   reduced-motion settings.
9. **D9. Performance.** P1–P6 gate later increments. Use the documented fallback
   where a budget cannot be met. Budget revisions require the Owner.
10. **D10. Parity.** The matrix is the completeness record. Public release
    requires every row to be resolved.
11. **D11. Lists.** Load later pages near the end, retaining Web page sizes and
    displayed records. Offer a same-page retry.
12. **D12. Uploads.** Preserve the Web transport and user-driven
    failed-component retries, with the existing bounded lost-answer recovery.
13. **D13. Original.** Standard is the initial Android upload option. Original
    is pending the direct multipart increment and an Android-compatible
    transport.
14. **D14. Live Photo.** Playback only.
15. **D15. Notifications.** Use the existing foreground stream and resume
    refresh. System push is outside scope.
16. **D16. Dependencies.** Inside Android, admit Kotlin and kotlinx libraries,
    AndroidX and Jetpack, a shared HTTP stack and image loader, a sub-sampling
    viewer, a budget-compliant blur library, Media3, one persistence and
    optional dependency injection library, a formatter or analyzer, and test and
    benchmark tooling. Record exact versions, licenses, purpose, sources and
    applicable iOS targets. Telemetry SDKs, Play services, bundled fonts and
    changes to other dependency sets require separate approval.
17. **D17. Validation.** Android full is 600 seconds, feedback is 120 seconds,
    and hosted validation has independent containment. Prepare the distribution
    and dependencies separately. Record measured durations.
18. **D18. Release boundaries.** Production ingress and deployment, store and
    release-signing work, filings, and cloud and provider operations require
    separate authority.
19. **D19. Toolchain.** Inspect available tools before installation and obtain
    Owner approval for missing packages and SDK license acceptance. Follow the
    local version manager and keep Git and shell configuration untouched.
20. **D20. Product copy.** Reuse the Web's zh-Hans copy and settings.
    Android-only system and permission copy requires Owner approval in its
    increment.

## 4. What stays as it was

- The Constitution, all unrelated active amendments, and Web, Admin, Backend,
  Apple and HarmonyOS behavior and authority.
- Current public contracts, data and production runtime boundaries, and the
  existing validation and credential protections.
- The Writer stops at Draft. The Owner approves the amendment wording and open
  decisions. Independent review and required CI govern subsequent delivery.

This amendment records authorization and boundaries. Completion and acceptance
are recorded in the delivery evidence.
