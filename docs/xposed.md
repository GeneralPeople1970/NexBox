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

上述项目是实现范围，不等于已在所有设备或任意第三方模块上验证。自测与外部验收分工见文末。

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
| `xposed-runtime/src/test/` / `src/androidTest/` | JVM 逻辑与不依赖模块 APK 的原生 Hook 自测。独立测试模块和 guest 目标由 NexProbe 维护。 |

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

## 自测与外部验收

本仓库不再构建独立的 guest 或模块测试 APK，也不从邻接 NexProbe 目录自动复制 APK。
NexProbe 负责真实模块导入、作用域内/外与跨分身对照、guest 启动生命周期等端到端验收。
这是一项职责调整，不代表这些场景已经在 NexProbe 验证通过；移交范围见 [测试策略](testing.md)。

保留 JVM 对入口元数据、API 版本、调用链、优先级、原子替换、异常保护与配置隔离的回归。
`NativeHookIntegrationTest` 保留 5 个原生 ART 用例：混合 Hook 链、模块间替换隔离、
并发调用快照、原方法/构造器调用和类初始化。需要配置元数据时仅生成临时 ZIP，
不打包或加载测试模块代码，不创建虚拟用户。

编译测试包：

```powershell
.\gradlew.bat :xposed-runtime:testDebugUnitTest :xposed-runtime:assembleDebugAndroidTest
```

连接已授权调试的原生 ARM 设备并解锁后，才执行原生设备测试：

```powershell
$env:ANDROID_SERIAL = '<arm-device-serial>'
.\gradlew.bat :xposed-runtime:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=top.niunaijun.blackbox.xposed.NativeHookIntegrationTest' --console=plain
```

必须检查最终测试统计。编译测试 APK、JVM 通过或 x86 模拟器 UI 通过，均不能代替原生 ARM、
32 位和 16 KB 页设备验证。发布时的结论见 [1.0 发布说明](releases/1.0.md)。
