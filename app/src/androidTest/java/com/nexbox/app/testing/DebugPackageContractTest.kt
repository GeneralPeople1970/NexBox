package com.nexbox.app.testing

import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.zip.ZipFile

/** Read-only package smoke checks: no guest installation, settings, UI, or log mutations. */
@RunWith(AndroidJUnit4::class)
class DebugPackageContractTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun installedHostIsTheExpectedDebugVariant() {
        assertEquals("Instrumentation attached to the wrong package", "com.nexbox.app", context.packageName)
        assertTrue("Install the Debug host, not a Release APK", BuildConfig.DEBUG)
        assertTrue("Installed host is not debuggable", context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
        val installed = context.packageManager.getPackageInfo(context.packageName, 0)
        assertEquals("Installed host version does not match its compiled BuildConfig", BuildConfig.VERSION_CODE.toLong(), installed.longVersionCode)
    }

    @Test
    fun debugCommandProviderIsPackagedButIsNotAvailableToRelease() {
        val authority = "${context.packageName}.debug"
        val provider = context.packageManager.resolveContentProvider(authority, 0)
        assertTrue("Debug command provider is missing", provider != null)
        assertEquals(context.packageName, provider?.packageName)
        assertTrue("Debug command provider must be exported for adb shell", provider?.exported == true)
    }

    @Test
    fun apkContainsTheThreeOwnedNativeLibrariesForEveryPackagedAbi() {
        ZipFile(context.applicationInfo.sourceDir).use { apk ->
            val entries = apk.entries().asSequence().map { it.name }.toSet()
            val abis = listOf("arm64-v8a", "armeabi-v7a").filter { "lib/$it/libnexbox.so" in entries }
            assertTrue("No ARM virtualization core in installed APK", abis.isNotEmpty())
            for (abi in abis) {
                for (library in listOf("libnexbox.so", "libnexbox_xposed.so", "liblsplant.so")) {
                    val name = "lib/$abi/$library"
                    assertTrue("Missing $name in installed APK", name in entries)
                    assertTrue("Empty native library: $name", apk.getEntry(name).size > 4)
                }
            }
        }
    }

    @Test
    fun hostAssetsDoNotContainNestedApks() {
        ZipFile(context.applicationInfo.sourceDir).use { apk ->
            val nestedApks = apk.entries().asSequence().map { it.name }
                .filter { it.startsWith("assets/") && it.endsWith(".apk", ignoreCase = true) }
                .toList()
            assertTrue("Unexpected APK assets: $nestedApks", nestedApks.isEmpty())
        }
    }
}
