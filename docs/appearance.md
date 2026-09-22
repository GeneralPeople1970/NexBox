# 外观适配 / Appearance

NexBox 的外观适配仅影响宿主界面，不更改沙盒应用、虚拟化逻辑或 XP 运行时。

最新适配说明见文末「MD3 风格隔离」。下方各轮记录对应当时的 APK；`build/debug/` 和 `build/release/`
会被后续构建覆盖，不应将旧轮次的哈希或测试结果套到同名的新包上。

## 使用方式

外观与沙盒在设置首页按小标题直接分组；沙盒各行直接进入对应功能，「关于」进入二级页面。
当前工作区的运行环境与运行日志保留其独立入口，本轮用户管理修改不撤销这些后续页面调整。
Miuix 设置首页使用随内容滚动的 36sp 大标题和 12dp 水平边距；主页通过 `HomeHeader` 保留相同的
品牌大标题。MD3 的主页和设置页使用原生 `LargeTopAppBar`，展开 28sp、折叠 22sp，随内容滚动折叠；
设置内容水平边距为 16dp。两种风格搜索时均收为输入行；应用选择页及功能子页继续使用共享紧凑顶栏。
「关于」顶部展示应用图标与实际版本号，下方提供检查更新占位、源码和三级开源许可入口。新安装的默认值是 Material 3、跟随系统、液态玻璃关闭。

- 界面风格：Material 3 或 Miuix。导航、设置行、按钮、开关、输入框及弹窗通过共享适配组件使用对应风格。
- 颜色模式：跟随系统、浅色或深色，两种界面风格均可使用。
- 液态玻璃：独立开关，可搭配任一风格。切换风格或颜色模式不会覆盖玻璃偏好。

两套皮肤的配色规则是：**MIUIX 模式下 Miuix 调色板是色彩角色的唯一来源，MD3 模式下 NexBox 调色板是。**
共享 facade 通过 Material 色角色桥接读取当前皮肤，Miuix 原生控件读取同一个 provider 的原生色；
Material 3 缺失的禁用态角色由 `LocalNexBoxExtendedColors` 按当前皮肤统一提供。
Miuix 没有 `tertiary`、`surfaceDim`、`surfaceContainerLow/Lowest` 等角色，在 `Theme.kt` 里就近用同族替代。
字体亦以当前皮肤为准：MD3 使用 NexBox `Typography`，Miuix 保留 `defaultTextStyles()`，再反向桥接为
`MiuixTypography` 供共享 facade 使用。不能把 Miuix 的标题 / 正文强行缩成 MD3 的标签字号。
反过来也不能给 MD3 强加 Miuix 的大标题、加粗设置文字或无图标行布局。MD3 使用 Material 字体刻度：
`titleLarge` 为常规字重 22sp，`titleMedium` 为中等字重 16sp。

`MiuixTheme` 不只提供颜色，还会覆盖 Foundation 的 `LocalIndication`。根主题在进入它之前捕获
Material ripple，并在最内层按当前皮肤恢复正确的 indication，防止 `clickable` / `combinedClickable`
在 MD3 下渲染 Miuix 按压反馈。两套 provider 始终处于稳定的 composition 位置，切换风格不重建页面。

色名按组件用途映射，不能机械照搬：Miuix 原生 Scaffold 用 `surface` 作页面基底，因此桥接到
Material 的 `background/onBackground`；Miuix 默认卡片用 `surfaceContainer`，Material 3 卡片仍用
`surfaceContainerHigh`。这样 Miuix 浅色是浅灰页底/白卡，深色是黑页底/深灰卡。Miuix 部分容器
ARGB 相同，默认中性卡的正文色显式用 `onSurface`，避免 `contentColorFor` 按等值匹配到次要文字色。
设置行本身透明，继承所属卡片或弹层的底色。

圆角与不透明度 token 统一在 `ui/theme/Shapes.kt`（`NexBoxShapes` / `NexBoxAlpha`），
Material 原生控件优先使用自身 `Defaults` 和 `MaterialTheme.shapes`，不要在调用点硬编码几何。
MD3 普通卡和设置卡均为原生 medium（12dp）；Miuix 保留普通卡 16dp、设置卡 20dp。
`LocalSettingsLayout` 只标识设置场景，隐藏图标、取消分隔线和额外行距仅在 Miuix 分支生效。
MD3 菜单和 FAB 同样使用库默认形状，不借用 Miuix 控件圆角。

外观切换由 Compose 状态驱动，不调用 `AppCompatDelegate` 重建 Activity。导航与页面状态位于稳定的宿主/布局节点，外观偏好不应重置当前分身、输入或滚动位置。

English: The **Appearance section of Settings** offers independent interface, color-mode, and glass choices. Defaults are **Material 3 / follow system / glass off**. Appearance changes are host-only and do not enable or disable the separately integrated XP runtime.

## 液态玻璃的承载范围与行为

