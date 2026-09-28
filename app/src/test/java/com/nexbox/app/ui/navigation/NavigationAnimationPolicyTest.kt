package com.nexbox.app.ui.navigation

import androidx.lifecycle.Lifecycle
import com.nexbox.app.data.AppearanceSettings
import com.nexbox.app.data.UiStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class NavigationAnimationPolicyTest {
    @Test fun disabledPredictionRetainsStandardMotionForBothThemes() {
        UiStyle.entries.forEach { style ->
            assertEquals(NavigationAnimation.STANDARD, navigationAnimation(AppearanceSettings(uiStyle = style)))
        }
    }

    @Test fun enabledPredictionFollowsTheSelectedTheme() {
        assertEquals(NavigationAnimation.AOSP,
            navigationAnimation(AppearanceSettings(uiStyle = UiStyle.MATERIAL3, predictiveBackEnabled = true)))
        assertEquals(NavigationAnimation.MIUIX,
            navigationAnimation(AppearanceSettings(uiStyle = UiStyle.MIUIX, predictiveBackEnabled = true)))
    }

    @Test fun cancelledNavigationDoesNotLookLikeAnApplicationPauseAndResume() {
        val states = listOf(Lifecycle.State.RESUMED, Lifecycle.State.STARTED, Lifecycle.State.RESUMED)
        assertEquals(List(3) { Lifecycle.State.RESUMED },
            states.map { pageRefreshState(it, Lifecycle.State.RESUMED) })
    }

    @Test fun actualHostPausesAndDepartingPagesStillStopTheRefreshLifecycle() {
        assertEquals(Lifecycle.State.STARTED,
            pageRefreshState(Lifecycle.State.RESUMED, Lifecycle.State.STARTED))
        assertEquals(Lifecycle.State.CREATED,
            pageRefreshState(Lifecycle.State.CREATED, Lifecycle.State.RESUMED))
        assertEquals(Lifecycle.State.DESTROYED,
            pageRefreshState(Lifecycle.State.RESUMED, Lifecycle.State.DESTROYED))
    }
}
