# NexBox 文档索引

仓库只维护当前功能约定、构建说明、测试分工和发布说明。
分身内功能验收使用独立 NexProbe 项目；本仓库不保存旧测试 App、网站镜像或历史截图/录像。

改动外观前读 [appearance.md](appearance.md)，改动 XP 前读 [xposed.md](xposed.md)。

## 当前文档

| 文档 | 内容 |
| --- | --- |
| [testing.md](testing.md) | NexBox 与 NexProbe 的测试分工、已移交场景、构建和自测入口 |
| [releases/1.0.md](releases/1.0.md) | 已发布 1.0 的签名、验证结论与兼容边界 |
| [appearance.md](appearance.md) | Material 3 / Miuix、颜色、圆角、玻璃和设置交互 |
| [branding.md](branding.md) | 图标源稿、共享生产资源及导出 |
| [xposed.md](xposed.md) | XP 运行时、构建、风险与原生 Hook 自测 |
| [device-identifiers.md](device-identifiers.md) | 机型、设备标识、虚拟 SIM 及未覆盖路径 |
| [runtime-behavior.md](runtime-behavior.md) | 应用列表、安装结果、地图、定位与内存行为 |
| [user-management.md](user-management.md) | 用户代次、目标绑定、资源归属与删除边界 |
| [logging.md](logging.md) | 本地/ADB 日志、筛选、清空和导出 |
| [reference/README.md](reference/README.md) | 第三方官方入口及版本差异 |

项目门面见 [README.md](../README.md) / [README_EN.md](../README_EN.md)。
`images/icon.png` 是正式品牌图，不是测试截图。

## 文件归属

- 运行代码、生产资源、必要内置依赖与许可证随源码维护。
- 单元测试和宿主仪器测试放各模块的 `src/test` / `src/androidTest`；独立 guest/模块测试 APK 在 NexProbe。
- 截图、录像、日志、临时 APK、XML/HTML/JSON/Markdown 测试报告放在被忽略的 `build/`，不堆入 `docs/`。
- 发布说明只保留必要结论；必须区分编译通过、JVM 测试和设备实测。
- 删除/移动文件要同步修正链接。第三方源码包仅保留所需运行部分及许可证，不导入整套示例网站。
