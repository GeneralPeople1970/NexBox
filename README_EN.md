<p align="center">
  <img src="branding/icon-512.png" width="128" alt="NexBox lynx mask icon">
</p>

<h1 align="center">NexBox</h1>

<p align="center">Android application virtualization sandbox · <a href="README.md">简体中文</a></p>

App cloning, isolated profiles, APK import, device/SIM configuration, virtual location and gallery,
GMS management, and Xposed Java hooks. Jetpack Compose UI with Material 3 / Miuix and optional bottom-bar glass.

[Download 1.0](https://github.com/GeneralPeople1970/NexBox/releases/tag/v1.0) ·
Android 12+ · ARM 64/32-bit · Version 1.0, version code 102.

## Modules

| Module | Purpose |
| --- | --- |
| `app` | Host UI and application logic |
| `Bcore` | Virtualization core and system service proxies |
| `xposed-runtime` | Production Xposed runtime |
| `nexbox-gallery-stub` | Production guest gallery: browse, preview, share and delete media; not a test app |
| `black-reflection` / `compiler` | Hidden API reflection and compile-time proxy generation |

NexProbe is a separate acceptance-test project, not a build dependency or an embedded APK.
Xposed supports legacy API 93 / modern API 101–102 for guest apps only, without resource/system hooks or hot reload.
Device/SIM simulation is not full hardware virtualization; compatibility with every third-party app is not guaranteed.

## Build

Use JDK 21, Android SDK 37, NDK 27.0.12077973 and 29.0.14206865, and CMake 3.31.6.
Configure `sdk.dir` in your local `local.properties`, then run:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

Use `bash ./gradlew` on Linux/macOS. APKs are written to `build/debug` and `build/release`, with ABI-specific and universal packages by default;
pass `-PnexboxAbis=arm64-v8a` or `-PnexboxAbis=armeabi-v7a` to compile a single ABI only.
Filenames follow `NexBox-<version>-<architecture>-<debug-or-release>.apk`, for example `NexBox-1.0-arm64-v8a-debug.apk`;
architectures are `arm64-v8a`, `armeabi-v7a` and `universal`.
Release signing reads environment variables first, then `local.properties`; without valid signing settings, local builds warn and use a debug signature for testing only.
Different signatures cannot be updated in place; do not uninstall an existing app containing important profile data merely to switch builds.

### GitHub Actions

[Build and publish APKs](.github/workflows/publish-builds.yml) builds and publishes to GitHub Releases on every push to `main`,
including documentation-only pushes. A local Git commit does not trigger GitHub until it is pushed.

Each run builds six APKs on one runner and attaches them to the same **Pre-release**:

- Debug: `arm64-v8a`, `armeabi-v7a` and `universal`.
- Release: `arm64-v8a`, `armeabi-v7a` and `universal`, with optimization and obfuscation enabled.
- Names follow `NexBox-<version>-<architecture>-<debug-or-release>.apk`, such as `NexBox-1.0-universal-release.apk`.

All packages are currently for testing. The workflow passes `-PnexboxTestSigning=true`, so all six APKs share the runner's temporary Debug key.
Production signing settings from environment variables or local files are ignored; no signing Secrets are needed.
Keys can differ between runs, so in-place updates are not guaranteed, and these APKs cannot update production-signed installations.
Generate and safeguard the production key separately when preparing a production release, then update signing and publication policy.
Never commit keys, passwords or `local.properties`; safeguard important profile data before changing signatures.

Tests are off by default. Select `run_tests` on a manual run to execute release-tooling tests and JVM tests in all three modules; no devices are contacted.
Clear `publish_test_release` to build and upload only an Actions Artifact. Manual runs are also restricted to `main`.
Local builds can explicitly use test signing with `-PnexboxTestSigning=true`; it cannot be combined with the production requirement `-PnexboxRequireReleaseSigning=true`.

Before publication, the workflow validates common signing certificates, ABIs, versions, integrity and the obfuscation mapping.
Every attachment is uploaded to a draft before publication. Unique `v<version>-test.<run-id>.<attempt>` tags preserve `v1.0`,
older test releases and the production Latest marker; `versionName` / `versionCode` are not bumped automatically.
Notes come from commits since the nearest reachable published release, with up to 100 recent entries and a full comparison link; no separate changelog document is required.

Each release includes six APKs, `SHA256SUMS`, build provenance and the Release obfuscation mapping.
Actions Artifacts are retained for 7 days; **Release attachments do not expire with that retention period**.
Android 12+ is not necessarily 64-bit-only. A v7a APK requires 32-bit support; native guest apps cannot run across bitness.

## Repository scope

Version source code, self-tests, required resources/dependencies, build and maintenance tools, license notices and this README.
Development guidance in `docs/`, personal instructions, notes, plans, reports and build caches remain local and are not versioned.
`branding/` contains project brand resources. Bundled notices are listed under
[UI library licenses](app/src/main/assets/licenses/SOURCES.txt) and
[runtime licenses](xposed-runtime/src/main/assets/xposed-licenses/SOURCES.txt).

## License and use

See [LICENSE](LICENSE); third-party components retain their own licenses.
For learning, research and lawful personal use only. Do not infringe others' rights.

## Credits

- [Black00Z](https://github.com/Black00Z) - Original BlackBox base
- [ALEX5402](https://github.com/ALEX5402) - NewBlackbox lineage
- [asLody](https://github.com/asLody) - VirtualApp virtualization architecture
- [didi](https://github.com/didi) - VirtualAPK
- [jmpews](https://github.com/jmpews) - Dobby native hooking
- [hexhacking](https://github.com/hexhacking) - xDL
- [CodingGay](https://github.com/CodingGay) - BlackReflection
- [tiann](https://github.com/tiann) - FreeReflection
- [compose-miuix-ui / Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.8.6) - Miuix 0.8.6 interface components (Apache-2.0)
- [Kyant / AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6) - Backdrop 1.0.6 glass background effects (Apache-2.0)
