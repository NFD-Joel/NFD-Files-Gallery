package com.xaytag.app.viewer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.xaytag.app.AppTheme
import com.xaytag.app.core.Kind
import com.xaytag.app.core.SortBy
import com.xaytag.app.core.kindOf
import com.xaytag.app.core.kindOfMime
import com.xaytag.app.core.listFolder
import com.xaytag.app.data.MediaLibrary
import com.xaytag.app.data.Prefs
import com.xaytag.app.data.SecretStore
import com.xaytag.app.data.VaultEntry
import com.xaytag.app.data.displayName
import com.xaytag.app.data.resolveUri
import com.xaytag.app.ui.Hint
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Eine Datei auf dem Speicher oder nur eine Adresse aus einer anderen App. */
/** [stamp] ändert sich nach dem Bearbeiten, damit das Bild neu geladen wird. */
data class Source(val name: String, val file: File?, val uri: Uri?, val video: Boolean = false, val stamp: Long = 0, val vault: VaultEntry? = null)

/** Reihenfolge aus der Galerie. Zu groß für die Übergabe zwischen zwei Bildschirmen. */
object PagerList {
    @Volatile var sources: List<Source> = emptyList()
}

fun Source.open(context: android.content.Context): InputStream =
    vault?.let { it.store.reader(it).stream() } ?: file?.inputStream() ?: context.contentResolver.openInputStream(uri!!) ?: throw java.io.IOException("Cannot open $name")

class ViewerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Probeöffnen aus "Set as default": die Wahl ist damit schon gespeichert.
        if (intent.data?.lastPathSegment?.endsWith(SAMPLE) == true && intent.data?.authority == "$packageName.files") {
            finish()
            return
        }
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent)
    }

    private fun show(intent: Intent) {
        // Nur die eigene App darf Pfade übergeben. Von außen zählt nur die Adresse.
        val external = intent.data != null
        val path = if (external) null else intent.getStringExtra(EXTRA_PATH)
        val asText = !external && intent.getBooleanExtra(EXTRA_AS_TEXT, false)
        if (!external && intent.hasExtra(EXTRA_VAULT)) {
            SecretStore.protect(this, true)
            val list = PagerList.sources
            val start = intent.getIntExtra(EXTRA_VAULT, 0)
            if (list.getOrNull(start)?.vault?.store?.unlocked != true) return finish()
            setContent { AppTheme { Surface { VaultViewer(list, start) { finish() } } } }
            return
        }
        SecretStore.protect(this, false)
        val gallery = !external && intent.getBooleanExtra(EXTRA_GALLERY, false)
        if (!external && intent.getBooleanExtra(EXTRA_PLAYER, false)) {
            setContent { AppTheme { Surface { AudioViewer(emptyList(), 0) { finish() } } } }
            return
        }
        setContent { AppTheme { Surface { Viewer(path, intent.data, intent.type, asText, gallery, !external && intent.getBooleanExtra(EXTRA_EDIT, false)) { finish() } } } }
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_AS_TEXT = "asText"
        const val EXTRA_GALLERY = "gallery"
        const val EXTRA_EDIT = "edit"
        const val EXTRA_VAULT = "vault"
        const val EXTRA_PLAYER = "player"
        const val SAMPLE = "nfd-default-check"
    }
}

/** Schließt sich, sobald der Tresor gesperrt wird. */
@Composable
private fun VaultViewer(list: List<Source>, start: Int, close: () -> Unit) {
    if (list[start].vault?.store?.unlocked != true) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val source = list[start]
    when (source.vault!!.kind) {
        Kind.IMAGE, Kind.VIDEO -> DarkBars { ImageViewer(list, start, close = close) }
        // Ohne Benachrichtigung, damit der Titel nicht auf dem Sperrbildschirm steht.
        Kind.AUDIO -> DarkBars { ImageViewer(listOf(source.copy(video = true)), 0, close = close) }
        Kind.PDF -> PdfViewer(source, close)
        Kind.WORD -> WordViewer(source, close)
        else -> TextViewer(source, source.vault.kind == Kind.MARKDOWN, close)
    }
}

private sealed interface Loaded {
    data class Images(val list: List<Source>, val start: Int) : Loaded
    data class Sounds(val list: List<Source>, val start: Int) : Loaded
    data class One(val source: Source, val kind: Kind) : Loaded
    data object Nothing : Loaded
}

