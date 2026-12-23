package com.xaytag.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.xaytag.app.ui.MainViewModel
import com.xaytag.app.ui.RootScreen
import com.xaytag.app.ui.Screen
import java.io.File

class MainActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handle(intent)
        setContent { AppTheme { RootScreen(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        model.resume()
    }

    /** "Show in folder" aus dem Betrachter. */
    private fun handle(intent: Intent) {
        val dir = intent.getStringExtra(EXTRA_FOLDER)?.let(::File)?.takeIf { it.isDirectory } ?: return
        intent.removeExtra(EXTRA_FOLDER)
        model.open(Screen.Folder(dir))
    }

    companion object {
        const val EXTRA_FOLDER = "com.xaytag.app.FOLDER"
    }
}
