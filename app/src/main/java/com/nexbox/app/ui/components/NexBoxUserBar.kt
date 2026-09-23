package com.nexbox.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import com.nexbox.app.R
import com.nexbox.app.ui.theme.NexBoxShapes
import com.nexbox.app.ui.theme.NexBoxSpacing
import com.nexbox.app.ui.theme.miuixChoiceLabelStyle

data class UserTab(val id: Int, val name: String?)

/** Selection is a stable ID; display names and long-press actions remain independent. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NexBoxUserBar(
    users: List<UserTab>,
    selectedUserId: Int,
    onSelectUser: (Int) -> Unit,
    onManageUser: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val miuix = usesMiuix()
    val ids = users.map { it.id }
    LaunchedEffect(selectedUserId, ids) {
        val index = ids.indexOf(selectedUserId)
        if (index >= 0) listState.animateScrollToItem(index)
    }
    if (users.isEmpty()) return
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth().selectableGroup(),
        contentPadding = PaddingValues(horizontal = NexBoxSpacing.screenPadding, vertical = NexBoxSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(NexBoxSpacing.sm)
    ) {
        items(users, key = { it.id }) { user ->
            val isSelected = user.id == selectedUserId
            Surface(shape = if (miuix) NexBoxShapes.choice else NexBoxShapes.chromeEdge,
                color = if (!miuix) Color.Transparent else if (isSelected) readableContainer(
                    MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                    else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = when {
                    !isSelected -> if (miuix) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    miuix -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.primary
                }
            ) {
                Box(
                    modifier = Modifier.width(NexBoxSpacing.userTabWidth)
                        .heightIn(min = NexBoxSpacing.touchTarget)
                        .semantics { selected = isSelected }
                        .combinedClickable(role = Role.Tab,
                            onClick = { onSelectUser(user.id) },
                            onLongClickLabel = stringResource(R.string.user_manage),
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onManageUser(user.id)
                            }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(user.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.user_prefix, user.id),
                        modifier = Modifier.padding(horizontal = NexBoxSpacing.md, vertical = NexBoxSpacing.sm),
                        style = if (miuix) miuixChoiceLabelStyle(isSelected) else MaterialTheme.typography.labelLarge,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (isSelected && !miuix) {
                        Box(Modifier.align(Alignment.BottomCenter).width(NexBoxSpacing.xxl)
                            .height(NexBoxSpacing.tabIndicatorHeight)
                            .background(MaterialTheme.colorScheme.primary, NexBoxShapes.pill))
                    }
                }
            }
        }
    }
}
