<p align="center">
  <img src="branding/icon-512.png" width="128" alt="NexBox lynx mask icon">
</p>

<h1 align="center">NexBox</h1>

<p align="center">Android application virtualization sandbox · <a href="README.md">简体中文</a></p>

App cloning, isolated profiles, APK import, device/SIM configuration, virtual location and gallery,
GMS management, and Xposed Java hooks. Jetpack Compose UI with Material 3 / Miuix and optional bottom-bar glass.

[Download 1.0](https://github.com/GeneralPeople1970/NexBox/releases/tag/v1.0) ·
Android 12+ · ARM 64/32-bit · Source version 1.1, version code 103.

## Modules

| Module | Purpose |
| --- | --- |
| `app` | Host UI and application logic |
| `Bcore` | Virtualization core and system service proxies |
| `xposed-runtime` | Production Xposed runtime |
| `nexbox-reflection` / `compiler` | Hidden API reflection and compile-time proxy generation |

NexProbe is a separate acceptance-test project, not a build dependency or an embedded APK.
Xposed supports legacy API 93 / modern API 101–102 for guest apps only, without resource/system hooks or hot reload.
Device/SIM simulation is not full hardware virtualization; compatibility with every third-party app is not guaranteed.

Create clone places local import and refresh in its overflow menu and supports pull-to-refresh.
Xposed Modules lists cloned modules with per-user-group app scopes; module apps are never hooked by modules.
Modern modules obtain activation state through the libxposed service. Custom legacy activation checks are not guaranteed to work.

All user groups share one NexBox-private gallery, isolated from the real device gallery.
The add button opens the system Photo Picker and copies selected media into that library.
Pull-to-refresh, long-press selection, batch sharing and deletion are supported. Legacy galleries are copied without removing
their original files; deleting a user group keeps the shared gallery.
The host provides the gallery directly; no standalone gallery APK is built, embedded or automatically installed.
Previously installed galleries and existing media are not automatically removed.

Randomize all generates a complete model tuple, device identifiers and SIM parameters; eSIM support remains an independent switch.
The More random parameters page exposes all fields. Randomize and restore-default actions only edit a draft;
save and restart cloned apps to apply it. Leaving either editor checks for unsaved changes.
The About page's open-source-license entry is temporarily inactive; bundled license assets are retained.

## Build

Use JDK 21, Android SDK 37, NDK 27.0.12077973 and 29.0.14206865, and CMake 3.31.6.
Configure `sdk.dir` in your local `local.properties`, then run:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

Use `bash ./gradlew` on Linux/macOS. APKs are written to `build/debug` and `build/release`, with ABI-specific and universal packages by default;
pass `-PnexboxAbis=arm64-v8a` or `-PnexboxAbis=armeabi-v7a` to compile a single ABI only.
Filenames follow `NexBox-<version>-<architecture>-<debug-or-release>.apk`, for example `NexBox-1.1-arm64-v8a-debug.apk`;
architectures are `arm64-v8a`, `armeabi-v7a` and `universal`.
Release signing reads environment variables first, then `local.properties`; without valid signing settings, local builds warn and use a debug signature for testing only.
Different signatures cannot be updated in place; do not uninstall an existing app containing important profile data merely to switch builds.

### Debug verification and diagnosis

With Python 3.11+, JDK 21 and the Android toolchains above, run:

```powershell
python scripts/verify_debug.py --abi arm64-v8a
```

Use `--java-home "path to JDK 21"` if Java is not configured, or `--abi all` for both ARM ABIs.
When multiple sessions are active, add `--isolated` to build a retained, ignored `.tmp_debug_*` source snapshot;
its path and digest enter the report, and signing keys/local signing properties are not copied.
Each run checks toolchains, reruns JVM tests in all three modules, compiles the host and both instrumentation APKs,
and matches native line symbols to APK ELF build IDs. Independent `build/debug-verification/<runId>/summary.md`
and `report.json` files preserve failed phases, test class/method, command output, stacks and single-case rerun commands.
Old XML, empty test selections and timeouts are never counted as success. APK snapshots include SHA-256 hashes;
`native-symbols.zip` contains matching Bcore/Xposed/LSPlant symbols for NDK `llvm-addr2line -C -f -e <ABI/library.so> <pc-offset>`.
Source symbols for prebuilt Dobby, libc++ and system libraries are not promised. Debug Bcore retains symbols and frame pointers;
Release settings are unchanged.

No device is contacted by default. After checking signatures and manually installing that run's saved APKs on a dedicated test device:

```powershell
python scripts/verify_debug.py --reuse-build build/debug-verification/<runId>/report.json --device <serial> --device-suite both
```

`contracts` (default) runs read-only package, Parcelable and service-recovery contracts; `native` runs isolated ARM ART Hook tests.
APK hash mismatches, unauthorized devices, unsupported ABIs, runner crashes, empty selections and timeouts fail explicitly;
skipped cases are counted separately. The tool never installs/uninstalls apps, clears data, changes logging settings, or runs the logging UI tests.
Device evidence stays local and is never automatically uploaded. Real guest lifecycle and compatibility checks still belong to NexProbe.
Run tooling regressions with `python -m unittest discover -s scripts/tests -v`.

### GitHub Actions

[Build and publish APKs](.github/workflows/publish-builds.yml) is manual-only; commits and pushes never trigger a build automatically.
In GitHub, open **Actions → Build and publish APKs → Run workflow**, select `main`, and build or publish to GitHub Releases as needed.

Each run builds only three Release APKs on one runner and attaches them to the same **Pre-release**; Debug APKs are no longer built or published:

- Release: `arm64-v8a`, `armeabi-v7a` and `universal`, with optimization and obfuscation enabled.
- Names follow `NexBox-<version>-<architecture>-release.apk`, such as `NexBox-1.1-universal-release.apk`.

All packages are currently for testing. The workflow passes `-PnexboxTestSigning=true`, so all three Release APKs share the runner's temporary Debug key.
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

Each release includes three Release APKs, `SHA256SUMS`, build provenance and the Release obfuscation mapping.
Actions Artifacts are retained for 7 days; **Release attachments do not expire with that retention period**.
Android 12+ is not necessarily 64-bit-only. A v7a APK requires 32-bit support; native guest apps cannot run across bitness.

## Diagnostics

Open Settings → About → Logs & debugging. Local recording and ADB output are independent and off by default;
enable the desired destination before reproducing an issue. Host actions, Bcore, native code and the Xposed runtime
share the controlled pipeline. Guest applications' own and system Logcat output are not collected.
Records carry process/thread/session identity; key operations add operation IDs, profile IDs/generations, results and timing.
The screen supports severity and keyword filtering.

- Export all shares the current in-memory session. The diagnostic bundle adds rolling history, recorded crashes,
  version/device environment and OS-maintained process exit reasons.
- History is limited to 4 × 1 MiB and 10 crash files. Clear includes legacy local logs, not OS records or copies already shared elsewhere.
- Identifiers, credentials, URI parameters, personal paths and coordinates are redacted. Repeated DEBUG/VERBOSE events are rate-limited;
  drops/recovery are reported. Review diagnostics before sharing them.
- Use `adb logcat -s NexBox` for ADB capture. There is no automatic upload; diagnostics are excluded from Android backup/device transfer.

### Debug ADB/CLI control plane

Debug APKs include `scripts/nexbox-debug.ps1` for screen-free user/app, clone lifecycle, GMS, device/SIM/eSIM, location, and Xposed debugging. A single connected device is selected automatically; pass `-Serial` when more than one is connected. Commands return one-line JSON.

```powershell
.\scripts\nexbox-debug.ps1 users list
.\scripts\nexbox-debug.ps1 apps host-list
.\scripts\nexbox-debug.ps1 device randomize -UserId 1 -Part all
.\scripts\nexbox-debug.ps1 logs enable
.\scripts\nexbox-debug.ps1 logs list -MinLevel warn -Query "GMS" -Limit 200
.\scripts\nexbox-debug.ps1 logs export -OutputPath .\nexbox-logs.txt
.\scripts\nexbox-debug.ps1 logs logcat -MinLevel error -Limit 500
.\scripts\nexbox-debug.ps1 logs clear-logcat -ConfirmLogcatClear
```

`logs enable` / `logs disable` (or `logs set -CliEnabled $true`) bind local recording and `adb logcat -s NexBox` output together;
use `logs set -RecordingEnabled` or `-AdbEnabled` for independent control. `logs clear` removes
the in-memory session, rolling files, backups and legacy diagnostic files. `logs list` supports
severity, tag, keyword, time-range, count and ordering filters, while `logs export -Diagnostics $true`
creates a historical diagnostic bundle; `logs logcat` reads the device's `NexBox` Logcat history with
severity and keyword filtering. The CLI remains callable with logging disabled or while core
services are unavailable; `logs clear-logcat -ConfirmLogcatClear` separately clears the system Logcat buffer without
clearing the app's in-memory or rolling logs. Release builds do not package the provider.

The CLI also covers bulk empty-group pruning, clone preflight checks, host/clone list filtering and sorting,
app picker preferences, SIM shortcuts, Xposed module summaries/configuration launch, shared-gallery list/import/preview/delete/share,
and `logs history` for searching rolling and crash history.

User deletion, uninstall, data clearing, and GMS reset require the `-CreateTime` returned by the user list. Command activity remains available in the log screen and `adb logcat -s NexBox`.

Build with `-PnexboxLogTest=true` for the separate `com.nexbox.app.logtest` host without replacing a release-signed installation.
`DiagnosticRelayTest` exercises cross-process/native/crash/export paths there; `LogScreenUiTest` uses isolated state.
Neither installs a test guest; guest behavior remains the responsibility of the separate probe application.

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

- [Black00Z](https://github.com/Black00Z) - Original container foundation
- [ALEX5402](https://github.com/ALEX5402) - Container lineage contributions
- [asLody](https://github.com/asLody) - VirtualApp virtualization architecture
- [didi](https://github.com/didi) - VirtualAPK
- [jmpews](https://github.com/jmpews) - Dobby native hooking
- [hexhacking](https://github.com/hexhacking) - xDL
- [CodingGay](https://github.com/CodingGay) - NexReflection
- [tiann](https://github.com/tiann) - FreeReflection
- [compose-miuix-ui / Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.8.6) - Miuix 0.8.6 interface components (Apache-2.0)
- [Kyant / AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6) - Backdrop 1.0.6 glass background effects (Apache-2.0)
