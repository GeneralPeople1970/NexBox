package com.nexbox.app.view.list

import android.app.Activity
import android.app.KeyguardManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.nexbox.app.view.main.MainActivity
import org.junit.rules.ExternalResource
import java.util.WeakHashMap

/** Prepare each test's foreground entry without changing OEM background-start permissions. */
internal class XpForegroundHostRule : ExternalResource() {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val screenFlags = WeakHashMap<Activity, Boolean>()
    private val lifecycle = ActivityLifecycleCallback { activity, stage ->
        if (stage == Stage.RESUMED) {
            val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (!screenFlags.containsKey(activity)) {
                screenFlags[activity] = activity.window.attributes.flags and flag != 0
            }
            activity.window.addFlags(flag)
        }
    }

    override fun before() {
        val context = instrumentation.targetContext
        check(context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
            context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false) {
            "Unlock the device and keep its screen on before running Xposed UI integration tests"
        }
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(lifecycle)
        }
        try {
            val component = "${context.packageName}/${MainActivity::class.java.name}"
            val descriptor = instrumentation.uiAutomation.executeShellCommand(
                "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $component"
            )
            val result = ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
            check("Status: ok" in result) { "Cannot foreground test host: $result" }
        } catch (error: Throwable) {
            after()
            throw error
        }
    }

    override fun after() {
        instrumentation.runOnMainSync {
            ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(lifecycle)
            screenFlags.forEach { (activity, hadFlag) ->
                if (!hadFlag) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            screenFlags.clear()
        }
    }
}
