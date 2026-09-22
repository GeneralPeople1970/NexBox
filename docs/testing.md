# 测试分工：NexBox 与 NexProbe

NexBox 负责宿主和虚拟化运行时；**独立测试 App 与 Xposed 测试模块统一在 NexProbe 项目维护**。
本仓库只有六个运行/构建模块，不再构建旧的独立测试 APK，也不自动读取相邻项目的产物。
NexProbe 不是 NexBox 的构建依赖，不会被嵌入正式 APK。

这是代码与职责的整理，不是 NexProbe 全量验收通过的声明。
完整功能矩阵在 NexProbe 项目的 `testing-1.0.md` 维护，这里不再复制一份。

## 本仓库保留什么

| 位置 | 验证范围 |
| --- | --- |
| `app/src/test/` | 宿主状态、设置、列表策略、导航、日志、字符串资源等纯逻辑 |
| `Bcore/src/test/` | 用户代次、资源命名空间、安装回执、文件清理与模块配置逻辑 |
| `xposed-runtime/src/test/` | 元数据解析、API 边界、Hook 链、替换、异常与隔离逻辑 |
| `app/src/androidTest/` | 宿主 Compose UI、日志导出、图标、设备目录、Parcelable 与只读服务恢复 |
| `xposed-runtime/src/androidTest/` | 不依赖模块 APK 的原生 ART Hook、构造器/原方法调用与类初始化 |

单元测试与宿主仪器测试不是独立调试 App，不应作为缓存删除。
`nexbox-gallery-stub` 是正式虚拟相册访客端，`xposed-runtime` 是正式 Hook 运行时，均必须保留。

`InstallReceiptParcelTest` 保留原安装集成测试中的纯 Parcelable 合约；
`DeviceCatalogIntegrationTest` 保留设备目录和档案生成检查；
`NativeHookIntegrationTest` 保留 5 个原生 Hook 用例，需要的配置只用临时元数据 ZIP 表达。
这些测试不安装 guest、不创建分身，也不加载测试模块代码。

## 已从旧测试 APK 流程移交的验收

以下原有端到端用例随旧测试工程移除，不再由本仓库自动执行。
NexProbe 及宿主 UI/ADB 编排需要覆盖这些场景，不能把“移除了旧测试”记作“已通过”：

| 范围 | 关键断言 |
| --- | --- |
| 安装与导入 | 重复包检查/取消不覆盖现有副本；确认才新建分身；单 APK 的 APKS 与错误包名处理 |
| 用户代次 | 旧代次不能安装、清数据、卸载或重命名同编号新用户；空用户回收不误删邻居 |
| 删除重建 | 文件、账号、设备身份、定位、相册、排序及冷冻规则不继承旧用户状态 |
| 系统资源清理 | 通知/渠道和 Job 的持久化归属可正确识别；清理不影响其他分身 |
| 设备设置 | 默认值、重置、eSIM/SIM 开关跨分身/代次隔离；未保存草稿、旋转、保存/重置闭环 |
| 模块加载 | 真实 API 102 APK 入口加载；组件工厂与自定义 ClassLoader 时序；宿主、作用域外、其他分身不受影响 |
| 模块停用 | 关闭模块后重启目标应用，行为恢复；加载报告与实际 guest 结果一致 |

旧实现可在 `v1.0` 标签中查阅，但不要重新把整套夹具工程加入当前构建。
原生 Hook 的方法级自测仍在本仓库执行，真实模块发现/加载与 guest 生命周期则由 NexProbe 验收。

## 构建与自测

使用 JDK 21 和 README 中列出的 SDK/NDK/CMake。以下命令不要求存在 NexProbe 文件夹：

```powershell
.\gradlew.bat :app:testDebugUnitTest :Bcore:testDebugUnitTest :xposed-runtime:testDebugUnitTest
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :xposed-runtime:assembleDebugAndroidTest
```

只有连接已授权调试的设备后才运行 `connectedDebugAndroidTest`。原生 Hook 用例要求真实 ARM ART，
不能用 x86 模拟器的 ARM 转译代替。编译测试 APK 不等于执行设备测试；测试必须核对最终统计。
Release 与本地 Debug 签名不同，不要为跑测试卸载含重要分身数据的既有应用。

## NexProbe 联动边界

1. 在 NexProbe 项目独立构建 probe/peer 和传统/现代 Hook 模块，使用明确版本的测试 APK。
2. 通过 NexBox 的正常安装和配置入口创建专属测试分身，按宿主、分身 A/B、作用域内外进行对照。
3. guest 身份不能仅凭应用自填标签认定；宿主记录用户编号、创建代次、包名与本次运行归属。
4. 删除、重建和权限等宿主动作仍需 UI/ADB 编排。NexProbe 内部的 API 读值不能独立证明宿主清理流程正确。
5. 只清理本次创建且已确认归属的合成资源；不清空已有用户、账号、相册、通知或日志。
6. 缺权限/硬件/服务、超时和异常分别记录，不能把跳过当作通过。

测试结果用 runId/caseId 关联，必要时同时收集 NexBox、NexProbe、AndroidRuntime/native 日志。
只采集必要时间窗口，报告默认脱敏、留在本地，不自动上传。

## 产物与发布

生成的截图、录像、日志、临时 APK 和 XML/HTML/JSON/Markdown 报告放在被忽略的 `build/`。
不要在文档中长期挂载临时路径或复制完整运行记录；发布说明只保留结论与适用边界。
`v1.0` 的正式附件和历史结论不随这次工程整理改变，见 [发布说明](releases/1.0.md)。
