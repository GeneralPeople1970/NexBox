package com.nexbox.app.view.licenses

import com.nexbox.app.util.NexLog

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nexbox.app.R
import com.nexbox.app.ui.components.CircularProgressIndicator
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.theme.NexBoxAppearanceHost
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bundled licenses remain readable offline; only an explicit source-link tap opens a browser. */
class OpenSourceLicensesActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NexBoxAppearanceHost {
                OpenSourceLicensesScreen(onBack = ::finish)
            }
        }
    }
}

private data class LibraryLicense(
    val title: String,
    val artifact: String,
    val attribution: String,
    val sourceUrl: String,
    val assetPath: String
)

// Version-pinned upstream sources were cross-checked against the resolved Maven POMs.
// See assets/licenses/SOURCES.txt before updating a dependency or its bundled license.
private val appearanceLibraries = listOf(
    LibraryLicense(
        title = "Miuix 0.8.6",
        artifact = "top.yukonga.miuix.kmp:miuix:0.8.6",
        attribution = "compose-miuix-ui · Apache-2.0",
        sourceUrl = "https://github.com/compose-miuix-ui/miuix/tree/v0.8.6",
        assetPath = "licenses/MIUIX-0.8.6-LICENSE.txt"
    ),
    LibraryLicense(
        title = "AndroidLiquidGlass / Backdrop 1.0.6",
        artifact = "io.github.kyant0:backdrop:1.0.6",
        attribution = "Copyright 2025 Kyant · Apache-2.0",
        sourceUrl = "https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6",
        assetPath = "licenses/BACKDROP-1.0.6-LICENSE.txt"
    )
)

// Pinned revisions and the known attribution gaps are recorded in
// assets/xposed-licenses/SOURCES.txt, which ships alongside these files.
private val xposedLibraries = listOf(
    LibraryLicense(
        title = "libxposed API 102.0.0",
        artifact = "io.github.libxposed:api:102.0.0",
        attribution = "libxposed · Apache-2.0",
        sourceUrl = "https://repo.maven.apache.org/maven2/io/github/libxposed/api/102.0.0/",
        assetPath = "xposed-licenses/libxposed-Apache-2.0.txt"
    ),
    LibraryLicense(
        title = "XYNXposed",
        artifact = "ec8b6430 · API compatibility reference",
        attribution = "Katana · MIT",
        sourceUrl = "https://github.com/Katana-Official/XYNXposed/tree/ec8b64304ce0652f4714b9f9832222d1522679e7",
        assetPath = "xposed-licenses/XYNXposed-MIT.txt"
    ),
    LibraryLicense(
        title = "LSPlant",
        artifact = "d8b5d1db · liblsplant.so",
        attribution = "LSPosed · LGPL-3.0",
        sourceUrl = "https://github.com/LSPosed/LSPlant/tree/d8b5d1dbb664abc606644036822e4bb64547edf6",
        assetPath = "xposed-licenses/LSPlant-LGPL-3.0.txt"
    ),
    LibraryLicense(
        title = "DexBuilder",
        artifact = "ac7fb223 · linked into liblsplant.so",
        attribution = "LSPosed · LGPL-3.0",
        sourceUrl = "https://github.com/LSPosed/DexBuilder/tree/ac7fb2230954ee311808bad469b0db501f31bfb8",
        assetPath = "xposed-licenses/DexBuilder-LGPL-3.0.txt"
    ),
    LibraryLicense(
        title = "parallel-hashmap",
        artifact = "0cd57d29 · linked into liblsplant.so",
        attribution = "Gregory Popovitch · Apache-2.0",
        sourceUrl = "https://github.com/greg7mdp/parallel-hashmap/tree/0cd57d29a959256ed66b2afdd1009928fc625d09",
        assetPath = "xposed-licenses/parallel-hashmap-Apache-2.0.txt"
    )
)

@Composable
private fun OpenSourceLicensesScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            NexBoxTopAppBar(title = stringResource(R.string.appearance_open_source_licenses), onBack = onBack)
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(NexBoxSpacing.screenPadding),
            verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.sectionGap)
        ) {
            Text(
                text = stringResource(R.string.license_appearance_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            appearanceLibraries.forEach { library -> LibraryLicenseCard(library) }
            Text(
                text = stringResource(R.string.license_xposed_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            xposedLibraries.forEach { library -> LibraryLicenseCard(library) }
        }
    }
}

@Composable
private fun LibraryLicenseCard(library: LibraryLicense) {
    val context = LocalContext.current
    var expanded by rememberSaveable(library.artifact) { mutableStateOf(false) }
    val license by produceState<Result<String>?>(initialValue = null, library.assetPath, context.applicationContext) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.assets.open(library.assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() } }
                .onFailure { NexLog.w("Licenses", "action=readAsset artifact=${library.artifact}", it) }
        }
    }

    NexBoxCard {
        Column(
            modifier = Modifier.padding(NexBoxSpacing.cardPadding),
            verticalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)
        ) {
            Text(library.title, style = MaterialTheme.typography.titleMedium)
            Text(library.artifact, style = MaterialTheme.typography.bodySmall)
            Text(library.attribution, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { context.openLicenseSource(library.sourceUrl) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.license_source_code))
            }
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (expanded) R.string.license_hide_text else R.string.license_view_text))
            }
            if (expanded) {
                val loadedLicense = license
                when {
                    loadedLicense == null -> CircularProgressIndicator()
                    loadedLicense.isFailure -> Text(
                        stringResource(R.string.license_read_failed),
                        color = MaterialTheme.colorScheme.error
                    )
                    else -> SelectionContainer {
                        Text(loadedLicense.getOrThrow(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

private fun Context.openLicenseSource(url: String) {
    try {
        NexLog.i("Licenses", "action=openSourceLink stage=dispatch")
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (error: ActivityNotFoundException) {
        NexLog.w("Licenses", "action=openSourceLink reason=no_handler", error)
        toast(getString(R.string.license_link_failed))
    } catch (error: SecurityException) {
        NexLog.w("Licenses", "action=openSourceLink reason=denied", error)
        toast(getString(R.string.license_link_failed))
    }
}
