package com.onebitmonochrome.nexbox.util

import android.app.ActivityManager
import android.content.Context
import android.util.Log

object MemoryManager {
    private const val TAG = "MemoryManager"

    fun getAvailableMemory(context: Context): Long {
        return try {
            val mi = ActivityManager.MemoryInfo()
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            activityManager.getMemoryInfo(mi)
            mi.availMem
        } catch (e: Exception) {
            Log.e(TAG, "Error getting memory: ${e.message}")
            0L
        }
    }

    fun shouldSkipIconLoading(context: Context? = null): Boolean = false

    fun getMemoryUsagePercentage(context: Context? = null): Int = 50

    fun isMemoryCritical(context: Context? = null): Boolean = false

    fun forceGarbageCollectionIfNeeded() {
        System.gc()
    }

    fun getMemoryInfo(context: Context? = null): String = "Memory Normal"
}
