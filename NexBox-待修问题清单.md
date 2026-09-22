# NexBox 待修问题清单

来源：代码审查（15 条）+ 小米 10 Pro / Android 15 真机测试（2026-09-18）。
所有行号已对照当前工作区代码核对过。

标注说明：
- **【真机已复现】** = 在设备上实际观察到
- **【代码已核对】** = 逐行读代码确认，机制成立
- **【低置信】** = 机制成立但触发条件不确定

---

## A. 功能级（用户能直接感知的坏）

### A1.【真机已复现】MIUI 静默拒绝「读取应用列表」，应用选择器永远是空的

**这是当前最严重的问题**——用户报告「无法多开」在小米设备上的真实成因之一。

- 现象：首次安装 APK 后，`android.permission.QUERY_ALL_PACKAGES` 默认是**拒绝**的，
  而且 MIUI **不弹任何授权窗口**。表现为应用选择器扫描结果为空，永久显示
  「没有可克隆的应用」，用户完全无从得知原因，只会认为多开功能仍然是坏的。
- 位置：`app/src/main/java/com/nexbox/app/view/apps/AppPickerScreen.kt` 空状态分支
- 设备：小米 10 Pro，Android 15 / SDK 35（MIUI 特有行为）
- 验证命令：
  ```
  adb shell dumpsys package com.nexbox.app | grep QUERY_ALL_PACKAGES
  ```
  修复前 `granted=false`，手动在系统设置里授予后立刻恢复正常。
- **修复建议**：扫描结果为空时不要直接显示「没有可克隆的应用」。
  检测该权限，给一条可操作的提示 + 一个跳转到应用权限设置页的按钮。
  否则每个 MIUI 用户第一次装都会以为多开坏了。

### A2.【真机已复现】地图瓦片源在境内不可达

- 现象：虚拟定位页面地图区只有网格底纹，瓦片全部加载失败。
- 日志：
  ```
  W OsmDroid: IOException downloading MapTile: /12/2047/2051 :
    java.net.ConnectException: Failed to connect to a.tile.openstreetmap.org/148.163.48.215:443
  ```
- 位置：`app/src/main/java/com/nexbox/app/app/App.kt` 的 `configureOsmdroid()`
- 说明：`Configuration.userAgentValue` 的修复**是有效的**——修复前 osmdroid 的
  `TileDownloader` 会在发出任何 HTTP 请求之前就返回 null，现在请求真的发出去了
  （日志有 `TrafficStats.tagSocket`，缓存库 `cache.db` 在增长）。卡在网络层：
  `tile.openstreetmap.org` 的 DNS 被投毒（解析到 `199.59.149.230` 这类无关 IP），
  ICMP 能通但 443 握手被阻断。同一网络下从开发机 `curl` 也超时。
- **修复建议**：默认 Mapnik 源在境内不可用，需要接入境内可访问的瓦片源
  或做成用户可配置。注意各家坐标系不同（GCJ-02 vs WGS-84），换源时坐标要一起处理。

### A3.【代码已核对】安装失败会被报成成功，导致静默丢失

- 位置：`app/src/main/java/com/nexbox/app/view/main/NexBoxLoader.kt:315-320`
- 机制：`requestInstallPackage` 直接返回 `BlackBoxCore.get().installPackageAsUser(file, userId).success`。
  但 Bcore 的 `InstallResult.success` **字段默认值就是 `true`**
  （`Bcore/.../entity/pm/InstallResult.java`），而
  `BPackageManagerService.installPackageAsUserLocked` 的 `catch (Throwable t) { t.printStackTrace(); }`
  会直接落到 `return result;` —— 返回的正是这个默认成功的实例。
- 影响：沙盒内应用发起安装时，失败会被当成成功，既不装进沙盒，也不会回退到系统
  安装器（那段兜底逻辑在返回 true 时不会走）。整个 intent 被静默吞掉。
- **修复建议**：不要依赖 `success`。改为校验 `installResult.packageName` 是否非空，
  或者推动 Bcore 侧把它改成显式赋值。

### A4.【真机已复现】关闭搜索不清空关键词，列表被静默过滤

- 位置：`app/src/main/java/com/nexbox/app/view/apps/AppPickerScreen.kt:147`
  以及 `app/src/main/java/com/nexbox/app/view/apps/AppsScreen.kt:218`
- 代码：`IconButton(onClick = { isSearchActive = !isSearchActive })` —— 只翻转开关，
  从不重置 `query`。
