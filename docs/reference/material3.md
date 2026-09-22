# Material 3 / Jetpack Compose --- 本地开发文档包

> 来源：Android Developers / Jetpack Compose 官方文档。
> 本文件不是"设计总结"，而是给离线 AI 使用的开发资料索引 +
> API/代码参考摘录。 建议与项目实际使用的 Compose / Material3
> 版本保持一致；官方 API Reference 是最终准确信息来源。

## 官方文档入口

-   Compose Design Systems:
    https://developer.android.com/develop/ui/compose/designsystems
-   Material 3 in Compose:
    https://developer.android.com/develop/ui/compose/designsystems/material3
-   Custom design systems:
    https://developer.android.com/develop/ui/compose/designsystems/custom
-   Compose API Reference:
    https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary
-   Material Design 3: https://m3.material.io/
-   Compose Adaptive:
    https://developer.android.com/develop/adaptive-apps
-   Compose Animation:
    https://developer.android.com/develop/ui/compose/animation
-   Compose Accessibility:
    https://developer.android.com/develop/ui/compose/accessibility

## 1. Material 3 基础

Compose Material 3 提供 Material You / Material 3 的 Compose
实现，并支持动态颜色。M3 的主题核心由 Color Scheme、Typography、Shapes
组成。

依赖：

``` kotlin
implementation("androidx.compose.material3:material3:<material3_version>")
```

实验性 API：

``` kotlin
import androidx.compose.material3.ExperimentalMaterial3Api

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppComposable() {
    // M3 composables
}
```

基础主题：

``` kotlin
MaterialTheme(
    colorScheme = /* ... */,
    typography = /* ... */,
    shapes = /* ... */
) {
    // app content
}
```

## 2. ColorScheme

Material 3 使用语义化 color roles，而不是在组件里到处硬编码颜色。

常见角色：

-   primary / onPrimary
-   primaryContainer / onPrimaryContainer
-   secondary / onSecondary
-   secondaryContainer / onSecondaryContainer
-   tertiary / onTertiary
-   tertiaryContainer / onTertiaryContainer
-   background / onBackground
-   surface / onSurface
-   surfaceVariant / onSurfaceVariant
-   error / onError
-   errorContainer / onErrorContainer
-   outline
-   outlineVariant
-   scrim

访问：

``` kotlin
Text(
    text = "Hello",
    color = MaterialTheme.colorScheme.primary
)
```

动态颜色：

``` kotlin
val dynamicColor = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

val colors = when {
    dynamicColor && darkTheme ->
        dynamicDarkColorScheme(LocalContext.current)
    dynamicColor && !darkTheme ->
        dynamicLightColorScheme(LocalContext.current)
    darkTheme ->
        DarkColorScheme
    else ->
        LightColorScheme
}
```

原则：组件使用主题 token；不要在页面里随意创建大量 `Color(...)`。

## 3. Typography

M3 类型比例包括：

  Style            默认字号/行高
  ---------------- ---------------
  displayLarge     57/64
  displayMedium    45/52
  displaySmall     36/44
  headlineLarge    32/40
  headlineMedium   28/36
  headlineSmall    24/32
  titleLarge       22/28
  titleMedium      16/24
  titleSmall       14/20
  bodyLarge        16/24
  bodyMedium       14/20
  bodySmall        12/16
  labelLarge       14/20
  labelMedium      12/16
  labelSmall       11/16

定义：

``` kotlin
val appTypography = Typography(
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = 0.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    )
)

MaterialTheme(typography = appTypography) {
    // ...
}
```

使用：

``` kotlin
Text(
    text = "Title",
    style = MaterialTheme.typography.titleLarge
)
```

产品通常不需要机械使用全部默认 text styles，可以建立较小的应用级
typography set。

## 4. Shapes

M3 shape scale：

-   Extra Small
-   Small
-   Medium
-   Large
-   Extra Large

示例：

``` kotlin
val appShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)
```

使用：

``` kotlin
Card(shape = MaterialTheme.shapes.medium) {
    // ...
}

FloatingActionButton(
    shape = MaterialTheme.shapes.large,
    onClick = {}
) {
    // ...
}
```

## 5. Design System / Theme

官方 Compose Design Systems 文档把设计系统组织为：

-   Theme
-   Components
-   Design tokens
-   Layout
-   State
-   Accessibility

Material 可以作为基础，也可以实现自定义 design system。Compose Material
API 是公共
API，可以用自己的主题值替换颜色、Typography、Shapes，或建立完全自定义的设计系统。

推荐项目结构：

``` text
ui/
  theme/
    Color.kt
    Type.kt
    Shape.kt
    Theme.kt
  components/
  screens/
```

不要在 screen 内定义独立颜色、字号、圆角体系。

## 6. 常用组件 API

### Button

