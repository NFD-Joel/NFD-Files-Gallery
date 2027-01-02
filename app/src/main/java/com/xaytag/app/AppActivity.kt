package com.xaytag.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.xaytag.app.data.SecretStore
import com.xaytag.app.ui.GalleryModel
import com.xaytag.app.ui.MainViewModel
import com.xaytag.app.ui.RootScreen
import com.xaytag.app.ui.Screen
import com.xaytag.app.ui.Tab
import java.io.File

class AppActivity : ComponentActivity() {
    private val model: MainViewModel by viewModels()
    private val gallery: GalleryModel by viewModels()
    private val visit = Visit(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Sonst legt Android einen weißen Streifen hinter die drei Knöpfe.
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) handle(intent)
        setContent { AppTheme { RootScreen(model, gallery) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        visit.end()
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        model.resume()
        gallery.refresh()
    }

    /** Welches der beiden Icons, oder "Show in folder" aus dem Betrachter. */
    private fun handle(intent: Intent) {
        if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) {
                model.receive(intent, intent.component?.className == "com.xaytag.app.SaveToGallery")
                visit.start({ model.result?.let { com.xaytag.app.ui.toast(this, it) }; model.goHome() }) { model.visiting }
            }
            return
        }
        if (intent.action == FILES || intent.action == PHOTOS) {
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
            model.goHome()
            model.tab = if (intent.action == PHOTOS) Tab.GALLERY else Tab.FILES
            return
        }
        if (intent.action == Intent.ACTION_MAIN) {
            model.tab = if (intent.component?.className?.startsWith("com.xaytag.app.Gallery") == true) Tab.GALLERY else Tab.FILES
        }
        SecretStore.byId(intent.getStringExtra(EXTRA_STORE))?.let {
            intent.removeExtra(EXTRA_STORE)
            model.askStore(it, it.pending)
            return
        }
        val dir = intent.getStringExtra(EXTRA_FOLDER)?.let(::File)?.takeIf { it.isDirectory } ?: return
        intent.removeExtra(EXTRA_FOLDER)
        model.open(Screen.Folder(dir))
    }

    companion object {
        const val FILES = "com.xaytag.app.FILES"
        const val PHOTOS = "com.xaytag.app.PHOTOS"
        const val GALLERY_LAUNCHER = "com.xaytag.app.GalleryLauncher"
        const val EXTRA_STORE = "com.xaytag.app.STORE"
        const val EXTRA_FOLDER = "com.xaytag.app.FOLDER"
    }
}
