# 第三方官方参考入口

这里只保留官方入口与项目版本说明。旧离线镜像、生成索引、截图、录像和抓取脚本已清理，
不需要为构建 NexBox 重新下载这些资料。

| 库 | 项目声明版本 | 官方入口 |
| --- | --- | --- |
| Material 3 / Compose | BOM `2026.02.00`，Material 3 约束 `1.4.0` | [Compose 指南](https://developer.android.com/develop/ui/compose/designsystems/material3) · [API](https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary) · [设计规范](https://m3.material.io/) |
| Miuix | `top.yukonga.miuix.kmp:miuix:0.8.6` | [版本源码](https://github.com/compose-miuix-ui/miuix/tree/v0.8.6) · [文档](https://compose-miuix-ui.github.io/miuix/) |
| Liquid Glass / Backdrop | `io.github.kyant0:backdrop:1.0.6` | [版本源码](https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6) · [文档](https://kyant.gitbook.io/backdrop) |

使用前核对 [版本配置](../../gradle/libs.versions.toml) 和 Gradle 实际解析结果。
官网可能描述更新的 API 或多模块结构，不能当作当前依赖已经支持的能力。

本项目外观契约见 [appearance.md](../appearance.md)。
必须随 APK 分发的界面库许可证仍在 [licenses](../../app/src/main/assets/licenses/)；
固定来源见 [SOURCES.txt](../../app/src/main/assets/licenses/SOURCES.txt)，不属于测试缓存。
