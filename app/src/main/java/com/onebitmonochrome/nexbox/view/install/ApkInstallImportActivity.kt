package com.onebitmonochrome.nexbox.view.install

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.lifecycle.lifecycleScope
import com.onebitmonochrome.nexbox.R
import com.onebitmonochrome.nexbox.util.toast
import com.onebitmonochrome.nexbox.view.base.LoadingActivity
import com.onebitmonochrome.nexbox.view.gallery.NexBoxGalleryUserPicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore

class ApkInstallImportActivity : LoadingActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) {
            finish()
            return
        }
        val action = intent.action
        val uris = mutableListOf<Uri>()

        if (Intent.ACTION_VIEW == action) {
            intent.data?.let { uris.add(it) }
        } else if (Intent.ACTION_SEND == action) {
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
            uri?.let { uris.add(it) }
        } else if (Intent.ACTION_SEND_MULTIPLE == action) {
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            list?.let { uris.addAll(it) }
        }

        if (uris.isEmpty()) {
            toast(R.string.apk_install_import_empty)
            finish()
            return
        }

        NexBoxGalleryUserPicker.show(this, { userId ->
            installApks(uris, userId)
        }, {
            finish()
        })
    }

    private fun installApks(uris: List<Uri>, userId: Int) {
        showLoading()
        lifecycleScope.launch(Dispatchers.IO) {
            var successCount = 0
            for (uri in uris) {
                try {
                    val result = BlackBoxCore.get().installPackageAsUser(uri, userId)
                    if (result.success) {
                        successCount++
                    }
                } catch (e: Exception) {
                    Log.e("ApkInstallImport", "Error installing APK: ${e.message}")
                }
            }

            withContext(Dispatchers.Main) {
                hideLoading()
                if (successCount > 0) {
                    toast(getString(R.string.apk_install_imported_count, successCount))
                } else {
                    toast(R.string.apk_install_import_failed)
                }
                finish()
            }
        }
    }
}
