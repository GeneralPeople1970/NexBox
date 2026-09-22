# XP 运行时（Xposed 模块）

NexBox 内置传统 Xposed API 93 与现代 libxposed API 101–102 的 Java Hook 适配层，**只作用于 NexBox 内的虚拟应用**。模块按
「分身 + 目标应用」配置作用域；宿主自身、系统进程、以及未在作用域内的应用都不加载模块。

## 范围

支持：

- 传统 Xposed 模块，即清单里声明 `xposedmodule` / `xposedminversion`，并在 APK 内提供
  `assets/xposed_init` 列出入口类的模块。
- 入口类实现 `IXposedHookLoadPackage` 和／或 `IXposedHookZygoteInit`。
- Java 方法 Hook：`XposedBridge.hookMethod` / `hookAllMethods` / `hookAllConstructors`、
  `XC_MethodHook`、`XC_MethodReplacement`、`XposedHelpers` 全量辅助方法、
  `XSharedPreferences`（只读）。
- 每个分身独立的作用域与启用状态；模块配置页在对应分身内启动。
- 现代模块通过 `META-INF/xposed/java_init.list`、`module.prop`、`scope.list` 识别，不要求
  旧版清单元数据。使用官方 `io.github.libxposed:api:102.0.0` AAR，最低稳定 API 101，最高运行时 API 102；
  实验性 API 100 不是同一套二进制协议，不作为 101/102 模块接收。
- 现代接口：链式拦截、优先级、原方法／指定优先级调用、构造器和非虚调用、去优化、
  类静态初始化 Hook、异常保护模式、模块内同 ID 原子替换、`HookHandle.replaceHook`、入口级 `detach()`。
  替换不改变已经开始执行的调用快照；失效句柄不能卸载替代它的新 Hook。
- `onModuleLoaded` 在 guest 类加载前调用；`onPackageLoaded` 位于组件工厂构造前，
  `onPackageReady` 位于自定义类加载器创建后、Application 创建前。同一进程中后续加载的非宿主包也按包去重通知。
- 同时具有两种入口的 APK 只按现代协议加载一次；针对 API 102 的模块不可通过模块类加载器引用传统 API。

上述项目是实现范围，不等于已在所有设备或任意第三方模块上验证。当前验证状态见文末。

不支持（会给出明确说明，而不是静默失败）：

- **资源 Hook**。`XResources` 只是编译期占位，`XposedBridge.hookInitPackageResources` 会抛
  `UnsupportedOperationException`。
- **系统进程 / Zygote Hook**。运行时只注入 guest 进程。
- **特权远程配置／文件服务**。本实现是嵌入式框架，不设置 `PROP_CAP_SYSTEM` 或 `PROP_CAP_REMOTE`；
  远程接口按官方契约抛 `UnsupportedOperationException`，不是伪造成功。
- **模块热重载**。更新代码、修改开关或作用域后必须停止并重新打开受影响应用；
  本次没有接入 libxposed daemon/service 热重载协议。
- 原生取消 trampoline。模块自己调用 `unhook()` 会立即从 Java 回调列表移除相应 Hook，
  但 ART trampoline 与原方法备份保留到进程退出，避免使正在执行的备份失效。
- **x86 / x86_64 ARM 转译环境**。即使模拟器声明辅助 ARM ABI，其 ART 仍为 x86，不能用 ARM inline-hook 后端修改。
  管理界面和 guest 初始化都明确拒绝此环境；界面仍可在模拟器上测试。

## 界面流程

1. 先选分身。模块列表提供搜索、仅显示已启用，以及单一「添加模块」入口。
2. 可从手机、APK/APKS 或其他分身导入。已有手机模块可更新；导入前明确提示同包代码版本跨分身共享。
3. 点模块查看详情。启用一个没有作用域的模块时，先进入独立的作用域页面；支持搜索、开发者推荐应用、清空、静态作用域限制。
4. 「保存作用域」与「保存并启用」行为明确区分。未保存退出需确认，保存失败保留草稿；空作用域不能启用。
5. 停止并重新打开目标应用后查看加载报告。启用配置、入口加载、历史进程报告、重启要求与失败原因分别呈现。