- 实测：输入 `hook` 过滤出 3 个应用 → 点 X 关闭搜索 → 标题栏恢复正常，
  但列表仍然只剩那 3 个。界面上没有任何提示，用户不知道有 90 多个应用被藏起来了。
- **修复建议**：关闭时一并 `query = ""`。

### A5.【代码已核对】虚拟定位的「全局」是进程级共享，不按分身隔离

- 位置：`app/src/main/java/com/nexbox/app/data/FakeLocationRepository.kt:42-61`
- 机制：`applyGlobalLocation` 调用 `BLocationManager.setGlobalLocation()`，而
  `BLocationManagerService` 里是一个 `private final BLocationConfig mGlobalConfig`
  —— **单个进程级实例，不以 userId 为键**。然后对每个已安装应用设 `GLOBAL_MODE`。
- 影响：给分身 A 设坐标会改掉分身 B 的坐标，N 个分身互相覆盖。
  （真机已确认这段代码路径确实执行：`setGlobalLocation loc=BLocation{39.9042, 116.4074}`
  + `applyGlobalLocation userId=0 applied=1 failed=0`。）
- **修复建议**：改用每包独立的 `OWN_MODE`（改坐标时遍历该分身的应用逐个
  `setLocation` + `setPattern(OWN_MODE)`），代价是改坐标从 O(1) 变成 O(应用数)。
  或者推动 Bcore 把 `mGlobalConfig` 改成按 userId 分键。

### A6.【代码已核对】图标可能永久消失，且本进程内不再恢复

- 位置：`app/src/main/java/com/nexbox/app/util/MemoryManager.kt:21,48-49`
  + `app/src/main/java/com/nexbox/app/data/AppsRepository.kt`（`mHostPreviewLoaded`）
- 机制：`shouldSkipIconLoading()` 在内存占用 ≥ 75% 时返回 true 跳过图标加载。
  但 `ActivityManager.getMemoryInfo` 报的是**物理内存占用**，Android 会把可回收的
  页缓存算作已用——普通手机日常就会命中这个阈值。
  更麻烦的是宿主扫描结果被 `mHostPreviewLoaded` 缓存，图标一旦没加载就**本进程内
  永远不会重新加载**，用户看到的是没有图标的应用列表。
- **修复建议**：提高阈值，或改用 `memoryClass` / `isLowRamDevice` 判断，
  或者不要在扫描阶段决定图标，改成列表项懒加载。

### A7.【代码已核对】摇杆写入的坐标没有任何地方会读取

- 位置：`app/src/main/java/com/nexbox/app/app/rocker/RockerManager.kt:165`
- 代码：`BLocationManager.get().setLocation(userId, packageName, newLocation)`
- 全项目 `OWN_MODE` **只出现在一句注释里**（`FakeLocationRepository.kt:15`），
  没有任何代码设置它。而 `BLocationManagerService.getOrCreateConfig` 的默认
  pattern 恒为 `CLOSE_MODE` → 返回 null。
- 影响：摇杆写完位置的下一秒就被丢弃，功能完全不工作。
- **修复建议**：写完 `setLocation` 后补 `setPattern(userId, packageName, OWN_MODE)`。

---

## B. 会造成困惑或错误结果

### B1.【代码已核对】首次扫描期间显示「没有可克隆的应用」

- 位置：`app/src/main/java/com/nexbox/app/view/list/ListViewModel.kt:53-56`
- 机制：`loadForUser` 先 `ensureHostPreviewLoaded()`（全量扫描宿主 APK 的 ABI，很慢），
  之后才调 `getInstalledAppList()` —— 而**只有后者会设置 `loadingLiveData = true`**。
  所以整个首次扫描期间 `loading=false` 且列表为空，界面显示空状态而不是加载中。
- 真机上这一屏确实出现过（当时叠加了 A1 的权限问题）。
- **修复建议**：进 `loadForUser` 就先置 `loadingLiveData = true`。

### B2.【代码已核对】`clearLocation` 丢弃失败结果，界面谎报已关闭

- 位置：`app/src/main/java/com/nexbox/app/view/fake/FakeLocationScreen.kt:205-212`
- 代码：`withContext(Dispatchers.IO) { repo.clearGlobalLocation(userId) }` 的 Boolean
  返回值被丢弃，随后无条件 `enabled = false` + 弹出「已关闭」Toast。
- 影响：Bcore 定位服务不可达时，切换器显示已关闭、实际坐标仍然生效。
- **修复建议**：按返回值分支，失败时提示并保持开关状态。

