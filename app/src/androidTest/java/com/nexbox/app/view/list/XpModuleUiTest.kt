package com.nexbox.app.view.list

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import com.nexbox.app.data.UsersRepository
import com.nexbox.app.data.XpModuleDataSource
import com.nexbox.app.data.XpModuleRepository
import com.nexbox.app.ui.theme.NexBoxTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class XpModuleUiTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(XpForegroundHostRule()).around(compose)
    private val module = XpModuleBean("com.test.module", "API 102 module", null, "1.2", "Unwanted description",
        102, 0, false, userId = 3, modern = true)
    private val personal = XpModuleRepository.TargetApp("com.test.personal", "Personal app", versionName = "2.0")
    private val work = XpModuleRepository.TargetApp("com.test.work", "Work app", versionName = "3.0")
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun text(id: Int) = context.getString(id)
    private val toggle get() = context.getString(R.string.xp_enable_named, module.name)

    @Test fun overviewContainsOnlyIconNameVersionAndControlsInBothSkins() {
        val skin = mutableStateOf(UiStyle.MATERIAL3)
        compose.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = skin.value)) {
                XpModuleRow(module, true, {}, {})
            }
        }
        compose.onNodeWithText(module.name).assertIsDisplayed()
        compose.onNodeWithText("1.2").assertIsDisplayed()
        compose.onNodeWithText(module.packageName).assertDoesNotExist()
        compose.onNodeWithText(module.description!!).assertDoesNotExist()
        compose.onNodeWithContentDescription(toggle).assertIsDisplayed()
        compose.runOnIdle { skin.value = UiStyle.MIUIX }
        compose.onNodeWithText(module.name).assertIsDisplayed()
        compose.onNodeWithText("1.2").assertIsDisplayed()
        compose.onNodeWithText(module.description!!).assertDoesNotExist()
    }

    @Test fun incompatibleEnabledModuleCanStillBeDisabled() {
        var result: Boolean? = null
        compose.setContent {
            NexBoxTheme { XpModuleRow(module.copy(isEnabled = true, supported = false), true, {}, { result = it }) }
        }
        compose.onNodeWithContentDescription(toggle).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(false, result) }
    }

    @Test fun incompatibleDisabledModuleCannotBeEnabled() {
        compose.setContent { NexBoxTheme { XpModuleRow(module.copy(supported = false), true, {}, {}) } }
        compose.onNodeWithContentDescription(toggle).assertIsNotEnabled()
    }

    @Test fun detailGroupsAllUsersAndSelectionInstallsOnlyIntoTheChosenProfile() {
        val source = Source(mapOf(3 to module))
        compose.setContent { NexBoxTheme { XpModulesScreen(repository = source) } }
        waitForModule()
        compose.onNodeWithText(module.name).performClick()
        val groupNames = listOf(0, 3).map(UsersRepository::displayName)
        compose.waitUntil(5_000) {
            groupNames.all { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() }
        }
        groupNames.forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("Personal app").performClick()
        compose.waitUntil(5_000) { source.modules[0]?.isEnabled == true }
        compose.runOnIdle {
            assertEquals(listOf(0), source.installedUsers)
            assertEquals(setOf(personal.packageName), source.modules[0]?.targets)
            assertFalse(source.modules[3]!!.isEnabled)
        }
        compose.onNodeWithContentDescription(text(R.string.navigate_back)).performClick()
        compose.onAllNodesWithText(module.name).assertCountEquals(1)
        compose.onNodeWithContentDescription(toggle).assertIsOn()
    }

    @Test fun partialMultiUserFailureReloadsServerStateInsteadOfPretendingDisabled() {
        val source = Source(mapOf(0 to module.copy(userId = 0, isEnabled = true, targets = setOf(personal.packageName)),
            3 to module.copy(isEnabled = true, targets = setOf(work.packageName)))).apply { failUser = 3 }
        compose.setContent { NexBoxTheme { XpModulesScreen(repository = source) } }
        waitForModule()
        compose.onNodeWithContentDescription(toggle).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text(R.string.xp_change_failed)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.done)).performClick()
        waitForModule()
        compose.onNodeWithContentDescription(toggle).assertIsOn()
        compose.runOnIdle { assertFalse(source.modules[0]!!.isEnabled); assertTrue(source.modules[3]!!.isEnabled) }
    }

    @Test fun emptyListShowsOnlyTheEmptyStateWithoutImportButtons() {
        val source = Source(emptyMap())
        compose.setContent { NexBoxTheme { XpModulesScreen(repository = source) } }
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(text(R.string.xp_installed_empty)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onAllNodesWithText(text(R.string.xp_installed_empty)).assertCountEquals(1)
        // Historical controls are fixtures, not unused strings shipped in the host APK.
        listOf("From device", "从手机导入", "從手機匯入", "Add module", "添加模块", "新增模組")
            .forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    @Test fun bothLevelsRefreshWithPullGesture() {
        val source = Source(mapOf(3 to module))
        compose.setContent { NexBoxTheme { XpModulesScreen(repository = source) } }
        waitForModule()
        compose.waitForIdle()
        val overviewCount = source.loadCount
        compose.onNodeWithTag("xp-module-list").performTouchInput { swipeDown() }
        compose.waitUntil(5_000) { source.loadCount > overviewCount }
        compose.waitForIdle()
        compose.onNodeWithText(module.name).performClick()
        val detailCount = source.loadCount
        compose.onNodeWithTag("xp-scope-list").performTouchInput { swipeDown() }
        compose.waitUntil(5_000) { source.loadCount > detailCount }
        listOf("Scope", "作用域", "作用範圍")
            .forEach { compose.onNodeWithText(it).assertDoesNotExist() }
    }

    private fun waitForModule() {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription(toggle).fetchSemanticsNodes()
                .any { !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) }
        }
    }

    private inner class Source(initial: Map<Int, XpModuleBean>) : XpModuleDataSource {
        @Volatile var modules = initial
        @Volatile var failUser: Int? = null
        @Volatile var loadCount = 0
        val installedUsers = mutableListOf<Int>()
        override fun users() = listOf(0, 3)
        override fun load(userId: Int): XpModuleRepository.Snapshot {
            loadCount++
            return XpModuleRepository.Snapshot(listOfNotNull(modules[userId]),
                if (userId == 0) listOf(personal) else listOf(work), emptyList(),
                com.nexbox.core.entity.pm.XposedRuntimeStatus().apply { available = true; apiVersion = 102 }, emptySet())
        }
        override fun save(userId: Int, modulePackage: String, enabled: Boolean, targets: Set<String>) {
            if (failUser == userId) { failUser = null; error("Fixture save error") }
            modules = modules + (userId to modules.getValue(userId).copy(isEnabled = enabled, targets = targets))
        }
        override fun installExisting(packageName: String, userId: Int) {
            installedUsers += userId
            modules = modules + (userId to module.copy(userId = userId))
        }
        override fun hostCandidates() = error("Imports belong to Create clone")
        override fun importHost(packageName: String, userId: Int) = error("Imports belong to Create clone")
        override fun importApk(uri: android.net.Uri, userId: Int) = error("Imports belong to Create clone")
        override fun configurationIntent(packageName: String, userId: Int): android.content.Intent? = null
        override fun restartTargets(userId: Int, targets: Set<String>) = Unit
    }
}
