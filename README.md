<p align="center">
  <img src="branding/icon-512.png" width="128" alt="NexBox 山猫面具图标">
</p>

<h1 align="center">NexBox</h1>

<p align="center">Android 应用虚拟化沙盒 · <a href="README_EN.md">English</a></p>

支持应用克隆、克隆数据隔离、APK 导入、设备/SIM 参数配置、虚拟定位、虚拟相册、
GMS 管理及 Xposed Java Hook。界面使用 Jetpack Compose，支持 Material 3 / Miuix 与底栏玻璃。

[下载 1.0](https://github.com/GeneralPeople1970/NexBox/releases/tag/v1.0) ·
Android 12+ · ARM 64/32 位 · 源码版本 1.1，版本码 103。

## 模块

| 模块 | 作用 |
| --- | --- |
| `app` | 宿主界面与业务 |
| `Bcore` | 虚拟化内核与系统服务代理 |
| `xposed-runtime` | 正式 Xposed 运行时 |
| `nexbox-reflection` / `compiler` | 隐藏 API 反射及其编译期代理生成 |

NexProbe 是独立验收项目，不是构建依赖，也不会被嵌入正式 APK。
Xposed 支持传统 API 93 / 现代 API 101–102，仅作用于克隆应用，不支持资源/系统 Hook 或热重载；
设备/SIM 模拟不等于完整硬件虚拟化，不保证所有第三方应用兼容。

创建克隆页的本地导入和刷新位于右上角更多菜单，也支持下拉刷新。
Xposed 模块页只管理已克隆的模块，作用范围按用户分组设置，模块应用本身不会被模块 Hook。
现代模块通过 libxposed 服务读取启用状态；传统模块自定义的激活检测不保证兼容。

相册由所有用户分组共享，内容保存在 NexBox 私有空间，与真机图库隔离。
右下角加号调用系统照片选择器，选中的媒体复制到共享相册；支持下拉刷新、长按多选、批量分享和删除。
旧版各用户相册首次使用时复制迁移，保留原始文件；删除用户分组不会删除共享相册。
宿主直接提供相册，不再构建、内嵌或自动安装独立图库 APK；不会自动卸载旧图库或删除已有媒体。

设备伪装的一键随机包含整组机型信息、设备标识和 SIM 参数，eSIM 支持独立设置。
更多随机参数页可查看全部字段；随机和恢复默认只修改草稿，保存后重启克隆应用生效。
返回时会检查未保存的更改。关于页的开源许可入口暂不开放，许可证资源仍随应用保留。

## 构建

需要 JDK 21、Android SDK 37、NDK 27.0.12077973 与 29.0.14206865、CMake 3.31.6。
在本地 `local.properties` 配置 `sdk.dir`，然后运行：

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:assembleRelease
```

Linux/macOS 使用 `bash ./gradlew`。APK 输出到 `build/debug` 与 `build/release`，默认按 ABI 拆分并提供通用包；
加 `-PnexboxAbis=arm64-v8a` 或 `-PnexboxAbis=armeabi-v7a` 可仅编译单一架构。
文件名统一为 `NexBox-<版本>-<架构>-<debug或release>.apk`，例如 `NexBox-1.1-arm64-v8a-debug.apk`；
架构使用 `arm64-v8a`、`armeabi-v7a` 或 `universal`。
正式签名优先读取环境变量，其次读取 `local.properties`；未配置有效密钥库时会警告并回退 Debug 签名，该包只供测试。
不同签名不能直接覆盖安装；不要为换包而直接卸载含重要克隆数据的旧版本。

### Debug 自检与定位

使用 Python 3.11+、JDK 21 和上述 Android 工具链：

```powershell
python scripts/verify_debug.py --abi arm64-v8a
```

找不到 JDK 时加 `--java-home "你的 JDK 21 目录"`；`--abi all` 检查两种 ARM 架构。
多个会话同时工作时加 `--isolated`，在忽略的 `.tmp_debug_*` 源码快照中独立构建，避免争抢输出目录；
快照路径与指纹写入报告并保留供重跑，不复制签名密钥或本地签名配置。
入口依次做工具链检查、三个模块的 JVM 测试、宿主/设备测试 APK 编译、原生符号核对。
每轮生成独立的 `build/debug-verification/<runId>/summary.md` 和 `report.json`，保留失败阶段、
测试类/方法、完整命令输出、堆栈及单用例重跑命令；不会把旧 XML、空测试或超时记作通过。
APK 副本与 SHA-256 一起留存；`native-symbols.zip` 按 ELF build ID 匹配 Bcore、Xposed 与 LSPlant
的源码行符号，供 NDK `llvm-addr2line -C -f -e <解压后的 ABI/libxxx.so> <崩溃 pc 偏移>` 定位。
预编译 Dobby、libc++ 和系统库不保证有源码符号。Debug Bcore 保留符号和栈帧，Release 配置不变。

默认不连接设备，也不声称真机测试通过。在专用测试设备上确认签名、手动安装该轮保存的宿主及测试 APK 后：

```powershell
python scripts/verify_debug.py --reuse-build build/debug-verification/<runId>/report.json --device <设备序列号> --device-suite both
```

`contracts`（默认）仅做只读包结构、Parcelable 与服务恢复合约；`native` 跑独立 ART Hook 自测；
`both` 执行两组。安装包哈希不匹配、ADB 未授权、架构不符、runner 崩溃、空选择与超时均明确失败，
跳过用例单独统计。入口不安装/卸载应用、不清数据、不修改日志开关，也不运行日志页面测试。
设备报告只留本地，不自动上传。真实 guest 生命周期与第三方应用兼容性仍需 NexProbe 专项验收。
诊断工具自身的回归测试：`python -m unittest discover -s scripts/tests -v`。

### GitHub Actions

[Build and publish APKs](.github/workflows/publish-builds.yml) 仅支持手动触发，不会在提交或推送时自动构建。
在 GitHub 的 **Actions → Build and publish APKs → Run workflow** 中选择 `main`，按需构建并发布到 GitHub Releases。

每次在同一个运行器中仅生成三个 Release APK，并一起上传到同一个 **Pre-release**；不再打包或发布 Debug APK：

- Release：`arm64-v8a`、`armeabi-v7a`、`universal`，保留优化和混淆。
- 统一命名为 `NexBox-<版本>-<架构>-release.apk`，例如 `NexBox-1.1-universal-release.apk`。

当前所有包只供测试：工作流显式传入 `-PnexboxTestSigning=true`，三个 Release APK 共用该运行器的临时 Debug 密钥，
不读取本地或环境变量中的正式签名，不需要 Actions signing Secrets。不同运行的测试签名可能变化，
不能保证覆盖安装旧测试包，也不能覆盖旧正式签名包。正式发版时再单独生成并保管正式密钥、调整签名与发布策略；
不要把密钥、密码或 `local.properties` 提交到仓库，换签名前务必妥善保管重要克隆数据。

工作流默认不运行测试。手动运行时勾选 `run_tests` 才执行发布脚本自测和三个模块的 JVM 测试，不连接设备；
取消 `publish_test_release` 则只构建和上传 Actions Artifact，不发布。手动运行也仅允许选择 `main`。
本地需要强制使用测试签名时，也可以给构建命令添加 `-PnexboxTestSigning=true`；
它不能与正式构建要求的 `-PnexboxRequireReleaseSigning=true` 同时使用。

发布前校验三个 Release APK 的签名一致性、ABI、版本、完整性和混淆映射；全部附件上传到草稿成功后才发布。
标签 `v<版本>-test.<run-id>.<attempt>` 对每次运行/重试独立，不覆盖现有 `v1.0`、旧测试版或正式版的 Latest 标记，
也不自动修改 `versionName` / `versionCode`。更新日志从同一历史上最近的已发布版本之后的提交生成，
正文最多展示最近 100 个提交，并提供完整差异链接；不必另行上传说明文档。

同一发布中包含三个 Release APK、`SHA256SUMS`、构建信息和 Release 混淆映射。
Actions Artifact 保留 7 天；**Release 附件不随该期限过期**，保留发布和附件即可继续下载。
Android 12+ 不等于只支持 64 位；32 位包需要支持 32 位的系统，当前容器不能跨位数运行含原生库的应用。

## 日志排障

入口是「设置 → 关于 → 日志调试」。本地记录与 ADB 输出独立、默认关闭，复现问题前按需开启。
宿主操作、Bcore、原生层与 Xposed 运行时使用同一条受控日志通道；不抓取克隆应用自身或系统 Logcat。
日志包含进程、线程、会话，关键操作另带操作 ID、用户分组编号/代次、结果与耗时，支持等级和关键词筛选。

- 「导出全部」只分享本次内存记录；「导出诊断包」另含轮转历史、已记录的崩溃、版本/设备环境和系统维护的退出原因。
- 本地历史为 4 × 1 MiB，崩溃文件最多 10 份；清空包含旧版本地日志，不清理系统记录或已分享到其他应用的副本。
- 敏感标识、认证信息、URI 参数、个人路径与坐标会脱敏；高频 DEBUG/VERBOSE 限频，并报告丢弃/恢复情况。分享前仍应检查内容。
- ADB 使用 `adb logcat -s NexBox`；日志不自动上传，诊断目录不进入 Android 云备份或设备迁移。

### Debug ADB/CLI 控制面

Debug APK 提供 `scripts/nexbox-debug.ps1`，不需要读取屏幕即可查询用户/应用并执行克隆、启动停止、GMS、设备、SIM/eSIM、定位和 Xposed 调试命令。单设备自动选择，多设备传 `-Serial`；结果为单行 JSON。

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

`logs enable` / `logs disable` 同时绑定本地记录与 `adb logcat -s NexBox` 输出；也可用
`logs set -CliEnabled $true`，需要独立控制时使用
`logs set -RecordingEnabled` 或 `-AdbEnabled`。`logs clear` 清理应用内存、滚动文件和兼容日志，
`logs list` 支持等级、标签、关键词、时间范围、数量和排序筛选，`logs export -Diagnostics $true`
可导出历史诊断包；`logs logcat` 读取设备上 `NexBox` 标签的 Logcat 历史并可按等级、关键词筛选。
`logs clear-logcat -ConfirmLogcatClear` 单独清空系统 Logcat 缓冲区，不清理应用内日志。
CLI 入口本身不受日志开关或核心服务就绪状态影响，Release 不包含该入口。

CLI 还覆盖批量回收空分组、克隆预检查、宿主/克隆列表筛选排序、应用选择器偏好、SIM 快捷操作、Xposed 模块汇总与配置启动，
以及共享相册的列出、导入、预览、删除和分享。`logs history` 可检索轮转日志和崩溃历史。

删除、卸载、清数据和 GMS 重置需要同时传列表返回的 `-CreateTime`。命令日志仍通过日志界面和 `adb logcat -s NexBox` 查看。

设备回归可用 `-PnexboxLogTest=true` 构建独立的 `com.nexbox.app.logtest` 宿主，避免覆盖正式签名包。
`DiagnosticRelayTest` 在该独立包中验证跨进程、原生、崩溃与导出链路；`LogScreenUiTest` 使用隔离状态。
这些测试不安装测试克隆，克隆内部行为继续由独立测试应用负责。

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

- [Black00Z](https://github.com/Black00Z) - 原始容器基础贡献
- [ALEX5402](https://github.com/ALEX5402) - 容器分支演进贡献
- [asLody](https://github.com/asLody) - VirtualApp 虚拟化架构
- [didi](https://github.com/didi) - VirtualAPK
- [jmpews](https://github.com/jmpews) - Dobby 原生 Hook
- [hexhacking](https://github.com/hexhacking) - xDL
- [CodingGay](https://github.com/CodingGay) - NexReflection
- [tiann](https://github.com/tiann) - FreeReflection
- [compose-miuix-ui / Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.8.6) - Miuix 0.8.6 界面组件（Apache-2.0）
- [Kyant / AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6) - Backdrop 1.0.6 玻璃背景效果（Apache-2.0）
