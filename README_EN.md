<p align="center">
  <img src="docs/images/icon.png" width="160" alt="NexBox lynx mask icon">
</p>

<h1 align="center">NexBox</h1>

<p align="center">A Next-Generation Android Virtualization Sandbox and Privacy Container</p>

<p align="center">
  <b>English</b> | <a href="README.md">简体中文</a>
</p>

<p align="center">
  <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Android-12%2B-green.svg" alt="Android 12+"></a>
  <a href="build.gradle"><img src="https://img.shields.io/badge/Version-1.0-orange.svg" alt="Version 1.0"></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4285F4.svg" alt="Jetpack Compose M3"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="Apache License 2.0"></a>
</p>

## Overview

**NexBox** is an Android application virtualization sandbox built with Jetpack Compose, with Material 3 / Miuix interface styles and an independent Liquid Glass toggle. Apps run inside a virtual space isolated from the host system, with app cloning, device spoofing, fake location, Xposed module management, and a GMS (Google Play Services) environment.

## Features

1.0 is the consolidated initial baseline. See the [1.0 release notes](docs/releases/1.0.md) for
artifacts and verification boundaries, and the [testing strategy](docs/testing.md) for the
split between NexBox self-tests and the independent **NexProbe** project (both in Chinese).

- **App Cloning**: Clone apps into independent user spaces inside the sandbox, fully isolated from each other, with desktop shortcuts supported.
- **Device Spoofing**: Built-in library of real-device profiles; one-click random generation of Android ID, IMEI, MAC address, Serial and OAID; per-app device identities.
- **Fake Location**: OSMDroid-based map that applies one virtual coordinate to the apps in a selected user profile, with location settings isolated between profiles.
- **Xposed Modules**: Includes legacy Xposed API 93 and modern libxposed API 101–102 Java-hook adapters on LSPlant. Manage profiles, modules and target apps with search, recommended scopes and load reports. Limited to NexBox guests; no resource/system hooks, privileged remote service or hot reload. See the [Xposed notes](docs/xposed.md) for API 102 device-validation status and limitations.
- **GMS Services**: One-click setup and reset of the Google Play Services environment.
- **App Freezing**: Background apps are frozen automatically when leaving the container; running apps can be paused from a floating window.
- **Virtual Gallery**: Quick import of external media via sharing, with isolated and independently shared media storage inside the sandbox.
- **APK Import**: Import and install APKs directly into the sandbox, without going through the host system.
- **Appearance**: Material 3 / Miuix styles, system / light / dark color modes, and a separate Liquid Glass effect available with either style.

## Appearance

Choose the interface style, color mode, and Liquid Glass in the **Appearance section of Settings**. A fresh installation defaults to **Material 3, follow system, and glass off**. The three choices are saved independently, and existing dark-mode preferences are migrated.

Liquid Glass is a material capability and applies **only to the bottom bar**: when off, the bar sits flush and opaque; when on, it floats as a capsule and refracts the content behind it. Android 12 / 12L (API 31–32) uses compatible blur and highlights; Android 13 (API 33) and later adds refraction. Maps, video, and cross-window content are not sampled and use clear ordinary surfaces instead.

See the [appearance integration notes](docs/appearance.md) and the [documentation index](docs/README.md). Licenses for the added interface libraries are available offline under **Settings → About → Open-source licenses**; pinned sources are recorded in [licenses/SOURCES.txt](app/src/main/assets/licenses/SOURCES.txt). Appearance preferences do not control XP. The current build includes the Xposed runtime; see the [Xposed notes](docs/xposed.md) for its supported scope and outstanding on-device validation.

## Project Structure

```
NexBox/
├── app/                  # Host UI/business logic, unit and host instrumentation tests
├── Bcore/                # Virtualization core, service proxies and native hooks
├── xposed-runtime/       # Production Xposed runtime, not a test app
├── nexbox-gallery-stub/  # Production guest gallery, required by the host build
├── black-reflection/     # Hidden API reflection library
├── compiler/             # Compile-time reflection proxy processor
├── branding/             # Shared brand source and production icons
├── docs/                 # Current contracts, testing strategy and release notes
└── scripts/              # Maintenance tools such as device catalogue import
```

## Build and Run

| Component | Requirement |
| --- | --- |
| JDK | 21 |
| Android SDK | Platform 37 (required by libxposed API 102; targetSdk remains 35) |
| Android NDK | Bcore: 27.0.12077973; Xposed: 29.0.14206865 |
| CMake | 3.31.6 (with Ninja in the same bin directory) |
| Android Studio | Latest stable version supporting AGP 8.13.2 |
| Runtime | Android 12 (API 31) and above, `arm64-v8a` / `armeabi-v7a` |

```bash
git clone https://github.com/GeneralPeople1970/NexBox.git
cd NexBox

./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

- On Windows, use `gradlew.bat`; for command-line builds, make sure `sdk.dir` is configured in `local.properties`.
- The first build compiles Bcore's native code via the Android NDK and takes a while (install the NDK via SDK Manager).
- APKs are written to `build/debug` and `build/release` (split by ABI, universal package included). Release signing reads `NEXBOX_KEYSTORE_PATH`, `NEXBOX_KEYSTORE_PASSWORD`, `NEXBOX_KEY_ALIAS`, and `NEXBOX_KEY_PASSWORD` from `local.properties`. If no valid keystore is configured, the build warns and falls back to debug signing for local testing only. Never commit keys or `local.properties`.
- The displayed version is `1.0`; internal `versionCode` is `102`, above the previous test build's `101`. In-place upgrades also require the same signing certificate; resetting the displayed version does not require deleting clone data.
- Only [official reference links](docs/reference/README.md) are retained; documentation mirrors, screenshots, recordings and scraping tools are not build dependencies and are no longer maintained here.
- Guest application acceptance belongs to the independent **NexProbe** project. NexBox does not build or embed its test APKs. JVM, host UI and standalone native-hook self-tests remain here; generated test artifacts belong under the ignored `build/` directory.

## Contributing

Issues and pull requests are welcome. Before submitting, please make sure `./gradlew assembleDebug` builds successfully and that your code follows the existing style.

## Disclaimer

This project is intended for learning, research, and lawful personal use only (e.g., privacy protection, app cloning, automated testing). Do not use it for any purpose that violates local laws or infringes on the rights of others. You are solely responsible for any consequences arising from the use of this project.

## License

This project is licensed under the [Apache License 2.0](LICENSE).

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
