package com.nexbox.app.view.main

import com.nexbox.app.util.NexLog

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import top.niunaijun.blackbox.BlackBoxCore
import com.nexbox.app.ui.NexBoxApp
import com.nexbox.app.ui.theme.NexBoxAppearanceHost

class MainActivity : ComponentActivity() {

    companion object {
        private const val TAG = "MainActivity"

        fun start(context: Context) {
            val intent = Intent(context, MainActivity::class.java)
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        try {
            BlackBoxCore.get().onBeforeMainActivityOnCreate(this)
        } catch (e: Exception) {
            NexLog.e(TAG, "Error in onBeforeMainActivityOnCreate: ${e.message}", e)
        }

        setContent {
            NexBoxAppearanceHost {
                NexBoxApp()
            }
        }

        try {
            BlackBoxCore.get().onAfterMainActivityOnCreate(this)
        } catch (e: Exception) {
            NexLog.e(TAG, "Error in onAfterMainActivityOnCreate: ${e.message}", e)
        }
    }
}