导入目标分身在发起操作时锁定。模块更新后变为不兼容，也仍可关闭已开启的开关。

## 结构

| 位置 | 作用 |
| --- | --- |
| `xposed-runtime/` | 传统 API 兼容层、现代 `ModernXposedInterface` / `ModernHooks`、生命周期 `GuestPackageLifecycle` / `ModernModule`、统一解析器 `ModuleMetadata` / `ModuleEntries`、JNI 与 LSPlant 后端。 |
| `Bcore/.../core/system/xposed/` | 服务端：`BXposedManagerService`（配置、作用域、加载上报）、配置存储与编解码、模块检查器、调用方校验。 |
| `Bcore/.../app/BActivityThread.java` | 注入点：`prepareXposedModules(...)` 在 `createPackageContext` 前准备模块，监听真实 LoadedApk 阶段；`loadXposedModules(...)` 在 Application 创建前收尾。避免为已通知模块的 guest 重建自定义 ClassLoader。 |
| `app/.../view/list/XpModulesScreen.kt` / `XpModuleContent.kt` | 模块管理流程与可测试的详情／作用域组件。`XpModuleDataSource` 将异步状态与服务端实现隔开。 |
| `xposed-test-module/` / `xposed-test-target/` | 只用于 androidTest 的真实 API 102 模块、作用域内／外目标 APK；不会进入正式 APK。 |

模块列表由服务端按 Binder 调用方的 pid 反查身份后下发，guest 不能指定别人的分身；加载结果同样
按 pid 校验，避免伪造上报。

## 构建

`:Bcore` 依赖 `:xposed-runtime`；`:app` 的模块发现代码直接读取 `ModuleMetadata`，因此也显式声明
对 `:xposed-runtime` 的编译依赖（`implementation` 不会经 Bcore 暴露给宿主编译类路径）。APK 里会同时出现
`libnexbox_xposed.so`、`liblsplant.so` 和 `libc++_shared.so`（两个 ABI）。

| 组件 | 版本 |
| --- | --- |
| 编译 SDK | 37（官方 libxposed AAR 的 minCompileSdk 要求；minSdk 31 / targetSdk 35 不变） |
| Java | 21 |
| libxposed API | `102.0.0`，Maven Central 官方 AAR |
| NDK（`:xposed-runtime`） | `29.0.14206865` |
| CMake | `3.31.6` |
| Ninja | `1.12.1` |
| C++ 标准 | 23（LSPlant 使用 C++23 modules，因此 CMake 不能低于 3.28） |
| STL | `c++_shared`（`:Bcore` 仍为 `c++_static`，见下） |

`:Bcore` 继续使用 NDK `27.0.12077973` 与 ndk-build，两个模块各自 pin 自己的 NDK。
当前 AGP 8.13.2 会对 compileSdk 37 输出尚未验证的 SDK 警告；未通过隐藏警告或篡改 AAR 元数据绕过依赖约束。

CMake 与 Ninja 需要位于 `local.properties` 的 `cmake.dir` 指向的目录（默认
`D:\Android\Sdk\cmake\3.31.6`），即 `bin\cmake.exe` 与 `bin\ninja.exe` 同级。

## 已知风险

- **Dobby 被静态链进两个共享库**：`libblackbox.so`（Bcore 的 `Android.mk`）与
  `libnexbox_xposed.so`（本模块的 CMake）各自链接了同一份 `libdobby.a`。运行时侧有
  `-Wl,--exclude-libs,ALL` 与 `-fvisibility=hidden`，实测 `libnexbox_xposed.so` 不导出任何
  Dobby / xdl 符号；但 `libblackbox.so` 目前**导出** `DobbyHook` 与 18 个 `xdl_*` 符号。
  两个独立的 inline-hook 引擎各持 trampoline 记账，是潜在冲突点。
- **两套 C++ 运行时**：实测 `libblackbox.so` 导出 231 个 `std::__ndk1::*` 符号，而它用的是
  NDK 27 的 `c++_static`；`libc++_shared.so` 用的是 NDK 29。同一个进程里谁先被加载，
  就可能决定别的库绑定到哪一份 libc++。`libblackbox.so` 由 `NativeCore.init` 先加载、
  XP 库在 app 绑定阶段才加载，所以顺序上 libblackbox 在前。
  若 guest 里出现 `std::__ndk1` / `__cxa_*` 帧的 abort，优先怀疑这里。
