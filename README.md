![NexBox](docs/images/icon.png)

# NexBox

次世代 Android 虚拟化沙盒与隐私隔离容器

[English](README_EN.md) | **简体中文**

[![Android 5.0+](https://img.shields.io/badge/Android-5.0%2B-green.svg)](gradle/libs.versions.toml)
[![Version](https://img.shields.io/badge/Version-1.1-orange.svg)](build.gradle)
[![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4285F4.svg)](https://developer.android.com/jetpack/compose)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)

---

## 目录

- [项目简介](#项目简介)
- [核心特性](#核心特性)
- [项目结构](#项目结构)
- [技术栈](#技术栈)
- [构建与运行](#构建与运行)
- [常见问题](#常见问题)
- [参与贡献](#参与贡献)
- [免责声明](#免责声明)
- [开源协议](#开源协议)
- [致谢](#致谢)

## 项目简介

**NexBox** 是一款基于现代化 **Jetpack Compose + Material 3** 构建的高性能 Android 应用虚拟化沙盒容器。它能够将应用运行于与宿主系统相互隔离的虚拟空间之中，并提供多开分身、独立设备参数伪装、虚拟定位、Xposed 框架以及 GMS 谷歌服务环境等能力。

## 核心特性

- **现代化 Material 3 界面与自适应布局**：全面采用 Jetpack Compose + Material 3 Adaptive Navigation Suite，在手机、平板与折叠屏设备上自适应伸缩。
- **多开分身与独立用户空间**：将应用克隆至沙盒内的独立用户空间运行，各分身数据完全隔离；支持为分身应用创建桌面快捷方式。
- **独立设备参数伪装**：
  - 品牌设备库：内置小米、红米、三星、华为、荣耀、OPPO、vivo、一加、红魔、Pixel 等真实设备 Profile。
  - 随机身份生成：一键生成合规的 16 位 Hex Android ID、带 Luhn 校验位的 15 位 IMEI、MAC 地址、Serial 及 OAID。
  - 分应用伪装：长按应用卡片即可一键随机设备，或为单个应用单独指定设备参数，每个分身均可拥有完全独立的设备身份。
- **虚拟定位**：集成 OSMDroid 地图组件，支持为整个沙盒或指定应用独立配置虚拟地理位置。
- **Xposed 模块与 GMS 谷歌服务**：内置完整的 Xposed 框架运行环境与模块管理器，并提供 GMS 谷歌服务的一键开启与重置。
- **应用冷冻与快捷暂停**：离开容器时自动冷冻后台应用，运行中的应用可通过悬浮窗一键暂停。
- **NexBox 虚拟相册**：外部媒体文件快捷分享导入，沙盒内媒体数据相互隔离、独立共享。
- **APK 导入安装**：支持从外部直接导入 APK 安装至沙盒，无需经过宿主系统。

## 项目结构

```
NexBox/
├── app/                       # 主应用模块：Compose M3 界面、ViewModel、导航与业务逻辑
├── Bcore/                     # 虚拟化内核：AMS/PMS 代理、进程管理、Hook 引擎（含 C/C++ 原生层）
├── black-reflection/          # 隐藏 API 反射增强库
├── compiler/                  # 编译期注解处理器（配合 black-reflection 生成代理代码）
├── nexbox-gallery-stub/       # NexBox 虚拟相册访客端存根（作为 APK 安装进沙盒）
├── gradle/libs.versions.toml  # 依赖版本目录（Version Catalog）
├── build.gradle               # 根构建脚本：统一 compileSdk、版本号等
└── settings.gradle            # 模块声明与仓库配置
```

`app` 模块内部包结构：

```
app/src/main/java/com/onebitmonochrome/nexbox/
├── app/       # Application 入口与全局初始化
├── ui/        # Compose 主题（theme）与导航（navigation）
├── view/      # 功能页面：apps / spoof / fake / gms / list / gallery / setting / install 等
├── biz/       # 业务逻辑与缓存
├── data/      # 数据层（DataStore 等）
├── bean/      # 数据模型
├── util/      # 工具类
└── widget/    # 自定义控件与悬浮窗
```

## 技术栈

| 分类 | 技术 |
| --- | --- |
| 界面 | Jetpack Compose、Material 3、Material 3 Adaptive Navigation Suite、Navigation Compose、ViewBinding（兼容旧页面） |
| 架构 | ViewModel、StateFlow、Coroutines、DataStore、WorkManager |
| 图片与地图 | Coil Compose、OSMDroid |
| 虚拟化内核 | Bcore（Java + C/C++：Dobby、xDL、JNI Hook） |
| 反射增强 | black-reflection + compiler 注解处理器 |
| 构建工具 | Gradle 8.14.5、Android Gradle Plugin 8.13.2、Kotlin 1.9.23、JDK 21 |

## 构建与运行

### 环境要求

| 组件 | 版本要求 |
| --- | --- |
| JDK | 21 |
| Android SDK | Platform 35（`compileSdk` / `targetSdk` 均为 35） |
| Android NDK | 需安装（`Bcore` 模块通过 `ndkBuild` 编译 C/C++ 原生代码） |
| Gradle | 8.14.5（由 Gradle Wrapper 自动提供，无需手动安装） |
| Android Studio | 支持 AGP 8.13.2 的版本，建议使用最新稳定版 |
| 最低运行版本 | Android 5.0（API 21），支持 `arm64-v8a` 与 `armeabi-v7a` |

### 快速开始

```bash
# 克隆仓库
git clone https://github.com/GeneralPeople1970/NexBox.git
cd NexBox

# 构建 Debug 包
./gradlew assembleDebug

# 构建 Release 包
./gradlew assembleRelease

# 全量清理并构建
./gradlew clean assemble
```

> Windows 环境下请将 `./gradlew` 替换为 `gradlew.bat`。
> 命令行构建前，请确认 `local.properties` 中已配置 `sdk.dir`（使用 Android Studio 首次打开项目时会自动生成）。

### 构建产物

构建完成后，APK 会同时输出到根目录 `build/` 与 `app/build/outputs/apk/`，按 ABI 拆分并附带 universal 包：

| 变体 | 输出路径 |
| --- | --- |
| Debug（universal） | `build/debug/NexBox_1.1_universal-debug.apk` |
| Debug（arm64-v8a） | `build/debug/NexBox_1.1_arm64-v8a-debug.apk` |
| Debug（armeabi-v7a） | `build/debug/NexBox_1.1_armeabi-v7a-debug.apk` |
| Release（universal） | `build/release/NexBox_1.1_universal-release.apk` |

> **注意**：当前 Release 构建沿用 Debug 签名配置，仅供本地测试使用；正式发布前请替换为自有签名。

## 常见问题

- **首次构建耗时较长**：`Bcore` 模块包含 C/C++ 原生代码，首次构建需要下载依赖并通过 NDK 编译原生库，请耐心等待。
- **构建报错提示找不到 NDK**：请在 Android Studio 的 `SDK Manager → SDK Tools` 中勾选并安装 NDK。
- **命令行构建提示找不到 SDK**：检查根目录 `local.properties` 中的 `sdk.dir` 是否指向有效的 Android SDK 路径。
- **Release 包与 Debug 包签名冲突**：两者当前使用同一 Debug 签名；如需同时安装，请先卸载旧版本。

## 参与贡献

欢迎提交 Issue 与 Pull Request。提交前请确认：

1. `./gradlew assembleDebug` 能够正常构建通过；
2. 代码风格与现有代码保持一致（Java 与 Kotlin 并存）；
3. 提交信息清晰描述改动内容与目的。

## 免责声明

本项目仅供学习、研究与个人合规使用（如隐私保护、应用多开、自动化测试等场景）。请勿将本项目用于任何违反当地法律法规或侵犯他人合法权益的用途，使用本项目所产生的一切后果由使用者自行承担。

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
