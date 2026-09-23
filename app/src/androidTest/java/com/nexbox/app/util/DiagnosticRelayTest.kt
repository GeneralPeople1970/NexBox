package com.nexbox.app.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** Preserves existing logs/profiles. Temporarily changes only logging switches, restores in finally. */
@RunWith(AndroidJUnit4::class)
class DiagnosticRelayTest {
    @Test fun coreRuntimeAndNativeEventsReachHostWithIdentityAndPrivacy() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Use -PnexboxLogTest=true; never modify production log history", context.packageName.endsWith(".logtest"))
        val original = NexLog.settings.value
        val connected = CountDownLatch(1)
        var service: Messenger? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) { service = Messenger(binder); connected.countDown() }
            override fun onServiceDisconnected(name: ComponentName?) { service = null }
        }
        var bound = false
        try {
            assertTrue(NexLog.setAdbEnabled(false))
            assertTrue(NexLog.setRecordingEnabled(true))
            bound = context.bindService(Intent().setClassName(context.packageName, "com.nexbox.app.util.DiagnosticProbeService"),
                connection, Context.BIND_AUTO_CREATE)
            assertTrue(bound); assertTrue(connected.await(10, TimeUnit.SECONDS))
            val marker = UUID.randomUUID().toString()
            val remotePid = emit(checkNotNull(service), marker, true)
            assertNotEquals(android.os.Process.myPid(), remotePid)
            val fixture = runBlocking {
                withTimeout(15_000) { NexLog.entries.first { entries ->
                    entries.filter { it.message.contains(marker) }.map { it.tag }.toSet()
                        .containsAll(setOf("HostProbe", "CoreProbe", "ModuleProbe", "NativeProbe", "Crash"))
                } }.filter { it.message.contains(marker) }
            }
            assertTrue(fixture.all { it.origin?.pid == remotePid })
            assertTrue(fixture.none { it.message.contains("private-$marker") })
            assertTrue(fixture.any { it.tag == "CoreProbe" && it.message.contains("IllegalStateException") })
            val exported = checkNotNull(NexLog.exportDiagnosticsForShare())
            val content = StringBuilder()
            var crashArtifact = false
            ZipInputStream(context.contentResolver.openInputStream(exported)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val text = zip.readBytes().toString(Charsets.UTF_8)
                    if (entry.name.contains("crash-") && text.contains(marker)) crashArtifact = true
                    content.append(text); zip.closeEntry()
                }
            }
            assertTrue(content.contains(marker)); assertTrue(content.contains("versionCode="))
            assertTrue("Synchronous cross-process crash artifact missing", crashArtifact)
            assertFalse(content.contains("private-$marker"))

            assertTrue(NexLog.setRecordingEnabled(false))
            val disabledMarker = UUID.randomUUID().toString()
            emit(checkNotNull(service), disabledMarker, false)
            assertTrue(NexLog.entries.value.none { it.message.contains(disabledMarker) })
        } finally {
            if (bound) context.unbindService(connection)
            NexLog.setRecordingEnabled(original.recordingEnabled)
            NexLog.setAdbEnabled(original.adbEnabled)
        }
    }

    private fun emit(service: Messenger, marker: String, enabled: Boolean): Int {
        val replied = CountDownLatch(1)
        var pid = -1
        var ok = false
        val reply = Messenger(Handler(Looper.getMainLooper()) { result ->
            pid = result.arg1; ok = result.what == 1; replied.countDown(); true
        })
        service.send(Message.obtain(null, 1).apply {
            data = Bundle().apply { putString("marker", marker); putBoolean("enabled", enabled) }
            replyTo = reply
        })
        assertTrue("Probe response timeout", replied.await(10, TimeUnit.SECONDS))
        assertTrue("Probe/setting synchronization failed", ok)
        return pid
    }
}
