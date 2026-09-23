package com.nexbox.app.data

import android.net.Uri
import com.nexbox.app.app.App
import com.nexbox.app.util.NexLog
import com.nexbox.app.util.LogPrivacy
import java.io.File
import java.util.zip.ZipFile
import top.niunaijun.blackbox.BlackBoxCore

/** Owns an immutable staged document until the request is accepted, cancelled, or cleared. */
data class CloneInstallSource(
    val source: String,
    val packageName: String,
    private val temporary: File? = null,
    val fromInstalledPackage: Boolean = false
) : AutoCloseable {
    override fun close() {
        temporary?.let {
            if (it.exists() && !it.delete()) NexLog.w("Install", "action=releaseStagedSource package=$packageName success=false")
        }
    }
}

fun prepareCloneSource(source: String): CloneInstallSource = NexLog.trace("Install", "prepareSource", "source=${LogPrivacy.source(source)}") { operation ->
    val context = App.getContext()
    val normalized = source.trim()
    val uri = Uri.parse(normalized)
    if (uri.scheme == null && !normalized.contains('/') && !normalized.endsWith(".apk", true) &&
        !normalized.endsWith(".apks", true)) {
        val info = context.packageManager.getPackageInfo(normalized, 0)
        require(info.packageName != BlackBoxCore.getHostPkg()) { "Cannot clone NexBox itself" }
        operation.step("hostPackageValidated", "package=${info.packageName}")
        return@trace CloneInstallSource(requireNotNull(info.applicationInfo?.sourceDir), info.packageName,
            fromInstalledPackage = true)
    }

    val staged = File.createTempFile("clone-", ".apk", context.cacheDir)
    try {
        val input = when (uri.scheme) {
            "content" -> requireNotNull(context.contentResolver.openInputStream(uri))
            "file" -> File(requireNotNull(uri.path)).inputStream()
            null -> File(normalized).inputStream()
            else -> error("Unsupported APK source")
        }
        input.use { from -> staged.outputStream().use { to -> from.copyTo(to) } }
        operation.step("documentStaged", "bytes=${staged.length()}")
        val directPackage = context.packageManager.getPackageArchiveInfo(staged.path, 0)?.packageName
        if (directPackage != null) {
            require(directPackage != BlackBoxCore.getHostPkg()) { "Cannot clone NexBox itself" }
            operation.step("apkValidated", "package=$directPackage")
            return@trace CloneInstallSource(staged.path, directPackage, staged)
        }

        // Keep bundles identifiable even when a content URI has no extension or only one APK.
        val bundle = File(staged.parentFile, staged.nameWithoutExtension + ".apks")
        check(staged.renameTo(bundle)) { "Could not stage APK bundle" }
        try {
            val packageNames = linkedSetOf<String>()
            ZipFile(bundle).use { zip ->
                val entries = zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.endsWith(".apk", true) }.toList()
                require(entries.isNotEmpty() && entries.size <= 256) { "Invalid APK bundle" }
                operation.step("bundleInspected", "apkCount=${entries.size}")
                for (entry in entries) {
                    // Never use archive entry paths as extraction destinations.
                    val apk = File.createTempFile("clone-part-", ".apk", context.cacheDir)
                    try {
                        zip.getInputStream(entry).use { input -> apk.outputStream().use { input.copyTo(it) } }
                        val info = requireNotNull(context.packageManager.getPackageArchiveInfo(apk.path, 0)) {
                            "Cannot read APK bundle entry"
                        }
                        packageNames += info.packageName
                    } finally { apk.delete() }
                }
            }
            require(packageNames.size == 1) { "APK bundle contains different applications" }
            val packageName = packageNames.single()
            require(packageName != BlackBoxCore.getHostPkg()) { "Cannot clone NexBox itself" }
            operation.step("bundleValidated", "package=$packageName")
            return@trace CloneInstallSource(bundle.path, packageName, bundle)
        } catch (e: Exception) { bundle.delete(); throw e }
    } catch (e: Exception) { staged.delete(); throw e }
}
