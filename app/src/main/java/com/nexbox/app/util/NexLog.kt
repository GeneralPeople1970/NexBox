package com.nexbox.app.util

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * NexBox 的进程内结构化日志。
 *
 * 两个独立开关，默认关闭，并在下次启动时恢复：
 *  1. ADB 日志输出：镜像到 `android.util.Log`，统一 tag `NexBox`。
 *  2. 日志调试：写入私有目录及内存环形缓冲，通过 [entries] 实时展示 / 分享。
 *
 * 只覆盖宿主 UI 进程。分身（guest）跑在独立进程里，其日志需另经 Bcore 的 Slog 走 logcat。
 */
object NexLog {

    /** 日志等级。priority 对齐 [android.util.Log] 的常量，便于 println 透传。 */
    enum class Level(val label: String, val priority: Int) {
        VERBOSE("Verbose", Log.VERBOSE),
        DEBUG("Debug", Log.DEBUG),
        INFO("Information", Log.INFO),
        WARN("Warning", Log.WARN),
        ERROR("Error", Log.ERROR)
    }

    data class Entry(val timeMillis: Long, val level: Level, val tag: String, val message: String, val id: Long = 0)

    /** 统一的 logcat tag——单一过滤词即可抓到全部 NexLog 输出。 */
    const val LOGCAT_TAG = "NexBox"

    private const val MAX_FILE_BYTES = 512L * 1024
    private const val PREFS_NAME = "app_prefs"

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "nexlog-io").apply { isDaemon = true } }
    private val lineFormat = ThreadLocal.withInitial { SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US) }

    @Volatile private var appContext: Context? = null
    @Volatile private var logFile: File? = null

    private val recorder = LogRecorder(
        persist = { settings ->
            checkNotNull(appContext).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(LogSettings.RECORDING_KEY, settings.recordingEnabled)
                .putBoolean(LogSettings.ADB_KEY, settings.adbEnabled)
                .apply()
        },
        mirror = { level, tag, text -> Log.println(level.priority, LOGCAT_TAG, "[$tag] $text"); Unit },
        append = { entry -> io.execute { appendToFile(entry) } },
        clearFiles = {
            io.execute {
                runCatching {
                    logFile?.let { file ->
                        file.delete()
                        File(file.parentFile, file.name + ".1").delete()
                    }
                }
            }
        }
    )
    val entries = recorder.entries
    val settings = recorder.settings

    fun setRecordingEnabled(enabled: Boolean): Boolean = recorder.setRecordingEnabled(enabled)
    fun setAdbEnabled(enabled: Boolean): Boolean = recorder.setAdbEnabled(enabled)

    /** 在 [android.app.Application.onCreate] 里调用一次。重复调用安全。 */
    fun install(context: Context) {
        val app = context.applicationContext
        appContext = app
        recorder.restoreSettings(LogSettings.fromPreferences(
            runCatching { app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).all }.getOrDefault(emptyMap<String, Any>())
        ))
        io.execute {
            runCatching {
                val dir = File(app.getExternalFilesDir(null) ?: app.filesDir, "logs").apply { mkdirs() }
                logFile = File(dir, "nexbox.log")
            }
        }
        i("NexLog", "logging initialized; pull path=${logFilePath() ?: "(pending)"}")
    }

    fun v(tag: String, message: String, error: Throwable? = null) = log(Level.VERBOSE, tag, message, error)
    fun d(tag: String, message: String, error: Throwable? = null) = log(Level.DEBUG, tag, message, error)
    fun i(tag: String, message: String, error: Throwable? = null) = log(Level.INFO, tag, message, error)
    fun w(tag: String, message: String, error: Throwable? = null) = log(Level.WARN, tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = log(Level.ERROR, tag, message, error)

    fun log(level: Level, tag: String, message: String, error: Throwable? = null) {
        recorder.log(level, tag) {
            if (error == null) message else message + '\n' + stackTraceOf(error)
        }
    }

    /** 清空内存缓冲与磁盘文件。 */
    fun clear() = recorder.clear()

    /** 落盘日志文件的绝对路径，供页面提示 `adb pull`。null 表示尚未初始化。 */
    fun logFilePath(): String? = logFile?.absolutePath

    /**
     * 把当前日志导出到可分享的缓存文件，返回 FileProvider 的 content:// Uri。
     * 只导出点击时的已收集快照，不追加 logcat dump，避免重新带回清空前或停止记录后的日志。
     * 包含所有等级，与页面筛选无关。调用方须在 IO 线程执行。失败返回 null。
     */
    fun exportForShare(snapshot: List<Entry> = entries.value): Uri? {
        val context = appContext ?: return null
        return runCatching {
            val shareDir = File(context.cacheDir, "shared_logs").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
            val out = File.createTempFile("nexbox-log-$stamp-", ".txt", shareDir)
            val fmt = lineFormat.get()!!
            out.bufferedWriter().use { writer ->
                writer.appendLine("NexBox log export @ $stamp")
                writer.appendLine("package=${context.packageName} pid=${android.os.Process.myPid()}")
                writer.appendLine("---- collected host logs (${snapshot.size}); all levels ----")
                snapshot.forEach { writer.appendLine(format(it, fmt)) }
            }
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
        }.getOrNull()
    }

    private fun appendToFile(entry: Entry) {
        val file = logFile ?: return
        runCatching {
            if (file.length() > MAX_FILE_BYTES) {
                // 单份备份轮转，避免无限增长。
                val backup = File(file.parentFile, file.name + ".1")
                backup.delete()
                file.renameTo(backup)
            }
            PrintWriter(file.also { it.parentFile?.mkdirs() }.appendingWriter()).use {
                it.println(format(entry, lineFormat.get()!!))
            }
        }
    }

    private fun format(e: Entry, fmt: SimpleDateFormat): String =
        "${fmt.format(Date(e.timeMillis))} ${e.level.label}/${e.tag}: ${e.message}"

    private fun stackTraceOf(error: Throwable): String =
        StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString().trimEnd()

    private fun File.appendingWriter() = java.io.FileWriter(this, true)
}
