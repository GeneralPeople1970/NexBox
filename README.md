<p align="center">
  <img src="docs/images/icon.png" width="160" alt="NexBox">
</p>

<h1 align="center">NexBox</h1>

<p align="center">次世代 Android 虚拟化沙盒与隐私隔离容器</p>

<p align="center">
  <a href="README_EN.md">English</a> | <b>简体中文</b>
</p>

<p align="center">
  <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Android-5.0%2B-green.svg" alt="Android 5.0+"></a>
  <a href="build.gradle"><img src="https://img.shields.io/badge/Version-1.1-orange.svg" alt="Version 1.1"></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4285F4.svg" alt="Jetpack Compose M3"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="Apache License 2.0"></a>
</p>

## 项目简介

**NexBox** 是一款基于 Jetpack Compose + Material 3 构建的 Android 应用虚拟化沙盒：应用运行于与宿主系统相互隔离的虚拟空间之中，并在此基础上提供多开分身、设备参数伪装、虚拟定位、Xposed 框架与 GMS 谷歌服务等能力。

## 核心特性

- **多开分身**：将应用克隆至沙盒内的独立用户空间运行，各分身数据完全隔离，并支持创建桌面快捷方式。
- **设备伪装**：内置真实设备 Profile 库，一键随机生成 Android ID、IMEI、MAC 地址、Serial、OAID 等参数，支持为单个应用独立指定设备身份。
- **虚拟定位**：基于 OSMDroid 地图，可为整个沙盒或指定应用配置虚拟位置。
- **Xposed 模块**：内置完整的 Xposed 框架运行环境与模块管理器。
- **GMS 服务**：支持 Google Play 服务环境的一键启用与重置。
- **应用冷冻**：离开容器时自动冷冻后台应用，运行中的应用可通过悬浮窗快捷暂停。
- **虚拟相册**：外部媒体快捷分享导入，沙盒内媒体数据相互隔离、独立共享。
- **APK 导入**：无需经过宿主系统，可直接向沙盒导入安装 APK。

## 项目结构

```
NexBox/
├── app/                  # 主应用：Compose 界面、导航与业务逻辑
├── Bcore/                # 虚拟化内核：AMS/PMS 代理、进程管理与 Hook 引擎（含 C/C++ 原生层）
├── black-reflection/     # 隐藏 API 反射增强库
├── compiler/             # 编译期注解处理器（配合 black-reflection 生成代理代码）
└── nexbox-gallery-stub/  # 虚拟相册访客端存根（作为 APK 安装进沙盒）
```

## 构建与运行

| 组件 | 要求 |
| --- | --- |
| JDK | 21 |
| Android SDK | Platform 35 |
| Android NDK | 需安装（用于编译 Bcore 原生代码） |
| Android Studio | 支持 AGP 8.13.2 的最新稳定版 |
| 运行环境 | Android 5.0（API 21）及以上，`arm64-v8a` / `armeabi-v7a` |

```bash
git clone https://github.com/GeneralPeople1970/NexBox.git
cd NexBox

./gradlew assembleDebug
./gradlew assembleRelease
```

- Windows 环境下请使用 `gradlew.bat` 构建；命令行构建前请确认 `local.properties` 中已配置 `sdk.dir`。
- 首次构建需通过 Android NDK 编译 Bcore 原生库，耗时较长（请在 SDK Manager 中安装 NDK）。
- APK 输出于 `build/debug` 与 `build/release`（按 ABI 拆分，含 universal 包）；Release 构建当前沿用 Debug 签名，仅供本地测试。

## 参与贡献

欢迎提交 Issue 与 Pull Request。提交前请确保 `./gradlew assembleDebug` 构建通过，并与现有代码风格保持一致。

## 免责声明

本项目仅供学习、研究与个人合规使用（如隐私保护、应用多开、自动化测试等场景）。请勿用于任何违反当地法律法规或侵犯他人合法权益的用途，使用本项目所产生的一切后果由使用者自行承担。

## 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。

## 致谢

- [Black00Z](https://github.com/Black00Z) - BlackBox 原始基础
- [ALEX5402](https://github.com/ALEX5402) - NewBlackbox 分支演进
- [asLody](https://github.com/asLody) - VirtualApp 虚拟化架构
- [didi](https://github.com/didi) - VirtualAPK
- [jmpews](https://github.com/jmpews) - Dobby 原生 Hook
- [hexhacking](https://github.com/hexhacking) - xDL
- [CodingGay](https://github.com/CodingGay) - BlackReflection
- [tiann](https://github.com/tiann) - FreeReflection
