package com.nexbox.app.view.main

import android.app.Application
import android.content.Context
import android.util.Log
import java.io.File
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.app.BActivityThread
import top.niunaijun.blackbox.app.configuration.AppLifecycleCallback
import top.niunaijun.blackbox.app.configuration.ClientConfiguration
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager
import top.niunaijun.blackbox.fake.frameworks.BUserManager
import com.nexbox.app.app.App
import com.nexbox.app.app.AppFreezeButtonManager
import com.nexbox.app.app.AppFreezeManager
import com.nexbox.app.app.rocker.RockerManager
import com.nexbox.app.biz.cache.AppSharedPreferenceDelegate


class NexBoxLoader {

    private var mHideRoot by AppSharedPreferenceDelegate(App.getContext(), false)

    private var mDaemonEnable by AppSharedPreferenceDelegate(App.getContext(), false)
    private var mShowShortcutPermissionDialog by AppSharedPreferenceDelegate(App.getContext(), true)

    private var mUseVpnNetwork by AppSharedPreferenceDelegate(App.getContext(), false)

    private var mDisableFlagSecure by AppSharedPreferenceDelegate(App.getContext(), false)

    fun hideRoot(): Boolean {
        return try {
            mHideRoot
        } catch (e: Exception) {
            Log.e(TAG, "Error getting hideRoot: ${e.message}")
            false
        }
    }

    fun invalidHideRoot(hideRoot: Boolean) {
        try {
            this.mHideRoot = hideRoot
        } catch (e: Exception) {
            Log.e(TAG, "Error setting hideRoot: ${e.message}")
        }
    }

    fun disableFlagSecure(): Boolean {
        return try {
            mDisableFlagSecure
        } catch (e: Exception) {
            Log.e(TAG, "Error getting disableFlagSecure: ${e.message}")
            false
        }
    }

    fun invalidDisableFlagSecure(disable: Boolean) {
        try {
            this.mDisableFlagSecure = disable
        } catch (e: Exception) {
            Log.e(TAG, "Error setting disableFlagSecure: ${e.message}")
        }
    }

    fun daemonEnable(): Boolean {
        return try {
            mDaemonEnable
        } catch (e: Exception) {
            Log.e(TAG, "Error getting daemonEnable: ${e.message}")
            false
        }
    }

    fun invalidDaemonEnable(enable: Boolean) {
        try {
            this.mDaemonEnable = enable
        } catch (e: Exception) {
            Log.e(TAG, "Error setting daemonEnable: ${e.message}")
        }
    }

    fun showShortcutPermissionDialog(): Boolean {
        return try {
            mShowShortcutPermissionDialog
        } catch (e: Exception) {
            Log.e(TAG, "Error getting showShortcutPermissionDialog: ${e.message}")
            true
        }
    }

    fun invalidShortcutPermissionDialog(show: Boolean) {
        try {
            this.mShowShortcutPermissionDialog = show
        } catch (e: Exception) {
            Log.e(TAG, "Error setting showShortcutPermissionDialog: ${e.message}")
        }
    }

    fun useVpnNetwork(): Boolean {
        return try {
            mUseVpnNetwork
        } catch (e: Exception) {
            Log.e(TAG, "Error getting useVpnNetwork: ${e.message}")
            false
        }
    }

    fun invalidUseVpnNetwork(enable: Boolean) {
        try {
            this.mUseVpnNetwork = enable
        } catch (e: Exception) {
            Log.e(TAG, "Error setting useVpnNetwork: ${e.message}")
        }
    }

    fun getBlackBoxCore(): BlackBoxCore {
        return try {
            BlackBoxCore.get()
        } catch (e: Exception) {
            Log.e(TAG, "Error getting BlackBoxCore: ${e.message}")
            throw e
        }
    }

