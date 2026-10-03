package com.nexbox.app.view.list

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexbox.app.data.AppsRepository
import com.nexbox.app.data.CloneTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** No file picker, real profile mutation, permission grant, or package scan is needed. */
@RunWith(AndroidJUnit4::class)
class DocumentSelectionContractTest {
    @Test fun blockedHostAccessDoesNotBlockDocumentSelectionAndCancellationReleasesTheTarget() = runBlocking {
        var captured = 0
        val repository = AppsRepository()
        val model = withContext(Dispatchers.Main) {
            ListViewModel(repository) { id ->
                assertNotEquals(Looper.getMainLooper(), Looper.myLooper())
                captured++
                CloneTarget(id, 42)
            }.also { it.blockHostAccess() }
        }
        withContext(Dispatchers.Main) {
            assertTrue(model.hostAccessBlocked.value == true)
            assertTrue(model.beginDocumentSelection(7))
            assertFalse(model.beginDocumentSelection(7))
            model.installDocument(null)
            assertTrue(model.beginDocumentSelection(7))
            model.installDocument(null)
            assertEquals(2, captured)
            assertFalse(repository.isHostPreviewLoaded())
            assertTrue(model.installedLiveData.value.orEmpty().isEmpty())
        }
    }

    @Test fun aConcurrentInstallCannotOpenTheFilePickerAfterTargetCapture() = runBlocking {
        lateinit var model: ListViewModel
        withContext(Dispatchers.Main) {
            model = ListViewModel(AppsRepository()) { id ->
                runBlocking(Dispatchers.Main) { model.installing.value = true }
                CloneTarget(id, 0)
            }
            assertFalse(model.beginDocumentSelection(0))
            model.installing.value = false
        }
    }
}
