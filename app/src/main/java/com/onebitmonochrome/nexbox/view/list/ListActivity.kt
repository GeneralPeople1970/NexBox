package com.onebitmonochrome.nexbox.view.list

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.onebitmonochrome.nexbox.ui.theme.NexBoxTheme

class ListActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NexBoxTheme {
                XpModulesScreen()
            }
        }
    }

    companion object {
        fun start(context: Context, userId: Int = 0) {
            val intent = Intent(context, ListActivity::class.java)
            intent.putExtra("userID", userId)
            context.startActivity(intent)
        }
    }
}
