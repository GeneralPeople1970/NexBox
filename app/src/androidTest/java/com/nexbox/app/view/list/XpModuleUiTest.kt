package com.nexbox.app.view.list

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexbox.app.R
import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import com.nexbox.app.data.XpModuleRepository
import com.nexbox.app.data.XpModuleDataSource
import com.nexbox.app.ui.theme.NexBoxTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class XpModuleUiTest {
    val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(XpForegroundHostRule()).around(compose)
    private val module = XpModuleBean("com.test.module", "API 102 module", null, "1", null, 102, 0, false,
        userId = 3, modern = true, recommendedScope = setOf("com.test.recommended"))
    private val apps = listOf(XpModuleRepository.TargetApp("com.test.recommended", "Recommended app"),
        XpModuleRepository.TargetApp("com.test.other", "Other app"))
    private fun resource(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
    private fun screenshot(name: String) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.io.File(context.getExternalFilesDir(null), "xposed-ui").apply { mkdirs() }
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
            java.io.File(directory, "$name.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        }
    }

    @Test fun selectingRecommendedAndSearchingDoesNotLoseScopeInEitherSkin() {
        val skin = mutableStateOf(UiStyle.MATERIAL3)
        var saved: Set<String>? = null
        compose.setContent {
            NexBoxTheme(appearance = AppearanceSettings(uiStyle = skin.value)) {
                XpScopeScreen(module, apps, true, false, null, {}, { saved = it })
            }
        }
        compose.onNodeWithText(resource(R.string.xp_save_enable)).assertIsNotEnabled()
        compose.onNodeWithText(resource(R.string.xp_select_recommended)).performClick()
        compose.onNodeWithText(resource(R.string.xp_save_enable)).assertIsEnabled()
        screenshot("material-scope")
        compose.onNodeWithText(resource(R.string.xp_search_apps)).performTextInput("Other")
        compose.onNodeWithText("Recommended app").assertDoesNotExist()
        compose.onNodeWithText(resource(R.string.xp_save_enable)).performClick()
        compose.runOnIdle { assertEquals(setOf("com.test.recommended"), saved); skin.value = UiStyle.MIUIX }
        compose.onNodeWithText("Other app").assertIsDisplayed()
        screenshot("miuix-scope-filtered")
        compose.onNodeWithText(resource(R.string.xp_save_enable)).performClick()
        compose.runOnIdle { assertEquals(setOf("com.test.recommended"), saved) }
    }

    @Test fun staticScopeOnlyShowsDeclaredAppsAndLeavingDirtyDraftAsksForConfirmation() {
        var back = 0
        compose.setContent {
            NexBoxTheme {
                XpScopeScreen(module.copy(staticScope = true), apps, false, false, null, { back++ }, {})
            }
        }
        compose.onNodeWithText("Other app").assertDoesNotExist()
        compose.onNodeWithText("Recommended app").performClick()
        compose.onNodeWithContentDescription(resource(R.string.navigate_back)).performClick()
        compose.onNodeWithText(resource(R.string.xp_discard_title)).assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, back) }
        compose.onNodeWithText(resource(R.string.cancel)).performClick()
        compose.onNodeWithContentDescription(resource(R.string.navigate_back)).performClick()
        compose.onNodeWithText(resource(R.string.xp_discard)).performClick()
        compose.runOnIdle { assertEquals(1, back) }
    }

    @Test fun incompatibleEnabledModuleCanStillBeDisabled() {
        var toggled: Boolean? = null
        compose.setContent {
            NexBoxTheme { XpModuleRow(module.copy(isEnabled = true, supported = false), emptyList(), true, {}, { toggled = it }) }
        }
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.xp_enable_named, module.name)
        compose.onNodeWithContentDescription(label).assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(false, toggled) }
    }

    @Test fun disablingIsNotOfferedToAnAlreadyIncompatibleDisabledModule() {
        compose.setContent { NexBoxTheme { XpModuleRow(module.copy(supported = false), emptyList(), true, {}, {}) } }
        val label = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.xp_enable_named, module.name)
        compose.onNodeWithContentDescription(label).assertIsNotEnabled()
    }

    @Test fun realScreenEnablesOnlyAfterScopeSaveAndKeepsDraftOnError() {
        val source = object : XpModuleDataSource {
            @Volatile var failSave = true
            @Volatile var configured = module.copy(userId = 0)
            override fun users() = listOf(0)
            override fun load(userId: Int) = XpModuleRepository.Snapshot(listOf(configured), apps, emptyList(),
                top.niunaijun.blackbox.entity.pm.XposedRuntimeStatus().apply { available = true; apiVersion = 102 }, emptySet())
            override fun save(userId: Int, modulePackage: String, enabled: Boolean, targets: Set<String>) {
                if (failSave) { failSave = false; error("Fixture save error") }
                configured = configured.copy(isEnabled = enabled, targets = targets, scopeCount = targets.size)
            }
            override fun hostCandidates() = emptyList<XpModuleBean>()
            override fun importHost(packageName: String, userId: Int) = error("Not part of this test")
            override fun importApk(uri: android.net.Uri, userId: Int) = error("Not part of this test")
            override fun installExisting(packageName: String, userId: Int) = error("Not part of this test")
            override fun configurationIntent(packageName: String, userId: Int): android.content.Intent? = null
            override fun restartTargets(userId: Int, targets: Set<String>) = Unit
        }
        compose.setContent { NexBoxTheme { XpModulesScreen(repository = source) } }
        val toggle = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.xp_enable_named, module.name)
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription(toggle).fetchSemanticsNodes().isNotEmpty() }
        screenshot("modules-overview")
        compose.onNodeWithContentDescription(toggle).performClick()
        compose.onNodeWithText(resource(R.string.xp_save_enable)).assertIsNotEnabled()
        compose.onNodeWithText("Recommended app").performClick()
        compose.onNodeWithText(resource(R.string.xp_save_enable)).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Fixture save error").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(resource(R.string.xp_save_enable)).assertIsEnabled().performClick()
        compose.waitUntil(5_000) { source.configured.isEnabled }
        compose.waitUntil(5_000) { compose.onAllNodesWithText(resource(R.string.xp_enable_module)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(setOf("com.test.recommended"), source.configured.targets) }
        screenshot("module-details")
    }
}
