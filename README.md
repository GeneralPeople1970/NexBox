<p align="center">
  <img src="docs/images/icon.png" width="160" alt="NexBox 山猫面具图标">
</p>

<h1 align="center">NexBox</h1>

<p align="center">次世代 Android 虚拟化沙盒与隐私隔离容器</p>

<p align="center">
  <a href="README_EN.md">English</a> | <b>简体中文</b>
</p>

<p align="center">
  <a href="gradle/libs.versions.toml"><img src="https://img.shields.io/badge/Android-12%2B-green.svg" alt="Android 12+"></a>
  <a href="build.gradle"><img src="https://img.shields.io/badge/Version-1.0-orange.svg" alt="Version 1.0"></a>
  <a href="https://developer.android.com/jetpack/compose"><img src="https://img.shields.io/badge/UI-Jetpack%20Compose%20M3-4285F4.svg" alt="Jetpack Compose M3"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="Apache License 2.0"></a>
</p>

## 项目简介

**NexBox** 是一款基于 Jetpack Compose 构建的 Android 应用虚拟化沙盒，提供 Material 3 / Miuix 两种界面风格与独立的液态玻璃开关：应用运行于与宿主系统相互隔离的虚拟空间之中，并在此基础上提供多开分身、设备参数伪装、虚拟定位、Xposed 模块管理与 GMS 谷歌服务等能力。

## 核心特性

1.0 是整理后的首发基线。安装包、验证结果与兼容性边界见 [1.0 发布说明](docs/releases/1.0.md)；
本仓库自测与独立测试 App **NexProbe** 的分工见 [测试策略](docs/testing.md)。

- **多开分身**：将应用克隆至沙盒内的独立用户空间运行，各分身数据完全隔离，并支持创建桌面快捷方式。
- **设备伪装**：内置真实设备 Profile 库，一键随机生成 Android ID、IMEI、MAC 地址、Serial、OAID 等参数，支持为单个应用独立指定设备身份。
- **虚拟定位**：基于 OSMDroid 地图，为选定分身内的应用统一配置虚拟坐标，不同分身的定位配置相互隔离。
- **Xposed 模块**：内置传统 Xposed API 93 与现代 libxposed API 101–102 的 Java Hook 适配层（LSPlant 后端）。按「分身 → 模块 → 目标应用」管理作用域，提供搜索、推荐作用域和加载报告。仅面向 NexBox 虚拟应用；不提供资源／系统 Hook、特权远程服务或热重载。API 102 的真机验证状态与限制见 [Xposed 说明](docs/xposed.md)。
- **GMS 服务**：支持 Google Play 服务环境的一键启用与重置。
- **应用冷冻**：离开容器时自动冷冻后台应用，运行中的应用可通过悬浮窗快捷暂停。
- **虚拟相册**：外部媒体快捷分享导入，沙盒内媒体数据相互隔离、独立共享。
- **APK 导入**：无需经过宿主系统，可直接向沙盒导入安装 APK。
- **外观设置**：Material 3 / Miuix 风格切换、跟随系统 / 浅色 / 深色模式，以及两种风格均可使用的独立液态玻璃效果。

## 外观设置

在设置页的「外观」分组中选择界面风格、颜色模式与液态玻璃。新安装默认使用 **Material 3、跟随系统、玻璃关闭**；三个选项独立保存，已有深色模式偏好会迁移。

玻璃是一种材质能力，**只作用于底栏**：关闭时底栏贴边满宽、不透明，开启时浮起为胶囊并折射身后内容。Android 12 / 12L（API 31–32）使用兼容模糊与高光，Android 13（API 33）及以上支持折射；地图、视频及跨窗口内容不采样，使用清晰的普通表面回退。

详见 [外观适配说明](docs/appearance.md) 与 [文档索引](docs/README.md)。新增界面依赖的许可证可在「设置 → 关于 → 开源许可」离线查看，来源记录位于 [licenses/SOURCES.txt](app/src/main/assets/licenses/SOURCES.txt)。外观开关不控制 XP：当前构建已包含 Xposed 运行时，其支持范围与尚未完成的真机验证见 [Xposed 说明](docs/xposed.md)。

## 项目结构

```
NexBox/
├── app/                  # 宿主界面与业务；保留单元测试和宿主仪器测试
├── Bcore/                # 虚拟化内核、系统服务代理、原生 Hook
├── xposed-runtime/       # 正式 Xposed 运行时，不是测试 App
├── nexbox-gallery-stub/  # 正式内置相册访客端，必须随宿主构建
├── black-reflection/     # 隐藏 API 反射库
├── compiler/             # 反射代理的编译期注解处理器
├── branding/             # 共享品牌源稿与生产图标
├── docs/                 # 当前功能约定、测试分工与发布说明
└── scripts/              # 设备目录导入等维护工具
```

## 构建与运行

| 组件 | 要求 |
| --- | --- |
| JDK | 21 |
| Android SDK | Platform 37（libxposed API 102 编译要求，targetSdk 仍为 35） |
| Android NDK | Bcore：27.0.12077973；Xposed：29.0.14206865 |
| CMake | 3.31.6（与 Ninja 放在同一 bin 目录） |
| Android Studio | 支持 AGP 8.13.2 的最新稳定版 |
| 运行环境 | Android 12（API 31）及以上，`arm64-v8a` / `armeabi-v7a` |

```bash
git clone https://github.com/GeneralPeople1970/NexBox.git
cd NexBox

./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

- Windows 环境下请使用 `gradlew.bat` 构建；命令行构建前请确认 `local.properties` 中已配置 `sdk.dir`。
- 首次构建需通过 Android NDK 编译 Bcore 原生库，耗时较长（请在 SDK Manager 中安装 NDK）。
- APK 输出于 `build/debug` 与 `build/release`（按 ABI 拆分，含 universal 包）。Release 优先读取 `local.properties` 中的 `NEXBOX_KEYSTORE_PATH`、`NEXBOX_KEYSTORE_PASSWORD`、`NEXBOX_KEY_ALIAS`、`NEXBOX_KEY_PASSWORD`；未配置有效密钥库时会明确警告并回退 Debug 签名，该回退包仅供本地测试。不要提交密钥或 `local.properties`。
- 显示版本为 `1.0`；内部 `versionCode` 为 `102`，高于旧测试版的 `101`。覆盖安装还要求签名一致，不需要为了版本号重置清除现有分身数据。
- 第三方资料只保留 [官方参考入口](docs/reference/README.md)，不保存下载镜像、截图、录像或抓取脚本；应用构建不依赖这些资料。
- 分身内功能验收由独立 **NexProbe** 项目负责。NexBox 不构建或嵌入其测试 APK；本仓库的 JVM、宿主 UI 和独立原生 Hook 自测仍保留。测试输出统一放在被忽略的 `build/` 下。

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
- [compose-miuix-ui / Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.8.6) - Miuix 0.8.6 界面组件（Apache-2.0）
- [Kyant / AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6) - Backdrop 1.0.6 玻璃背景效果（Apache-2.0）
