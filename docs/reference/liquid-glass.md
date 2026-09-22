# AndroidLiquidGlass / Backdrop --- 本地开发文档包

> 项目：Kyant0/AndroidLiquidGlass
> GitHub：https://github.com/Kyant0/AndroidLiquidGlass
> 官方文档入口：https://kyant.gitbook.io/backdrop
>
> 项目定位：Compose Multiplatform Liquid Glass effect library。
> 重要：官方 README 明确说明该库不提供高层 UI
> components，需要开发者自行创建
> LiquidButton、LiquidToggle、LiquidSlider、LiquidBottomTabs 等组件。

## 1. 官方入口

-   GitHub: https://github.com/Kyant0/AndroidLiquidGlass
-   Documentation: https://kyant.gitbook.io/backdrop
-   Catalog:
    https://github.com/Kyant0/AndroidLiquidGlass/tree/kmp/app/src/commonMain/kotlin/com/kyant/backdrop/catalog
-   README:
    https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/README.md

## 2. 核心概念

这个项目的核心不是"现成 UI 组件"，而是 Backdrop / Liquid Glass
渲染能力。

典型结构：

``` text
Background / Content
        |
        | layerBackdrop(backdrop)
        v
    Backdrop source
        |
        | drawBackdrop(...)
        v
Glass surface
        |
        +-- effects
        +-- highlight
        +-- shadow
        +-- innerShadow
        +-- surface drawing
```

核心 API 在官方示例中包括：

``` kotlin
rememberLayerBackdrop()
layerBackdrop(backdrop)
drawBackdrop(backdrop = ...)
rememberBackdrop(...)
rememberCombinedBackdrop(...)
```

效果 API 包括：

``` kotlin
blur(...)
lens(...)
vibrancy(...)
```

其它视觉层：

``` kotlin
Highlight
Shadow
InnerShadow
```

## 3. 最小 Backdrop 结构

官方示例的核心思想是：先创建 backdrop，再把背景层注册到 backdrop，最后让
glass surface 从 backdrop 取样。

典型结构：

``` kotlin
val backdrop = rememberLayerBackdrop()

Box {
    Box(
        Modifier.layerBackdrop(backdrop)
    ) {
        // background / content
    }

    Box(
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { Capsule() },
            effects = {
                blur(8f.dp.toPx())
                lens(
                    24f.dp.toPx(),
                    24f.dp.toPx()
                )
            }
        )
    )
}
```

`layerBackdrop` 是 backdrop 的内容来源；`drawBackdrop` 是实际绘制 glass
surface 的入口。

## 4. drawBackdrop

官方 Catalog 中大量组件使用：

``` kotlin
.drawBackdrop(
    backdrop = backdrop,
    shape = { Capsule() },
    effects = {
        vibrancy()
        blur(8f.dp.toPx())
        lens(24f.dp.toPx(), 24f.dp.toPx())
    },
    onDrawSurface = {
        drawRect(containerColor)
    }
)
```

常见参数/概念：

``` text
backdrop
shape
effects
highlight
shadow
innerShadow
layerBlock
onDrawSurface
```

不要把每个参数都机械打开；不同组件应该根据目标材质组合效果。

## 5. blur

示例：

``` kotlin
effects = {
    blur(8f.dp.toPx())
}
```

blur 用于柔化 backdrop 内容。

在实际 UI 中，blur 并不等于 Liquid Glass。仅有 blur
会得到毛玻璃，而不是完整的 lens/refraction 风格。

## 6. lens

示例：

``` kotlin
effects = {
    lens(
        24f.dp.toPx(),
        24f.dp.toPx()
    )
}
```

官方 Catalog 的 Bottom Tabs / Toggle / Slider 示例都使用 lens。

lens 可用于制造玻璃表面的透镜/折射视觉。

部分官方示例根据交互进度动态改变 lens 参数：

``` kotlin
lens(
    10f.dp.toPx() * progress,
    14f.dp.toPx() * progress,
    chromaticAberration = true
)
```

## 7. vibrancy

官方 Bottom Tabs 示例：

``` kotlin
effects = {
    vibrancy()
    blur(8f.dp.toPx())
    lens(24f.dp.toPx(), 24f.dp.toPx())
}
```

vibrancy 与 blur/lens 可以组合，但不应该在所有组件中无差别使用。

## 8. chromaticAberration

官方交互式组件示例使用：

``` kotlin
lens(
    10f.dp.toPx() * progress,
    14f.dp.toPx() * progress,
    chromaticAberration = true
)
```

它可以作为交互状态中的附加折射效果。

建议将其作为"特殊状态/强调效果"，而不是整个页面永久开启。

## 9. Surface / Scrim

官方示例通过 `onDrawSurface` 绘制半透明 surface：

