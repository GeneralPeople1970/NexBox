package com.onebitmonochrome.nexbox.view.gallery

import android.content.Context
import android.util.Log
import java.io.File
import top.niunaijun.blackbox.BlackBoxCore

object NexBoxGuestGalleryInstaller {
    private const val TAG = "GuestGalleryInstaller"

    fun ensureInstalled(context: Context, userId: Int): Boolean {
        return try {
            if (BlackBoxCore.get().isInstalled("com.onebitmonochrome.blackboxgallery", userId)) {
                return true
            }
            val assetFile = File(context.cacheDir, "nexbox-gallery-stub.apk")
            if (!assetFile.exists() || assetFile.length() == 0L) {
                context.assets.open("blackbox-gallery-stub.apk").use { input ->
                    assetFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
            val res = BlackBoxCore.get().installPackageAsUser(assetFile, userId)
            res.success
        } catch (e: Exception) {
            Log.e(TAG, "Error installing guest gallery stub: ${e.message}")
            false
        }
    }

    fun launch(context: Context, userId: Int): Boolean {
        if (!ensureInstalled(context, userId)) return false
        return BlackBoxCore.get().launchApk("com.onebitmonochrome.blackboxgallery", userId)
    }
}
