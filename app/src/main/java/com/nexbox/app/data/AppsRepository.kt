package com.nexbox.app.data

import com.nexbox.app.util.NexLog
import com.nexbox.app.util.LogPrivacy

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.MutableLiveData
import java.io.File
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.fake.frameworks.BUserManager
import top.niunaijun.blackbox.utils.AbiUtils
import com.nexbox.app.R
import com.nexbox.app.app.AppManager
import com.nexbox.app.app.App
import com.nexbox.app.bean.AppInfo
import com.nexbox.app.bean.InstalledAppBean
import com.nexbox.app.util.MemoryManager
import com.nexbox.app.util.AppListPermission
import com.nexbox.app.util.HostAppListAccessException
import java.util.concurrent.atomic.AtomicLong
import com.nexbox.app.util.getString


class AppsRepository {
    val TAG: String = "AppsRepository"
    private val mInstalledList = mutableListOf<InstalledAppBean>()
    private val hostVersion = HostPreviewVersion()

    /**
     * 宿主应用列表是否已扫描过。
     *
     * 标志位放在仓储而不是 ViewModel：本仓储由 [com.nexbox.app.util.InjectionUtil]
     * 以进程级单例持有，而 ViewModel 是按导航条目创建的——放在 ViewModel 里会导致
     * 每次进入应用选择器都重新遍历一遍所有 APK 读 ABI，而列表内容是一样的。
     */
    fun isHostPreviewLoaded(): Boolean = hostVersion.isLoaded

    /** Invalidate without waiting for a blocking APK scan on the UI thread. */
    fun invalidateHostPreview() {
        hostVersion.invalidate()
    }


    private fun safeLoadAppLabel(applicationInfo: ApplicationInfo): String {
        return try {
            BlackBoxCore.getPackageManager().getApplicationLabel(applicationInfo).toString()
        } catch (e: Exception) {
            NexLog.w(TAG, "Failed to load label for ${applicationInfo.packageName}: ${e.message}", e)
            applicationInfo.packageName
        }
    }


    private fun safeLoadAppIcon(
            applicationInfo: ApplicationInfo
    ): android.graphics.drawable.Drawable? {
        return try {

            if (MemoryManager.shouldSkipIconLoading()) {
                NexLog.w(
                        TAG,
                        "Memory pressure, deferring icon for ${applicationInfo.packageName}"
                )
                return null
            }

            val icon = BlackBoxCore.getPackageManager().getApplicationIcon(applicationInfo)


            if (icon is android.graphics.drawable.BitmapDrawable) {
                val bitmap = icon.bitmap

                if (bitmap.width > 96 || bitmap.height > 96) {
                    try {
                        val scaledBitmap =
                                android.graphics.Bitmap.createScaledBitmap(bitmap, 96, 96, true)
                        android.graphics.drawable.BitmapDrawable(
                                BlackBoxCore.getPackageManager()
                                        .getResourcesForApplication(applicationInfo.packageName),
                                scaledBitmap
                        )
                    } catch (e: Exception) {
                        NexLog.w(
                                TAG,
                                "Failed to scale icon for ${applicationInfo.packageName}: ${e.message}", e
                        )
                        icon
                    }
                } else {
                    icon
                }
            } else {
                icon
            }
        } catch (e: Exception) {
            NexLog.w(TAG, "Failed to load icon for ${applicationInfo.packageName}: ${e.message}", e)
            null
        }
    }

