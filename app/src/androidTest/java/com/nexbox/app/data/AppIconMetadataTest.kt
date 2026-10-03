package com.nexbox.app.data

import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertSame
import org.junit.Test

class AppIconMetadataTest {
    @Test
    fun aLateOldMetadataKeyCannotCancelTheNewVersionsVisibleDecode() = runBlocking {
        val fixture = "com.nexbox.icon.fixture.p" + UUID.randomUUID().toString().replace("-", "")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = ApplicationInfo(context.applicationInfo).apply {
            packageName = fixture
            sourceDir = null
            splitSourceDirs = null
        }
        val owner = CloneTarget(Int.MAX_VALUE - 1, 1L)
        val current = AppIconLoader.key(application, owner, 2L)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            withTimeout(5_000L) {
                val loading = async(Dispatchers.Default) {
                    AppIconLoader.cache.getOrLoad(current) {
                        entered.complete(Unit)
                        release.await()
                        bitmap
                    }
                }
                entered.await()
                AppIconLoader.key(application, owner, 1L)
                release.complete(Unit)
                assertSame(bitmap, loading.await())
            }
        } finally {
            release.complete(Unit)
            // The test only owns this synthetic key, never any installed application's icons.
            AppIconLoader.cache.invalidate { it.packageName == fixture }
            bitmap.recycle()
        }
    }
}
