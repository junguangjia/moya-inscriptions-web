# Owner Amendment — Android native client

- Status: Signed by the Owner on 2026-12-01 (「批准」, approving the amendment
  wording in r4). The r5 additions (D25, D26) were approved by the Owner's r5
  instruction on 2026-12-02.
- Effective date: 2026-12-01
- Authority: Owner instruction: Android native client, 2026-12-01, and Owner
  instruction: Android native client, r2 (2026-12-01), and Owner instruction:
  Android native client, r4 (2026-12-01), and Owner instruction: Android native
  client, r5 (2026-12-02)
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
| Constitution §§1, 9 and 17                                                                                                                                                  | PRESERVE  | D21 is the Owner’s advance ruling under §17 item 10 for this program. D22 covers decisions outside all STOP conditions and retains the frozen scope.     |
| Constitution §19 supporting-file rule                                                                                                                                       | PRESERVE  | A parity row is a necessary supporting file for any task that changes the published operation set.                                                       |
| Constitution §19 runtime URL boundary                                                                                                                                       | PRESERVE  | D25 maps a same-origin relay path to the published operation behind it. Object keys, bucket names and provider URLs stay out of the client.              |
| Embedded Web flows under D7                                                                                                                                                 | PRESERVE  | D26 opens policy and rule documents in the user's browser. The editor remains the only approved WebView flow.                                            |

## 3. Owner decisions recorded

1. **D1. Stack.** Kotlin and Jetpack Compose in one Gradle project under
   `apps/android/ArtVenn`. Kotlin Multiplatform setup, Rust, NDK, and
   cross-platform or Web rendering shells are outside the stack.
2. **D2. Identity.** Namespace and application ID `com.artvenn.app`, debug
   suffix `.dev`, minSdk 29, current stable compile and target API. Phone first.
   Devices without Google Play services have full access to critical paths.
3. **D3. Backend boundary.** The published Backend Public API is the Android
   interface and issues opaque Bearer sessions. Android fetches opaque
   Backend-resolved runtime URLs on the hosts they name. It may use them to
   identify cached content under section 6. Future multipart uploads use only
   Backend-issued presigned part URLs. Provider SDKs, credentials, object keys,
   bucket names, and client-side URL construction, rewriting or signing are
   outside scope. Development uses local loopback through adb reverse. S1 owns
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
    requires every row to be resolved. A task that adds or removes a Public API
    operation, or moves a documentation heading that a parity row cites, updates
    the matching row in the same PR. This companion edit is in scope for every
    task and needs no separate authorization. A new row is added as the checker
    prints it. An Android task assigns its increment later.
11. **D11. Lists.** Load later pages near the end, retaining Web page sizes and
    displayed records. Offer a same-page retry.
12. **D12. Uploads.** Preserve the Web transport and user-driven
    failed-component retries, with the existing bounded lost-answer recovery.
13. **D13. Original.** Standard is the initial Android upload option. Original
    is pending the direct multipart increment.
14. **D14. Live Photo.** The initial Android increment was playback only. The
    Owner's full Web feature scope for first public release includes importing
    Google Motion Photo containers and matched Apple Live Photo stills and
    clips. Android uses the existing Web registration, quality profiles and
    server-side validation. Signed-device publication and playback remain
    release acceptance.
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
19. **D19. Toolchain.** The Owner authorizes Android SDK components, Gradle
    distributions, a JDK through the workstation version manager, and one
    emulator system image in user-level locations, with required SDK licenses.
    Report installed packages, locations and sizes. Disable tool statistics and
    analytics locally and in CI. System-wide installation and global Git or
    shell changes require separate authority.
20. **D20. Product copy.** Reuse the Web's zh-Hans copy and settings.
    Android-only system and permission text uses zh-Hans in the Web's tone. List
    it in the PR for Owner review at acceptance.
21. **D21. Web reference.** Use the merged Web implementation at increment
    freeze, followed by task records and older documents. Correct descriptions
    that differ from the current code. Android adds no setting, feature or
    surface that the Web lacks. Keep D7, D8, D11, D13, D24, D25, D26 and the
    native mapping rules. This supplies the Owner ruling for Constitution
    section 17 item 10.
22. **D22. Decide and record.** Within the frozen scope and outside STOP
    conditions, follow Web behavior, then the Android convention that best
    serves the budgets, then the easiest reversible choice. Record the choice,
    rationale and reversal. The Constitution, active amendments and the Behavior
    Matrix retain authority.
23. **D23. Questions.** Continue independent work and group outstanding
    questions at the Draft delivery stop. Record discrepancies affecting later
    increments. When an applicable STOP condition arises, report all outstanding
    questions together.

24. **D24. Installed-client compatibility.** Read responses tolerantly. Ignore
    extra properties and treat explicit null for optional properties as absent.
    Map unfamiliar presentation enum values to an explicit unknown case, or omit
    a list item whose kind is unfamiliar. Record the rule beside each type.
    Backend domain limits still govern writes. On reads, keep HTTP(S) URL safety
    and payload-free decode failures. Apply the Web invalid-response
    presentation when a required field is missing or has the wrong type. Check
    that the published outputs still satisfy all DTO fields, required
    properties, mapped response statuses and the error envelope. Check that the
    API still accepts all inputs the client sends and requires no input it
    omits. Report additive response fields and enum values outside the DTOs.
    Report version and hash drift as evidence. The version and hash pin records
    the last reconciliation. From A1, contract changes select hosted Android CI.
    A task reporting a break to installed clients leaves the compatibility
    failure intact for an Owner decision.

25. **D25. Same-origin media paths.** Where the published API returns a media
    source that begins with `/api/community/`, Android requests the same path
    under `/v1/community/` on the configured Backend origin. That is the
    published operation the Web relays. Every other source is fetched exactly as
    returned. No other rewrite is permitted, and D3 is otherwise unchanged.
26. **D26. Policy and rule documents.** The Web's policy and rule pages remain
    Web documents. Android opens them in the user's browser on the configured
    Web origin. Showing them inside the app needs a separate Owner decision.

## 4. What stays as it was

- The Constitution, all unrelated active amendments, and Web, Admin, Backend,
  Apple and HarmonyOS behavior and authority.
- Current public contracts, data and production runtime boundaries, and the
  existing validation and credential protections.
- The Writer stops at Draft. The Owner approves the amendment wording and open
  decisions. Independent review and required CI govern subsequent delivery.

This amendment records authorization and boundaries. Completion and acceptance
are recorded in the delivery evidence.
