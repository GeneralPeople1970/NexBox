# 日志调试

入口为「设置 → 关于 → 日志调试」。页面按调试开关、当前会话状态及操作、日志列表排列，
使用单一滚动容器。右上角筛选按钮打开当前皮肤的原生菜单，完整显示详细、调试、信息、警告、错误。
选中某等级显示该等级及以上；选「全部等级」取消筛选。日志最新在前，最多保留 3,000 条。

## 两个独立开关

- **日志调试**：把通过 `NexLog` 记录的结构化宿主日志写入内存与应用日志文件，供页面查看和导出。
- **ADB 日志输出**：将相同来源的日志写入 Logcat，统一标签 `NexBox`，可用
  `adb logcat -s NexBox` 抓取。不需要开启本地记录，也不会启用 Android 的 USB / 无线调试。

两个开关分别解决应用内排查和电脑端抓取，故不合并。默认均关闭，使用 `app_prefs` 独立保存，
关闭记录保留已经收集的内容。偏好采用 `SharedPreferences.apply()`，同步异常保留原状态；
和外观偏好一样，它不保证报告异步磁盘写入失败。

开关不是系统日志总开关：沙盒/Bcore 日志、系统日志，以及直接使用 `android.util.Log` 的其他调用
不受影响。页面不读取完整 Logcat，不应将页面日志当作整个沙盒的完整诊断记录。

## 清空、落盘与导出

- 内存列表属于本次进程会话；重启恢复开关，不把上次文件日志重新载入列表。
- 文件位于应用外部私有文件目录（不可用时回退内部目录）下的 `logs/nexbox.log`，
  512 KiB 后轮转为一份 `.1` 备份。
- 清空必须确认，清除全部等级的内存记录与本地日志文件/备份，不只是当前筛选结果。
  不更改开关、系统 Logcat 或已经生成/分享的导出文件。
- 「导出全部」在点击时获取当前内存快照，后台生成文本文件并通过 FileProvider 分享。
  无论页面筛选为何，都导出快照中所有等级，按时间正序排列；不追加 Logcat dump，
  因此不会混入清空前或停止记录后的日志。导出期间禁用重复导出与清空。
- 设置、内存快照和文件任务入队顺序由 `LogRecorder` 串行化；磁盘操作由单线程队列执行，
  不阻塞 Compose 主线程。双开关关闭时，不生成错误堆栈。

## 验证

`LogRecorderTest` 覆盖四种开关组合、偏好恢复和损坏值、保存异常、关闭保留历史、容量与唯一 ID、
清空、等级阈值及并发顺序。`StringResourceParityTest` 检查英文、简体、繁体资源一致性。

`LogScreenUiTest` 使用生产页面和隔离状态，不清空用户的真实日志或修改其偏好。
在 Material 3 / Miuix 的浅色、深色模式下分别验证开关、完整等级与选中语义、筛选恢复、
空状态、导出入口、清空确认、大字体小窗口和等级文字的实际渲染可见性，并生成截图到测试应用的
`cache/log-screen-verification/`。

`LogExportTest` 使用显式传入的合成快照，验证实际 FileProvider URI 可读取、完整等级名称、多行消息、
时间顺序，以及连续导出互不覆盖。不修改真实日志历史或开关。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
adb shell am instrument -w -e class com.nexbox.app.view.setting.LogScreenUiTest,com.nexbox.app.util.LogExportTest com.nexbox.app.test/androidx.test.runner.AndroidJUnitRunner
```

设备测试必须在安装对应 Debug APK 与测试 APK 后运行。编译测试 APK 不等于设备验证通过。

### 2026-09-21 验证结果

- JBR 21 下 Debug 与 AndroidTest APK 构建通过；应用 JVM 测试 112 项通过，其中日志采集测试 10 项。
- MuMu Android 15 / API 35、1080×1920、480 dpi：32 项日志页 UI 测试和 2 项实际文件导出测试全部通过。
- 已查看两套皮肤浅/深色的默认、记录中、日志列表、筛选菜单和紧凑大字体截图。修复了 Miuix
  禁用清空按钮缺少禁用语义、警告文字与底色相同，以及日志行使用了不合适容器色的问题。
- 固定 APK、原始测试输出、单元测试 XML 和截图位于 `build/ui-verification/2026-09-21-logging/`。
  `instrumentation-final.txt` 是最终通过记录；同目录早期失败记录用于保留修复过程。
- 本轮未构建 Release，未测试真实 USB/无线调试连接、全部 Android 版本或沙盒/Bcore 日志。
  UI 用例不清空真实日志，不修改用户调试/外观偏好；模拟器覆盖安装保留应用数据。