``` kotlin
onDrawSurface = {
    drawRect(containerColor)
}
```

Bottom Tabs 示例中会使用：

``` kotlin
val containerColor =
    if (isLightTheme)
        Color(0xFFFAFAFA).copy(0.4f)
    else
        Color(0xFF121212).copy(0.4f)
```

以及交互状态中的额外 surface layers。

这个层用于控制玻璃内容的可读性和最终表面色彩。

## 10. Highlight

官方组件使用：

``` kotlin
highlight = {
    Highlight.Default.copy(
        alpha = progress
    )
}
```

以及：

``` kotlin
Highlight.Ambient.copy(
    width = Highlight.Ambient.width / 1.5f,
    blurRadius = Highlight.Ambient.blurRadius / 1.5f,
    alpha = progress
)
```

Highlight 是玻璃高光层，不应该与强烈的阴影、描边、渐变无限叠加。

## 11. Shadow / InnerShadow

官方示例：

``` kotlin
shadow = {
    Shadow(alpha = progress)
}
```

内部阴影：

``` kotlin
innerShadow = {
    InnerShadow(
        radius = 8f.dp * progress,
        alpha = progress
    )
}
```

Slider / Toggle 示例也会在交互状态中动态调整 inner shadow。

## 12. Backdrop 组合

官方 Catalog 使用：

``` kotlin
rememberCombinedBackdrop(
    backdrop,
    tabsBackdrop
)
```

以及：

``` kotlin
rememberBackdrop(trackBackdrop) { drawBackdrop ->
    // ...
}
```

这说明复杂组件可以建立多个 backdrop 层，然后组合后提供给最终 glass
surface。

不要在多个相互独立、远距离的 UI 元素之间随意共享 backdrop；Backdrop
的采样关系必须和组件层级、渲染范围匹配。

## 13. LiquidBottomTabs 官方示例结构

官方 Catalog 的 LiquidBottomTabs 使用：

``` kotlin
val tabsBackdrop = rememberLayerBackdrop()

Row(
    Modifier.drawBackdrop(
        backdrop = backdrop,
        shape = { Capsule() },
        effects = {
            vibrancy()
            blur(8f.dp.toPx())
            lens(24f.dp.toPx(), 24f.dp.toPx())
        },
        ...
    )
)
```

选中项进一步使用：

``` kotlin
drawBackdrop(
    backdrop = rememberCombinedBackdrop(
        backdrop,
        tabsBackdrop
    ),
    shape = { Capsule() },
    effects = {
        lens(
            10f.dp.toPx() * progress,
            14f.dp.toPx() * progress,
            chromaticAberration = true
        )
    },
    highlight = {
        Highlight.Default.copy(alpha = progress)
    },
    shadow = {
        Shadow(alpha = progress)
    },
    innerShadow = {
        InnerShadow(
            radius = 8f.dp * progress,
            alpha = progress
        )
    }
)
```

该组件同时包含：

-   backdrop sampling
-   blur
-   lens
-   vibrancy
-   highlight
-   shadow
-   inner shadow
-   interaction-driven scale
-   interactive highlight
-   animated selected indicator

它可以作为复杂 Liquid Glass component 的实现参考。

## 14. LiquidToggle 官方示例

官方 Toggle 使用：

``` text
track backdrop
+
glass thumb
+
blur
+
lens
+
chromatic aberration
+
highlight
+
shadow
+
inner shadow
+
press animation
```

Track：

``` kotlin
Box(
    Modifier
        .layerBackdrop(trackBackdrop)
        .clip(Capsule())
        .drawBehind {
            drawRect(lerp(trackColor, accentColor, fraction))
        }
        .size(64f.dp, 28f.dp)
)
```

Thumb：

``` kotlin
.drawBackdrop(
    backdrop = rememberCombinedBackdrop(
        backdrop,
        rememberBackdrop(trackBackdrop) { drawBackdrop ->
            // scale the sampled backdrop according to press progress
            drawBackdrop()
        }
    ),
    shape = { Capsule() },
    effects = {
        blur(8f.dp.toPx() * (1f - progress))
        lens(
            5f.dp.toPx() * progress,
            10f.dp.toPx() * progress,
            chromaticAberration = true
        )
    }
)
```

同时使用：

``` kotlin
Highlight.Ambient
Shadow
InnerShadow
```

## 15. LiquidSlider 官方示例

Slider 结构：

``` text
track backdrop
    ↓
track background
    ↓
accent progress
    ↓
glass thumb
```

Thumb 使用：

