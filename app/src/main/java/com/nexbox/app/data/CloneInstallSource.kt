package com.nexbox.app.data

import android.net.Uri
import android.os.Build
import com.nexbox.app.app.App
import com.nexbox.app.util.NexLog
import com.nexbox.app.util.LogPrivacy
import java.io.File
import java.io.IOException
import com.nexbox.core.NexBoxCore
import com.nexbox.core.core.system.pm.ApkBundle
import com.nexbox.core.core.system.pm.ApkSourcePolicy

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
    if (uri.scheme == null && !normalized.contains('/') && !normalized.contains('\\') &&
        !ApkSourcePolicy.isArchiveFileName(normalized)) {
        val info = context.packageManager.getPackageInfo(normalized, 0)
        require(info.packageName != NexBoxCore.getHostPkg()) { "Cannot clone NexBox itself" }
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
        input.use { from ->
            staged.outputStream().use { to ->
                val buffer = ByteArray(64 * 1024)
                var bytes = 0L
                while (true) {
                    val read = from.read(buffer)
                    if (read == -1) break
                    bytes += read
                    require(bytes <= ApkBundle.MAX_DOCUMENT_BYTES) { "The APK document exceeds the 4 GiB import limit" }
                    to.write(buffer, 0, read)
                }
            }
        }
        operation.step("documentStaged", "bytes=${staged.length()}")
        val isBundle = try {
            ApkSourcePolicy.isApksBundle(staged)
        } catch (error: IOException) {
            throw IllegalArgumentException("[sourceInspect] Unreadable APK/ZIP archive. Corrupt or encrypted APKM files are not supported.", error)
        }
        if (!isBundle) {
            val directPackage = requireNotNull(context.packageManager.getPackageArchiveInfo(staged.path, 0)?.packageName) {
                "[apkValidate] Cannot read this APK. For a split application, import the complete APKS/APKM/XAPK bundle."
            }
            require(directPackage != NexBoxCore.getHostPkg()) { "Cannot clone NexBox itself" }
            operation.step("apkValidated", "package=$directPackage")
            return@trace CloneInstallSource(staged.path, directPackage, staged)
        }

        // Keep bundles identifiable even when a content URI has no extension or only one APK.
        val bundle = File(staged.parentFile, staged.nameWithoutExtension + ".apks")
        check(staged.renameTo(bundle)) { "Could not stage APK bundle" }
        try {
            val abis = if (NexBoxCore.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
            val packageName = ApkBundle.prepare(bundle, context.cacheDir, abis) { stage, details ->
                operation.step(stage, details)
            }.use { prepared ->
                require(prepared.packageName != NexBoxCore.getHostPkg()) { "Cannot clone NexBox itself" }
                operation.step("bundleValidated", "package=${prepared.packageName} splits=${prepared.splitCount} toc=${prepared.hasToc}")
                prepared.packageName
            }
            return@trace CloneInstallSource(bundle.path, packageName, bundle)
        } catch (e: Exception) { bundle.delete(); throw e }
    } catch (e: Exception) { staged.delete(); throw e }
}