- **抗检测开关**：`NativeCore.hideXposed()` 目前没有任何 Java 调用方，`hideXposedClass` 恒为
  `false`，所以不会误伤我们自己的 Xposed 类。**如果以后启用它**，必须先把
  `de/robv/android/xposed/` 之外的本项目类排除掉，否则模块加载会直接失败。

## 验证状态

前一轮验证（2026-09-21）：

- 已完成 JVM 测试及 Debug / Release（含 R8）构建。报告分别在
  `app/build/test-results/testDebugUnitTest/`、`Bcore/build/test-results/testDebugUnitTest/`、
  `xposed-runtime/build/test-results/testDebugUnitTest/`。
- API 测试覆盖入口文件边界、101/102 版本校验、传统元数据一致性、同 ID 替换、模块 ID 隔离、失效句柄、
  调用快照、异常保护、虚调用选择、传统与现代 Hook 混合调度、分身配置隔离。
  加载报告使用下发给该进程的模块配置快照，而非全局配置版本，其他分身的修改不会误报其需要重启。
- Android 15 x86_64 模拟器上 `XpModuleUiTest` **5 项通过**：真实管理页面的启用闭环／保存失败保留草稿、
  推荐作用域与搜索、静态作用域、退出确认、不兼容模块停用。Material 3 / Miuix 截图已人工检查，
  位于 `build/xposed-verification/xposed-ui/`，原始测试输出在 `build/xposed-verification/ui-tests.txt`。
- Release 映射中 `io.github.libxposed.api.XposedModule`、`XposedInterface`、`GuestPackageLifecycle`、
  `ModernModule`、`NativeBridge` 保留原二进制名称；arm64 LSPlant 已导出类初始化解析扩展。

续接验证（2026-09-22，Mi 10 Pro / Android 15 / 原生 arm64）：

- `ModernRuntimeIntegrationTest` **6 项通过并已复测**：真实 ART 方法 Hook、混合优先级、原子替换、
  构造器／非虚调用、类静态初始化、独立 API 102 APK 入口加载及返回值修改。
  最终复测输出在 `build/xposed-verification/native-tests-arm64-final-2026-09-22.txt`。
- `XpGuestIntegrationTest` **1 项通过**：真实服务端导入与启用，组件工厂构造前 Hook，
  自定义类加载器就绪，作用域外与另一分身不受影响，宿主不加载，关闭后重启还原。
  同次 `LauncherIntentTest` **3 项通过**，覆盖组件 Intent 无 package 限制、组件优先级与原 Intent 不被修改。
  加上 `XpModuleUiTest` **5 项通过**，在 USB 连接、解锁的真机上自动完成整组 **9 项测试，0 失败**，
  耗时 19.326 秒，无需手动启动中途的 Activity。
  完整原始输出在 `build/xposed-verification/app-tests-arm64-final-2026-09-22.txt`。
- 界面回归覆盖启用前选择作用域、推荐与搜索、静态作用域、未保存退出确认、保存失败保留草稿、
  不兼容模块关闭，以及 Material 3 / Miuix 两种风格。已检查本轮 4 张真机截图，
  位于 `build/xposed-verification/xposed-ui-arm64-final-20260922/`，未发现文字截断、控件重叠或保存按钮不可见。
- 修复了启动中转页只读取 `Intent.getPackage()` 的问题；仅设置显式组件的合法 Intent 也能启动 guest。
  两组界面测试通过 `XpForegroundHostRule` 在每个用例开始前准备前台宿主并检查锁屏；
  测试期间临时保持测试窗口亮屏，用例结束后还原。不修改 MIUI 后台启动权限或系统休眠设置。
- 本地 Xposed 运行时 JVM **36 项**、服务端配置 JVM **8 项**、应用模块状态 JVM **5 项**通过；
  Debug、Release（含 R8）、测试 APK 已重新构建。

