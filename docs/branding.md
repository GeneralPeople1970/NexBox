# NexBox 图标：山猫面具

<img src="images/icon.png" width="256" alt="NexBox 山猫面具图标">

采用已选定的山猫面具概念，重新绘制为原生矢量：尖耳、镂空双眼、不对称脸颊与右侧月牙缺口。
不含字母、文字、盒子或立方体。常规版为朱橙背景 `#BB3E18`、暖白面具 `#FFF4DE`。
概念预览由 imagegen 生成；运行时使用可编辑矢量路径，不使用概念图的光晕、展示背景或位图截图。

## 共享资源

[branding/icon.svg](../branding/icon.svg) 是唯一几何与品牌颜色源稿。
面具与眼洞属于同一个复合路径，SVG 使用 `fill-rule="evenodd"`，Android 使用
`android:fillType="evenOdd"`。眼睛是真正透明的孔洞，可随任意系统主题底色显示。

| 资源或入口 | 用途 |
| --- | --- |
| [branding/res/](../branding/res/) | 主应用、内置图库共用的 Android 前景、背景、单色层和自适应图标 |
| [images/icon.png](images/icon.png) | 中英文 README 共用的 1024×1024 展示图，圆角外侧透明 |
| [branding/icon-512.png](../branding/icon-512.png) | 512×512 满版素材，不预切圆角 |
| `rememberNexBoxHomeIcon()` | Material 3、Miuix、液态玻璃导航共用的主页矢量图标 |
| `AboutSettingScreen` | 从 PackageManager 读取当前应用自适应图标，自动使用新资源 |

主应用和 `nexbox-gallery-stub` 的 `sourceSets.main.res` 已引用 `branding/res`；manifest 使用
`@mipmap/ic_launcher` / `@mipmap/ic_launcher_round`。两种入口使用相同资源，不在模块内另存一份。

## 安卓原生适配与莫奈取色

- 前景和背景分层，108×108 视口，主体置于中心半径 33 的安全区域内。
- 背景为满版纯色；圆形、圆角方形等实际裁切由 Android 启动器决定，不把蒙版烘焙进前景。
- 彩色前景与单色层共用同一面具路径及相同的 even-odd 填充规则。
- Android 13+ 的启动器支持且用户开启“主题图标”时，系统按壁纸和主题给 `monochrome` 层着色。
  单色资源中的白色仅提供不透明度形状，不是最终显示颜色；应用无需读取壁纸或申请相关权限。
- Android 12 / 12L、未开启主题图标或不支持该功能的启动器，仍使用朱橙与暖白的常规自适应图标。
- 桌面主题图标不等于应用内部启用动态配色。应用保留现有 Material 3 / Miuix 配色设置；
  主页面具由导航项当前主题颜色着色。关于页保留应用常规品牌配色及系统图标蒙版。

规则来源：[Android adaptive icons](https://developer.android.com/develop/ui/compose/system/icon_design_adaptive)。

主页的 24dp 图框直接复用共享单色路径，保留眼洞且不随 RTL 镜像。
源轮廓边界为 `(29, 28)` 至 `(79, 81)`；采用 63.6 的视口和 `(22.2, 22.7)` 原点，
获得约 18.87×20dp 的几何轮廓。细小耳尖在低像素密度下会自然抗锯齿。

## 修改与导出

已有 Node.js 和 branding 依赖时，仅重新写出 XML 与 PNG：

```powershell
node branding/export-icons.cjs --assets-only
```

此模式只导出生产图标资源，不生成 build 目录下的预览、不运行检查模式，也不调用 Gradle。
导出器支持纯色及 even-odd 镂空；后续修改应编辑 SVG 后重新导出，不直接改生成的 XML。
原有完整导出和 `--check` 模式保留供后续开发使用，当前替换未执行这些模式。

## 本次变更范围（2026-09-21）

已替换共享 SVG、Android 图标层、README 图片，并重新标定主页显示比例。
关于页和内置图库通过已有共享资源引用同步获得新图标。
原有图标回归检查源码中关于双片形状、背景色和几何签名的预期已改为山猫版本。
仅导出和查看静态资源；按要求未打包、构建、运行测试、安装应用或启动模拟器。
旧图标的历史设备验证结果不代表此版本已经完成设备验证。

## 旧图标残留清理（2026-09-21）

全项目文件与已有归档的静态排查发现旧文档标题、旧图标预览、主应用及图库的旧资源中间文件、
旧 APK（包括历史验证目录中的副本）、图库压缩 assets，以及 Bcore 的旧机器人图标 lint AAR。
已更新文档标题并删除 69 个确认过期的产物及对应 APK 输出清单；没有重新构建或伪造新安装包。
源码里的桌面、单色、主页、关于页、内置图库与 README 入口统一引用山猫资源。

图库 `versionCode` 从 2 升到 3，`versionName` 从 1.1 升到 1.2。
现有安装逻辑会在下次使用新版内嵌图库时原地更新旧版本，保留分身数据，避免相同版本号使旧图标继续驻留。
相应已有回归检查源码已同步更新，未执行测试。

`build/ui-verification`、`build/ui-review` 等目录中的历史截图和日志保留为当时的记录，
其中旧图标不代表当前版本。第三方参考素材、用户原始截图和 Git 历史不作品牌资源替换。
历史记录引用的旧 APK 已随此次过期产物清理移除；保留的截图及日志不视为新图标的验证结果。
