package com.nexbox.app.view.gallery

import android.content.Context
import android.content.ContextWrapper
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexbox.app.R
import com.nexbox.app.util.NexLog
import com.nexbox.app.app.AppManager
import com.nexbox.app.ui.components.AlertDialog
import com.nexbox.app.ui.components.CircularProgressIndicator
import com.nexbox.app.ui.components.ListItem
import com.nexbox.app.ui.components.Text
import com.nexbox.app.ui.components.TextButton
import com.nexbox.app.ui.theme.NexBoxAppearanceHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.system.user.BUserInfo

object NexBoxGalleryUserPicker {
    /** Compose callers keep this node in their existing appearance/lifecycle tree. */
    @Composable
    fun Content(onSelected: (Int) -> Unit, onCancelled: () -> Unit) {
        var users by remember { mutableStateOf<List<BUserInfo>?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        val listState = rememberLazyListState()
        LaunchedEffect(Unit) {
            try {
                users = withContext(Dispatchers.IO) { BlackBoxCore.get().users.orEmpty() }
                NexLog.d("Users", "action=chooseTarget availableUsers=${users?.size}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                NexLog.e("Users", "action=chooseTarget loadFailed=true", e)
                error = e.localizedMessage ?: e.javaClass.simpleName
            }
        }
        val empty = users?.isEmpty() == true
        AlertDialog(
            onDismissRequest = onCancelled,
            title = { Text(stringResource(if (empty) R.string.no_user_profile_title else R.string.nexbox_gallery_choose_user)) },
            text = {
                when {
                    error != null -> Text(stringResource(R.string.load_failed, error.orEmpty()))
                    users == null -> CircularProgressIndicator()
                    empty -> Text(stringResource(R.string.no_user_profile_message))
                    else -> LazyColumn(state = listState, modifier = Modifier.heightIn(max = 360.dp)) {
                        items(users.orEmpty(), key = { it.id }) { user ->
                            ListItem(headlineContent = { Text(labelForUser(user)) },
                                modifier = Modifier.clickable {
                                    NexLog.i("Users", "action=chooseTarget userId=${user.id} generation=${user.createTime}")
                                    onSelected(user.id)
                                })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onCancelled) { Text(stringResource(if (empty) R.string.done else R.string.cancel)) }
            }
        )
    }

    /** Compatibility adapter for host callers that have not migrated their whole window to Compose. */
    fun show(context: Context, onSelected: (Int) -> Unit, onCancelled: (() -> Unit)? = null): Boolean {
        val activity = context.componentActivity() ?: return false
        if (activity.isFinishing || activity.isDestroyed) return false
        val view = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        }
        var delivered = false
        fun dismiss(action: () -> Unit) {
            if (delivered) return
            delivered = true
            (view.parent as? ViewGroup)?.removeView(view)
            view.disposeComposition()
            action()
        }
        activity.addContentView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.setContent {
            // Dialogs live in another Window and cannot safely sample the Activity's backdrop.
            NexBoxAppearanceHost(glassAllowed = false) {
                Content(onSelected = { id -> dismiss { onSelected(id) } },
                    onCancelled = { dismiss { onCancelled?.invoke() } })
            }
        }
        return true
    }

    /**
     * 分身的显示名：用户起的备注优先，否则回退到「用户 N」。
     *
     * 回退文案此前是硬编码的 `"User $id"`，五个调用点（相册、相册预览、XP 模块、导入页）
     * 因此在中文界面里显示英文。改为走 [R.string.user_prefix]，与其余文案一同本地化。
     */
    @Composable
    fun subtitleForUser(userId: Int): String {
        return AppManager.mRemarkSharedPreferences.getString("Remark$userId", null)
            ?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.user_prefix, userId)
    }

    @Composable
    private fun labelForUser(user: BUserInfo): String {
        val remark = AppManager.mRemarkSharedPreferences.getString("Remark${user.id}", null)
            ?.takeIf { it.isNotBlank() }
        val fallbackName = user.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.user_prefix, user.id)
        return if (remark != null && remark != fallbackName) "$remark ($fallbackName)" else remark ?: fallbackName
    }

    private tailrec fun Context.componentActivity(): ComponentActivity? = when (this) {
        is ComponentActivity -> this
        is ContextWrapper -> if (baseContext !== this) baseContext.componentActivity() else null
        else -> null
    }
}
