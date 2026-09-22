# Miuix --- 本地开发文档包

> 来源：compose-miuix-ui/miuix 官方仓库与官方文档站。 项目定位：Compose
> Multiplatform UI library。 注意：官方仓库声明当前库为
> experimental，API 可能发生变化。

## 官方入口

-   GitHub: https://github.com/compose-miuix-ui/miuix
-   Docs: https://compose-miuix-ui.github.io/miuix/
-   中文组件文档:
    https://compose-miuix-ui.github.io/miuix/zh_CN/components/

## 1. Modules

官方仓库当前主要模块：

-   `miuix-ui` --- core UI component library；自动包含 `miuix-core`
-   `miuix-preference` --- preference components
-   `miuix-icons` --- extended icons
-   `miuix-blur` --- blur effect
-   `miuix-navigation3-ui` --- Navigation3 UI integration

仓库历史版本/分支可能存在其它模块；以当前仓库 settings/build 文件为准。

## 2. Dependency

Kotlin Multiplatform 示例：

``` kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("top.yukonga.miuix.kmp:miuix-ui:<version>")

            implementation("top.yukonga.miuix.kmp:miuix-preference:<version>")
            implementation("top.yukonga.miuix.kmp:miuix-icons:<version>")
            implementation("top.yukonga.miuix.kmp:miuix-blur:<version>")
            implementation("top.yukonga.miuix.kmp:miuix-navigation3-ui:<version>")
        }
    }
}
```

不要把 `<version>` 当成固定值；使用项目当前锁定版本。

## 3. MiuixTheme

基本主题：

``` kotlin
@Composable
fun AppTheme(
    content: @Composable () -> Unit
) {
    val colors =
        if (isSystemInDarkTheme()) {
            darkColorScheme()
        } else {
            lightColorScheme()
        }

    MiuixTheme(
        colors = colors,
        content = content
    )
}
```

ThemeController：

``` kotlin
@Composable
fun AppTheme(
    content: @Composable () -> Unit
) {
    val controller = remember {
        ThemeController(
            ColorSchemeMode.MonetSystem,
            keyColor = Color(0xFF3482FF)
        )
    }

    MiuixTheme(
        controller = controller,
        content = content
    )
}
```

主要主题访问入口：

``` kotlin
MiuixTheme.colorScheme
MiuixTheme.textStyles
```

不要在页面内大量硬编码颜色；优先使用主题 token。

## 4. Component catalog

官方组件文档包括：

-   BreadcrumbBar
-   Card
-   BasicComponent
-   Button
-   IconButton
-   Text
-   SmallTitle
-   TextField
-   Switch
-   Checkbox
-   RadioButton
-   Slider
-   NumberPicker
-   ProgressIndicator
-   Snackbar
-   Tooltip
-   Badge
-   Icon
-   FloatingActionButton
-   FloatingToolbar
-   Divider
-   PullToRefresh
-   SearchBar
-   ColorPalette
-   ColorPicker
-   NavigationBar
-   TopAppBar
-   WindowDialog
-   Preference components

完整组件目录：

https://compose-miuix-ui.github.io/miuix/zh_CN/components/

## 5. Button

Import:

``` kotlin
import top.yukonga.miuix.kmp.basic.Button
```

基本：

``` kotlin
Button(
    onClick = { }
) {
    Text("Button")
}
```

主要属性：

``` text
onClick
modifier
enabled
cornerRadius
minWidth
minHeight
colors
insideMargin
interactionSource
indication
content
```

默认值：

``` text
MinWidth   = 58.dp
MinHeight  = 40.dp
CornerRadius = 16.dp
InsideMargin = PaddingValues(horizontal = 16.dp, vertical = 13.dp)
```

颜色：

``` kotlin
ButtonDefaults.buttonColors()
ButtonDefaults.buttonColorsPrimary()
ButtonDefaults.textButtonColors()
ButtonDefaults.textButtonColorsPrimary()
```

TextButton：

``` kotlin
TextButton(
    text = "Text Button",
    onClick = { }
)
```

## 6. Card

Import:

``` kotlin
import top.yukonga.miuix.kmp.basic.Card
```

基本：

``` kotlin
Card {
    Text("Content")
}
```

主要属性：

``` text
modifier
cornerRadius
insideMargin
colors
pressFeedbackType
showIndication
holdDownState
onClick
onLongPress
content
```

默认：

``` text
CornerRadius = 16.dp
InsideMargin = PaddingValues(0.dp)
```

交互卡片：

``` kotlin
Card(
    pressFeedbackType = PressFeedbackType.Sink,
    showIndication = true,
    onClick = { },
    onLongPress = { }
) {
    Text("Interactive Card")
}
```

## 7. Text

Import:

``` kotlin
import top.yukonga.miuix.kmp.basic.Text
```

基本：

``` kotlin
Text("Hello")
```

主题文字：

``` kotlin
Text(
    text = "Title",
    style = MiuixTheme.textStyles.headline1
)

Text(
    text = "Body",
    style = MiuixTheme.textStyles.body2
)
```

常见属性：

``` text
text
modifier
color
autoSize
fontSize
fontStyle
fontWeight
fontFamily
letterSpacing
textDecoration
textAlign
lineHeight
overflow
softWrap
maxLines
minLines
inlineContent
onTextLayout
style
```

## 8. TextField

Import:

``` kotlin
import top.yukonga.miuix.kmp.basic.TextField
```

基本：

``` kotlin
var text by remember { mutableStateOf("") }

TextField(
    value = text,
    onValueChange = { text = it },
    label = "Username"
)
```

