package com.nexbox.app.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

internal data class NexBoxBackGuardState(val allowPreview: Boolean, val onBlocked: () -> Unit)

internal class NexBoxBackPolicy {
    private val guards = linkedMapOf<Any, () -> NexBoxBackGuardState?>()
    val guard: NexBoxBackGuardState? get() = guards.values.toList().asReversed().firstNotNullOfOrNull { it() }
    fun register(token: Any, guard: () -> NexBoxBackGuardState?) { guards[token] = guard }
    fun remove(token: Any) { guards.remove(token) }
}

internal val LocalNexBoxBackPolicy = staticCompositionLocalOf<NexBoxBackPolicy?> { null }

/**
 * A blocked editor previews without popping, returns to its original position, then asks the
 * existing save/discard dialog. Busy work consumes back without preview. Cancellation never
 * calls onBlocked. A nested host's root shares its parent's policy, so no return is bypassed.
 */
@Composable
internal fun NexBoxBackGuard(blocked: Boolean, allowPreview: Boolean = true, onBlocked: () -> Unit) {
    val policy = LocalNexBoxBackPolicy.current
    val token = remember { Any() }
    val latest = rememberUpdatedState(if (blocked) NexBoxBackGuardState(allowPreview, onBlocked) else null)
    DisposableEffect(policy, token) {
        policy?.register(token) { latest.value }
        onDispose { policy?.remove(token) }
    }
    BackHandler(enabled = policy == null && blocked, onBack = onBlocked)
}
