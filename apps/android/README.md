# ArtVenn Android

`ArtVenn/` is the native Android Gradle project. A0 builds one local
diagnostic activity to verify the Android foundation. The
[Android client plan](../../docs/development/android-native-client-v1.md)
defines the delivery scope and platform boundaries.

## Build

Use JDK 21 with Android SDK Platform 37.2, Build Tools 37.0.0 and
Platform Tools. Supply `JAVA_HOME` and `ANDROID_HOME` in the invocation
environment. On a workstation using mise, use the installed JDK through
`mise exec java@temurin-21 -- <command>`. Use a task-owned Gradle user home.

From the repository root:

```sh
node scripts/verify-android.mjs --prepare --output <private-preparation-output>
node scripts/verify-android.mjs --profile full --output <private-validation-output>
```

For an assemble-only compile, run
`apps/android/ArtVenn/gradlew --project-dir apps/android/ArtVenn :app:assembleDebug`.
The release variant is unsigned.

## Runtime configuration

The Backend and Web origins come from the untracked
`apps/android/ArtVenn/local.properties`, with separate keys for each variant
family:

- `artvenn.developmentBackendOrigin` and `artvenn.developmentWebOrigin` set the
  debug and benchmark variants. They default to `http://127.0.0.1:3001` and
  `http://127.0.0.1:3000` and accept HTTP or HTTPS origins.
- `artvenn.releaseBackendOrigin` and `artvenn.releaseWebOrigin` set the release
  variant. They have no committed default and accept HTTPS origins only.

The former shared keys `artvenn.backendOrigin` and `artvenn.webOrigin` are
refused at configuration. Cleartext traffic is allowed to loopback only, and
only in the debug and benchmark variants: their network security configs permit
cleartext to `127.0.0.1` and `localhost` and nothing else. A Development origin
such as `http://<LAN address>:3001` therefore configures (with a build warning)
but every request to it is refused at runtime. Use HTTPS for any other host, or
keep the loopback origin and map the port with `adb reverse` (below).

## Development connection

For an Owner-provided device or a task-owned emulator, see the approved
[Development runtime](../../docs/development.md). Once API consumers land,
`adb reverse tcp:3001 tcp:3001` maps device loopback to the Backend. Resolved
Development media that use the Admin origin also need
`adb reverse tcp:3002 tcp:3002`. Select the assigned device explicitly when
multiple devices are available. Each client uses the shared Public API and
owns its native rendering and platform validation.
