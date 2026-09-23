package com.nexbox.app.util

import com.nexbox.app.util.NexLog

import android.app.ActivityManager
import android.content.Context
import com.nexbox.app.app.App

/**
 * 进程内存压力探测。
 *
 * 系统页缓存可回收，物理内存占用比例不是应用内存压力。
 * 解码决策只使用系统 lowMemory/threshold 和本进程距堆上限的余量。
 */
object MemoryManager {

    private const val TAG = "MemoryManager"

    /**
     * 读取结果缓存。`getMemoryInfo` 是一次跨进程调用，
     * 而列表扫描会针对每个应用询问一次内存状态，不缓存会把 IPC 打爆。
     */
    private const val CACHE_TTL_MS = 1_000L
    private var cachedInfo: ActivityManager.MemoryInfo? = null
    private var cachedAt = 0L

    fun getAvailableMemory(context: Context): Long {
        return readMemoryInfo(context)?.availMem ?: 0L
    }

    /** 当前内存占用百分比（0-100）。无法读取时返回 0，即「不认为有压力」。 */
    fun getMemoryUsagePercentage(context: Context? = null): Int {
        val mi = readMemoryInfo(context ?: App.getContext()) ?: return 0
        val total = mi.totalMem
        if (total <= 0L) return 0
        val usedRatio = (total - mi.availMem).toDouble() / total.toDouble()
        return (usedRatio * 100).toInt().coerceIn(0, 100)
    }

    /** 暂缓解码；调用方必须保留对缺失图标的重试机会。 */
    fun shouldSkipIconLoading(context: Context? = null): Boolean {
        return readPressure(context ?: App.getContext()).skipIconLoading
    }

    /** 不因可回收的系统页缓存而反复强制 GC。 */
    fun isMemoryCritical(context: Context? = null): Boolean {
        return readPressure(context ?: App.getContext()).critical
    }

    fun forceGarbageCollectionIfNeeded() {
        System.gc()
    }

    fun getMemoryInfo(context: Context? = null): String {
        val mi = readMemoryInfo(context ?: App.getContext())
            ?: return "Memory status unavailable"
        val usedMb = (mi.totalMem - mi.availMem) / (1024 * 1024)
        val totalMb = mi.totalMem / (1024 * 1024)
        val flag = if (mi.lowMemory) ", low memory" else ""
        return "Memory $usedMb/$totalMb MB (${getMemoryUsagePercentage(context)}%)$flag"
    }

    private fun readPressure(context: Context): MemoryPressureSnapshot {
        val info = readMemoryInfo(context)
        val runtime = Runtime.getRuntime()
        return MemoryPressureSnapshot(
            systemLowMemory = info?.lowMemory == true,
            availableBytes = getAvailableMemory(context),
            thresholdBytes = info?.threshold ?: 0L,
            heapUsedBytes = runtime.totalMemory() - runtime.freeMemory(),
            heapMaxBytes = runtime.maxMemory()
        )
    }

    @Synchronized
    private fun readMemoryInfo(context: Context): ActivityManager.MemoryInfo? {
        val now = System.nanoTime() / 1_000_000L
        val cached = cachedInfo
        if (cached != null && now - cachedAt < CACHE_TTL_MS) {
            return cached
        }
        return try {
            val activityManager =
                context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(mi)
            cachedInfo = mi
            cachedAt = now
            mi
        } catch (e: Exception) {
            NexLog.e(TAG, "Error getting memory info: ${e.message}", e)
            null
        }
    }
}

/** Pure decision boundary: total physical RAM deliberately does not participate. */
internal data class MemoryPressureSnapshot(
    val systemLowMemory: Boolean,
    val availableBytes: Long,
    val thresholdBytes: Long,
    val heapUsedBytes: Long,
    val heapMaxBytes: Long
) {
    private val systemUnderPressure: Boolean
        get() = systemLowMemory || (thresholdBytes > 0L && availableBytes in 0L..thresholdBytes)

    private fun heapUsageAtLeast(percent: Int): Boolean =
        heapMaxBytes > 0L && heapUsedBytes.coerceAtLeast(0L).toDouble() / heapMaxBytes >= percent / 100.0

    val skipIconLoading: Boolean get() = systemUnderPressure || heapUsageAtLeast(85)
    val critical: Boolean get() = systemUnderPressure || heapUsageAtLeast(92)
}
