package com.nexbox.app.data

import com.nexbox.app.util.NexLog
import com.nexbox.app.util.LogPrivacy

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.ContentResolver
import android.net.Uri
import android.graphics.drawable.Drawable
import androidx.lifecycle.MutableLiveData
import java.io.File
import com.nexbox.core.NexBoxCore
import com.nexbox.core.fake.frameworks.BUserManager
import com.nexbox.core.utils.AbiUtils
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
    private val hostMetadata = mutableMapOf<String, CachedHostApp>()
    private val requestedHostIcons = mutableSetOf<String>()
    private var hostLocaleTags = ""

    private data class CachedHostApp(
        val revision: HostPackageRevision,
        val application: ApplicationInfo,
        val preview: InstalledAppBean?
    )

    /**
     * 宿主应用列表是否已扫描过。
     *
     * 标志位放在仓储而不是 ViewModel：本仓储由 [com.nexbox.app.util.InjectionUtil]
     * 以进程级单例持有，而 ViewModel 是按导航条目创建的——放在 ViewModel 里会导致
     * 每次进入应用选择器都重新遍历一遍所有 APK 读 ABI，而列表内容是一样的。
     */
    fun isHostPreviewLoaded(): Boolean = hostVersion.isLoaded &&
        hostLocaleTags == App.getContext().resources.configuration.locales.toLanguageTags()

    fun isHostPreviewEmpty(): Boolean = synchronized(mInstalledList) { mInstalledList.isEmpty() }

    /** Invalidate without waiting for a blocking APK scan on the UI thread. */
    fun invalidateHostPreview() {
        hostVersion.invalidate()
    }


    private fun safeLoadAppLabel(applicationInfo: ApplicationInfo): String {
        return try {
            NexBoxCore.getPackageManager().getApplicationLabel(applicationInfo).toString()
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

            val icon = NexBoxCore.getPackageManager().getApplicationIcon(applicationInfo)


            if (icon is android.graphics.drawable.BitmapDrawable) {
                val bitmap = icon.bitmap

                if (bitmap.width > 96 || bitmap.height > 96) {
                    try {
                        val scaledBitmap =
                                android.graphics.Bitmap.createScaledBitmap(bitmap, 96, 96, true)
                        android.graphics.drawable.BitmapDrawable(
                                NexBoxCore.getPackageManager()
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
        val operation = NexLog.operation(TAG, "scanHostApps")
        return try {
            AppListPermission.requireHostAccess(App.getContext())
            val revision = hostVersion.current
            synchronized(mInstalledList) {
                val localeTags = App.getContext().resources.configuration.locales.toLanguageTags()
                val installedPackages: List<PackageInfo?> =
                    NexBoxCore.getPackageManager().getInstalledPackages(0)
                val installedList = mutableListOf<InstalledAppBean>()
                val nextMetadata = mutableMapOf<String, CachedHostApp>()
                var reused = 0

                for (installedPackage in validPackageEntries(installedPackages) { it.packageName }) {
                    val application = installedPackage.applicationInfo ?: continue
                    if (NexBoxCore.get().isNexBoxApp(installedPackage.packageName)) continue
                    try {
                        val source = application.sourceDir ?: continue
                        val packageRevision = HostPackageRevision(
                            source, application.splitSourceDirs.orEmpty().toList(),
                            installedPackage.firstInstallTime, installedPackage.lastUpdateTime,
                            application.flags, localeTags
                        )
                        val cached = hostMetadata[installedPackage.packageName]
                            ?.takeIf { it.revision == packageRevision }
                        if (cached != null) {
                            reused++
                            nextMetadata[installedPackage.packageName] = cached
                            cached.preview?.let(installedList::add)
                            continue
                        }

                        val info = if (supportsInstalledAbi(application, source)) InstalledAppBean(
                            safeLoadAppLabel(application),
                            // Decode only the icons of visible rows, after the list is already
                            // usable. Eagerly decoding every system package delayed first display.
                            null,
                            installedPackage.packageName,
                            source,
                            isSystemApp = (application.flags and
                                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0,
                            apkSizeBytes = installedApkSize(source, application.splitSourceDirs),
                            firstInstallTime = installedPackage.firstInstallTime.takeIf { it > 0 },
                            lastUpdateTime = installedPackage.lastUpdateTime.takeIf { it > 0 }
                        ) else null
                        nextMetadata[installedPackage.packageName] = CachedHostApp(packageRevision, application, info)
                        info?.let(installedList::add)
                    } catch (error: Exception) {
                        NexLog.e(TAG, "action=readHostApp package=${installedPackage.packageName}", error)
                    }
                }
                AppListPermission.requireHostAccess(App.getContext())
                check(hostVersion.current == revision) { "Host application access changed during scan" }
                mInstalledList.clear()
                mInstalledList.addAll(installedList)
                hostMetadata.clear()
                hostMetadata.putAll(nextMetadata)
                requestedHostIcons.retainAll(nextMetadata.keys)
                hostLocaleTags = localeTags
                // An invalidation between the check and this publication must still win.
                hostVersion.markLoaded(revision)
                operation.finish(detail = "packages=${installedPackages.size} compatible=${installedList.size} reused=$reused")
            }
            true
        } catch (error: HostAppListAccessException) {
            invalidateHostPreview()
            operation.fail(error)
            throw error
        } catch (error: Exception) {
            operation.fail(error)
            false
        }
    }

    private fun supportsInstalledAbi(application: ApplicationInfo, source: String): Boolean {
        // PackageManager already knows the installed native ABI. A known match is enough
        // to accept it without opening its APK. An absent/mismatched field is NOT proof of
        // incompatibility (the APK may contain other ABIs), so retain the archive fallback.
        val knownCompatible = runCatching {
            val abis = AbiUtils.getInstalledAbis(application)
            hostAbiKnownCompatible(abis.getOrNull(0), abis.getOrNull(1), NexBoxCore.is64Bit())
        }.getOrDefault(false)
        if (knownCompatible) return true
        // This repository caches by package revision. AbiUtils.isSupport uses a global
        // File-only cache, which can retain an obsolete ABI result after an in-place update.
        val archive = AbiUtils(File(source))
        return archive.isEmptyAib() || if (NexBoxCore.is64Bit()) archive.is64Bit() else archive.is32Bit()
    }

    /** Called only for rows entering the viewport; null icons stay retryable after memory pressure. */
    fun loadHostAppIcon(packageName: String, sourceDir: String?): Drawable? = synchronized(mInstalledList) {
        AppListPermission.requireHostAccess(App.getContext())
        if (!isHostPreviewLoaded()) return@synchronized null
        val revision = hostVersion.current
        val cached = hostMetadata[packageName]
            ?.takeIf { it.revision.sourcePath == sourceDir } ?: return@synchronized null
        val preview = cached.preview ?: return@synchronized null
        preview.icon?.let { return@synchronized it }
        requestedHostIcons += packageName
        val icon = safeLoadAppIcon(cached.application) ?: return@synchronized null
        AppListPermission.requireHostAccess(App.getContext())
        if (revision != hostVersion.current) return@synchronized null
        val updated = preview.copy(icon = icon)
        hostMetadata[packageName] = cached.copy(preview = updated)
        val index = mInstalledList.indexOfFirst { it.packageName == packageName }
        if (index >= 0) mInstalledList[index] = updated
        icon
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
            isMissing = { it.icon == null && it.packageName in requestedHostIcons },
            retry = { app ->
                try {
                    val cached = hostMetadata[app.packageName]
                    val info = cached?.application ?: NexBoxCore.getPackageManager().getApplicationInfo(app.packageName, 0)
                    app.copy(icon = safeLoadAppIcon(info)).also { updated ->
                        if (cached != null) hostMetadata[app.packageName] = cached.copy(preview = updated)
                    }
                } catch (e: Exception) {
                    NexLog.w(TAG, "Could not retry icon for ${app.packageName}: ${e.message}", e)
                    app
                }
            }
        )
        // One Binder snapshot replaces an isInstalled IPC for every host package.
        val packageService = checkNotNull(NexBoxCore.getBPackageManager().service) { "Package manager service unavailable" }
        val clonedApps = checkNotNull(packageService.getInstalledApplications(0, userID)) { "Could not read cloned applications" }
        val installedNames = validPackageEntries(clonedApps) { it.packageName }.mapTo(hashSetOf()) { it.packageName }
        mInstalledList.map {
            it.copy(isInstalled = it.packageName in installedNames)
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

            val nexBoxCore = NexBoxCore.get()


            val users = nexBoxCore.users.orEmpty().filterNotNull()
            NexLog.d(TAG, "getVmInstallList: userId=$userId, total users=${users.size}")
            users.forEach { user -> NexLog.d(TAG, "User: userId=${user.id} generation=${user.createTime}") }

            val sortListData = AppManager.mRemarkSharedPreferences.getString("AppList$userId", "")
            val sortList = sortListData?.split(",")


            var applicationList: List<ApplicationInfo?>? = null
            var retryCount = 0
            val maxRetries = 3

            while (applicationList == null && retryCount < maxRetries) {
                try {
                    applicationList = nexBoxCore.getInstalledApplications(0, userId)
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
        // The convenience wrapper turns Binder failures into an empty list. Home must
        // distinguish those failures from an empty group to retain its last good snapshot.
        val service = checkNotNull(NexBoxCore.getBPackageManager().service) { "Package service unavailable" }
        val applicationList: List<ApplicationInfo?> = checkNotNull(service.getInstalledApplications(0, userId)) {
            "Virtual application list unavailable"
        }
        for (applicationInfo in validPackageEntries(applicationList) { it.packageName }) {
            try {
                list.add(AppInfo(safeLoadAppLabel(applicationInfo), safeLoadAppIcon(applicationInfo),
                    applicationInfo.packageName, applicationInfo.sourceDir ?: "", false))
            } catch (e: Exception) {
                NexLog.w(TAG, "Could not read virtual app ${applicationInfo.packageName}: ${e.message}", e)
            }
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


            // Detect self-installation from the actual archive/package identity, not
            // historical project names embedded somewhere in a path.
            if (isLocalFilePath || normalizedSource == NexBoxCore.getHostPkg()) {

                try {
                    val hostPackageName = NexBoxCore.getHostPkg()

                    // For local file paths we can pre-check the archive; for content/file Uris the core
                    // install path will still reject the host package after parsing.
                    if (isLocalFilePath) {
                        val file = localFile ?: File(normalizedSource)
                        if (file.exists()) {
                            val packageInfo =
                                    NexBoxCore.getPackageManager()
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

            val nexBoxCore = NexBoxCore.get()

            val installResult = when {
                isContentOrFileUri && parsedUri != null -> {
                    nexBoxCore.installPackageAsUser(parsedUri, userId)
                }

                isLocalFilePath -> {
                    val file = localFile ?: File(normalizedSource)
                    nexBoxCore.installPackageAsUser(file, userId)
                }

                else -> {
                    // Treat as package-name cloning (installed-on-host -> install-by-system).
                    nexBoxCore.installPackageAsUser(normalizedSource, userId)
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
                    val packageService = checkNotNull(NexBoxCore.getBPackageManager().service) {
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
            NexBoxCore.get().uninstallPackageAsUser(packageName, userID)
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
            val result = NexBoxCore.get().launchApk(packageName, userId)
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
            NexBoxCore.get().clearPackage(packageName, userID)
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

/** Metadata/ABI/icon cache identity; a refresh still queries the live PackageManager list. */
internal data class HostPackageRevision(
    val sourcePath: String,
    val splitPaths: List<String>,
    val firstInstallTime: Long,
    val lastUpdateTime: Long,
    val flags: Int,
    val localeTags: String
)

internal fun hostAbiKnownCompatible(primary: String?, secondary: String?, is64Bit: Boolean): Boolean {
    val supported = if (is64Bit) setOf("arm64-v8a") else setOf("armeabi-v7a", "armeabi")
    return primary in supported || secondary in supported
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