### B3.【代码已核对】`onSuccess` 在 `scanUser()` 之前触发，分身可能在回调后被回收

- 位置：`app/src/main/java/com/nexbox/app/data/AppsRepository.kt:445` vs `:449`
- 机制：`onSuccess?.invoke()` 在 `scanUser()` **之前**执行，而 `scanUser()` 会删掉
  空分身。应用选择器在 `onSuccess` 里回调 `onInstalled(userId)` 让主界面切过去，
  如果这个分身随后被 `scanUser()` 回收，主界面就切到了一个已经不存在的 userId。
- **修复建议**：把 `onSuccess` 挪到 `scanUser()` 之后。

### B4.【代码已核对】分身 id 被回收后，定位开关会串到新分身上

- 位置：`app/src/main/java/com/nexbox/app/data/FakeLocationPrefs.kt:24-26`
- 代码：key 是 `enabled_$userId` / `lat_$userId` / `lon_$userId`，纯按数字 id 存。
- 影响：分身被删、Bcore 把同一个 id 分配给新建的分身时，新分身会继承旧的
  「已开启虚拟定位」状态和旧坐标。
- **修复建议**：随分身销毁时一并清理 pref，或在 key 里带上分身创建时间戳。

### B5.【代码已核对】`catch (e: Exception)` 吞掉协程取消

- 位置：`app/src/main/java/com/nexbox/app/view/apps/AppsScreen.kt:173`
- 影响：`CancellationException` 被当成普通异常捕获，协程取消时仍会写
  `errorMessage` / `appsList`，可能造成离开页面后仍有状态更新。
- **修复建议**：catch 里先 `if (e is CancellationException) throw e`，或改用
  `runCatching` + 显式重抛。

### B6.【代码已核对】README 描述与实际能力不符（虚拟定位部分）

- 位置：`README.md:28`
- 原文：「**虚拟定位**：基于 OSMDroid 地图，可为整个沙盒或**指定应用**配置虚拟位置。」
- 实际：没有任何「指定应用」的配置入口，只有全局（而全局本身还有 A5 的问题）。
- **修复建议**：改掉「指定应用」，或者把该功能做出来。

### B7.【低置信】列表元素为 null 时，catch 块内二次 NPE 会清空整个列表

- 位置：`app/src/main/java/com/nexbox/app/data/AppsRepository.kt`
  （`getVmInstallList` 的 `forEachIndexed` 内层 catch + 函数外层 catch）
- 机制：每个元素包在 try/catch 里，但 catch 块自身引用了
  `applicationInfo.packageName`；若 `applicationInfo` 为 null，catch 内再次 NPE，
  逃逸到外层 catch → `appsLiveData.postValue(emptyList())`，整个列表被清空。
  当前代码已有 `packageName.isNullOrBlank()` 守卫，但没有 `applicationInfo != null` 守卫。
- **修复建议**：加一个 `?: return@forEachIndexed`。

---

## C. 无障碍与死代码

### C1.【代码已核对】返回按钮的 contentDescription 用了「取消」

- 位置：`app/src/main/java/com/nexbox/app/ui/components/NexBoxComponents.kt:82`
- 代码：`contentDescription = stringResource(id = R.string.cancel)`
- 真机上用 `uiautomator dump` 验证过，读屏软件会把这个返回键念成「取消」。
- **修复建议**：新增一个「返回」字符串。

### C2.【代码已核对】`getAvailableMemory` 零调用

- 位置：`app/src/main/java/com/nexbox/app/util/MemoryManager.kt:34`
- 该函数有完整实现，但全项目没有任何调用点。要么接进
  `shouldSkipIconLoading` / `isMemoryCritical`，要么删掉。

---

## 附：已失效，不用管

- ~~`ApkInstallImportActivity` 的 `!shown` 分支不可达~~ —— 该文件已被重写为
  `NexBoxImportScreen` + `importModel`，原问题不存在了。

---

## 建议的修复顺序

1. **A1**（MIUI 权限兜底）—— 影响每一个小米用户的首次体验
2. **A2**（换瓦片源）—— 唯一一个「功能完全不可用」的项
3. **A3**（安装失败误报成功）—— 数据静默丢失，排查成本高
4. **A4 / A7 / B1 / B2** —— 都是小改动，但直接影响「功能是不是坏的」的判断
5. **A5 / A6** —— 涉及语义或阈值的设计决定，需要先定方案
6. 其余按需
