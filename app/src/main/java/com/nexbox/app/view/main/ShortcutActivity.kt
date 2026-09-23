package com.nexbox.app.view.main

import android.os.Bundle
import com.nexbox.app.util.NexLog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import top.niunaijun.blackbox.BlackBoxCore

class ShortcutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val pkg = intent.getStringExtra("pkg")
        val userID = intent.getIntExtra("userId", 0)
        NexLog.i("Shortcut", "action=launch package=$pkg userId=$userID")

        lifecycleScope.launch {
            BlackBoxCore.get().launchApk(pkg, userID)
            finish()
        }
    }
}