    fun previewInstallList(): Boolean {
        return try {
            AppListPermission.requireHostAccess(App.getContext())
            val revision = hostVersion.current
            synchronized(mInstalledList) {
                val installedPackages: List<PackageInfo?> =
                        BlackBoxCore.getPackageManager().getInstalledPackages(0)
                val installedList = mutableListOf<InstalledAppBean>()

                for (installedPackage in validPackageEntries(installedPackages) { it.packageName }) {
                    val installedApplication = installedPackage.applicationInfo ?: continue
                    try {
                        val source = installedApplication.sourceDir ?: continue
                        val file = File(source)

                        if (!AbiUtils.isSupport(file)) continue


                        if (BlackBoxCore.get().isBlackBoxApp(installedApplication.packageName)) {
                            NexLog.d(
                                    TAG,
                                    "Filtering out NexBox app: ${installedApplication.packageName}"
                            )
                            continue
                        }

                        val info =
                                InstalledAppBean(
                                        safeLoadAppLabel(installedApplication),
                                        safeLoadAppIcon(
                                                installedApplication
                                        ),
                                        installedApplication.packageName,
                                        source,
                                        isSystemApp = (installedApplication.flags and
                                            (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0,
                                        apkSizeBytes = installedApkSize(source, installedApplication.splitSourceDirs),
                                        firstInstallTime = installedPackage.firstInstallTime.takeIf { it > 0 },
                                        lastUpdateTime = installedPackage.lastUpdateTime.takeIf { it > 0 }
                                )
                        installedList.add(info)
                    } catch (e: Exception) {
                        NexLog.e(
                                TAG,
                                "Error processing app ${installedApplication.packageName}: ${e.message}", e
                        )
                    }
                }
                AppListPermission.requireHostAccess(App.getContext())
                check(hostVersion.current == revision) { "Host application access changed during scan" }
                this.mInstalledList.clear()
                this.mInstalledList.addAll(installedList)
                // An invalidation between the check and this publication must still win.
                hostVersion.markLoaded(revision)
            }
            true
        } catch (e: HostAppListAccessException) {
            invalidateHostPreview()
            throw e
        } catch (e: Exception) {
            NexLog.e(TAG, "Error in previewInstallList: ${e.message}", e)
            false
        }
    }

    fun getInstalledAppList(
            userID: Int,
            loadingLiveData: MutableLiveData<Boolean>,
            appsLiveData: MutableLiveData<List<InstalledAppBean>>
    ) {
        try {
            loadingLiveData.postValue(true)
            appsLiveData.postValue(getInstalledAppList(userID))
        } catch (e: Exception) {
            NexLog.e(TAG, "Error in getInstalledAppList: ${e.message}", e)
            appsLiveData.postValue(emptyList())
        } finally {
            loadingLiveData.postValue(false)
        }
    }

    /** Metadata stays cached, but a temporarily deferred icon is never a permanent cache hit. */
    fun getInstalledAppList(userID: Int): List<InstalledAppBean> = synchronized(mInstalledList) {
        AppListPermission.requireHostAccess(App.getContext())
        check(isHostPreviewLoaded()) { "Host application list needs a fresh scan" }
        retryMissingEntries(
            entries = mInstalledList,
            canRetry = { !MemoryManager.shouldSkipIconLoading() },
            isMissing = { it.icon == null },
            retry = { app ->
                try {
                    val info = BlackBoxCore.getPackageManager().getApplicationInfo(app.packageName, 0)
                    app.copy(icon = safeLoadAppIcon(info))
                } catch (e: Exception) {
                    NexLog.w(TAG, "Could not retry icon for ${app.packageName}: ${e.message}", e)
                    app
                }
            }
        )
        val blackBoxCore = BlackBoxCore.get()
        mInstalledList.map {
            it.copy(isInstalled = blackBoxCore.isInstalled(it.packageName, userID))
        }.also {
            AppListPermission.requireHostAccess(App.getContext())
            check(isHostPreviewLoaded()) { "Host application access changed during badge loading" }
        }
    }

    fun getVmInstallList(userId: Int, appsLiveData: MutableLiveData<List<AppInfo>>) {
        try {

            if (MemoryManager.isMemoryCritical()) {
                NexLog.w(
                        TAG,
                        "Memory critical (${MemoryManager.getMemoryUsagePercentage()}%), forcing garbage collection"
                )
                MemoryManager.forceGarbageCollectionIfNeeded()
            }

            val blackBoxCore = BlackBoxCore.get()


            val users = blackBoxCore.users.orEmpty().filterNotNull()
            NexLog.d(TAG, "getVmInstallList: userId=$userId, total users=${users.size}")
            users.forEach { user -> NexLog.d(TAG, "User: userId=${user.id} generation=${user.createTime}") }

            val sortListData = AppManager.mRemarkSharedPreferences.getString("AppList$userId", "")
            val sortList = sortListData?.split(",")


            var applicationList: List<ApplicationInfo?>? = null
            var retryCount = 0
            val maxRetries = 3

            while (applicationList == null && retryCount < maxRetries) {
                try {
                    applicationList = blackBoxCore.getInstalledApplications(0, userId)
                    if (applicationList == null) {
                        NexLog.w(
                                TAG,
                                "getVmInstallList: Attempt ${retryCount + 1} returned null, retrying..."
                        )
                        retryCount++
                        Thread.sleep(100)
                    }
                } catch (e: Exception) {
                    NexLog.e(
                            TAG,
                            "getVmInstallList: Error getting applications on attempt ${retryCount + 1}: ${e.message}", e
                    )
                    retryCount++
                    if (retryCount < maxRetries) {
                        Thread.sleep(200)
                    }
                }
            }


            if (applicationList == null) {
                NexLog.e(
                        TAG,
                        "getVmInstallList: applicationList is null for userId=$userId after $maxRetries attempts"
                )
                appsLiveData.postValue(emptyList())
                return
            }


            NexLog.d(
                    TAG,
                    "getVmInstallList: userId=$userId, applicationList.size=${applicationList.size}"
            )
            val validApplications = validPackageEntries(applicationList) { it.packageName }
            if (validApplications.isNotEmpty()) {
                NexLog.d(TAG, "First app: ${validApplications.first().packageName}")
            } else {
                NexLog.w(TAG, "getVmInstallList: No applications found for userId=$userId")
            }

            val appInfoList = mutableListOf<AppInfo>()


            val sortedApplicationList =
                    if (!sortList.isNullOrEmpty()) {
                        try {
                            validApplications.sortedWith(AppsSortComparator(sortList))
                        } catch (e: Exception) {
                            NexLog.e(TAG, "getVmInstallList: Error sorting applications: ${e.message}", e)
                            validApplications
                        }
                    } else {
                        validApplications
                    }


            sortedApplicationList.forEachIndexed { index, applicationInfo ->
                try {

                    if (index > 0 && index % 25 == 0) {
                        if (MemoryManager.isMemoryCritical()) {
                            NexLog.w(TAG, "Memory critical during processing, forcing GC")
                            MemoryManager.forceGarbageCollectionIfNeeded()
                        }
                    }


                    if (applicationInfo.packageName.isNullOrBlank()) {
                        NexLog.w(
                                TAG,
                                "getVmInstallList: Skipping app with null/blank package name at index $index"
                        )
                        return@forEachIndexed
                    }

                    val info =
                            AppInfo(
                                    safeLoadAppLabel(applicationInfo),
                                    safeLoadAppIcon(
                                            applicationInfo
                                    ),
                                    applicationInfo.packageName,
                                    applicationInfo.sourceDir ?: "",
                                    false
                            )

                    appInfoList.add(info)


                    if (index > 0 && index % 50 == 0) {
                        NexLog.d(
                                TAG,
                                "getVmInstallList: Processed $index/${sortedApplicationList.size} apps - ${MemoryManager.getMemoryInfo()}"
                        )
                    }
                } catch (e: Exception) {
                    NexLog.e(
                            TAG,
                            "getVmInstallList: Error processing app at index $index (${applicationInfo.packageName}): ${e.message}", e
                    )

                }
            }

            NexLog.d(
                    TAG,
                    "getVmInstallList: processed ${appInfoList.size} apps - ${MemoryManager.getMemoryInfo()}"
            )



            if (appInfoList.isEmpty()) {
                NexLog.d(
                        TAG,
                        "getVmInstallList: No virtual apps found for userId=$userId, showing empty list (correct for new users)"
                )
            } else {
                NexLog.d(
                        TAG,
                        "getVmInstallList: Showing ${appInfoList.size} virtual apps for userId=$userId"
                )
            }


            try {
                appsLiveData.postValue(appInfoList)
            } catch (e: Exception) {
                NexLog.e(TAG, "getVmInstallList: Error posting to LiveData: ${e.message}", e)
            }
        } catch (e: Exception) {
            NexLog.e(TAG, "getVmInstallList: Critical error: ${e.message}", e)
            appsLiveData.postValue(emptyList())
        }
    }

    fun getVmInstallListSync(userId: Int): List<AppInfo> {
        val list = mutableListOf<AppInfo>()
        try {
            val applicationList: List<ApplicationInfo?> =
                BlackBoxCore.get().getInstalledApplications(0, userId).orEmpty()
            for (applicationInfo in validPackageEntries(applicationList) { it.packageName }) {
                try {
                    list.add(AppInfo(safeLoadAppLabel(applicationInfo), safeLoadAppIcon(applicationInfo),
                        applicationInfo.packageName, applicationInfo.sourceDir ?: "", false))
                } catch (e: Exception) {
                    NexLog.w(TAG, "Could not read virtual app ${applicationInfo.packageName}: ${e.message}", e)
                }
            }
        } catch (e: Exception) {
            NexLog.e(TAG, "Error in getVmInstallListSync: ${e.message}", e)
        }
        return list
    }

    /**
     * @param onSuccess 安装成功后的回调，在调用线程上执行。
     *   应用选择器据此把主界面切换到刚安装的分身。
     */
    fun installApk(
            source: String,
            userId: Int,
            resultLiveData: MutableLiveData<String?>,
            onSuccess: (() -> Unit)? = null
    ) = synchronized(UsersRepository.mutationLock) {
        val operation = NexLog.operation(TAG, "legacyInstall", "userId=$userId source=${LogPrivacy.source(source)}")
        try {
            UsersRepository.prepareInstall(userId)
            val normalizedSource = normalizeApkSource(source)
            val parsedUri = runCatching { Uri.parse(normalizedSource) }.getOrNull()
            val scheme = parsedUri?.scheme
            val looksLikeApkPath =
                    normalizedSource.endsWith(".apk", ignoreCase = true) ||
                            normalizedSource.contains(".apk?", ignoreCase = true) ||
                            normalizedSource.endsWith(".apks", ignoreCase = true) ||
                            normalizedSource.contains(".apks?", ignoreCase = true)
            val localFile = if (scheme.isNullOrEmpty()) File(normalizedSource) else null
            val isLocalFilePath = localFile?.exists() == true || looksLikeApkPath
            val isContentOrFileUri = scheme == ContentResolver.SCHEME_CONTENT || scheme == ContentResolver.SCHEME_FILE

            NexLog.i(
                TAG,
                "installApk: userId=$userId scheme=${scheme ?: "<none>"} " +
                    "isContentOrFileUri=$isContentOrFileUri isLocalFilePath=$isLocalFilePath " +
                    "source=${LogPrivacy.source(normalizedSource)}"
            )


            if (normalizedSource.contains("nexbox") ||
                            normalizedSource.contains("blackbox") ||
                            normalizedSource.contains("niunaijun") ||
                            normalizedSource.contains("vspace") ||
                            normalizedSource.contains("virtual")
            ) {

                try {
                    val hostPackageName = BlackBoxCore.getHostPkg()

                    // For local file paths we can pre-check the archive; for content/file Uris the core
                    // install path will still reject the host package after parsing.
                    if (isLocalFilePath) {
                        val file = localFile ?: File(normalizedSource)
                        if (file.exists()) {
                            val packageInfo =
                                    BlackBoxCore.getPackageManager()
                                            .getPackageArchiveInfo(file.absolutePath, 0)
                            if (packageInfo != null && packageInfo.packageName == hostPackageName) {
                                resultLiveData.postValue(
                                        "Cannot install NexBox from within NexBox. This would create infinite recursion and is not allowed for security reasons."
                                )
                                operation.finish(false, "reason=self_install")
                                return@synchronized
                            }
                        }
                    }
                } catch (e: Exception) {
                    NexLog.w(TAG, "Could not verify if this is NexBox app: ${e.message}", e)
                }
            }

            val blackBoxCore = BlackBoxCore.get()

            val installResult = when {
                isContentOrFileUri && parsedUri != null -> {
                    blackBoxCore.installPackageAsUser(parsedUri, userId)
                }

                isLocalFilePath -> {
                    val file = localFile ?: File(normalizedSource)
                    blackBoxCore.installPackageAsUser(file, userId)
                }

                else -> {
                    // Treat as package-name cloning (installed-on-host -> install-by-system).
                    blackBoxCore.installPackageAsUser(normalizedSource, userId)
                }
            }

            val installedPackage = installResult.packageName
            operation.step("receipt", "package=$installedPackage success=${installResult.success} reason=${installResult.msg}")
            val userService = checkNotNull(BUserManager.get().service) { "User manager service unavailable" }
            val installedUser = if (installResult.success) userService.getUserInfo(userId) else null
            val confirmed = completeInstallAfterScan(
                reportedSuccess = installResult.success && !installedPackage.isNullOrBlank(),
                scanUsers = ::scanUser,
                confirmTarget = {
                    val currentUser = userService.getUserInfo(userId)
                    val packageService = checkNotNull(BlackBoxCore.getBPackageManager().service) {
                        "Package manager service unavailable"
                    }
                    installedUser != null && currentUser != null &&
                        installedUser.createTime == currentUser.createTime &&
                        packageService.isInstalled(installedPackage, userId)
                },
                onSuccess = {
                    updateAppSortList(userId, checkNotNull(installedPackage), true)
                    resultLiveData.postValue(getString(R.string.install_success))
                    onSuccess?.invoke()
                }
            )
            operation.finish(confirmed, "package=$installedPackage generation=${installedUser?.createTime} readBackConfirmed=$confirmed")
            if (!confirmed) {
                resultLiveData.postValue(getString(R.string.install_fail,
                    installResult.msg ?: getString(R.string.install_not_confirmed)))
            }
        } catch (e: Exception) {
            operation.fail(e)
            resultLiveData.postValue("Installation failed: ${e.message}")
        }
    }

    private fun normalizeApkSource(source: String): String {
        val s = source.trim()
        if (s.isEmpty()) return s

        // Some pickers/providers return malformed forms like:
        // - "content:/authority/..." (missing second slash)
        // - "/content:/authority/..." (File.absolutePath of the malformed form)
        if (s.startsWith("/content:/")) {
            return "content://" + s.removePrefix("/content:/")
        }
        if (s.startsWith("content:/") && !s.startsWith("content://")) {
            return "content://" + s.removePrefix("content:/")
        }
        if (s.startsWith("/file:/")) {
            return "file://" + s.removePrefix("/file:/")
        }
        if (s.startsWith("file:/") && !s.startsWith("file://")) {
            return "file://" + s.removePrefix("file:/")
        }
        return s
    }

    fun unInstall(packageName: String, userID: Int, resultLiveData: MutableLiveData<String?>) {
        val operation = NexLog.operation(TAG, "legacyUninstall", "package=$packageName userId=$userID")
        try {
            BlackBoxCore.get().uninstallPackageAsUser(packageName, userID)
            updateAppSortList(userID, packageName, false)
            scanUser()
            resultLiveData.postValue(getString(R.string.uninstall_success))
            operation.finish(detail = "stageResult=request_returned")
        } catch (e: Exception) {
            operation.fail(e)
            resultLiveData.postValue("Uninstallation failed: ${e.message}")
        }
    }

    fun launchApk(packageName: String, userId: Int, launchLiveData: MutableLiveData<Boolean>) {
        val operation = NexLog.operation(TAG, "launchApp", "package=$packageName userId=$userId")
        try {
            val result = BlackBoxCore.get().launchApk(packageName, userId)
            launchLiveData.postValue(result)
            operation.finish(result, "stageResult=dispatch_returned")
        } catch (e: Exception) {
            operation.fail(e)
            launchLiveData.postValue(false)
        }
    }

    fun clearApkData(packageName: String, userID: Int, resultLiveData: MutableLiveData<String>) {
        val operation = NexLog.operation(TAG, "legacyClearAppData", "package=$packageName userId=$userID")
        try {
            BlackBoxCore.get().clearPackage(packageName, userID)
            resultLiveData.postValue(getString(R.string.clear_success))
            operation.finish(detail = "stageResult=request_returned")
        } catch (e: Exception) {
            operation.fail(e)
            resultLiveData.postValue("Clear failed: ${e.message}")
        }
    }


    private fun scanUser() = UsersRepository.pruneEmptyUsers()

    private fun updateAppSortList(userID: Int, pkg: String, isAdd: Boolean) {
        NexLog.d(TAG, "action=updateSortList userId=$userID package=$pkg add=$isAdd")
        try {
            val savedSortList = AppManager.mRemarkSharedPreferences.getString("AppList$userID", "")

            val sortList = linkedSetOf<String>()
            if (savedSortList != null) {
                sortList.addAll(savedSortList.split(","))
            }

            if (isAdd) {
                sortList.add(pkg)
            } else {
                sortList.remove(pkg)
            }

            AppManager.mRemarkSharedPreferences.edit().apply {
                putString("AppList$userID", sortList.joinToString(","))
                apply()
            }
        } catch (e: Exception) {
            NexLog.e(TAG, "Error updating app sort list: ${e.message}", e)
        }
    }


    fun updateApkOrder(userID: Int, dataList: List<AppInfo>) {
        val operation = NexLog.operation(TAG, "reorderApps", "userId=$userID count=${dataList.size}")
        try {
            AppManager.mRemarkSharedPreferences.edit().apply {
                putString("AppList$userID", dataList.joinToString(",") { it.packageName })
                apply()
            }
            operation.finish()
        } catch (e: Exception) {
            operation.fail(e)
        }
    }
}

/** A stale scan cannot revalidate the cache after access was revoked, even at publication time. */
internal class HostPreviewVersion {
    private val revision = AtomicLong()
    @Volatile private var loadedRevision = -1L
    val current: Long get() = revision.get()
    val isLoaded: Boolean get() = loadedRevision == current
    fun invalidate() { revision.incrementAndGet() }
    fun markLoaded(version: Long) { loadedRevision = version }
}

/** Binder/PackageManager lists are platform types and may contain malformed null entries. */
internal inline fun <T : Any> validPackageEntries(
    entries: Iterable<T?>,
    packageName: (T) -> String?
): List<T> = entries.filterNotNull().filter { !packageName(it).isNullOrBlank() }

/** Keep the metadata cache, but retry only the missing pieces after pressure recedes. */
internal inline fun <T> retryMissingEntries(
    entries: MutableList<T>,
    canRetry: () -> Boolean,
    isMissing: (T) -> Boolean,
    retry: (T) -> T
) {
    for (index in entries.indices) {
        val entry = entries[index]
        if (isMissing(entry) && canRetry()) entries[index] = retry(entry)
    }
}

/** Ordering boundary shared with regression tests; no success event can precede cleanup. */
internal inline fun completeInstallAfterScan(
    reportedSuccess: Boolean,
    scanUsers: () -> Unit,
    confirmTarget: () -> Boolean,
    onSuccess: () -> Unit
): Boolean {
    scanUsers()
    if (!reportedSuccess || !confirmTarget()) return false
    onSuccess()
    return true
}
