package com.xaytag.app.ui

import android.app.Application
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xaytag.app.core.Conflict
import com.xaytag.app.core.FileOps
import com.xaytag.app.core.Item
import com.xaytag.app.core.PART_PREFIX
import com.xaytag.app.core.SortBy
import com.xaytag.app.core.Trash
import com.xaytag.app.core.TrashEntry
import com.xaytag.app.core.Zip
import com.xaytag.app.core.listFolder
import com.xaytag.app.core.search
import com.xaytag.app.data.Albums
import com.xaytag.app.data.Incoming
import com.xaytag.app.data.Operations
import com.xaytag.app.data.Prefs
import com.xaytag.app.data.SystemTrashItem
import com.xaytag.app.data.TrashBin
import com.xaytag.app.data.Hidden
import com.xaytag.app.data.SecretStore
import com.xaytag.app.data.VaultEntry
import com.xaytag.app.data.Volume
import com.xaytag.app.data.hasAllFiles
import com.xaytag.app.data.plural
import com.xaytag.app.data.readShared
import com.xaytag.app.data.rescan
import com.xaytag.app.data.trashAll
import com.xaytag.app.data.volumes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data class Folder(val dir: File) : Screen
    data class Search(val dir: File) : Screen
    data object Trash : Screen
    data object Settings : Screen
    data object Storage : Screen
    data object Vault : Screen
    data object Hidden : Screen
}

enum class Tab { FILES, GALLERY }

data class Clip(val files: List<File>, val cut: Boolean)