@Composable
private fun Viewer(path: String?, uri: Uri?, type: String?, asText: Boolean, gallery: Boolean, edit: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val loaded by produceState<Loaded?>(null, path, uri) {
        value = withContext(Dispatchers.IO) {
            if (path != null) {
                val file = File(path)
                val prefs = Prefs(context)
                val list = if (gallery) PagerList.sources else emptyList()
                val index = list.indexOfFirst { it.file == file }
                if (index >= 0) Loaded.Images(list, index)
                else load(file, if (asText) Kind.TEXT else kindOf(file.name), prefs.sortBy, prefs.descending, prefs.showHidden)
            } else if (uri != null) {
                var found = resolveUri(context, uri)
                // GCam öffnet das Foto oft, bevor es fertig geschrieben ist.
                var tries = 0
                while (found.pending && tries++ < 40) {
                    delay(250)
                    found = resolveUri(context, uri)
                }
                val name = found.file?.name ?: displayName(context, uri)
                val kind = kindOfMime(type ?: context.contentResolver.getType(uri), name)
                val file = found.file
                // Gleiche Reihenfolge wie in der Galerie, damit alte Fotos nicht zwischen neuen auftauchen.
                val album = if (file != null && !found.pending && (kind == Kind.IMAGE || kind == Kind.VIDEO)) {
                    runCatching { MediaLibrary.load(context) }.getOrDefault(emptyList()).filter { it.file.parentFile == file.parentFile }
                } else emptyList()
                val index = album.indexOfFirst { it.file == file }
                if (index >= 0) Loaded.Images(album.map { Source(it.file.name, it.file, null, it.isVideo) }, index)
                else if (file != null && !found.pending) load(file, kind, SortBy.DATE, true, false) else Loaded.One(Source(name, null, uri), kind)
            } else Loaded.Nothing
        }
    }
    when (val l = loaded) {
        null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        is Loaded.Images -> DarkBars(uri != null) { ImageViewer(l.list, l.start, edit, close) }
        is Loaded.Sounds -> AudioViewer(l.list, l.start, close)
        is Loaded.One -> when (l.kind) {
            Kind.AUDIO -> AudioViewer(listOf(l.source), 0, close)
            Kind.APK -> ApkViewer(l.source, close)
            Kind.IMAGE, Kind.VIDEO -> DarkBars(uri != null) { ImageViewer(listOf(l.source.copy(video = l.kind == Kind.VIDEO)), 0, close = close) }
            Kind.PDF -> PdfViewer(l.source, close)
            Kind.WORD -> WordViewer(l.source, close)
            Kind.MARKDOWN -> TextViewer(l.source, true, close)
            else -> TextViewer(l.source, false, close)
        }
        Loaded.Nothing -> Hint("Nothing to show.")
    }
}

/**
 * Weiße Symbole in Status- und Navigationsleiste, weil Bilder auf Schwarz stehen.
 * [follow]: direkt aus der Kamera geöffnet. Wer quer fotografiert, hält das Handy noch quer. Das Bild richtet sich dann
 * danach, auch wenn die automatische Drehung aus ist, so wie es die Kamera selbst macht.
 */
@Composable
private fun DarkBars(follow: Boolean = false, content: @Composable () -> Unit) {
    val activity = LocalContext.current as ComponentActivity
    LaunchedEffect(Unit) {
        val dark = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        activity.enableEdgeToEdge(dark, dark)
        activity.window.isNavigationBarContrastEnforced = false
        if (follow) activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
    }
    AppTheme(true) { CompositionLocalProvider(LocalContentColor provides Color.White, content = content) }
}

private fun load(file: File, kind: Kind, sort: SortBy, descending: Boolean, hidden: Boolean): Loaded {
    if (kind == Kind.AUDIO) {
        // Der Rest des Ordners läuft danach weiter, in der Reihenfolge des Dateimanagers.
        val list = file.parentFile?.let { listFolder(it, hidden, sort, descending) }.orEmpty()
            .filter { it.kind == Kind.AUDIO }.map { Source(it.name, it.file, null) }
        val index = list.indexOfFirst { it.file?.name == file.name }
        return if (index < 0) Loaded.One(Source(file.name, file, null), kind) else Loaded.Sounds(list, index)
    }
    if (kind != Kind.IMAGE && kind != Kind.VIDEO) return Loaded.One(Source(file.name, file, null), kind)
    val siblings = file.parentFile?.let { listFolder(it, hidden, sort, descending) }.orEmpty()
        .filter { it.kind == Kind.IMAGE || it.kind == Kind.VIDEO }.map { Source(it.name, it.file, null, it.kind == Kind.VIDEO) }
    val index = siblings.indexOfFirst { it.file?.name == file.name }
    return if (index < 0) Loaded.One(Source(file.name, file, null), kind) else Loaded.Images(siblings, index)
}