**液态玻璃不是第三套皮肤，而是一种材质能力，且只作用于底栏。** 顶栏、侧边导航栏、
浮动按钮、内容卡片都不使用玻璃，始终是不透明表面。

底栏在两种状态下的形态，对照 [images/style-showcase](images/style-showcase/) 里成对的
`*-glass-off` / `*-glass-on` 截图：

| | 液态玻璃关闭 | 液态玻璃开启 |
| --- | --- | --- |
| 形态 | 贴边满宽，使用各皮肤的不透明导航栏 | 居中收拢的 64dp 胶囊；每项至少 76dp、内边距 4dp，两个短标签总宽 160dp；底部距系统导航栏 12dp |
| 材质 | 不透明表面色 | 模糊并折射身后内容，半透明底色 + 高光边 |
| 内容避让 | 相同 | 相同 |

**内容底部避让始终按普通栏与玻璃栏的最大占位计算**
（`max(navigationHeight, navBarHeightGlass + navGlassVerticalGap * 2)`，目前为 88dp，另加系统导航 inset），
两种形态都落在这一占位之内，所以开关玻璃不会让内容跳动。底栏自身的形态随玻璃切换是有意为之，参照设计
即如此；被否掉的旧行为是内容避让跟着一起变，那会让整页内容位移。

避让是**滚动内容的内边距**，不是给内容区裁掉一条：页面用
`Modifier.verticalScroll(...).padding(innerPadding)`（或 `LazyColumn` 的 `contentPadding`），
padding 落在滚动区内，因此列表滚到中间时内容确实从底栏身后穿过。这是玻璃能被看见的前提——
如果页面把 padding 加在滚动容器外面，底栏背后永远只有空白背景，模糊一片纯色等于没有玻璃。

### 观感由三件事共同决定

液态玻璃在滑动时之所以看得出「玻璃」，是底色、模糊、边缘三者同时成立，缺一不可：

| 参数 | 值 | 不这么做会怎样 |
| --- | --- | --- |
| 底色不透明度 | 当前皮肤 `surfaceContainer` × 0.40 | 0.76/0.82 时模糊结果被底色冲淡成一片纯色；容器色也应与页底色区分 |
| 模糊半径 | `NexBoxGlassEffect.blurRadius = 6.dp`，叠加 `vibrancy()` | 收拢后的底栏保留经过内容的色块与层次，避免过度模糊成均匀灰色 |
| 折射带宽 / 位移 | `refractionHeight = 4.dp` / `refractionAmount = 8.dp` | `lens()` 第一参数是边缘作用带宽，不是位移；旧值 12dp / 18dp 会形成过宽的内圈 |
| 边缘高光 | `NexBoxGlassEffect.rimWidth = 0.5.dp` + `NexBoxAlpha.glassRim*` | 顶亮底暗，裁剪在轮廓内；显式关闭 Backdrop 默认高光，避免双描边 |
| 阴影 | 10dp 半径、向下 2dp，浅色黑 10% / 深色黑 20% | 使用轻量悬浮阴影，避免 Backdrop 默认 24dp 的宽灰晕 |

采样是逐帧的：`recordNexBoxBackdrop()` 记录的那一层由滚动内容每帧重绘，`drawBackdrop`
每帧重新取样。这只解决「列表滚动时背景更新」，**不会自动实现底栏拖动**；拖动导航由下面的
独立交互组件负责。

### 跟手导航与按压反馈

玻璃开启时使用 [NexBoxLiquidNavigationBar](../app/src/main/java/com/nexbox/app/ui/components/NexBoxLiquidNavigationBar.kt)，
关闭时保留各自的原生导航栏。轨道高 64dp、内边距 4dp，短标签每项 76dp、选中胶囊 76×56dp。
不再对两项底栏使用 `fillMaxWidth()`。长翻译 / 大字体按实际文字宽度适度扩展，受可用宽度限制；
默认两个标签为 160dp。标签 11sp / 14sp 行高、图文间距 1dp。配色继续由当前皮肤提供。

- 点击、键盘与无障碍选择保持可用；横向拖动越过 touch slop 后才消费手势。
- 拖动中只更新连续位置并提供按压放大、折射和弹性形变，不反复切换路由；松手吸附最近项，
  仅在目标不同的时候导航一次。未过最近项阈值、边缘外拖、取消手势都不切页。
- 指示器位置随当前导航状态同步；返回或程序化选中更新、布局尺寸/RTL 变化会取消旧手势。
- 手势只挂在固定底栏，不挂在整页或移动中的指示器上，不接管页面纵向滚动、地图手势或系统返回。
- 另录制一个**无点击、无焦点、无可访问语义**的主题色图标/文字层供指示器采样，避免重复触发。
  按压形变放在 Backdrop 的 `layerBlock` 内，防止采样背景跟着整体错位缩放。