    fun addLifecycleCallback() {
        try {
            BlackBoxCore.get()
                    .addAppLifecycleCallback(
                            object : AppLifecycleCallback() {
                                override fun beforeCreateApplication(
                                        packageName: String?,
                                        processName: String?,
                                        context: Context?,
                                        userId: Int
                                ) {
                                    try {
                                        DeviceSpoofManager.applyToCurrentProcess(userId)
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error in beforeCreateApplication: ${e.message}")
                                    }
                                }

                                override fun beforeApplicationOnCreate(
                                        packageName: String?,
                                        processName: String?,
                                        application: Application?,
                                        userId: Int
                                ) {
                                }

                                override fun afterApplicationOnCreate(
                                        packageName: String?,
                                        processName: String?,
                                        application: Application?,
                                        userId: Int
                                ) {
                                    try {
                                        RockerManager.init(application, userId)
                                    } catch (e: Exception) {
                                        Log.e(
                                                TAG,
                                                "Error in afterApplicationOnCreate: ${e.message}"
                                        )
                                    }
                                }

                                override fun onStoragePermissionNeeded(
                                        packageName: String?,
                                        userId: Int
                                ): Boolean {
                                    try {
                                        val intent =
                                                android.content.Intent(
                                                        "com.nexbox.app.REQUEST_STORAGE_PERMISSION"
                                                )
                                        intent.putExtra("package_name", packageName)
                                        intent.putExtra("user_id", userId)
                                        intent.setPackage(App.getContext().packageName)
                                        App.getContext().sendBroadcast(intent)
                                        return false
                                    } catch (e: Exception) {
                                        Log.e(
                                                TAG,
                                                "Error in onStoragePermissionNeeded: ${e.message}"
                                        )
                                        return false
                                    }
                                }

                                override fun onActivityStarted(activity: android.app.Activity) {
                                    try {
                                        AppFreezeButtonManager.sync(activity)
                                        AppFreezeManager.onActivityStarted(
                                                BActivityThread.getAppPackageName(),
                                                BActivityThread.getUserId()
                                        )
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error in onActivityStarted: ${e.message}")
                                    }
                                }

                                override fun onActivityResumed(activity: android.app.Activity) {
                                    try {
                                        AppFreezeButtonManager.sync(activity)
                                        AppFreezeManager.onActivityResumed(
                                                BActivityThread.getAppPackageName(),
                                                BActivityThread.getUserId()
                                        )
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error in onActivityResumed: ${e.message}")
                                    }
                                }

                                override fun onActivityStopped(activity: android.app.Activity) {
                                    try {
                                        AppFreezeManager.onActivityStopped(
                                                BActivityThread.getAppPackageName(),
                                                BActivityThread.getUserId(),
                                                activity.isChangingConfigurations
                                        )
                                        if (!activity.isChangingConfigurations) {
                                            AppFreezeButtonManager.remove(activity)
                                        }
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error in onActivityStopped: ${e.message}")
                                    }
                                }

                                override fun onActivityCreated(
                                        activity: android.app.Activity,
                                        savedInstanceState: android.os.Bundle?
                                ) {
                                    try {
                                        AppFreezeButtonManager.sync(activity)
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error in onActivityCreated: ${e.message}")
                                    }
                                }

                                override fun onActivityDestroyed(activity: android.app.Activity) {
                                    try {
                                        AppFreezeButtonManager.remove(activity)
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error in onActivityDestroyed: ${e.message}")
                                    }
                                }
                            }
                    )
        } catch (e: Exception) {
            Log.e(TAG, "Error adding lifecycle callback: ${e.message}")
        }
    }

    fun attachBaseContext(context: Context) {
        try {
            BlackBoxCore.get()
                    .doAttachBaseContext(
                            context,
                            object : ClientConfiguration() {
                                override fun getHostPackageName(): String {
                                    return try {
                                        context.packageName
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error getting package name: ${e.message}")
                                        "unknown"
                                    }
                                }

                                override fun isHideRoot(): Boolean {
                                    return try {
                                        mHideRoot
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error checking hideRoot: ${e.message}")
                                        false
                                    }
                                }

                                override fun isEnableDaemonService(): Boolean {
                                    return try {
                                        mDaemonEnable
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error checking daemonEnable: ${e.message}")
                                        false
                                    }
                                }

                                override fun isUseVpnNetwork(): Boolean {
                                    return try {
                                        mUseVpnNetwork
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error checking useVpnNetwork: ${e.message}")
                                        false
                                    }
                                }

                                override fun isDisableFlagSecure(): Boolean {
                                    return try {
                                        mDisableFlagSecure
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error checking disableFlagSecure: ${e.message}")
                                        false
                                    }
                                }

                                override fun requestInstallPackage(
                                        file: File?,
                                        userId: Int
                                ): Boolean {
                                    if (file == null || !file.exists()) {
                                        return false
                                    }
                                    return try {
                                        // 沙盒内应用发起安装时，把 APK 装进它所在的沙盒分身。
                                        // 返回 true 表示由 Bcore 接管（不弹系统安装器）；
                                        // 失败时返回 false，交由宿主系统安装器兜底，保持原有行为。
                                        val result = BlackBoxCore.get()
                                                .installPackageAsUser(file, userId)
                                        val packageName = result.packageName
                                        val confirmed = result.success && !packageName.isNullOrBlank() &&
                                            BUserManager.get().service?.getUserInfo(userId) != null &&
                                            BlackBoxCore.getBPackageManager().service
                                                ?.isInstalled(packageName, userId) == true
                                        if (!confirmed) {
                                            Log.w(TAG, "requestInstallPackage not confirmed: ${result.msg}")
                                        }
                                        confirmed
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error in requestInstallPackage: ${e.message}")
                                        false
                                    }
                                }
                            }
                    )
        } catch (e: Exception) {
            Log.e(TAG, "Error in attachBaseContext: ${e.message}")
        }
    }

    fun doOnCreate() {
        try {
            BlackBoxCore.get().doCreate()
            try {
                BlackBoxCore.get().addServiceAvailableCallback {
                    Log.d(TAG, "Services became available")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error registering service available callback: ${e.message}")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error in doOnCreate: ${e.message}")
        }
    }

    companion object {
        val TAG: String = NexBoxLoader::class.java.simpleName
    }
}
