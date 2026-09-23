<p align="center">
  <img src="branding/icon-512.png" width="128" alt="NexBox 山猫面具图标">
</p>

<h1 align="center">NexBox</h1>

<p align="center">Android 应用虚拟化沙盒 · <a href="README_EN.md">English</a></p>

支持应用多开、分身数据隔离、APK 导入、设备/SIM 参数配置、虚拟定位、虚拟相册、
GMS 管理及 Xposed Java Hook。界面使用 Jetpack Compose，支持 Material 3 / Miuix 与底栏玻璃。

[下载 1.0](https://github.com/GeneralPeople1970/NexBox/releases/tag/v1.0) ·
Android 12+ · ARM 64/32 位 · 显示版本 1.0，版本码 102。

## 模块

| 模块 | 作用 |
| --- | --- |
| `app` | 宿主界面与业务 |
| `Bcore` | 虚拟化内核与系统服务代理 |
| `xposed-runtime` | 正式 Xposed 运行时 |
| `nexbox-gallery-stub` | 分身内置相册，提供媒体浏览、预览、分享和删除；不是测试程序 |
| `black-reflection` / `compiler` | 隐藏 API 反射及其编译期代理生成 |

NexProbe 是独立验收项目，不是构建依赖，也不会被嵌入正式 APK。
Xposed 支持传统 API 93 / 现代 API 101–102，仅作用于分身应用，不支持资源/系统 Hook 或热重载；
设备/SIM 模拟不等于完整硬件虚拟化，不保证所有第三方应用兼容。

## 构建

需要 JDK 21、Android SDK 37、NDK 27.0.12077973 与 29.0.14206865、CMake 3.31.6。
在本地 `local.properties` 配置 `sdk.dir`，然后运行：

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

Linux/macOS 使用 `./gradlew`。APK 输出到 `build/debug` 与 `build/release`，按 ABI 拆分并提供通用包。
正式签名从 `local.properties` 读取；未配置有效密钥库时会警告并回退 Debug 签名，该包只供测试。
不同签名不能直接覆盖安装；不要为换包而直接卸载含重要分身数据的旧版本。

## 仓库范围

保留源码、自测代码、必要资源/依赖、构建与维护脚本、许可证及本 README。
`docs/`、个人指导文件、笔记、计划、报告和构建缓存只保留本地，不纳入版本控制。
`branding/` 是项目品牌资源，应用内许可证位于
[界面库许可](app/src/main/assets/licenses/SOURCES.txt) 和
[运行时许可](xposed-runtime/src/main/assets/xposed-licenses/SOURCES.txt)。

## 许可与用途

项目许可证见 [LICENSE](LICENSE)，第三方组件遵循各自许可证。
仅供学习、研究与个人合规使用，不得侵犯他人权益。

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
