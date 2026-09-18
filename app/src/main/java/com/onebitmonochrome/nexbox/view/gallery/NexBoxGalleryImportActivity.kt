package com.onebitmonochrome.nexbox.view.gallery

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import com.onebitmonochrome.nexbox.R
import com.onebitmonochrome.nexbox.databinding.ActivityNexboxGalleryImportBinding
import com.onebitmonochrome.nexbox.util.inflate
import com.onebitmonochrome.nexbox.util.toast
import com.onebitmonochrome.nexbox.view.base.LoadingActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.media.BlackBoxMediaStore

class NexBoxGalleryImportActivity : LoadingActivity() {

    private val viewBinding: ActivityNexboxGalleryImportBinding by inflate()
    private var hasStartedImport = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(viewBinding.root)

        val uris = extractSharedUris(intent)
        if (uris.isEmpty()) {
            toast(R.string.nexbox_gallery_import_empty)
            finish()
            return
        }

        chooseUserAndImport(uris)
    }

    private fun chooseUserAndImport(uris: List<Uri>) {
        if (hasStartedImport) {
            return
        }
        val shown = NexBoxGalleryUserPicker.show(
            context = this,
            onSelected = { userId ->
                hasStartedImport = true
                importMedia(userId, uris)
            },
            onCancelled = { finish() }
        )
        if (!shown) {
            toast(R.string.nexbox_gallery_import_failed)
            finish()
        }
    }

    private fun importMedia(userId: Int, uris: List<Uri>) {
        showLoading()
        lifecycleScope.launch {
            val importedCount = withContext(Dispatchers.IO) {
                var successCount = 0
                uris.forEach { uri ->
                    runCatching {
                        BlackBoxMediaStore.importMedia(this@NexBoxGalleryImportActivity, userId, uri, contentResolver.getType(uri))
                    }.onSuccess {
                        successCount += 1
                    }
                }
                if (successCount > 0) {
                    BlackBoxMediaStore.rescanUser(userId)
                    NexBoxGuestGalleryInstaller.ensureInstalled(this@NexBoxGalleryImportActivity, userId)
                }
                successCount
            }
            hideLoading()
            if (importedCount <= 0) {
                toast(R.string.nexbox_gallery_import_failed)
                finish()
                return@launch
            }
            toast(getString(R.string.nexbox_gallery_imported_count, importedCount))
            NexBoxGalleryActivity.start(this@NexBoxGalleryImportActivity, userId)
            finish()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractSharedUris(intent: Intent): List<Uri> {
        val result = linkedSetOf<Uri>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let(result::add)
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.forEach(result::add)
        } else {
            (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)?.let(result::add)
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.forEach(result::add)
        }
        val clipData = intent.clipData
        if (clipData != null) {
            for (index in 0 until clipData.itemCount) {
                clipData.getItemAt(index)?.uri?.let(result::add)
            }
        }
        return result.toList()
    }
}
