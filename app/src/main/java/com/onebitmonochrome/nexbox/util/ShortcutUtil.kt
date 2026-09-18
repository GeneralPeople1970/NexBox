package com.onebitmonochrome.nexbox.util

import android.content.Context
import android.content.Intent
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap
import com.onebitmonochrome.nexbox.R
import com.onebitmonochrome.nexbox.app.App
import com.onebitmonochrome.nexbox.app.AppManager
import com.onebitmonochrome.nexbox.bean.AppInfo
import com.onebitmonochrome.nexbox.util.ContextUtil.openAppSystemSettings
import com.onebitmonochrome.nexbox.view.main.ShortcutActivity

object ShortcutUtil {

    fun createShortcut(context: Context, info: AppInfo, userID: Int) {
        if (ShortcutManagerCompat.isRequestPinShortcutSupported(context)) {
            val labelName = if (userID > 0) "${info.name} ($userID)" else info.name
            val intent = Intent(context, ShortcutActivity::class.java)
                .setAction(Intent.ACTION_MAIN)
                .putExtra("pkg", info.packageName)
                .putExtra("userId", userID)

            val input = EditText(context).apply {
                setText(labelName)
            }

            AlertDialog.Builder(context)
                .setTitle(R.string.app_shortcut)
                .setView(input)
                .setPositiveButton(R.string.done) { _, _ ->
                    val shortcutName = input.text.toString().ifBlank { labelName }
                    val iconBitmap = try {
                        info.icon?.toBitmap()
                    } catch (e: Exception) {
                        null
                    }

                    val builder = ShortcutInfoCompat.Builder(context, info.packageName + userID)
                        .setIntent(intent)
                        .setShortLabel(shortcutName)
                        .setLongLabel(shortcutName)

                    if (iconBitmap != null) {
                        builder.setIcon(IconCompat.createWithBitmap(iconBitmap))
                    }

                    ShortcutManagerCompat.requestPinShortcut(context, builder.build(), null)
                    showAllowPermissionDialog(context)
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        } else {
            toast(R.string.cannot_create_shortcut)
        }
    }

    private fun showAllowPermissionDialog(context: Context) {
        if (!AppManager.mNexBoxLoader.showShortcutPermissionDialog()) {
            return
        }

        AlertDialog.Builder(context)
            .setTitle(R.string.try_add_shortcut)
            .setMessage(R.string.add_shortcut_fail_msg)
            .setPositiveButton(R.string.done, null)
            .setNegativeButton(R.string.permission_setting) { _, _ ->
                App.getContext().openAppSystemSettings()
            }
            .setNeutralButton(R.string.no_reminders) { _, _ ->
                AppManager.mNexBoxLoader.invalidShortcutPermissionDialog(false)
            }
            .show()
    }
}
