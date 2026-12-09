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

For a distribution build, set the release version with
`-Partvenn.releaseVersionCode=<integer>` and
`-Partvenn.releaseVersionName=<version>` together. Use a version code higher
than the last artifact on the selected channel. These properties change only
release outputs and do not supply a signing key.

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
## A6 编辑和 A7 发布检查

- S2 的专题编辑器在 Development 提供。让 `artvenn.developmentWebOrigin` 指向含 `/article-authoring/embedded` 的本地 Web 服务，为它的端口建立 USB 转发。Backend 仍使用 Android 配置的 Development API 地址。
- 从讨论打开新专题，覆盖中文输入、富文本、选图、预览、保存后返回、重新打开和发布回执。用明确标记的合成内容，并清理产生的测试条目。
- 用普通手机和折叠屏外屏检查全屏竖屏锁定，用平板和折叠屏展开后的内屏检查系统旋转。折叠、展开和旋转后，核对当前页面与导航状态。检查设置子页返回焦点、TalkBack 朗读顺序、较大字体和减弱动效。
- 保留真实阅读旅程的 Baseline Profile。检查未签名 release 包中的编译 Profile、代码和资源压缩以及 APK 大小。`ReleaseVariantContentTest` 校验 Profile 制品和 Development 内容隔离。P1–P6 仍按 `PERFORMANCE.md` 测量。
- 正式网页域名和应用签名确定后，使用 S4 的关联文件检查系统能否验证并打开支持的内容链接。
