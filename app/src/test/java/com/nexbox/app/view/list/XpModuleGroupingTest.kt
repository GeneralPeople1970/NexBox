package com.nexbox.app.view.list

import com.nexbox.app.bean.XpModuleBean
import com.nexbox.app.data.XpModuleRepository
import org.junit.Assert.*
import org.junit.Test
import com.nexbox.core.entity.pm.XposedRuntimeStatus

class XpModuleGroupingTest {
    private fun module(user: Int, enabled: Boolean, target: String) = XpModuleBean(
        "com.test.module", "Module", null, "1", null, 102, 1, enabled,
        userId = user, targets = setOf(target), installed = true
    )
    private fun snapshot(module: XpModuleBean) = XpModuleRepository.Snapshot(
        listOf(module), emptyList(), emptyList(), XposedRuntimeStatus(), emptySet()
    )

    @Test fun oneRowCombinesEnabledStateWithoutMixingUserScopes() {
        val group = groupInstalledModules(mapOf(
            0 to snapshot(module(0, false, "com.test.personal")),
            3 to snapshot(module(3, true, "com.test.work"))
        )).single()
        assertTrue(group.module.isEnabled)
        assertEquals(setOf("com.test.personal"), group.profiles[0]!!.targets)
        assertEquals(setOf("com.test.work"), group.profiles[3]!!.targets)
    }

    @Test fun modulesInNonzeroUsersAreNotLostOrAssignedToUserZero() {
        val group = groupInstalledModules(mapOf(8 to snapshot(module(8, true, "com.test.target")))).single()
        assertEquals(setOf(8), group.profiles.keys)
        assertEquals(8, group.module.userId)
    }
}
