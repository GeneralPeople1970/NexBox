package com.onebitmonochrome.nexbox.view.fake

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.onebitmonochrome.nexbox.ui.theme.NexBoxTheme

class FakeManagerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val userId = intent.getIntExtra("userID", 0)
        setContent {
            NexBoxTheme {
                FakeLocationScreen(userId = userId)
            }
        }
    }

    companion object {
        fun start(context: Context, userId: Int = 0) {
            val intent = Intent(context, FakeManagerActivity::class.java)
            intent.putExtra("userID", userId)
            context.startActivity(intent)
        }
    }
}
