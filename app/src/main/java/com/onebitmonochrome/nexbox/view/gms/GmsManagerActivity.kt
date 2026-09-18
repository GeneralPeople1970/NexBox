package com.onebitmonochrome.nexbox.view.gms

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.onebitmonochrome.nexbox.ui.theme.NexBoxTheme

class GmsManagerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NexBoxTheme {
                GmsScreen()
            }
        }
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, GmsManagerActivity::class.java)
            context.startActivity(intent)
        }
    }
}
