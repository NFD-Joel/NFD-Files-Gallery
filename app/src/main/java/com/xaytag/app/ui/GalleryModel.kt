package com.xaytag.app.ui

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xaytag.app.core.Album
import com.xaytag.app.core.Cell
import com.xaytag.app.core.Media
import com.xaytag.app.core.MediaFilter
import com.xaytag.app.core.albums
import com.xaytag.app.core.filtered
import com.xaytag.app.core.WhatsApp
import com.xaytag.app.core.shownFor
import com.xaytag.app.core.timeline
import com.xaytag.app.core.Progress
import com.xaytag.app.data.Albums
import com.xaytag.app.data.MediaLibrary
import com.xaytag.app.data.Operations
import com.xaytag.app.data.Prefs
import com.xaytag.app.data.hasAllFiles
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GalleryModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app)
    private var all: List<Media>? = null

    var cells by mutableStateOf<List<Cell>?>(null)
        private set
    var albumList by mutableStateOf<List<Album>>(emptyList())
        private set
    var filter by mutableStateOf(MediaFilter.ALL)
        private set
    var showAlbums by mutableStateOf(false)
    var album by mutableStateOf<File?>(null)
        private set
    var selection by mutableStateOf<Set<File>>(emptySet())
    var columns by mutableIntStateOf(prefs.galleryColumns)
        private set
    var error by mutableStateOf<String?>(null)

    val photoState = LazyGridState()
    val albumsState = LazyGridState()
    var albumState = LazyGridState()
        private set

    private var job: Job? = null
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refresh(400)
    }

    init {
        viewModelScope.launch { Operations.finished.collect { refresh() } }
        app.contentResolver.registerContentObserver(MediaLibrary.files, true, observer)
    }

    override fun onCleared() = getApplication<Application>().contentResolver.unregisterContentObserver(observer)

    fun refresh(wait: Long = 0) {
        if (!hasAllFiles()) return
        job?.cancel()
        job = viewModelScope.launch {
            delay(wait)
            val list = withContext(Dispatchers.IO) { runCatching { MediaLibrary.load(getApplication()) }.getOrNull() }
            if (list == null) error = "Could not read your photos"
            all = list ?: all.orEmpty()
            arrange()
            // Erst anzeigen, dann fehlende Aufnahmedaten nachlesen. Das dauert nur beim ersten Mal.
            if (list != null) {
                val better = withContext(Dispatchers.IO) {
                    val job = coroutineContext
                    if (MediaLibrary.readDates(getApplication(), list) { job.ensureActive() }) MediaLibrary.load(getApplication()) else null
                }
                if (better != null) {
                    all = better
                    arrange()
                }
            }
        }
    }

    private suspend fun arrange() {
        val whatsApp = prefs.whatsApp
        val since = prefs.whatsAppSince
        val list = (all ?: return).let { a -> if (whatsApp == WhatsApp.ALL) a else withContext(Dispatchers.Default) { a.filter { it.shownFor(whatsApp, since) } } }
        val dir = album
        val kind = filter
        val target = adding
        val (groups, shown) = withContext(Dispatchers.Default) {
            // Beim Dazuholen fehlt, was schon im Album ist.
            albums(list) to timeline(if (dir != null) list.filter { it.file.parentFile == dir } else list.filtered(kind).filter { it.file.parentFile != target })
        }
        if (dir != album || kind != filter || target != adding) return
        albumList = groups.let { withOwn(it, prefs) }
        cells = shown
        if (selection.isNotEmpty()) {
            val present = list.mapTo(HashSet()) { it.file }
            selection = selection.filterTo(LinkedHashSet()) { it in present }
        }
    }

    fun choose(next: MediaFilter) {
        filter = next
        showAlbums = false
        rearrange()
    }

    fun openAlbum(dir: File?) {
        album = dir
        if (dir != null) albumState = LazyGridState()
        rearrange()
    }

    private fun rearrange() {
        selection = emptySet()
        cells = null
        viewModelScope.launch { arrange() }
    }

    fun toggle(file: File) {
        selection = if (file in selection) selection - file else selection + file
    }

    /** Alle Bilder in der gerade sichtbaren Reihenfolge, für das Blättern im Betrachter. */
    fun shown(): List<Media> = cells.orEmpty().mapNotNull { (it as? Cell.Photo)?.media }

    fun zoom(step: Int) {
        val next = (columns + step).coerceIn(2, 7)
        if (next != columns) {
            columns = next
            prefs.galleryColumns = next
        }
    }

    // ---- Alben

    /** Gesetzt, während Fotos für dieses Album ausgesucht werden. */
    var adding by mutableStateOf<File?>(null)
        private set

    fun isOwn(dir: File) = Albums.isOwn(dir, prefs)

    fun addTo(dir: File) {
        adding = dir
        album = null
        choose(MediaFilter.ALL)
    }

    fun stopAdding() {
        val dir = adding
        adding = null
        showAlbums = true
        openAlbum(dir)
    }

    fun openAlbums() {
        showAlbums = true
        selection = emptySet()
    }

    private fun work(job: () -> Unit) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { runCatching(job) }.exceptionOrNull()?.let { error = it.message ?: "Something went wrong" }
            refresh()
        }
    }

    fun create(name: String) = work {
        val dir = Albums.create(prefs, name)
        viewModelScope.launch { openAlbum(dir) }
    }

    fun rename(dir: File, name: String) = work {
        val new = Albums.rename(getApplication(), prefs, dir, name)
        viewModelScope.launch { if (album == dir) openAlbum(new) }
    }

    /** Läuft wie andere Dateivorgänge, mit Fortschritt und Abbrechen. */
    private fun operate(title: String, job: (Progress) -> String) {
        selection = emptySet()
        if (!Operations.start(getApplication(), title, work = job)) error = "Another operation is still running"
    }

    fun put(files: List<File>, dir: File, move: Boolean) {
        operate(if (move) "Moving" else "Copying") { Albums.message(Albums.put(getApplication(), files, dir, move, it).size, dir, move) }
    }

    fun delete(dir: File) {
        val files = shown().map { it.file }
        openAlbum(null)
        operate("Deleting album") { Albums.delete(getApplication(), prefs, dir, files, it) }
    }

    fun favorite(files: List<File>, on: Boolean) {
        selection = emptySet()
        viewModelScope.launch {
            withContext(Dispatchers.IO) { files.map { runCatching { MediaLibrary.setFavorite(getApplication(), it, on) } } }
                .firstNotNullOfOrNull { it.exceptionOrNull() }?.let { error = it.message }
            refresh()
        }
    }
}
