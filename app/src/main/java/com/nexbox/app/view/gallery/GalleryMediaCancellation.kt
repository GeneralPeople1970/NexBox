package com.nexbox.app.view.gallery

import android.os.CancellationSignal
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Notify Android's blocking provider/thumbnail API as soon as its owning request is cancelled. */
internal suspend fun <T> withMediaCancellationSignal(block: suspend (CancellationSignal) -> T): T = coroutineScope {
    val signal = CancellationSignal()
    val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            signal.cancel()
        }
    }
    try {
        block(signal)
    } finally {
        cancellation.cancel()
    }
}
