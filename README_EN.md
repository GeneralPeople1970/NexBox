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

Use `./gradlew` on Linux/macOS. APKs are written to `build/debug` and `build/release`, with ABI-specific and universal packages.
Release signing reads `local.properties`; without a valid keystore, the build warns and uses a debug signature for testing only.
Different signatures cannot be updated in place; do not uninstall an existing app containing important profile data merely to switch builds.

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
