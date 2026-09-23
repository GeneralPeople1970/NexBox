package com.nexbox.app.app

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import com.nexbox.app.util.NexLog
import com.nexbox.app.util.HostLifecycleLogging
import org.osmdroid.config.Configuration
import top.niunaijun.blackbox.BlackBoxCore
import java.io.File

class App : Application() {

    companion object {

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private lateinit var mContext: Context

        @JvmStatic
        fun getContext(): Context {
            return mContext
        }
    }

    override fun attachBaseContext(base: Context?) {
        try {
            super.attachBaseContext(base)

            if (base != null) NexLog.install(base)

            try {
                BlackBoxCore.get().closeCodeInit()
            } catch (e: Exception) {
                NexLog.e("App", "Error in closeCodeInit: ${e.message}", e)
            }

            try {
                BlackBoxCore.get().onBeforeMainApplicationAttach(this, base)
            } catch (e: Exception) {
                NexLog.e("App", "Error in onBeforeMainApplicationAttach: ${e.message}", e)
            }

            mContext = base!!

            try {
                AppManager.doAttachBaseContext(base)
            } catch (e: Exception) {
                NexLog.e("App", "Error in doAttachBaseContext: ${e.message}", e)
            }

            try {
                BlackBoxCore.get().onAfterMainApplicationAttach(this, base)
            } catch (e: Exception) {
                NexLog.e("App", "Error in onAfterMainApplicationAttach: ${e.message}", e)
            }
        } catch (e: Exception) {
            NexLog.e("App", "Critical error in attachBaseContext: ${e.message}", e)
            if (base != null) {
                mContext = base
            }
        }
    }

    override fun onCreate() {
        try {
            super.onCreate()

            NexLog.install(this)
            HostLifecycleLogging.install(this)

            configureOsmdroid()

            AppManager.doOnCreate()
            NexLog.i("App", "stage=applicationReady pid=${android.os.Process.myPid()}")
        } catch (e: Exception) {
            NexLog.e("App", "Error in onCreate", e)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        NexLog.w("App", "stage=memoryPressure level=$level")
    }

    /**
     * 全局配置 osmdroid。
     *
     * `userAgentValue` 必须设置：osmdroid 6.1.11 的默认值是字面量 "osmdroid"，
     * 而 OpenStreetMap 系列 tile source 的策略会明确拒绝该值，`TileDownloader`
     * 会在发出 HTTP 请求之前就直接返回 null——表现就是地图永远加载不出瓦片。
     *
     * 顺序要紧：先 `load()`（它会从 SharedPreferences 读回旧值），再赋值。
     * 瓦片缓存指向应用私有目录，避免 scoped storage 相关问题。
     */
    private fun configureOsmdroid() {
        try {
            val config = Configuration.getInstance()
            config.load(this, getSharedPreferences("osmdroid", Context.MODE_PRIVATE))
            config.userAgentValue = packageName
            config.osmdroidBasePath = File(cacheDir, "osmdroid")
            config.osmdroidTileCache = File(config.osmdroidBasePath, "tiles")
        } catch (e: Exception) {
            NexLog.e("App", "Error configuring osmdroid: ${e.message}", e)
        }
    }
}