``` kotlin
Button(
    onClick = { }
) {
    Text("Confirm")
}

OutlinedButton(onClick = { }) {
    Text("Secondary")
}

TextButton(onClick = { }) {
    Text("Text")
}

ElevatedButton(onClick = { }) {
    Text("Elevated")
}

FilledTonalButton(onClick = { }) {
    Text("Tonal")
}
```

常用状态：

-   enabled
-   interaction
-   icon
-   loading（应用级包装组件）
-   semantics

### Card

``` kotlin
Card(
    onClick = { }
) {
    Text("Content")
}
```

变体：

``` kotlin
ElevatedCard { }
OutlinedCard { }
```

### FloatingActionButton

``` kotlin
FloatingActionButton(
    onClick = { }
) {
    Icon(
        imageVector = Icons.Default.Add,
        contentDescription = "Add"
    )
}
```

### NavigationBar

``` kotlin
NavigationBar {
    NavigationBarItem(
        selected = selected,
        onClick = { },
        icon = { Icon(...) },
        label = { Text("Home") }
    )
}
```

### Scaffold

``` kotlin
Scaffold(
    topBar = { /* ... */ },
    bottomBar = { /* ... */ },
    floatingActionButton = { /* ... */ }
) { innerPadding ->
    // content
}
```

## 7. Adaptive Layout

Android 官方建议根据"应用窗口大小"而不是物理设备型号做布局决策。

Window size classes：

-   Compact
-   Medium
-   Expanded

不要简单把手机布局拉宽到桌面。

典型策略：

``` text
Compact  -> Bottom Navigation
Medium   -> Navigation Rail / 双栏
Expanded -> Navigation Rail / Sidebar / 多栏
```

Compose Material 3 Adaptive 提供：

-   NavigationSuiteScaffold
-   ListDetailPaneScaffold
-   SupportingPaneScaffold

官方示例：

``` kotlin
NavigationSuiteScaffold(
    navigationSuiteItems = {
        // ...
    }
) {
    // content
}
```

窗口变化时应重新计算布局，而不是依赖设备名称。

## 8. Insets

现代 Android UI 应考虑：

-   status bar
-   navigation bar
-   display cutout
-   IME
-   safe drawing

常见 Compose API：

``` kotlin
Modifier
    .fillMaxSize()
    .safeDrawingPadding()
```

或者在 Scaffold 中使用其 content padding。

不要把固定 `statusBarHeight` 写死。

## 9. Animation

Compose 常用动画 API：

-   `animate*AsState`
-   `updateTransition`
-   `AnimatedVisibility`
-   `AnimatedContent`
-   `animateContentSize`
-   `Crossfade`
-   `Animatable`
-   `InfiniteTransition`

单值状态：

``` kotlin
val alpha by animateFloatAsState(
    targetValue = if (visible) 1f else 0f,
    label = "alpha"
)
```

可见性：

``` kotlin
AnimatedVisibility(visible = visible) {
    Content()
}
```

内容切换：

``` kotlin
AnimatedContent(targetState = selectedTab) { state ->
    Content(state)
}
```

动画应表达状态、层级、连续性；不要为了"炫"给所有组件添加动画。

## 10. Accessibility

Compose 使用 semantics 向无障碍服务描述 UI。

常见：

``` kotlin
Modifier.semantics {
    contentDescription = "..."
}
```

交互控件应提供：

-   role
-   label/contentDescription
-   state
-   action

图标如果只是装饰，可以不重复暴露给无障碍服务；如果承担操作意义，则必须提供描述。

## 11. 性能

Compose UI 应避免：

-   不必要的 state 重组
-   每次 recomposition 都创建昂贵对象
-   大量嵌套布局
-   无意义的 graphicsLayer
-   过度 blur/shader
-   在 Lazy 列表中进行昂贵计算

需要时使用 `remember`、稳定 state、derived state，并使用 Compose tooling
/ profiling 验证。

## 12. 与本项目其它 UI 库的关系

Material 3 是基础设计系统参考。

如果项目同时使用 Miuix：

``` text
Material 3
  ├─ Theme / Color / Typography / Shape
  ├─ Accessibility
  ├─ Adaptive
  └─ Compose architecture

Miuix
  └─ MIUI 风格组件实现

AndroidLiquidGlass
  └─ 特殊材质 / backdrop / glass effects
```

不要同时为同一个功能实现一套 Material、Miuix、Glass 三套视觉体系。

## 官方页面清单

-   https://developer.android.com/develop/ui/compose/designsystems
-   https://developer.android.com/develop/ui/compose/designsystems/material3
-   https://developer.android.com/develop/ui/compose/designsystems/custom
-   https://developer.android.com/develop/ui/compose/accessibility
-   https://developer.android.com/develop/ui/compose/animation
-   https://developer.android.com/develop/adaptive-apps
-   https://developer.android.com/develop/adaptive-apps/guides/support-different-display-sizes
-   https://developer.android.com/develop/adaptive-apps/guides/adaptive-dos-and-donts
-   https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary
-   https://m3.material.io/
