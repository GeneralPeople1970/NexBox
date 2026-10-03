package com.nexbox.app.util

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.theme.NexBoxTheme
import com.nexbox.app.view.list.XpForegroundHostRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Activity Result/lifecycle integration with no mutation of the device's permission settings. */
@RunWith(AndroidJUnit4::class)
class HostAppListPermissionUiTest {
    @get:Rule(order = 0) val foreground: org.junit.rules.TestRule = XpForegroundHostRule()
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun firstCompositionDoesNotPublishDenialBeforeAutomaticRequestCompletes() {
        val backend = FakeBackend()
        val registry = PermissionRegistry()
        val frames = mutableListOf<Pair<Boolean, Boolean>>()
        var blocks = 0
        var scans = 0
        lateinit var ui: HostAppListPermissionUi
        rule.setContent {
            Fixture(backend, registry) {
                val state = rememberHostAppListPermission(
                    onReady = { scans++ }, onUnavailable = { blocks++ })
                ui = state
                SideEffect { frames += state.requesting to state.access.canEnumerate }
                Text("Initial permission fixture")
            }
        }
        rule.runOnIdle {
            assertEquals(1, registry.requests.size)
            assertEquals(0, scans)
            assertEquals(0, blocks)
            assertTrue(frames.isNotEmpty())
            assertTrue(frames.all { it.first })
            backend.miui = MiuiAppListPermission.GRANTED
            registry.reply(true)
        }
        rule.runOnIdle {
            assertEquals(1, scans)
            assertEquals(0, blocks)
            assertFalse(ui.requesting)
            assertTrue(ui.access.canEnumerate)
            assertFalse(frames.any { !it.first && !it.second })
        }
    }

    @Test fun denialIsPublishedOnlyAfterRequestAndPermissionVerificationFinish() {
        val backend = FakeBackend()
        val registry = PermissionRegistry()
        var blocks = 0
        lateinit var ui: HostAppListPermissionUi
        rule.setContent {
            Fixture(backend, registry) {
                ui = rememberHostAppListPermission(onReady = { fail("Permission was not granted") },
                    onUnavailable = { blocks++ })
                Text("Denied permission fixture")
            }
        }
        rule.runOnIdle {
            assertTrue(ui.requesting)
            assertEquals(0, blocks)
            registry.reply(false)
        }
        rule.waitUntil(5_000) { !ui.requesting }
        rule.runOnIdle {
            assertEquals(1, blocks)
            assertFalse(ui.access.canEnumerate)
        }
        resume()
        rule.runOnIdle {
            assertEquals(1, registry.requests.size)
            assertEquals(1, blocks)
        }
    }

    @Test fun previousFrameRefreshCannotPublishDenialWhileRetryIsPending() {
        val backend = FakeBackend().apply { requested = true }
        val registry = PermissionRegistry()
        var blocks = 0
        lateinit var ui: HostAppListPermissionUi
        rule.setContent {
            Fixture(backend, registry) {
                ui = rememberHostAppListPermission(onReady = {}, onUnavailable = { blocks++ })
                Text("Permission retry fixture")
            }
        }
        rule.runOnIdle {
            assertEquals(1, blocks)
            assertTrue(registry.requests.isEmpty())
            val previousFrame = ui
            previousFrame.retry()
            previousFrame.refresh()
            assertEquals(1, registry.requests.size)
            assertEquals(1, blocks)
            backend.miui = MiuiAppListPermission.GRANTED
            registry.reply(true)
        }
        rule.runOnIdle { assertFalse(ui.requesting); assertEquals(1, blocks) }
    }

