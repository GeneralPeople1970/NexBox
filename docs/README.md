# NexBox 文档索引

本目录分三类：**项目文档**（本项目编写、随代码演进）、**参考资料**（第三方库的离线资料，
非本项目编写）、**效果示例**（界面目标形态的截图）。

改动界面或外观系统前，先读 [appearance.md](appearance.md)；它定义了配色、圆角、玻璃的契约。
改动 XP 相关逻辑前读 [xposed.md](xposed.md)。

## 项目文档

| 文档 | 内容 | 何时读 |
| --- | --- | --- |
| [releases/1.0.md](releases/1.0.md) | 首发版本、签名与构建验证、安装包和已知边界 | 下载或验收 1.0 时 |
| [testing-1.0.md](testing-1.0.md) | 完整功能回归清单、NexProbe 独立测试 App 与调试协议 | 准备自动化测试或新建探针项目时 |
| [appearance.md](appearance.md) | 外观系统契约：两套皮肤、配色规则、圆角与透明度 token、液态玻璃的承载范围与三级采样开关、验证记录 | 改任何界面或外观设置之前 |
| [branding.md](branding.md) | 山猫面具图标：唯一矢量源稿、共享资源、莫奈主题图标、导出方式与旧资源清理 | 修改品牌或启动器图标之前 |
| [xposed.md](xposed.md) | XP 运行时的接入范围与验证状态 | 改 `:xposed-runtime` 或模块加载流程之前 |
| [fixes-design.md](fixes-design.md) | 待修问题清单的修复约定与实现边界 | 处理待修清单中的条目时 |
| [user-management.md](user-management.md) | 用户代次、多开确认、空用户清理、同号全新环境与测试边界 | 修改安装入口或用户生命周期时 |
| [logging.md](logging.md) | 日志调试与 ADB 独立开关、筛选、清空、导出和验证边界 | 修改日志调试页面或 NexLog 时 |

根目录还有三个文件，不放在 `docs/` 下：

- [README.md](../README.md) / [README_EN.md](../README_EN.md) —— 项目门面，面向使用者。
- [NexBox-待修问题清单.md](../NexBox-待修问题清单.md) —— 待办清单，`fixes-design.md` 对应它。

## 参考资料

`reference/` 下是三个界面库的离线资料，**不是本项目的设计规范**。
大型镜像与生成索引仅保留在本地，不进入 1.0 首次提交；新克隆仓库需先按
[同步说明](reference/README.md#重新联网更新) 重建，下面的镜像链接才会存在。应用构建不依赖这些资料。
2026-09-19 已从官方来源联网补充全文镜像：保留原件、逐页 Markdown、完整代码/表格、
版本化源码和可下载媒体，不做摘要。统一入口见 [reference/README.md](reference/README.md)，
AI 文件/标题索引见 [reference/llms.txt](reference/llms.txt)。

在线文档可能比项目版本更新——引用前先核对 `gradle/libs.versions.toml`、BOM 约束与
对应版本源码。显式声明的版本不一定等于 Gradle 最终选择的版本。

| 文档 | 对应依赖 | 已知的版本偏差 |
| --- | --- | --- |
| [Material 3 官方全文](reference/material3/README.md) | `androidx.compose.material3` | 分开保存设计规范、在线 API、BOM/版本化源码；项目 BOM 的 Material 3 约束为 `1.4.0` |
| [Miuix 官方全文](reference/miuix/README.md) | `top.yukonga.miuix.kmp:miuix` | 同时保留 `v0.8.6` 与当前版的完整中英文文档/源码；当前多模块 API 不能直接当作单体 `miuix` 的能力 |
| [Liquid Glass 官方全文](reference/liquid-glass/README.md) | `io.github.kyant0:backdrop` | 同时保留 `1.0.6` 与当前分支完整源码；官网没有独立的版本化文档入口 |

原有 `reference/material3.md`、`reference/miuix.md`、`reference/liquid-glass.md` 整理稿保持原样，
只作为历史资料保留；阅读官方原文优先使用上表的新入口。抓取边界、失效链接和校验结果均在
各镜像的 README、来源清单及 [总校验记录](reference/VERIFICATION.json) 中明确记录。

## 效果示例

[images/style-showcase/](images/style-showcase/) 是界面目标形态的截图，按「皮肤 × 液态玻璃」
编号。**这些是参照目标的形态记录，不是本项目的截图**——对照实现时看结构，不要照抄其中的文案。

| 图 | 内容 | 对应实现 |
| --- | --- | --- |
| [01-md3-glass-off](images/style-showcase/01-md3-glass-off.jpg) | Material 3，玻璃关闭 | 底栏贴边满宽、不透明 |
| [02-md3-glass-on](images/style-showcase/02-md3-glass-on.jpg) | Material 3，玻璃开启 | 底栏浮起为胶囊并采样身后内容 |
| [03-miuix-glass-off](images/style-showcase/03-miuix-glass-off.jpg) | Miuix，玻璃关闭 | 同上，换皮肤 |
| [04-miuix-glass-on](images/style-showcase/04-miuix-glass-on.jpg) | Miuix，玻璃开启 | 同上，换皮肤 |
| [05-miuix](images/style-showcase/05-miuix.jpg) | Miuix | 同上 |
| [06-settings-picker-rows](images/style-showcase/06-settings-picker-rows.jpg) | 设置页里的选择行 | [NexBoxPickerRow](../app/src/main/java/com/nexbox/app/ui/components/NexBoxPicker.kt)：当前值显示在行右侧 |
| [07-settings-picker-popup](images/style-showcase/07-settings-picker-popup.jpg) | 点击选择行之后 | 就地弹出选项菜单，选中项用主题色加勾选标记 |

01–05 的成对 `*-glass-off` / `*-glass-on` 说明了底栏的目标行为：玻璃关闭时贴边满宽、
不透明，开启时浮起为胶囊并采样身后内容。两套皮肤遵循同一规则。

06–07 说明枚举型设置项的目标交互：**不要弹对话框**。当前值直接显示在行上，点开是一个
不遮挡页面的弹出菜单——切界面风格时能同时看到效果，这是外观设置最低的要求。

## 约定

- 项目文档写在 `docs/` 根下；第三方资料一律放 `docs/reference/`，不要混在一起。
- 文档里的相对链接要能点开。改动目录结构后同步更新本索引。
- 验证记录写在对应文档末尾，标注日期与设备，并明确区分「已实测」与「仅编译通过」。