/** Eintrag im Papierkorb, egal ob eigener oder der von Android. */
data class TrashRow(val name: String, val from: String, val time: Long, val own: Pair<Trash, TrashEntry>?, val system: SystemTrashItem?)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val stack = mutableStateListOf<Screen>(Screen.Home)
    val screen: Screen get() = stack.last()

    private var galleryDepth = -1
    var tab by mutableStateOf(Tab.FILES)
    var access by mutableStateOf(hasAllFiles())
        private set
    var volumes by mutableStateOf<List<Volume>>(emptyList())
        private set
    var recents by mutableStateOf<List<File>>(emptyList())
        private set
    var favorites by mutableStateOf(prefs.favorites)
        private set

    var items by mutableStateOf<List<Item>?>(null)
        private set
    var blocked by mutableStateOf(false)
        private set
    var selection by mutableStateOf<Set<File>>(emptySet())
    var clip by mutableStateOf<Clip?>(null)
    /** Aus einer anderen App geteilt, wartet auf einen Ordner. */
    var incoming by mutableStateOf<List<Incoming>>(emptyList())
        private set
    /** Das Geteilte soll in ein Album statt in einen Ordner. */
    var toGallery by mutableStateOf(false)
        private set
    /** Bis das Geteilte gespeichert oder abgebrochen ist. Klappt es nicht, bleibt die App offen und zeigt, warum. */
    var visiting by mutableStateOf(false)
        private set
    var result: String? = null
        private set
    @Volatile private var saved = false
    var message by mutableStateOf<String?>(null)
    var trash by mutableStateOf<List<TrashRow>?>(null)
        private set

    var query by mutableStateOf("")
        private set
    var hits by mutableStateOf<List<Item>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set

    /** Zählt hoch, wenn sich eine Einstellung ändert, damit die Anzeige sie neu liest. */
    var settingsVersion by mutableIntStateOf(0)
        private set

    private val listStates = HashMap<String, LazyListState>()
    private val gridStates = HashMap<String, LazyGridState>()
    fun listState(dir: File) = listStates.getOrPut(dir.path) { LazyListState() }
    fun gridState(dir: File) = gridStates.getOrPut(dir.path) { LazyGridState() }

    private var loadJob: Job? = null
    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            Operations.finished.collect {
                message = it
                if (saved) { saved = false; result = it; visiting = false }
                refresh()
            }
        }
        if (access) viewModelScope.launch(Dispatchers.IO) { cleanUp() }
    }

    private fun cleanUp() {
        val days = prefs.trashDays
        if (days > 0) volumes(getApplication()).forEach { Trash(it.root).purgeOld(days) }
    }

    fun resume() {
        access = hasAllFiles()
        refresh()
    }

    fun refresh() {
        if (!access) return
        favorites = prefs.favorites.filter { it.isDirectory }
        if (volumes.isEmpty()) volumes = volumes(getApplication())
        when (val s = screen) {
            is Screen.Folder -> load(s.dir)
            Screen.Trash -> loadTrash()
            Screen.Home -> viewModelScope.launch {
                val app = getApplication<Application>()
                withContext(Dispatchers.IO) { volumes(app) to prefs.recents }.let {
                    volumes = it.first
                    recents = it.second
                }
            }
            is Screen.Search -> runSearch(query)
            Screen.Settings, Screen.Storage, Screen.Vault, Screen.Hidden -> {}
        }
    }

    fun open(next: Screen) {
        tab = Tab.FILES
        selection = emptySet()
        if (next is Screen.Folder && screen is Screen.Folder && (screen as Screen.Folder).dir == next.dir) return refresh()
        if (next is Screen.Search) {
            query = ""
            hits = emptyList()
        }
        items = null
        stack += next
        refresh()
    }

    /** Zurück führt danach wieder in die Galerie. */
    fun openFromGallery(next: Screen) {
        val depth = stack.size
        open(next)
        galleryDepth = depth
    }

    /** Springt in der Pfadleiste nach oben, ohne den Verlauf zu verlängern. */
    fun jumpTo(dir: File) {
        val index = stack.indexOfLast { it is Screen.Folder && it.dir == dir }
        if (index < 0) {
            while (stack.last() is Screen.Folder && (stack.last() as Screen.Folder).dir.path.startsWith(dir.path + "/")) stack.removeAt(stack.lastIndex)
            open(Screen.Folder(dir))
        } else {
            while (stack.lastIndex > index) stack.removeAt(stack.lastIndex)
            selection = emptySet()
            items = null
            refresh()
        }
    }

    fun goHome() {
        galleryDepth = -1
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        selection = emptySet()
        refresh()
    }

    /** false: die App darf sich schließen. */
    fun back(): Boolean {
        if (selection.isNotEmpty()) {
            selection = emptySet()
            return true
        }
        if (stack.size == 1) return false
        (stack.removeAt(stack.lastIndex) as? Screen.Folder)?.let {
            listStates.remove(it.dir.path)
            gridStates.remove(it.dir.path)
        }
        if (stack.size == galleryDepth) tab = Tab.GALLERY
        if (stack.size <= galleryDepth) galleryDepth = -1
        items = null
        refresh()
        return true
    }

    private fun load(dir: File) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                listFolder(dir, prefs.showHidden, prefs.sortBy, prefs.descending)?.filter { !it.name.startsWith(PART_PREFIX) }
            }
            blocked = result == null
            items = result.orEmpty()
            val present = items!!.mapTo(HashSet()) { it.file }
            selection = selection.filterTo(LinkedHashSet()) { it in present }
        }
    }

    fun setSort(by: SortBy) {
        if (prefs.sortBy == by) prefs.descending = !prefs.descending
        else {
            prefs.sortBy = by
            prefs.descending = by == SortBy.DATE || by == SortBy.SIZE
        }
        changed()
    }

    fun changed() {
        settingsVersion++
        refresh()
    }

    fun toggle(file: File) {
        selection = if (file in selection) selection - file else selection + file
    }

    fun toggleFavorite(dir: File) {
        prefs.favorites = if (dir in prefs.favorites) prefs.favorites - dir else prefs.favorites + dir
        favorites = prefs.favorites
    }

    fun clearRecents() {
        prefs.clearRecents()
        recents = emptyList()
    }

    // ---- Dateiaktionen

    private fun quick(work: () -> String?) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { runCatching(work).getOrElse { it.message ?: "Something went wrong" } }
            if (text != null) message = text
            refresh()
        }
    }

    private fun run(title: String, total: (com.xaytag.app.core.Progress) -> Long = { 0 }, work: (com.xaytag.app.core.Progress) -> String) {
        selection = emptySet()
        if (!Operations.start(getApplication(), title, total, work)) message = "Another operation is still running"
    }

    fun rename(file: File, name: String) = quick {
        val new = FileOps.rename(file, name.trim())
        prefs.favorites = prefs.favorites.map { if (it == file) new else it }
        rescan(getApplication(), listOf(new))
        selection = emptySet()
        null
    }

    fun createFolder(dir: File, name: String) = quick { FileOps.createFolder(dir, name.trim()); null }
    fun createText(dir: File, name: String) = quick {
        val clean = name.trim()
        FileOps.createFile(dir, if ('.' in clean) clean else "$clean.txt")
        null
    }

    fun conflicts(target: File): Boolean = clip?.files.orEmpty().any { it.parentFile != target && File(target, it.name).exists() }

    fun paste(target: File, conflict: Conflict) {
        val c = clip ?: return
        val app = getApplication<Application>()
        clip = null
        run(if (c.cut) "Moving" else "Copying", { if (c.cut) 0 else FileOps.totalSize(c.files, it) }) { p ->
            try {
                val done = if (c.cut) FileOps.move(c.files, target, conflict, p) else FileOps.copy(c.files, target, conflict, p)
                rescan(app, done)
                (if (c.cut) "Moved " else "Copied ") + plural(done.size, "item")
            } finally {
                if (c.cut) rescan(app, c.files.filter { it.exists() })
            }
        }
    }

    /** Etwas wurde aus einer anderen App geteilt: Ordner zeigen und fragen, wohin. */
    fun receive(intent: android.content.Intent, gallery: Boolean = false) {
        result = null
        viewModelScope.launch {
            val app = getApplication<Application>()
            val list = withContext(Dispatchers.IO) { readShared(app, intent) }
            if (list.isEmpty()) {
                message = "There was no file to save"
                return@launch
            }
            toGallery = gallery
            incoming = list
            visiting = true
            clip = null
            goHome()
            if (gallery) {
                tab = Tab.GALLERY
                return@launch
            }
            val dir = prefs.saveFolder ?: File(android.os.Environment.getExternalStorageDirectory(), "Download")
            open(Screen.Folder(dir))
        }
    }

    fun cancelIncoming() {
        incoming = emptyList()
        visiting = false
    }

    fun incomingConflicts(target: File) = incoming.any { File(target, it.name).exists() }

    fun saveIncoming(target: File, conflict: Conflict) {
        val list = incoming
        val album = toGallery
        saved = false
        val app = getApplication<Application>()
        selection = emptySet()
        val started = Operations.start(app, "Saving", { list.sumOf { it.size } }) { p ->
            if (album) target.mkdirs()
            val done = ArrayList<File>()
            try {
                list.forEach { f ->
                    try {
                        FileOps.receive(f.name, f.open, target, conflict, p)?.let(done::add)
                    } catch (e: SecurityException) {
                        throw java.io.IOException("The other app no longer shares ${f.name}. Share it again.")
                    }
                }
            } finally {
                rescan(app, done)
            }
            saved = true
            val place = if (album) { if (target == Albums.home) " to the gallery" else " to ${target.name}" } else ""
            if (done.isEmpty()) "Nothing saved" else "Saved " + (if (album) plural(done.size, "item") else done.singleOrNull()?.name ?: plural(done.size, "file")) + place
        }
        if (!started) {
            message = "Another operation is still running"
            return
        }
        incoming = emptyList()
        if (album) prefs.saveAlbum = target.takeIf { it != Albums.home } else prefs.saveFolder = target
    }

    fun moveToTrash(files: List<File>) {
        val app = getApplication<Application>()
        run("Moving to trash") { trashAll(app, files, it) }
    }

    fun zip(files: List<File>, dir: File, name: String) {
        val clean = name.trim().removeSuffix(".zip")
        if (!com.xaytag.app.core.isValidName(clean)) {
            message = "This name is not allowed"
            return
        }
        run("Creating ZIP", { FileOps.totalSize(files, it) }) { "Created ${Zip.pack(files, File(dir, "$clean.zip"), it).name}" }
    }

    fun unzip(file: File) {
        val app = getApplication<Application>()
        run("Unpacking") { p ->
            val out = Zip.unpack(file, file.parentFile!!, p)
            rescan(app, listOf(out))
            "Unpacked to ${out.name}"
        }
    }

    // ---- Tresor und versteckter Ordner

    /** Öffnet den Ablageort, der dort nach dem Entsperren nachfragt. */
    fun askStore(store: SecretStore, files: List<File>) {
        store.pending = files
        val next = if (store == Hidden) Screen.Hidden else Screen.Vault
        if (screen != next) open(next) else tab = Tab.FILES
    }

    fun moveToStore(store: SecretStore, files: List<File>) {
        val app = getApplication<Application>()
        run("Moving to ${store.label}", { FileOps.totalSize(files, it) }) { store.add(app, files, it) }
    }

    fun restoreFrom(store: SecretStore, list: List<VaultEntry>) {
        val app = getApplication<Application>()
        run("Restoring", { list.sumOf { e -> e.size } }) { store.restore(app, list, it) }
    }

    fun deleteFrom(store: SecretStore, list: List<VaultEntry>) = quick { store.delete(list) }

    // ---- Suche

    fun runSearch(text: String) {
        val dir = (screen as? Screen.Search)?.dir ?: return
        query = text
        searchJob?.cancel()
        if (text.isBlank()) {
            hits = emptyList()
            searching = false
            return
        }
        searching = true
        searchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(250)
            val found = withContext(Dispatchers.IO) {
                val list = ArrayList<Item>()
                val job = coroutineContext
                search(dir, text, prefs.showHidden) {
                    job.ensureActive()
                    list += it
                    list.size < 500
                }
                list
            }
            hits = found
            searching = false
        }
    }

    // ---- Papierkorb

    private fun loadTrash() {
        viewModelScope.launch {
            trash = withContext(Dispatchers.IO) {
                val app = getApplication<Application>()
                val own = volumes(app).flatMap { v ->
                    val t = Trash(v.root)
                    t.list().map { TrashRow(it.original.name, it.original.parent.orEmpty(), it.deletedAt, t to it, null) }
                }
                val system = TrashBin(app).systemItems().map { TrashRow(it.name, it.folder, it.expires - 30 * 86_400_000L, null, it) }
                (own + system).sortedByDescending { it.time }
            }
        }
    }

    fun restore(row: TrashRow) = quick {
        val app = getApplication<Application>()
        row.own?.let { (t, entry) -> rescan(app, listOf(t.restore(entry))) }
        row.system?.let { TrashBin(app).restore(it) }
        "Restored ${row.name}"
    }

    fun purge(rows: List<TrashRow>) {
        val app = getApplication<Application>()
        run("Deleting") { p ->
            rows.forEach { row ->
                p.check()
                row.own?.let { (t, entry) -> t.purge(entry) }
                row.system?.let { TrashBin(app).purge(it) }
            }
            "Deleted ${plural(rows.size, "item")}"
        }
    }
}