    @Test fun grantWaitsForResultSurvivesRecreationAndDoesNotDoubleLoadOnResume() {
        val backend = FakeBackend()
        val registry = PermissionRegistry()
        var enabled by mutableStateOf(true)
        val scans = mutableListOf<Boolean>()
        lateinit var ui: HostAppListPermissionUi
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            Fixture(backend, registry) {
                ui = rememberHostAppListPermission(enabled = enabled, onReady = { scans += it }, onUnavailable = {})
                Text("Permission fixture")
            }
        }
        rule.runOnIdle { assertEquals(1, registry.requests.size); assertTrue(scans.isEmpty()); assertTrue(ui.requesting) }
        restoration.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertEquals(1, registry.requests.size)
            backend.miui = MiuiAppListPermission.GRANTED
            registry.reply(true)
        }
        rule.runOnIdle { assertEquals(listOf(true), scans); assertFalse(ui.requesting) }
        resume()
        rule.runOnIdle { assertEquals(1, scans.size); enabled = false }
        rule.waitForIdle()
        rule.runOnIdle { enabled = true }
        rule.runOnIdle { assertEquals(listOf(true, false), scans); assertEquals(1, registry.requests.size) }
    }

    @Test fun denialNeverLoopsPermanentDenialIsReportedAndRevocationDropsVisibleData() {
        val backend = FakeBackend()
        val registry = PermissionRegistry()
        var visible = emptyList<String>()
        lateinit var ui: HostAppListPermissionUi
        rule.setContent {
            Fixture(backend, registry) {
                ui = rememberHostAppListPermission(onReady = { visible = listOf("app") }, onUnavailable = { visible = emptyList() })
                Text("Permission fixture")
            }
        }
        rule.runOnIdle { registry.reply(false) }
        rule.waitUntil(5_000) { !ui.requesting }
        resume()
        rule.runOnIdle {
            assertEquals(1, registry.requests.size)
            assertTrue(visible.isEmpty())
            ui.retry()
        }
        rule.runOnIdle {
            assertEquals(2, registry.requests.size)
            backend.requestable = false
            registry.reply(false)
        }
        rule.waitUntil(5_000) { !ui.requesting }
        rule.runOnIdle { assertTrue(ui.permanentlyDenied); assertTrue(visible.isEmpty()) }
        resume()
        rule.runOnIdle {
            assertEquals(2, registry.requests.size)
            backend.miui = MiuiAppListPermission.GRANTED
            ui.refresh()
        }
        rule.runOnIdle {
            assertEquals(listOf("app"), visible)
            backend.miui = MiuiAppListPermission.DENIED
            ui.refresh()
        }
        rule.runOnIdle { assertTrue(visible.isEmpty()); assertEquals(2, registry.requests.size) }
    }

    @Test fun nonMiuiUsesNativePathWithoutARequestAndUnknownSupportDoesNotEnumerate() {
        val backend = FakeBackend().apply { miui = MiuiAppListPermission.UNSUPPORTED }
        val registry = PermissionRegistry()
        var scans = 0
        var blocks = 0
        lateinit var ui: HostAppListPermissionUi
        rule.setContent {
            Fixture(backend, registry) {
                ui = rememberHostAppListPermission(onReady = { scans++ }, onUnavailable = { blocks++ })
                Text("Permission fixture")
            }
        }
        rule.runOnIdle {
            assertEquals(1, scans); assertTrue(registry.requests.isEmpty())
            backend.miui = MiuiAppListPermission.UNKNOWN
            ui.refresh()
        }
        rule.runOnIdle { assertEquals(1, scans); assertEquals(1, blocks); assertTrue(registry.requests.isEmpty()) }
    }

    @Test fun grantArrivingAfterActivityResultAutomaticallyLoadsExactlyOnce() {
        val backend = FakeBackend()
        val registry = PermissionRegistry()
        val scans = mutableListOf<Boolean>()
        lateinit var ui: HostAppListPermissionUi
        rule.setContent {
            Fixture(backend, registry) {
                ui = rememberHostAppListPermission(onReady = { scans += it }, onUnavailable = {})
                Text("Permission propagation fixture")
            }
        }
        rule.runOnIdle { registry.reply(true) }
        rule.runOnIdle {
            assertTrue(ui.requesting)
            assertTrue(scans.isEmpty())
            backend.miui = MiuiAppListPermission.GRANTED
        }
        rule.waitUntil(5_000) { !ui.requesting && scans.size == 1 }
        rule.runOnIdle { assertEquals(listOf(true), scans); assertEquals(1, registry.requests.size) }
        resume()
        rule.runOnIdle { assertEquals(1, scans.size); assertTrue(ui.access.canEnumerate) }
    }

    private fun resume() {
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.waitForIdle()
    }

    @Composable private fun Fixture(backend: FakeBackend, registry: PermissionRegistry, content: @Composable () -> Unit) {
        val owner = remember { object : ActivityResultRegistryOwner { override val activityResultRegistry = registry } }
        CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner,
            LocalHostAppListPermissionBackend provides backend) {
            NexBoxTheme { Column { content() } }
        }
    }

    private class FakeBackend : HostAppListPermissionBackend {
        var miui = MiuiAppListPermission.DENIED
        var requested = false
        var requestable = true
        override fun access(context: Context) = HostAppListAccess(AppListPermissionState.GRANTED, miui)
        override fun wasRequested(context: Context) = requested
        override fun markRequested(context: Context) { requested = true }
        override fun canRequest(context: Context) = requestable
    }

    private class PermissionRegistry : ActivityResultRegistry() {
        val requests = mutableListOf<Int>()
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            assertEquals(AppListPermission.MIUI_PERMISSION, input)
            requests += requestCode
        }
        fun reply(granted: Boolean) { dispatchResult(requests.last(), granted) }
    }
}