默认：

``` text
CornerRadius = 16.dp
InsideMargin = DpSize(16.dp, 16.dp)
```

主要属性：

``` text
value
onValueChange
modifier
insideMargin
colors
cornerRadius
label
useLabelAsPlaceholder
enabled
readOnly
textStyle
keyboardOptions
keyboardActions
leadingIcon
trailingIcon
singleLine
maxLines
minLines
visualTransformation
onTextLayout
interactionSource
cursorBrush
```

颜色：

``` kotlin
TextFieldDefaults.textFieldColors(
    backgroundColor = ...,
    labelColor = ...,
    borderColor = ...
)
```

当前文档还提供 state-based TextField 版本，使用
`TextFieldState`、`InputTransformation`、`OutputTransformation` 等。

## 9. Switch

``` kotlin
var checked by remember { mutableStateOf(false) }

Switch(
    checked = checked,
    onCheckedChange = { checked = it }
)
```

主要属性：

``` text
checked
onCheckedChange
modifier
colors
enabled
```

颜色对象：

``` text
SwitchColors
SwitchDefaults.switchColors()
```

## 10. NavigationBar

Import：

``` kotlin
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
```

NavigationBar 用于底部导航。

官方文档说明支持 2--5 个 navigation items。

主要属性：

``` text
NavigationBar:
modifier
color
showDivider
defaultWindowInsetsPadding
mode
content

NavigationBarItem:
selected
onClick
icon
label
modifier
enabled
badge
```

默认：

``` text
color = MiuixTheme.colorScheme.surface
showDivider = true
defaultWindowInsetsPadding = true
mode = NavigationBarDisplayMode.IconAndText
```

还有：

``` text
FloatingNavigationBar
FloatingNavigationBarItem
```

FloatingNavigationBar 默认使用：

``` text
MiuixTheme.colorScheme.surfaceContainer
```

并支持 `cornerRadius`、`horizontalAlignment` 等。

## 11. TopAppBar

官方组件支持小标题/大标题模式，以及导航图标、动作区域等。

典型：

``` kotlin
TopAppBar(
    title = "Title",
    navigationIcon = {
        IconButton(onClick = { }) {
            Icon(
                imageVector = MiuixIcons.Back,
                contentDescription = "Back"
            )
        }
    }
)
```

大标题模式可使用：

``` kotlin
TopAppBar(
    title = "Title",
    largeTitle = "Expanded Mode",
    navigationIcon = { /* ... */ }
)
```

## 12. WindowDialog

`WindowDialog` 是 window-level dialog。

Import：

``` kotlin
import top.yukonga.miuix.kmp.window.WindowDialog
```

特点：

-   使用平台 Dialog
-   不要求 Scaffold
-   不要求 MiuixPopupHost
-   支持大屏优化动画
-   支持系统 back gesture
-   提供 LocalDismissState

基本：

``` kotlin
var showDialog by remember { mutableStateOf(false) }

WindowDialog(
    title = "WindowDialog",
    summary = "A basic window-level dialog",
    show = showDialog,
    onDismissRequest = { showDialog = false }
) {
    val dismiss = LocalDismissState.current

    TextButton(
        text = "Confirm",
        onClick = {
            showDialog = false
        }
    )
}
```

## 13. Preference

`miuix-preference` 用于设置/偏好页面。

例如：

``` kotlin
import top.yukonga.miuix.kmp.preference.SwitchPreference
```

``` kotlin
SwitchPreference(
    title = "Option",
    checked = isChecked,
    onCheckedChange = { isChecked = it }
)
```

带 summary：

``` kotlin
SwitchPreference(
    title = "WiFi",
    summary = "Turn on to connect to wireless networks",
    checked = wifiEnabled,
    onCheckedChange = { wifiEnabled = it }
)
```

## 14. Blur

Miuix 提供独立 blur module：

``` text
miuix-blur
```

它应被视为 blur capability，而不是整个 UI 的"玻璃设计系统"。

如果同时使用 AndroidLiquidGlass，不要把 Miuix blur 与 LiquidGlass 的
blur/lens 效果无原则叠加。

## 15. Icons

独立模块：

``` text
miuix-icons
```

示例：

``` kotlin
Icon(
    imageVector = MiuixIcons.Search,
    contentDescription = "Search"
)
```

项目中优先统一使用一个 icon
family，不要在每个页面混用不同视觉风格的图标。

## 16. 推荐组件分层

``` text
App Theme
  ↓
MiuixTheme
  ↓
TopAppBar / NavigationBar / Card / Button / TextField
  ↓
Application components
  ↓
Screens
```

Liquid Glass 应作为额外材质能力叠加，而不是替换整个 Miuix component
system。

## 官方文档清单

-   https://github.com/compose-miuix-ui/miuix
-   https://compose-miuix-ui.github.io/miuix/
-   https://compose-miuix-ui.github.io/miuix/zh_CN/components/
-   https://compose-miuix-ui.github.io/miuix/components/button
-   https://compose-miuix-ui.github.io/miuix/components/card
-   https://compose-miuix-ui.github.io/miuix/components/text
-   https://compose-miuix-ui.github.io/miuix/components/textfield
-   https://compose-miuix-ui.github.io/miuix/components/switch
-   https://compose-miuix-ui.github.io/miuix/components/navigationbar
-   https://compose-miuix-ui.github.io/miuix/components/topappbar
-   https://compose-miuix-ui.github.io/miuix/components/windowdialog
-   https://compose-miuix-ui.github.io/miuix/components/switchpreference