- 静止时文字和图标清晰；按压时只有选中透镜内出现短暂放大/折射反馈，点击区域尺寸不缩小。
- 按压镜片约 1.39 倍、录制的图标文字约 1.2 倍，底轨扩张约 16dp；拖动时整栏最多 4dp
  弹性位移，释放后回中。触摸检测始终在未变换的轨道上；缩放经 Backdrop `layerBlock` 传入，
  避免将外层缩放误当成采样源位移。
- 主页图标在普通底栏、玻璃底栏和宽屏侧栏均复用品牌单色路径，并裁去启动器安全区留白；
  24dp 图框内主体约 20dp，详见 [branding.md](branding.md)。

交互观感及几何对照了模拟器内 InstallerX Revived 与用户提供的源码。实现独立编写，采样方式
参考已锁定的 Apache-2.0 Backdrop 1.0.6 Catalog，不复制 InstallerX 的 GPL 代码。
新版 InstallerX 的 Miuix 模块拆分、工具链与本项目不同，本次不为几何和交互适配升级整套依赖。

| 环境 | 行为 |
| --- | --- |
| 玻璃关闭 | 普通不透明表面，不记录玻璃背景层 |
| Android 12 / 12L，API 31–32 | 背景模糊、色调与高光兼容效果，不使用运行时着色器折射 |
| Android 13 及以上，API 33+ | 在支持采样的表面上增加折射效果 |
| 地图、视频、SurfaceView、独立弹窗等无法可靠采样的内容 | 不跨原生视图或窗口采样，回退到清晰的普通表面；不会更改已保存的玻璃开关 |

浮动按钮曾使用玻璃，实测其采样位置偏离控件实际所在区域——由按钮中心色反推出的采样源接近
黑色，而它背后其实是浅色空白页，于是渲染出一块偏暗的渐变，看上去像控件重影。小控件上模糊
本就没有观感收益，因此移除。

采样不可靠的页面按三级关闭，各自只有一个归属地：

| 层级 | 位置 | 用途 |
| --- | --- | --- |
| 路由级 | `NavDestination.routeAllowsGlass()` | 原生 MapView 等无法采样的页面。规则同时覆盖页面内容与导航外壳——导航栏是内容的兄弟节点，页面内的 `CompositionLocal` 覆盖不到它 |
| 窗口级 | `AdaptiveComponents` 的对话框 / 底部弹窗 | 独立窗口采样不到主窗口背景，两套皮肤的分支都已关闭 |
| 宿主级 | `NexBoxAppearanceHost(glassAllowed = false)` | 相册预览、用户选择器等独立宿主窗口 |

新建 AndroidView/视频页面时应在路由表登记，而不是在页面内单独提供 `LocalGlassAllowed`。

English: API 31–32 uses compatible blur/highlights; API 33+ supports refraction. Native maps, video and separate windows opt out without changing the saved glass preference.

## 设置界面的文案与选择行

设置页使用单一滚动容器，外观、沙盒与运行环境分别由可复用组件提供内容。沙盒功能从设置页直接进入，
仍由导航层传递当前用户 ID。「关于 → 开源许可」保留二级、三级层级。

**文案**

- 行标题保持简短；分组标题与功能页标题复用已有资源。
- 沙盒和运行环境用一句话说明功能；外观与关于避免重复标题的描述。检查更新保留未开放提示。
- 英文、简体、繁体三套 `values*/` 的键必须完全一致。漏一条不会编译失败，只会静默回退成英文，
  所以由 `StringResourceParityTest` 在 JVM 测试里钉住三个方向：缺翻译、键名抄错、
  删了调用点留下的孤儿字符串。

**选择行**

枚举型设置项（界面风格、颜色模式）用
[NexBoxPickerRow](../app/src/main/java/com/nexbox/app/ui/components/NexBoxPicker.kt)：
当前值显示在行右侧，点开是就地弹出的选项菜单，选中项用主题色加勾选标记
（对照 [images/style-showcase](images/style-showcase/) 的 06 / 07）。

**不要用居中的 AlertDialog 做这类选择**。MD3 使用原生 `DropdownMenu`，Miuix 使用
`WindowDropdown` 同套原生组件与窗口弹层（另补键盘和选中语义）。两个分支都以右侧当前值 / 箭头
为锚点、按逻辑 End 对齐，并由库处理窗口边界；不可用整行的左下角或硬编码负偏移充当锚点。
这修正了旧版菜单跳到左侧、遮住下一行的问题。Miuix `WindowListPopup` 无需给 Material Scaffold
另装 `PopupHost`，且继续使用当前的 Miuix provider，不会引入第三套配色。

应用选择页向 `NexBoxTopAppBar` 传 `title`，仅搜索时传 `titleContent`；主页使用独立 `HomeHeader`，
不让品牌大标题的布局改变其他页面的返回与动作按钮。
不能为了显示普通文字绕过原生顶栏；自制搜索行也不能额外加 16dp 水平边距，否则返回键 / 动作按钮
会在进入搜索时横移。应用选择页标题简化为「选择应用」，给搜索、文件安装、刷新三个动作留足空间。

