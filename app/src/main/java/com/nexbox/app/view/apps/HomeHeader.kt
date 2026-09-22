package com.nexbox.app.view.apps

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexbox.app.R
import com.nexbox.app.ui.components.OutlinedTextField
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.usesMiuix
import com.nexbox.app.ui.components.Surface
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.theme.NexBoxSpacing

/** Each skin owns its header geometry; the caller owns search and scroll state. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeHeader(
    searchQuery: String,
    isSearchActive: Boolean,
    onQueryChange: (String) -> Unit,
    onSearchActiveChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    if (!usesMiuix()) {
        Box(modifier) {
            if (isSearchActive) {
                NexBoxTopAppBar(
                    titleContent = {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onQueryChange,
                            placeholder = { Text(stringResource(R.string.search_apps_hint)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    },
                    actions = { AppSearchAction(isSearchActive, onSearchActiveChange, onQueryChange) }
                )
            } else {
                LargeTopAppBar(
                    title = {
                        Text(stringResource(R.string.app_name), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    },
                    actions = { AppSearchAction(isSearchActive, onSearchActiveChange, onQueryChange) },
                    colors = TopAppBarDefaults.largeTopAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    ),
                    scrollBehavior = scrollBehavior
                )
            }
        }
        return
    }
    Surface(modifier = modifier, color = MaterialTheme.colorScheme.background) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding()
                .padding(
                    // Match the settings heading's 12 dp page inset plus 16 dp title inset.
                    start = NexBoxSpacing.settingsPageInset + NexBoxSpacing.lg,
                    end = NexBoxSpacing.settingsPageInset,
                    top = if (isSearchActive) 0.dp else NexBoxSpacing.settingsTitleTop,
                    bottom = if (isSearchActive) 0.dp else NexBoxSpacing.settingsTitleBottom
                )
                .heightIn(min = if (isSearchActive) NexBoxSpacing.touchTarget + NexBoxSpacing.lg
                    else NexBoxSpacing.touchTarget),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.weight(1f).padding(end = NexBoxSpacing.sm), contentAlignment = Alignment.CenterStart) {
                if (isSearchActive) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onQueryChange,
                        placeholder = { Text(stringResource(R.string.search_apps_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.displaySmall.copy(fontSize = 36.sp),
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                }
            }
            // One stable action slot keeps search/close at the same horizontal position.
            AppSearchAction(isSearchActive, onSearchActiveChange, onQueryChange)
        }
    }
}
