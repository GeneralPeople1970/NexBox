# 外观适配 / Appearance

NexBox 的外观适配仅影响宿主界面，不更改沙盒应用、虚拟化逻辑或 XP 运行时。

本文维护当前外观契约；发布结论见 [1.0 发布说明](releases/1.0.md)，验证分工见
[测试策略](testing.md)。历史截图、录像和逐轮测试报告不在本仓库维护。

## 使用方式

外观与沙盒在设置首页按小标题直接分组；沙盒各行直接进入对应功能，「关于」进入二级页面。
运行环境与运行日志保留各自独立入口。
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

底栏在两种状态下遵循以下契约：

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
当前值显示在行右侧，点开是就地弹出的选项菜单，选中项用主题色加勾选标记。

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

第三方官方入口与版本差异见 [reference/README.md](reference/README.md)。官网不是本项目规范；
引用 API 前先核对 `gradle/libs.versions.toml` 和对应版本，不再依赖本地资料镜像。

两个版本的上游 LICENSE 原文均随 APK 打包，可在「设置 → 关于 → 开源许可」离线展开并复制；网页只在点击源码按钮时打开。固定 commit、原始许可证链接和归属记录见 [SOURCES.txt](../app/src/main/assets/licenses/SOURCES.txt)。更新库版本时需同步核对并更新许可证，不应仅沿用主分支当前文本。

XP 运行时（`:xposed-runtime`）由 `:Bcore` 接入，具体加载阶段见 [xposed.md](xposed.md)。
界面风格与 XP 运行时相互独立，两者互不影响。

Miuix 的窗口级对话框使用 NavigationEvent API，因此宿主显式依赖 Activity Compose 1.12.4，以提供对应的返回事件 owner，不能降回旧的 1.10.x 隐式依赖。

## 验证建议

纯单元测试覆盖默认值、旧键迁移、损坏值回退、各设置独立性、失败重试和并发写入：

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests com.nexbox.app.data.AppearanceRepositoryTest
```

在 API 31 与 API 33+ 设备上分别检查两种风格 × 玻璃开关 × 三种颜色模式；重点检查当前导航/分身/输入/滚动位置、返回栈、旋转和重启恢复、软键盘遮挡、窄屏与横屏，以及地图和视频的无采样回退。截图和真机视觉验证应与 JVM 测试结果分别记录。

MD3 用户页签使用主题色下划线，Miuix 使用选中背景；二者保留固定 112dp 宽度、用户身份、
横向滚动与长按管理。宿主 UI 自测保留在本仓库，生成证据统一放在 `build/`。
