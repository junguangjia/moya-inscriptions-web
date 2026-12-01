# Android task instructions

Apply the root repository authority and the
[shared task workflow](../../docs/development/task-workflow.md).

- Keep native source, Gradle modules, resources, tests and native guidance inside
  `apps/android/**`. The Gradle root is `apps/android/ArtVenn`. Keep one task
  worktree and one writer through handoff.
- Preserve existing staged and unstaged work. Keep one Git repository. Changes
  to identity, signing, dependencies or the Backend need explicit task scope.
- Prepare the approved SDK and JDK, then use `node scripts/verify-android.mjs
  --prepare --output <private-output>` from the repository root. Validate with
  `node scripts/verify-android.mjs --profile full --output <private-output>`.
  Report absent tools, unexecuted checks and elapsed preparation separately.
- Keep task outputs, Gradle home and writable test data private. Start only the
  task's own emulator or an Owner-provided device. Preserve other tasks'
  emulators, devices, processes and data.
- Keep credentials, signing material and device identifiers out of commits,
  logs and artifacts. The Android API boundary is the Backend Public API.
- Record the consumed OpenAPI version and contract tests before adding an API
  consumer. Production ingress, provider access and backend configuration have
  separate authority.
- Owner visual and real-device acceptance applies to user-visible increments.
  Report device checks independently from JVM and build checks.