``` kotlin
.drawBackdrop(
    backdrop = rememberCombinedBackdrop(
        backdrop,
        rememberBackdrop(trackBackdrop) { drawBackdrop ->
            // scale backdrop during interaction
        }
    ),
    shape = { Capsule() },
    effects = {
        blur(8f.dp.toPx() * (1f - progress))
        lens(
            10f.dp.toPx() * progress,
            14f.dp.toPx() * progress,
            chromaticAberration = true
        )
    }
)
```

交互过程中会根据 `pressProgress` 调整：

-   blur
-   lens
-   highlight
-   shadow
-   inner shadow
-   scale

## 16. 交互设计

官方 Catalog 的 Liquid components 并不是静态玻璃。

常见状态变量：

``` text
pressProgress
velocity
scaleX
scaleY
translationX
selected state
drag position
```

例如：

``` kotlin
val scale = lerp(
    1f,
    1f + 16f.dp.toPx() / size.width,
    progress
)
```

交互时玻璃会：

-   放大
-   改变 lens
-   增强 highlight
-   调整 shadow
-   改变 inner shadow
-   根据 velocity 做形变

这比简单的 `alpha + blur` 更接近该库 Demo 的实现方式。

## 17. Shape

官方 Catalog 大量使用：

``` kotlin
Capsule()
```

例如：

``` kotlin
shape = { Capsule() }
```

这说明组件的玻璃材质和 shape 是两个独立概念：

``` text
Glass effect
+
Shape
```

不要把"玻璃"理解成必须是圆角矩形。

## 18. 性能注意

Liquid Glass 需要 backdrop sampling、blur、lens、shader / graphics
operations。

因此：

-   不要全屏大量使用玻璃组件
-   不要每个 Card 都创建独立 backdrop
-   不要无意义地叠加多个 blur
-   交互时才启用强烈效果通常更合理
-   对 Lazy 列表中的大量项目尤其谨慎
-   对视频、AndroidView、Popup 等特殊渲染场景需要单独验证

## 19. Video / AndroidView 特殊情况

项目 Issue 中有实际案例：视频背景上使用 backdrop 时可能出现 flickering /
unstable sampling。

一种被报告验证过的结构是：

``` kotlin
val sceneBackdrop: LayerBackdrop = rememberLayerBackdrop()

Box(Modifier.fillMaxSize()) {
    Box(
        Modifier
            .fillMaxSize()
            .background(base)
            .layerBackdrop(sceneBackdrop)
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = 0.999f
                },
            factory = { youTubeView }
        )
    }

    // touch shield, if required

    // controls using drawBackdrop(sceneBackdrop)
}
```

这是 issue 中的 workaround，不应当视为所有 AndroidView/video
场景的官方保证。

## 20. Popup / Separate Window

项目 Issue 中记录过 `drawBackdrop` 在 Popup / separate Window
中采样位置异常的问题。

因此如果组件使用：

``` text
Popup
Dialog
Window
Separate Compose window
```

必须实际测试 backdrop coordinate / sampling。

不要假定普通 Compose hierarchy 中的 backdrop 行为可以直接跨 Window
工作。

## 21. Circular rendering / multiple backdrop

项目 Issue 中也存在多个非重叠 backdrop 元素组合导致 circular rendering
的问题报告。

因此复杂页面建议：

``` text
一个页面 backdrop
    ↓
局部 layer backdrop
    ↓
局部 glass component
```

而不是：

``` text
每个组件都创建自己的全局 backdrop
```

## 22. 版本与 API

AndroidLiquidGlass 已经历 API 演进。当前仓库 README 的 kmp 路线已经是
Compose Multiplatform。

使用项目源码时：

1.  先确认当前 branch/tag。
2.  读取当前 README。
3.  以当前源码中的 package/API 为准。
4.  不要把旧版本示例直接复制到新版本。

尤其注意旧版本代码中可能出现：

``` text
backdrop(...)
shapeProvider
refraction(...)
```

而新路线的示例更多使用：

``` text
layerBackdrop(...)
drawBackdrop(...)
blur(...)
lens(...)
vibrancy(...)
```

## 23. 官方 Catalog 源码是最重要的本地参考

建议 AI 优先读取：

``` text
app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/
```

重点：

``` text
LiquidBottomTabs.kt
LiquidToggle.kt
LiquidSlider.kt
```

Catalog 是理解该库如何组合 API 的最佳实际代码参考之一。

## 官方资源

-   https://github.com/Kyant0/AndroidLiquidGlass
-   https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/README.md
-   https://kyant.gitbook.io/backdrop
-   https://github.com/Kyant0/AndroidLiquidGlass/tree/kmp/app/src/commonMain/kotlin/com/kyant/backdrop/catalog
-   https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidBottomTabs.kt
-   https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidToggle.kt
-   https://github.com/Kyant0/AndroidLiquidGlass/blob/kmp/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidSlider.kt