全量 JVM 回归共 **208 项，205 项通过，3 项失败**（运行时 36/36、Bcore 58/60、应用 111/112）：

- `DeviceSpoofManagerTest.savingUneditedDraftKeepsAllPresetFields`：设备伪装测试的 Context 为 null。
- `DeviceSpoofManagerTest.randomizedIdentifiersHaveValidFormats`：同上。
- `StringResourceParityTest.everyStringIsReferencedFromSource`：`device_spoofing_random` 没有调用点。

这些失败已单独记录，没有修改设备伪装代码或屏蔽测试；Xposed 定向验证通过不代表全项目单测全绿。

1.0 首发基线重跑（2026-09-22）：当前工作区已包含后续测试夹具/文案整理，使用 `--rerun`
强制执行三组 JVM 测试，应用 112/112、Bcore 61/61、运行时 36/36，合计 **209 项全部通过**。
上面 3 项失败保留为此前验证的历史记录，不是 1.0 首发重跑结果；没有在本次发布中跳过或屏蔽测试。
签名、Release 构建及尚未复测的设备边界见 [1.0 发布说明](releases/1.0.md)。

**本轮 Xposed 收尾验证已完成。** 之前受锁屏和无线 ADB 中断影响的验证已由上述完整 USB 重跑补齐。
仍未覆盖 ARM 32 位、16 KB 页真机与完整 Android 12–17 设备矩阵；上述结果不代表任意第三方模块均兼容。

连接允许调试的 arm64 设备，**解锁并保持屏幕亮起**，使用 Java 21 并指定设备序列号运行：

```powershell
$env:ANDROID_SERIAL = '<arm64-device-serial>'
.\gradlew.bat :xposed-runtime:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=top.niunaijun.blackbox.xposed.ModernRuntimeIntegrationTest' --console=plain
.\gradlew.bat :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=com.nexbox.app.view.list.XpGuestIntegrationTest,com.nexbox.app.view.list.XpModuleUiTest,top.niunaijun.blackbox.app.LauncherIntentTest' --console=plain
```

Windows 上无线设备序列号含冒号时，AGP 的设备报告路径可能报 `Invalid file path`，此时没有执行任何测试。
可先 `:app:assembleDebug :app:assembleDebugAndroidTest`，安装两个 APK 后直接运行：

```powershell
adb -s $env:ANDROID_SERIAL shell am instrument -w -r -e class com.nexbox.app.view.list.XpGuestIntegrationTest,com.nexbox.app.view.list.XpModuleUiTest,top.niunaijun.blackbox.app.LauncherIntentTest com.nexbox.app.test/androidx.test.runner.AndroidJUnitRunner
```

无线 APK 传输若出现 EOF，可用 `adb push -Z` 禁用压缩，核对传输前后的 SHA-256，再 `adb shell pm install -r`；
测试 APK 另加 `-t`。始终检查 instrumentation 的最终测试统计，不能只看 ADB 的退出码。

端到端测试只创建空闲高编号的临时分身，验证分身代次与包列表所有权后才清理；
若测试模块包在已有分身中出现会拒绝覆盖。不会删除已有用户数据。

历史基线（2026-09-18，仅传统实现，不代表新增 API 102 的设备验证）：

- `:xposed-runtime:assembleDebug` 通过，两个 ABI 都产出 `libnexbox_xposed.so` 与 `liblsplant.so`。
- `:app:assembleDebug` 与 `:app:assembleRelease` 通过；R8 保留了
  `de.robv.android.xposed.*`、`XposedRuntime`、`ModuleEntries`、`NativeBridge`、
  `BXposedManagerService`、`BXposedManager`（consumer-rules 生效）。
- 单元测试：`ModuleEntriesTest` 10 项、`InstallResultTest` 6 项、`AppearanceRepositoryTest` 17 项全绿。
- 打包检查：两个 ABI 的 APK 中都含 `libnexbox_xposed.so`、`liblsplant.so`、`libc++_shared.so`、
  `libblackbox.so`。
- 所有打包的 `.so` 的 LOAD 段对齐均为 `0x4000`，满足 16 KB 页要求。
