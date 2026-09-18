![NexBox](docs/images/icon.png)

# NexBox

A Next-Generation Android Virtualization Sandbox and Privacy Container

**English** | [简体中文](README.md)

[![Android 5.0+](https://img.shields.io/badge/Android-5.0%2B-green.svg)](gradle/libs.versions.toml)
[![Version](https://img.shields.io/badge/Version-1.1-orange.svg)](build.gradle)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4285F4.svg)](https://developer.android.com/jetpack/compose)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)

---

## Table of Contents

- [Overview](#overview)
- [Features](#features)
- [Project Structure](#project-structure)
- [Tech Stack](#tech-stack)
- [Build and Run](#build-and-run)
- [FAQ](#faq)
- [Contributing](#contributing)
- [Disclaimer](#disclaimer)
- [License](#license)
- [Credits](#credits)

## Overview

**NexBox** is a high-performance Android application virtualization sandbox built with modern **Jetpack Compose + Material 3**. It runs apps inside a virtual space isolated from the host system, and provides app cloning, independent device profile spoofing, fake location, Xposed framework support, and a GMS (Google Play Services) environment.

## Features

- **Modern Material 3 UI with Adaptive Layouts**: Built with Jetpack Compose + Material 3 Adaptive Navigation Suite, scaling across phones, tablets, and foldables.
- **App Cloning with Isolated User Spaces**: Clone apps into independent user spaces inside the sandbox, with fully isolated data between clones; desktop shortcuts are supported for cloned apps.
- **Per-App Device Spoofing**:
  - Brand device library: built-in profiles for real devices from Xiaomi, Redmi, Samsung, Huawei, Honor, OPPO, vivo, OnePlus, Red Magic, Pixel, and more.
  - Randomized identities: one-click generation of a valid 16-digit hex Android ID, a 15-digit Luhn-checked IMEI, MAC address, Serial, and OAID.
  - Per-app profiles: long-press an app card to randomize its device identity or assign device parameters individually, giving every clone a completely independent device fingerprint.
- **Fake Location**: Powered by OSMDroid, with independent virtual locations for the whole sandbox or specific apps.
- **Xposed Modules and GMS**: A complete built-in Xposed runtime with a module manager, plus one-click setup and reset of Google Play Services.
- **App Freezing and Quick Pause**: Automatically freezes background apps when leaving the container; running apps can be paused instantly from a floating window.
- **NexBox Virtual Gallery**: Quick import of external media via sharing, with isolated and independently shared media storage inside the sandbox.
- **APK Import and Install**: Import APKs directly into the sandbox without going through the host system.

## Project Structure

```
NexBox/
├── app/                       # Main app: Compose M3 UI, ViewModels, navigation, and business logic
├── Bcore/                     # Virtualization core: AMS/PMS proxies, process management, hook engine (with C/C++ native layer)
├── black-reflection/          # Hidden API reflection enhancement library
├── compiler/                  # Compile-time annotation processor (generates proxy code for black-reflection)
├── nexbox-gallery-stub/       # NexBox Virtual Gallery guest stub (installed into the sandbox as an APK)
├── gradle/libs.versions.toml  # Dependency version catalog
├── build.gradle               # Root build script: compileSdk, version numbers, etc.
└── settings.gradle            # Module declarations and repositories
```

Package layout inside the `app` module:

```
app/src/main/java/com/onebitmonochrome/nexbox/
├── app/       # Application entry point and global initialization
├── ui/        # Compose theme and navigation
├── view/      # Feature screens: apps / spoof / fake / gms / list / gallery / setting / install, etc.
├── biz/       # Business logic and caching
├── data/      # Data layer (DataStore, etc.)
├── bean/      # Data models
├── util/      # Utilities
└── widget/    # Custom views and floating window
```

## Tech Stack

| Category | Technologies |
| --- | --- |
| UI | Jetpack Compose, Material 3, Material 3 Adaptive Navigation Suite, Navigation Compose, ViewBinding (legacy screens) |
| Architecture | ViewModel, StateFlow, Coroutines, DataStore, WorkManager |
| Images and Maps | Coil Compose, OSMDroid |
| Virtualization Core | Bcore (Java + C/C++: Dobby, xDL, JNI Hook) |
| Reflection | black-reflection + compiler annotation processor |
| Build Toolchain | Gradle 8.14.5, Android Gradle Plugin 8.13.2, Kotlin 1.9.23, JDK 21 |

## Build and Run

### Requirements

| Component | Version |
| --- | --- |
| JDK | 21 |
| Android SDK | Platform 35 (`compileSdk` / `targetSdk` are both 35) |
| Android NDK | Required (`Bcore` compiles C/C++ native code via `ndkBuild`) |
| Gradle | 8.14.5 (provided by the Gradle Wrapper, no manual install needed) |
| Android Studio | Any version supporting AGP 8.13.2; the latest stable release is recommended |
| Minimum Runtime | Android 5.0 (API 21), supporting `arm64-v8a` and `armeabi-v7a` |

### Quick Start

```bash
# Clone the repository
git clone https://github.com/GeneralPeople1970/NexBox.git
cd NexBox

# Build a debug APK
./gradlew assembleDebug

# Build a release APK
./gradlew assembleRelease

# Clean and build everything
./gradlew clean assemble
```

> On Windows, use `gradlew.bat` instead of `./gradlew`.
> For command-line builds, make sure `sdk.dir` is configured in `local.properties` (generated automatically when the project is first opened in Android Studio).

### Build Outputs

Once the build completes, APKs are written to both the root `build/` directory and `app/build/outputs/apk/`, split by ABI with a universal package included:

| Variant | Output Path |
| --- | --- |
| Debug (universal) | `build/debug/NexBox_1.1_universal-debug.apk` |
| Debug (arm64-v8a) | `build/debug/NexBox_1.1_arm64-v8a-debug.apk` |
| Debug (armeabi-v7a) | `build/debug/NexBox_1.1_armeabi-v7a-debug.apk` |
| Release (universal) | `build/release/NexBox_1.1_universal-release.apk` |

> **Note**: Release builds currently reuse the debug signing config and are intended for local testing only. Replace it with your own signing config before publishing.

## FAQ

- **The first build takes a long time**: The `Bcore` module contains C/C++ native code, so the first build must download dependencies and compile native libraries via the NDK. Please be patient.
- **Build fails with "NDK not found"**: Install the NDK via `SDK Manager → SDK Tools` in Android Studio.
- **Command-line build cannot find the SDK**: Check that `sdk.dir` in the root `local.properties` points to a valid Android SDK path.
- **Release and debug builds conflict on signatures**: They currently share the same debug signing config. Uninstall the old build first if you need both installed at once.

## Contributing

Issues and pull requests are welcome. Before submitting, please make sure that:

1. `./gradlew assembleDebug` builds successfully;
2. Your code follows the existing style (Java and Kotlin coexist in this project);
3. Your commit messages clearly describe what changed and why.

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
