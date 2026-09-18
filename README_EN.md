<p align="center">
  <img src="docs/images/icon.png" width="160" alt="NexBox">
</p>

<h1 align="center">NexBox</h1>

<p align="center">A Next-Generation Android Virtualization Sandbox and Privacy Container</p>

<p align="center">
  <b>English</b> | <a href="README.md">简体中文</a>
</p>

<p align="center">
  <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Android-5.0%2B-green.svg" alt="Android 5.0+"></a>
  <a href="build.gradle"><img src="https://img.shields.io/badge/Version-1.1-orange.svg" alt="Version 1.1"></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4285F4.svg" alt="Jetpack Compose M3"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="Apache License 2.0"></a>
</p>

## Overview

**NexBox** is an Android application virtualization sandbox built with Jetpack Compose + Material 3. Apps run inside a virtual space isolated from the host system, with app cloning, device spoofing, fake location, an Xposed runtime, and a GMS (Google Play Services) environment.

## Features

- **App Cloning**: Clone apps into independent user spaces inside the sandbox, fully isolated from each other, with desktop shortcuts supported.
- **Device Spoofing**: Built-in library of real-device profiles; one-click random generation of Android ID, IMEI, MAC address, Serial and OAID; per-app device identities.
- **Fake Location**: OSMDroid-based map, with independent virtual locations for the whole sandbox or individual apps.
- **Xposed Modules**: A complete built-in Xposed runtime with a module manager.
- **GMS Services**: One-click setup and reset of the Google Play Services environment.
- **App Freezing**: Background apps are frozen automatically when leaving the container; running apps can be paused from a floating window.
- **Virtual Gallery**: Quick import of external media via sharing, with isolated and independently shared media storage inside the sandbox.
- **APK Import**: Import and install APKs directly into the sandbox, without going through the host system.

## Project Structure

```
NexBox/
├── app/                  # Main app: Compose UI, navigation and business logic
├── Bcore/                # Virtualization core: AMS/PMS proxies, process management and hook engine (with C/C++ native layer)
├── black-reflection/     # Hidden API reflection enhancement library
├── compiler/             # Compile-time annotation processor (generates proxy code for black-reflection)
└── nexbox-gallery-stub/  # Virtual gallery guest stub (installed into the sandbox as an APK)
```

## Build and Run

| Component | Requirement |
| --- | --- |
| JDK | 21 |
| Android SDK | Platform 35 |
| Android NDK | Required (compiles Bcore's native code) |
| Android Studio | Latest stable version supporting AGP 8.13.2 |
| Runtime | Android 5.0 (API 21) and above, `arm64-v8a` / `armeabi-v7a` |

```bash
git clone https://github.com/GeneralPeople1970/NexBox.git
cd NexBox

./gradlew assembleDebug
./gradlew assembleRelease
```

- On Windows, use `gradlew.bat`; for command-line builds, make sure `sdk.dir` is configured in `local.properties`.
- The first build compiles Bcore's native code via the Android NDK and takes a while (install the NDK via SDK Manager).
- APKs are written to `build/debug` and `build/release` (split by ABI, universal package included); Release builds currently reuse the debug signing config and are for local testing only.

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
