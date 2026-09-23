package com.nexbox.app.testing

import android.content.ComponentName
import android.content.pm.ApplicationInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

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
    fun automationEntryIsPackagedButIsNotExecutedBySmokeTests() {
        val component = ComponentName(context.packageName, "com.nexbox.app.automation.AutomationActivity")
        val entry = context.packageManager.getActivityInfo(component, 0)
        assertEquals(context.packageName, entry.packageName)
        assertTrue("Debug automation component is disabled", entry.enabled)
    }

    @Test
    fun apkContainsTheThreeOwnedNativeLibrariesForEveryPackagedAbi() {
        ZipFile(context.applicationInfo.sourceDir).use { apk ->
            val entries = apk.entries().asSequence().map { it.name }.toSet()
            val abis = listOf("arm64-v8a", "armeabi-v7a").filter { "lib/$it/libblackbox.so" in entries }
            assertTrue("No ARM virtualization core in installed APK", abis.isNotEmpty())
            for (abi in abis) {
                for (library in listOf("libblackbox.so", "libnexbox_xposed.so", "liblsplant.so")) {
                    val name = "lib/$abi/$library"
                    assertTrue("Missing $name in installed APK", name in entries)
                    assertTrue("Empty native library: $name", apk.getEntry(name).size > 4)
                }
            }
        }
    }

    @Test
    fun embeddedGuestGalleryIsAnApkWithoutInstallingIt() {
        ZipInputStream(context.assets.open("blackbox-gallery-stub.apk")).use { archive ->
            var manifestFound = false
            var entry = archive.nextEntry
            while (entry != null) {
                if (entry.name == "AndroidManifest.xml") manifestFound = true
                archive.closeEntry()
                entry = archive.nextEntry
            }
            assertTrue("Embedded gallery asset lacks AndroidManifest.xml", manifestFound)
        }
    }
}
