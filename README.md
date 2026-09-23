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

Linux/macOS 使用 `bash ./gradlew`。APK 输出到 `build/debug` 与 `build/release`，默认按 ABI 拆分并提供通用包；
加 `-PnexboxAbis=arm64-v8a` 或 `-PnexboxAbis=armeabi-v7a` 可仅编译单一架构。
文件名统一为 `NexBox-<版本>-<架构>-<debug或release>.apk`，例如 `NexBox-1.0-arm64-v8a-debug.apk`；
架构使用 `arm64-v8a`、`armeabi-v7a` 或 `universal`。
正式签名优先读取环境变量，其次读取 `local.properties`；未配置有效密钥库时会警告并回退 Debug 签名，该包只供测试。
不同签名不能直接覆盖安装；不要为换包而直接卸载含重要分身数据的旧版本。

### GitHub Actions

[Build and publish APKs](.github/workflows/publish-builds.yml) 在每次推送 `main` 时自动构建并发布到 GitHub Releases；
包括只修改文档的推送。本地仅执行 Git commit 而未推送时，不会触发云端构建。

每次在同一个运行器中生成六个 APK，并一起上传到同一个 **Pre-release**：

- Debug：`arm64-v8a`、`armeabi-v7a`、`universal`。
- Release：`arm64-v8a`、`armeabi-v7a`、`universal`，保留优化和混淆。
- 统一命名为 `NexBox-<版本>-<架构>-<debug或release>.apk`，例如 `NexBox-1.0-universal-release.apk`。

当前所有包只供测试：工作流显式传入 `-PnexboxTestSigning=true`，六个 APK 共用该运行器的临时 Debug 密钥，
不读取本地或环境变量中的正式签名，不需要 Actions signing Secrets。不同运行的测试签名可能变化，
不能保证覆盖安装旧测试包，也不能覆盖旧正式签名包。正式发版时再单独生成并保管正式密钥、调整签名与发布策略；
不要把密钥、密码或 `local.properties` 提交到仓库，换签名前务必妥善保管重要分身数据。

工作流默认不运行测试。手动运行时勾选 `run_tests` 才执行发布脚本自测和三个模块的 JVM 测试，不连接设备；
取消 `publish_test_release` 则只构建和上传 Actions Artifact，不发布。手动运行也仅允许选择 `main`。
本地需要强制使用测试签名时，也可以给构建命令添加 `-PnexboxTestSigning=true`；
它不能与正式构建要求的 `-PnexboxRequireReleaseSigning=true` 同时使用。

发布前校验六个 APK 的签名一致性、ABI、版本、完整性和混淆映射；全部附件上传到草稿成功后才发布。
标签 `v<版本>-test.<run-id>.<attempt>` 对每次运行/重试独立，不覆盖现有 `v1.0`、旧测试版或正式版的 Latest 标记，
也不自动修改 `versionName` / `versionCode`。更新日志从同一历史上最近的已发布版本之后的提交生成，
正文最多展示最近 100 个提交，并提供完整差异链接；不必另行上传说明文档。

同一发布中包含六个 APK、`SHA256SUMS`、构建信息和 Release 混淆映射。
Actions Artifact 保留 7 天；**Release 附件不随该期限过期**，保留发布和附件即可继续下载。
Android 12+ 不等于只支持 64 位；32 位包需要支持 32 位的系统，当前容器不能跨位数运行含原生库的应用。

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
