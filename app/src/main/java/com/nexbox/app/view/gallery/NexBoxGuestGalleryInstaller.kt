package com.nexbox.app.view.gallery

import com.nexbox.app.util.NexLog

import android.content.Context
import android.util.AtomicFile
import java.io.File
import top.niunaijun.blackbox.BlackBoxCore

object NexBoxGuestGalleryInstaller {
    private const val TAG = "GuestGalleryInstaller"
    private const val PACKAGE_NAME = "com.nexbox.gallery"

    @Synchronized
    fun ensureInstalled(context: Context, userId: Int): Boolean {
        val operation = NexLog.operation(TAG, "ensureGallery", "userId=$userId package=$PACKAGE_NAME")
        return try {
            // Refresh even a non-empty cache: it can belong to a previous host APK.
            val assetFile = refreshBundledGallery(context)
            val bundled = requireNotNull(context.packageManager.getPackageArchiveInfo(assetFile.path, 0))
            require(bundled.packageName == PACKAGE_NAME) { "Unexpected bundled gallery package" }
            val installed = BlackBoxCore.getBPackageManager().getPackageInfo(PACKAGE_NAME, 0, userId)
            if (!needsGalleryUpgrade(installed?.longVersionCode, bundled.longVersionCode)) {
                operation.finish(detail = "alreadyCurrent=true version=${bundled.longVersionCode}")
                return true
            }
            // The package installer replaces code while retaining per-user data.
            // Do not uninstall: that would also remove the gallery's user data.
            val res = BlackBoxCore.get().installPackageAsUser(assetFile, userId)
            operation.finish(res.success, "version=${bundled.longVersionCode} reason=${res.msg}")
            res.success
        } catch (e: Exception) {
            operation.fail(e)
            false
        }
    }

    internal fun needsGalleryUpgrade(installedVersion: Long?, bundledVersion: Long): Boolean =
        installedVersion == null || installedVersion < bundledVersion

    internal fun refreshBundledGallery(context: Context): File {
        val file = File(context.cacheDir, "nexbox-gallery-stub.apk")
        val atomicFile = AtomicFile(file)
        val output = atomicFile.startWrite()
        try {
            context.assets.open("blackbox-gallery-stub.apk").use { it.copyTo(output) }
            atomicFile.finishWrite(output)
        } catch (error: Throwable) {
            atomicFile.failWrite(output)
            throw error
        }
        return file
    }

    fun launch(context: Context, userId: Int): Boolean {
        if (!ensureInstalled(context, userId)) return false
        return BlackBoxCore.get().launchApk(PACKAGE_NAME, userId)
    }
}
