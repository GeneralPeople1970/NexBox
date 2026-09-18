package com.onebitmonochrome.nexbox.view.main

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import top.niunaijun.blackbox.BlackBoxCore
import com.onebitmonochrome.nexbox.ui.NexBoxApp
import com.onebitmonochrome.nexbox.ui.theme.NexBoxTheme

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
            Log.e(TAG, "Error in onBeforeMainActivityOnCreate: ${e.message}")
        }

        setContent {
            NexBoxTheme {
                NexBoxApp()
            }
        }

        try {
            BlackBoxCore.get().onAfterMainActivityOnCreate(this)
        } catch (e: Exception) {
            Log.e(TAG, "Error in onAfterMainActivityOnCreate: ${e.message}")
        }
    }
}
