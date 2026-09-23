package com.nexbox.app.data

import com.nexbox.app.bean.InstalledAppBean
import java.util.Locale
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppPickerOptionsTest {
    @get:Rule val temporary = TemporaryFolder()
    private val apps = listOf(
        InstalledAppBean("Zulu", null, "a.pkg", apkSizeBytes = 30, firstInstallTime = 10, lastUpdateTime = 20),
        InstalledAppBean("Alpha", null, "z.pkg", apkSizeBytes = 10, firstInstallTime = 30, lastUpdateTime = 10),
        InstalledAppBean("Bravo", null, "m.pkg", apkSizeBytes = 20, firstInstallTime = 20, lastUpdateTime = 30)
    )

    @Test fun allFiveSortsSupportBothDirections() {
        val expected = mapOf(AppPickerSort.NAME to listOf("z.pkg", "m.pkg", "a.pkg"),
            AppPickerSort.PACKAGE_NAME to listOf("a.pkg", "m.pkg", "z.pkg"),
            AppPickerSort.APK_SIZE to listOf("z.pkg", "m.pkg", "a.pkg"),
            AppPickerSort.FIRST_INSTALL_TIME to listOf("a.pkg", "m.pkg", "z.pkg"),
            AppPickerSort.LAST_UPDATE_TIME to listOf("z.pkg", "a.pkg", "m.pkg"))
        expected.forEach { (sort, order) ->
            assertEquals(order, sorted(apps, sort))
            assertEquals(order.reversed(), sorted(apps, sort, true))
        }
    }

    @Test fun unknownMetadataAlwaysComesLastAndTiesStayStable() {
        val same = apps.map { it.copy(apkSizeBytes = 4, firstInstallTime = 4, lastUpdateTime = 4) }
        val unknown = InstalledAppBean("Unknown", null, "0.unknown")
        listOf(AppPickerSort.APK_SIZE, AppPickerSort.FIRST_INSTALL_TIME, AppPickerSort.LAST_UPDATE_TIME).forEach { sort ->
            listOf(false, true).forEach { reverse ->
                assertEquals(listOf("a.pkg", "m.pkg", "z.pkg", "0.unknown"), sorted(listOf(unknown) + same, sort, reverse))
            }
        }
    }

    @Test fun labelsUseLocaleAndPackageNamesBreakEqualLabelTies() {
        val input = listOf(InstalledAppBean("波", null, "b"), InstalledAppBean("阿", null, "z"), InstalledAppBean("阿", null, "a"))
        assertEquals(listOf("a", "z", "b"), sortHostApps(input, AppPickerOptions(), Locale.CHINA).map { it.packageName })
    }

    @Test fun systemFilterAndSearchAreIndependentOfPackageVisibility() {
        val input = apps + apps[0].copy(packageName = "system", isSystemApp = true)
        val hidden = sortHostApps(input, AppPickerOptions(showPackageName = false), Locale.US)
        assertEquals(3, hidden.size)
        assertEquals(listOf("z.pkg"), filterHostApps(hidden, "Z.PKG").map { it.packageName })
        assertEquals(4, sortHostApps(input, AppPickerOptions(showSystemApps = true), Locale.US).size)
        assertEquals(hidden, filterHostApps(hidden, "   "))
        assertTrue(filterHostApps(hidden, "不存在").isEmpty())
    }

    @Test fun defaultsAndPersistedChoicesDoNotTouchOtherSettings() {
        val memory = MemoryPreferences(mapOf("appearance_ui_style" to "miuix", "AppList7" to "z,a"))
        val preferences = AppPickerPreferences(memory)
        assertEquals(AppPickerOptions(), preferences.options.value)
        assertEquals(0, memory.writeCount.get())
        val wanted = AppPickerOptions(AppPickerSort.LAST_UPDATE_TIME, true, false, true)
        preferences.update { wanted }
        assertEquals(wanted, AppPickerPreferences(memory).options.value)
        assertEquals("miuix", memory.all["appearance_ui_style"])
        assertEquals("z,a", memory.all["AppList7"])
    }

    @Test fun corruptFieldsFallBackIndividually() {
        assertEquals(AppPickerOptions(showPackageName = false), AppPickerPreferences.decode(mapOf(
            "app_picker_sort" to "future", "app_picker_reverse" to 1, "app_picker_package_name" to false)))
    }

    @Test fun aRejectedPreferenceWriteDoesNotCrashOrPretendToPersist() {
        val memory = MemoryPreferences()
        val preferences = AppPickerPreferences(memory)
        memory.rejectWrites = true
        preferences.update { it.copy(showSystemApps = true) }
        assertEquals(AppPickerOptions(), preferences.options.value)
        assertEquals(AppPickerOptions(), AppPickerPreferences(memory).options.value)
    }

    @Test fun aTransientReadFailureDoesNotResetOtherKnownChoices() {
        val memory = MemoryPreferences()
        val preferences = AppPickerPreferences(memory)
        preferences.update { it.copy(sort = AppPickerSort.APK_SIZE, showPackageName = false) }
        memory.rejectReads = true
        preferences.update { it.copy(reverse = true) }
        memory.rejectReads = false
        assertEquals(AppPickerOptions(AppPickerSort.APK_SIZE, true, false), AppPickerPreferences(memory).options.value)
    }

    @Test fun apkSizeIncludesDistinctSplitsAndMissingFilesAreUnknown() {
        val base = temporary.newFile("base.apk").apply { writeBytes(ByteArray(12)) }
        val split = temporary.newFile("split.apk").apply { writeBytes(ByteArray(7)) }
        assertEquals(19L, installedApkSize(base.path, arrayOf(split.path, split.path)))
        assertEquals(12L, installedApkSize(base.path, null))
        assertNull(installedApkSize(base.path, arrayOf(temporary.root.resolve("missing.apk").path)))
        assertNull(installedApkSize(null, null))
    }

    private fun sorted(input: List<InstalledAppBean>, sort: AppPickerSort, reverse: Boolean = false) =
        sortHostApps(input, AppPickerOptions(sort, reverse), Locale.US).map { it.packageName }
}
