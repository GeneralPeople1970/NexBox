package com.nexbox.app.view.list

import com.nexbox.app.bean.XpModuleBean
import org.junit.Assert.assertEquals
import org.junit.Test
import top.niunaijun.blackbox.entity.pm.ModuleLoadState

class XpModuleStateTest {
    private val module = XpModuleBean("com.test.module", "Test", null, "1", null, 102, 1, true,
        targets = setOf("com.test.target"), modern = true)
    private fun report(alive: Boolean = true, loaded: Boolean = true, restart: Boolean = false) =
        ModuleLoadState().apply { processAlive = alive; this.loaded = loaded; restartRequired = restart }

    @Test fun enabledDoesNotMeanLoaded() {
        assertEquals(XpModuleState.WAITING, moduleState(module, emptyList()))
    }
    @Test fun historicalFailureDoesNotDescribeCurrentProcess() {
        assertEquals(XpModuleState.WAITING, moduleState(module, listOf(report(alive = false, loaded = false))))
    }
    @Test fun disablingAnAlreadyLoadedModuleStillRequiresRestart() {
        assertEquals(XpModuleState.RESTART, moduleState(module.copy(isEnabled = false), listOf(report(restart = true))))
    }
    @Test fun failureWinsOverAnotherSuccessfulProcess() {
        assertEquals(XpModuleState.FAILED, moduleState(module, listOf(report(), report(loaded = false))))
    }
    @Test fun disabledAndUnsupportedAreExplicit() {
        assertEquals(XpModuleState.DISABLED, moduleState(module.copy(isEnabled = false), emptyList()))
        assertEquals(XpModuleState.UNSUPPORTED, moduleState(module.copy(supported = false), emptyList()))
    }
}