**分类名**：`settings_category_permission` 是「运行环境」而不是「权限」。这一项下的两行
（隐藏 Root、应用冷冻）都不是应用权限，叫「权限」会让找系统权限设置的用户点进来扑空。
沙盒与运行环境的分工是「沙盒内应用看到什么」与「容器自身怎么跑」。

## 偏好存储与升级

`AppearanceRepository` 沿用 `app_prefs`，分别保存 `appearance_ui_style`、`appearance_theme_mode`、`appearance_liquid_glass`。每次写入只更改对应键，不清空其他设置。

仅在新的颜色模式键不存在且旧 `dark_mode` 是有效布尔值时迁移：`true` 对应深色、`false` 对应浅色。没有旧键的新安装继续跟随系统；已有新键优先，未知或类型损坏的值单独回退到安全默认值。

读取采用单次快照，写入与状态发布串行化。`SharedPreferences.apply()` 在内存中即时生效并异步落盘；同步存储异常保留原选择并通知设置页。此 API 不报告后台磁盘写入结果，因此错误提示不构成磁盘提交保证。

## 依赖与许可证

| 库 | 使用版本 | 许可证 |
| --- | --- | --- |
| [Miuix](https://github.com/compose-miuix-ui/miuix/tree/v0.8.6) | `top.yukonga.miuix.kmp:miuix:0.8.6` | Apache-2.0 |
| [AndroidLiquidGlass / Backdrop](https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6) | `io.github.kyant0:backdrop:1.0.6` | Apache-2.0 |

三个界面库的离线资料在 [reference/](reference/)（另含 Material 3）。它们是**库的完整能力说明，
不是本项目的规范**，部分 API 可能比锁定版本更新——引用前先核对 `gradle/libs.versions.toml`。
已知偏差记在 [docs/README.md](README.md)。

两个版本的上游 LICENSE 原文均随 APK 打包，可在「设置 → 关于 → 开源许可」离线展开并复制；网页只在点击源码按钮时打开。固定 commit、原始许可证链接和归属记录见 [SOURCES.txt](../app/src/main/assets/licenses/SOURCES.txt)。更新库版本时需同步核对并更新许可证，不应仅沿用主分支当前文本。

XP 运行时（`:xposed-runtime`）现已接入构建：`:Bcore` 依赖该模块，guest 进程在建立 ClassLoader 之后、创建 Application 之前加载模块。界面风格与 XP 运行时相互独立，两者互不影响。其范围与验证状态见 [xposed.md](xposed.md)。

Miuix 的窗口级对话框使用 NavigationEvent API，因此宿主显式依赖 Activity Compose 1.12.4，以提供对应的返回事件 owner，不能降回旧的 1.10.x 隐式依赖。

## 验证建议

纯单元测试覆盖默认值、旧键迁移、损坏值回退、各设置独立性、失败重试和并发写入：

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests com.nexbox.app.data.AppearanceRepositoryTest
```

在 API 31 与 API 33+ 设备上分别检查两种风格 × 玻璃开关 × 三种颜色模式；重点检查当前导航/分身/输入/滚动位置、返回栈、旋转和重启恢复、软键盘遮挡、窄屏与横屏，以及地图和视频的无采样回退。截图和真机视觉验证应与 JVM 测试结果分别记录。

## 本次验证记录（2026-09-18）

- `:app:assembleDebug`、`:app:assembleRelease`、`:app:testDebugUnitTest`、`:app:assembleDebugAndroidTest` 均完成；Release 包含 R8 混淆和 Compose 映射产物。
- 外观设置的 17 项 JVM 测试通过，0 失败、0 错误。
- 5 项 Compose 仪器测试已编译并打包，覆盖 8 种亮暗/风格/玻璃组合、颜色对比、基本交互、状态保留和恢复。当前无 ADB 设备或 AVD，因此没有执行这些设备测试，不将编译通过视为视觉验证通过。
- 双 ARM ABI 及通用版的 6 个 Debug/Release APK 均通过签名与 `zipalign -c -P 16 4` 检查；通用包仅包含 ARM 原生库，不包含 XP/LSPlant 运行时。
- 三个 arm64 原生库的 ELF LOAD 段对齐均为 `0x4000`；这仅为静态对齐检查，不能代替 Android 15/16KB 环境实测。
- 两份界面库许可证和来源说明已随全部 APK 打包。APK 位于 `build/debug` 与 `build/release`，设备测试包位于 `app/build/outputs/apk/androidTest/debug`。

## 本次验证记录（2026-09-19）

在 MuMu 模拟器（Android 15 / SDK 35 / x86_64 + ARM 转译层，设备序列号 `127.0.0.1:7555`）上装了
arm64-v8a Debug 包，按「皮肤 × 玻璃 × 页面」实际截图核对，不再是纯编译验证。分两轮：

**第一轮**——圆角与透明度收进 `Shapes.kt`；Miuix 皮肤补全色角色映射、统一禁用态来源与文字层级、
修好开关关闭态轨道、把 tab row 改成真正的分段控件；底栏改为「主页 / 设置」；设置拆成四个二级
分类页（含新增的「关于」页）。

- `:app:testDebugUnitTest` 69 项通过（0 失败 0 错误），其中新增 `NavDestinationTest` 5 项
  钉住「二级路由必须挂在主标签页前缀下」。
- 逐像素核对：Miuix 下卡片裁剪圆角与绘制圆角不再不一致（此前 `clip(20dp)` 与 `MiuixCard`
  自绘的 16dp 不一致）；开关关闭态轨道恢复可见。
- 浮动按钮的玻璃采样位置错误，已移除其玻璃（详见上文）。

**第二轮**——按参照效果图与 `reference/` 下的库资料重构：

- 玻璃的承载范围收窄为**仅底栏**：顶栏与侧边导航栏改为不透明。
- 底栏按参照实现为「关闭=贴边满宽 / 开启=浮起胶囊」，内容避让恒定。
  第一轮曾把底栏几何做成与玻璃完全无关，那是误判——参照设计里底栏形态本就随玻璃切换，
  真正的问题只是内容避让跟着变。本轮只固定内容避让。
- 文案精简：移除「设备伪装」行副标题以统一排版，`NexBox 相册`→`相册管理`、
  `Xposed 模块管理`→`模块管理`、`关于 NexBox`→`关于`、`权限与运行控制`→`权限管理`，
  各分类副标题统一为一行短句。
- 当时将 `vibrancy()` 误记为锁定版本不存在；2026-09-19 本轮重新核对版本化源码
  `effects/ColorFilter.kt` 与实际 Gradle 缓存 AAR 后确认 1.0.6 提供该 API。本次效果无需它，
  也无需升级依赖；不要再用“没有独立的 Vibrancy.kt 文件”判断 API 缺失。

尚未验证：仪器测试（`app/src/androidTest`）仍未在设备上执行；相册预览、虚拟定位等页面的
玻璃例外路径未逐一截图；Miuix 深色模式下的对比度未逐项核对；宽屏（≥600dp）下的侧边导航栏
在移除玻璃后的观感未实测。

**第三轮**——按新增的两张参照图（06 选择行 / 07 弹出菜单）与「液态玻璃要能看出在滑动」重做：

- **玻璃在滑动时可见**。此前底色不透明度 0.76/0.82，模糊结果被底色冲淡成一片纯色，
  底栏看起来就是一块灰板；现在 0.36/0.54，并补上顶亮底暗的边缘高光。实测做法：在应用
  选择页按住列表缓慢拖动，拖动中截图（`input swipe` 放后台跑、`screencap` 同时抓），
  可以看到 MT 管理器、MT 终端扩展包、「已安装」徽标的模糊影像从胶囊身后穿过。
  两套皮肤与深色模式各验一次。
- **枚举型设置项改为选择行**。界面风格与颜色模式的 AlertDialog 换成 `NexBoxPickerRow`，
  当前值显示在行右侧，点开就地弹出菜单；已截图核对菜单外观与 07 一致。
- **文案重写**，覆盖设置树全部界面与中英日三套 `values*/`：
  - 分类名「权限管理」→「运行环境」，落地页四个分类名拉齐，副标题统一为一行短句。
  - `nexbox_gallery_title` 由「NexBox 虚拟相册」改为「相册管理」——左侧导航行早已改名，
    但页面顶栏标题漏改，进去仍是旧文案。
  - `auto_freeze_toggle_*` 一组四条纹理由三个语义不同的位置复用（设置行标题、设置行副标题、
    GMS 页的「服务是否已开启」状态），GMS 页因此显示「自动冷冻已关闭」。按用途拆成
    `auto_freeze_title` / `auto_freeze_summary` 与 `gms_state_enabled` / `gms_state_disabled`。
  - 删除内容已过时的 `xp_runtime_notice_*`（文案称「未包含 Xposed 运行时」，而运行时早已接入），
    以及 `setting`、`filter`、`nexbox_gallery_open` 等无调用点的孤儿字符串。
  - `values-zh-rTW` 原本缺 57 条键（应用列表权限、地图图源、模块管理、开源许可整页），全部补齐。
- **顺带修掉两处非文案缺陷**（都在设置的必经路径上）：
  - Miuix 皮肤下开关的关闭态只剩一个孤零零的圆点。逐像素量下来：卡片底色 `0xE8`，
    被当作轨道的 `surfaceContainerHighest` 也是 `0xE8`（与卡片同色，看不见），
    剩下的拇指（`outline`）是 `0xD9`，只比卡片深 15 级。轨道改用带透明度的
    `onSurfaceVariant`（叠在卡片上约 `0xBC`），拇指用实色 `onSurfaceVariant`，深浅色下都可辨。
  - `NexBoxGalleryUserPicker.subtitleForUser()` 硬编码 `"User $id"`，五个调用点在中文界面里
    显示英文，改走 `R.string.user_prefix`。
- `:app:testDebugUnitTest` 72 项通过（0 失败 0 错误），其中新增 `StringResourceParityTest`
  3 项，分别钉住缺翻译、键名抄错、孤儿字符串。

本轮仍**未**验证：宽屏（≥600dp）侧边导航栏；仪器测试依旧未在设备上跑；`模块管理` 页里
XP 运行时回传的状态与错误说明仍是运行时的英文原文（`service_unavailable` 等），
不在文案资源里，未做本地化。

**第四轮——InstallerX Revived 对照与液态导航（2026-09-19）**

设备仍为 MuMu Android 15 / API 35，`127.0.0.1:7555`，1080×1920、480dpi，安装 arm64-v8a
Debug 包。实际打开已安装的 InstallerX Revived `26.08.ac0a687`，分别截取静止和按住拖动的画面。

- 复现旧版底栏左右拖动无效，确认它只有原生导航项点击，没有连续选中位置。新增固定轨道上的
  横向手势、可移动透镜、按压形变、松手吸附与取消回弹，两套皮肤共用。
- 将折射带宽从 12dp 收窄为 4dp、高光从 1dp 收窄为 0.5dp，关闭重复高光，阴影从默认
  24dp 改为 8dp；玻璃栏统一 64dp。普通底栏不改为玻璃，页面避让保持稳定。
- 外观页按信息层级拆卡；修正 Miuix 页面/卡片颜色用途，以及 MD3 不透明列表行覆盖父卡底色的问题。
- `:app:assembleDebug`、`:app:testDebugUnitTest`、`:app:assembleDebugAndroidTest` 成功。
  JVM 共 **90 项通过**（含新增 18 项导航几何测试），0 失败、0 错误。
- **本轮已实际执行设备测试**：`LiquidNavigationUiTest` 8 项、`AppearanceUiTest` 5 项、
  `SurfaceHierarchyUiTest` 2 项，合计 **15 项全部通过**。覆盖跟手中间位置、松手一次导航、
  取消/边界/短拖、外部切页取消旧手势、RTL、触摸与无障碍点击、64dp 几何、滚动和页面状态保留；
  并逐像素验证两套皮肤浅/深色的页底、卡底和透明列表行，检查中性卡正文色不被降为次要文字色。
- ADB 实际操作应用选择长列表，确认内容能在底栏身后滚动并更新模糊采样；切到设置再返回，
  比较 **28 个可见文本节点及其边界完全一致**，路由与列表位置恢复。两套皮肤的浅/深色截图、
  普通/玻璃底栏切换和按住拖动过程均已核对，未发现本轮宿主进程的 AndroidRuntime 错误。
- 调试 APK 已更新到 `build/debug/` 并覆盖安装到模拟器，未清除应用数据。结束时外观偏好恢复为
  原有的 Material 3 / 跟随系统 / 玻璃开启。

本地验证产物位于 `build/ui-verification/2026-09-19-glass/`：`final-*.png` 为最终效果，
`liquid-navigation-demo.mp4` 为 7 秒拖动录像，`instrumentation-final.txt` 为 15 项设备测试的原始输出。
它们是构建目录内的本机产物，不作为第三方样图提交。

本轮边界：没有 API 31/32 设备，兼容分支未在旧版 Android 上实测；未重新验证宽屏侧栏和全部原生
地图/视频页面，也未构建 Release。不要将先前 `build/release/` 中的 APK 当成本轮产物。

**第五轮——源码 / 双风格逐状态对照与收拢底栏（2026-09-19，09-20 复核）**

本轮实际切换 InstallerX Revived `26.08.ac0a687` 的 Miuix / Material、主题、悬浮与模糊开关，
并分析用户提供的源码。参考的四项底栏为 312dp，每项 76dp；NexBox 只有两项，应收拢为 160dp，
而不是将两项填满 336dp 的可用宽度。参考源码的 GPL 实现没有复制进项目。

- 两项玻璃底栏改为居中 160×64dp，每项 / 镜片 76×56dp，底部悬浮间距 12dp；长标签按文字测量扩展。
  增强按压放大、折射、整栏弹性位移与释放回弹，保留仅释放时提交一次导航的行为。
- 修复两个实机确认的错位：外观菜单由整行左侧改为行尾锚点；应用选择页和主页的普通标题不再走
  自制搜索栏。搜索栏移除多余的 16dp 水平边距；选择页标题简化为「选择应用」。
- Miuix 选择器使用原生窗口弹层 / 动画 / 材质，MD3 使用原生下拉菜单；同时保留键盘和选中语义。
  Miuix 恢复原生文字刻度，MD3 保留 NexBox 现有调色板和字体。
- 主页在玻璃、普通底栏及侧栏均改为品牌单色图标。复用共享 vector 路径，不复制 SVG / 启动器资源，
  仅裁去启动器安全区留白；24dp 框内保留约 20dp 主体与两片之间的负空间。
- `:app:assembleDebug`、`:app:testDebugUnitTest`、`:app:assembleDebugAndroidTest` 通过，JVM **90 项通过**。
  最终安装包的设备测试 **29 项全部通过**：液态导航 10、选择菜单 7、主页图标 3、顶栏对齐 2、
  外观状态 5、表面层级 2。新增测试覆盖真实像素、非零窗口原点、两皮肤 / 明暗 / RTL、窄布局、
  标题完整性、键盘操作及弹层窗口边界，不只比较语义节点的横坐标。
- 两项新截图断言在首轮暴露了测试判定问题，均以诊断图 / 布局数据修正：MD3 深蓝正文不能当作
  主题蓝；Compose 语义段落保留的可用行宽不能等同于实际字形溢出。最终仍严格检查选中区域、
  各字形边界、完整显示、父级裁剪与动作按钮不重叠，没有放宽真实对齐标准。
- ADB 复核安装包 SHA-256 与 `build/debug/NexBox_1.1_arm64-v8a-debug.apk` 一致：
  `c11d38fbc264d6c63fcd260692ff8f2ac6fb0263ac3b84aa285bd6c343173642`。
  Debug 签名与 16KB zipalign 检查通过；覆盖安装保留了应用数据。

本轮截图、拖动录像、最终设备测试原始输出及逐项对照记录位于
`build/ui-verification/2026-09-19-glass-v2/`；最终日志是 `instrumentation-installed-final.txt`。
结束时 NexBox 为 Miuix / 跟随系统 / 玻璃开启；InstallerX 恢复 Miuix / 跟随系统 / 悬浮和模糊开启。

本轮保留 NexBox 的页面结构、紧凑顶栏、MD3 自有配色和双风格液态能力，不复制安装器业务页面。
没有新增依赖；没有重建 Release。API 31/32、全部原生地图 / 视频页面与宽屏侧栏仍未重新实机验证。

### 主页用户栏

`NexBoxUserBar` 使用固定 112dp 宽度的用户页签、稳定用户 ID 和横向惰性列表，不再显示“多开”按钮。
MD3 使用透明页签、主题色文字与底部指示器；Miuix 保留圆角选中背景，两者共用同一惰性列表状态。
选中用户变化时自动滚动到对应页签；重复安装应用时先确认，再创建新用户。长按支持重命名和有警告的删除。
主页仅保留搜索动作，模块入口位于设置的沙盒分组。身份绑定和清理约定见 [用户管理](user-management.md)。

### 第六轮——当前工作区回归与交付收尾（2026-09-20）

保留第五轮的 160×64dp 悬浮玻璃底栏、释放吸附、行尾菜单、共享品牌纯色图标，并与后续的
单页设置 / 固定宽度用户栏修改一起验证；没有重做页面风格，也没有升级依赖。

- 修复 `NexBoxCard` 误传 `shape` 导致的编译失败。共享 Card 接口接收 `cornerRadius`，
  普通卡使用 16dp，设置卡使用统一的 20dp token；新增双皮肤实际像素裁剪与切换回归。
- 设置页的 `innerPadding` 移到 `verticalScroll` 内，恢复内容从玻璃底栏背后经过。
  既有单页大标题、分组和用户数据不变。实机已检查中段滚动与拖动切页后的滚动位置保留。
- 实测 Android 15 会冻结闲置的 `:black` 进程，首次同步读取可能触发进程死亡。
  用户列表只读调用现在仅在 `DeadObjectException` 后清缓存、等待 100ms（避开底层 50ms 创建限流）
  并重新获取服务重读一次；持续失败、其他异常和空响应仍报错，所有写操作均不增加重试。
  强制冻结验证已确认旧服务终止、新服务恢复后，主页无需手动刷新即可显示原有应用。
- `:app:testDebugUnitTest`、`:Bcore:testDebugUnitTest`、`:xposed-runtime:testDebugUnitTest`
  均强制重新执行：分别 **91 / 6 / 10** 项，共 **107 项通过**，无失败、错误或跳过。
- 最终 ARM64 Debug 包执行 **46 项设备测试并全部通过**：第五轮 29 项，加上启动器图标 5、
  相册缓存品牌 2、用户栏 1、应用列表 3、设置卡片圆角 1、只读服务重连 5。
  未执行会创建 / 删除虚拟用户的 `UserLifecycleTest`，不将这些 UI 测试当作完整沙盒生命周期验收。
- 显式构建 Debug / Release 的双 ARM ABI 和通用包。六包均通过签名及 16KB zipalign 检查，
  原始输出和根目录副本 SHA-256 一致。Release 为 NexBox 正式证书签名，不是 debug 签名回退；
  R8 与 release lint vital 通过。两种构建的六个 ARM64 原生库 LOAD 段对齐均为 0x4000。

本轮固定快照、最终日志和完整哈希位于 `build/ui-verification/2026-09-20-ui-final/`：
`verification.md` 为交付说明，`instrumentation-delivery.txt` 为 46 项设备测试原文，
`unit-tests.json` / `evidence/test-results/` 为单测摘要及原始 XML，`apk-verification.json` 为六包校验。
ARM64 Debug / Release 固定副本保存在其 `apks/` 子目录，避免再次混淆构建产物。

验证设备为 MuMu Android 15 / API 35。Release 与已安装 Debug 签名不同，未卸载应用或清数据来换装；
设备交互验收使用 Debug，Release 完成构建与静态校验。API 31/32、16KB 真机、所有原生地图 / 视频路由、
Xposed 实际 Hook 和完整沙盒兼容性仍需独立设备验收，不能由本轮 UI 测试推断其完成。

### MD3 风格隔离（2026-09-21）

对照用户提供的 `InstallerX-Revived-main` 中 `InstallerTheme.kt`、Material 设置页和设置行实现，
以及本项目锁定版本 Material 3 1.4.0 / Miuix 0.8.6 的离线源码重新适配。参考其“设计系统各自原生、
业务语义共用”的方式，独立实现，不复制参考项目的 GPL 源码，也不为较新的 Expressive API 升级依赖。

- 修复内层 `MiuixTheme` 覆盖 `LocalIndication` 的根因：MD3 的列表、网格与用户页签恢复 Material ripple，
  Miuix 继续使用自己的按压反馈；主题树位置不变。
- MD3 主页 / 设置改为可折叠原生大顶栏，恢复 28sp / 22sp 标题刻度；Miuix 的 36sp 布局不变。
- 设置作用域不再向 MD3 强加无图标、无分隔线、加粗标题、额外行距和 20dp 圆角。
  MD3 卡片、菜单、FAB、普通底栏采用 Material 默认形状 / 材质，保留 NexBox 配色。
- MD3 用户页签使用主题色下划线，Miuix 保留选中背景。固定 112dp 宽度、选中用户 ID、横向滚动和长按管理不变。
- 两种风格继续支持原有液态底栏，玻璃开关不重置页面滚动和搜索；没有变更沙盒、安装与 XP 运行逻辑。
- 为现有 `XpModuleRepository` 对 `ModuleMetadata` 的直接引用补上宿主的 `:xposed-runtime` 编译依赖。
  该模块本来已在 APK 运行时依赖中，不是新增运行时功能。

验证：

- `:app:assembleDebug`、`:app:assembleDebugAndroidTest` 成功；
  `:app:testDebugUnitTest --rerun-tasks` 强制执行，**112 项通过**，无失败、错误或跳过。
- MuMu Android 15 / API 35、1080×1920、480dpi 上对固定 ARM64 Debug 快照执行 **35 项设备测试，全部通过**。
  包括主题反馈隔离 1、实际设置页 3、主页顶栏 3、卡片像素圆角 1、外观状态 5、表面层级 2、用户栏 1、
  紧凑顶栏 2、选择菜单 7、液态导航 10。覆盖明暗 / 玻璃组合、320dp 窄屏、RTL、键盘与无障碍、
  搜索状态和真实设置页滚动位置保留、原生顶栏折叠，以及设置全部功能入口回调。
- 首轮 3 个断言误把原生大顶栏内部的隐藏标题也算入；改查公开语义树后复验通过，未修改库的标题行为。
- 核对了设置页 8 种风格 / 明暗 / 玻璃组合与折叠截图，并实际打开 MD3 主页、设置、应用选择页。
  设备外观偏好最终恢复为原有 Miuix / 跟随系统 / 玻璃开启，未清数据或增删虚拟用户。
- 固定验证 APK 的签名与 16KB ZIP 对齐通过，设备安装包 SHA-256 与固定副本一致：
  `2a0f186267d5203712fc55f61550099c733b7c25b96108a8cea7016d13f5ec7b`。

本轮证据位于 `build/ui-verification/2026-09-21-md3/`：`instrumentation-delivery.txt` 为最终 35 项设备结果，
`unit-tests-delivery.log` / `unit-test-results/` 为强制执行的单测结果，`delivery-screenshots/` 为最终组件截图。
**请使用 `apks/NexBox_1.1_arm64-v8a-debug.apk` 固定副本**；其它任务会继续覆盖常规输出目录，不能把
此处测试结果套到后来同名的新包。`verification.md` 记录交付边界。

本轮未构建 Release，也未重新实测 API 31/32、宽屏侧栏及所有原生地图 / 视频路由。
这些边界不影响上述已验证的 MD3 风格隔离，但不能以本轮 UI 结果宣称完整沙盒或 Xposed 兼容性验收通过。
