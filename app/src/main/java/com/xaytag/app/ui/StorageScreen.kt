package com.xaytag.app.ui

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab as TabItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xaytag.app.core.Analysis
import com.xaytag.app.core.CancelledException
import com.xaytag.app.core.DuplicateGroup
import com.xaytag.app.core.Item
import com.xaytag.app.core.Kind
import com.xaytag.app.core.Progress
import com.xaytag.app.core.analyze
import com.xaytag.app.core.findDuplicates
import com.xaytag.app.core.formatSize
import com.xaytag.app.core.safeToDelete
import com.xaytag.app.data.Operations
import com.xaytag.app.data.plural
import com.xaytag.app.viewer.miniPlayerSpace
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StorageModel(app: Application) : AndroidViewModel(app) {
    var root by mutableStateOf<File?>(null)
        private set
    var analysis by mutableStateOf<Analysis?>(null)
        private set
    var duplicates by mutableStateOf<List<DuplicateGroup>?>(null)
        private set
    var scanning by mutableStateOf(false)
        private set
    var comparing by mutableStateOf(false)
        private set
    var status by mutableStateOf("")
        private set
    var done by mutableFloatStateOf(0f)
        private set
    var chosen by mutableStateOf<Set<File>>(emptySet())
    var error by mutableStateOf<String?>(null)
    private var progress: Progress? = null

    init {
        // Nach dem Löschen verschwinden die Dateien auch hier.
        viewModelScope.launch { Operations.finished.collect { drop() } }
    }

    override fun onCleared() = cancel()

    fun cancel() {
        progress?.cancelled = true
    }

    fun scan(dir: File) {
        if (scanning || comparing) return
        root = dir
        analysis = null
        duplicates = null
        chosen = emptySet()
        scanning = true
        val p = reporter { 0 }
        viewModelScope.launch {
            analysis = work { analyze(dir, p) }
            scanning = false
        }
    }

    fun compare() {
        val files = analysis?.files ?: return
        if (scanning || comparing) return
        comparing = true
        chosen = emptySet()
        val sizes = files.groupBy { it.size }.filter { it.key >= 10_000 && it.value.size > 1 }
        val p = reporter { sizes.entries.sumOf { it.key * it.value.size } }
        viewModelScope.launch {
            duplicates = work { findDuplicates(files, p) }
            comparing = false
        }
    }

    private suspend fun <T> work(block: () -> T): T? = withContext(Dispatchers.IO) {
        runCatching(block).onFailure { if (it !is CancelledException) error = it.message ?: "Could not read the storage" }.getOrNull()
    }

    private fun reporter(total: () -> Long): Progress {
        val all = total()
        done = 0f
        status = ""
        return object : Progress() {
            var read = 0L
            var last = 0L
            override fun item(name: String) = show(name)
            override fun bytes(count: Long) {
                read += count
                if (all > 0) show(null)
            }
            fun show(name: String?) {
                val now = System.nanoTime()
                if (now - last < 120_000_000) return
                last = now
                if (name != null) status = name
                if (all > 0) done = (read.toFloat() / all).coerceIn(0f, 1f)
            }
        }.also { progress = it }
    }

    private suspend fun drop() {
        val a = analysis ?: return
        val (left, groups) = withContext(Dispatchers.IO) {
            val here = a.files.filter { it.file.exists() }
            val names = here.mapTo(HashSet()) { it.file }
            val usage = here.groupBy { it.kind }.map { (k, l) -> com.xaytag.app.core.Usage(k, l.sumOf { it.size }, l.size) }.sortedByDescending { it.size }
            Analysis(usage, here.sortedByDescending { it.size }.take(200), here, a.trash + (a.total - usage.sumOf { it.size }), a.vault) to
                duplicates?.map { g -> g.copy(files = g.files.filter { it.file in names }) }?.filter { it.files.size > 1 }
        }
        analysis = left
        duplicates = groups
        chosen = chosen.filterTo(HashSet()) { it.exists() }
    }

    /** Aus jeder Gruppe bleibt immer mindestens eine Datei übrig. */
    fun toggleDuplicate(group: DuplicateGroup, file: File) {
        if (file in chosen) chosen = chosen - file
        else if (group.files.count { it.file !in chosen } > 1) chosen = chosen + file
        else error = "One copy always stays"
    }

    fun suggest() {
        chosen = duplicates.orEmpty().flatMapTo(HashSet()) { g -> g.files.drop(1).map { it.file } }
    }
}

private val LABELS = mapOf(
    Kind.IMAGE to "Images", Kind.VIDEO to "Videos", Kind.AUDIO to "Audio", Kind.PDF to "PDF", Kind.MARKDOWN to "Markdown",
    Kind.TEXT to "Text", Kind.ZIP to "ZIP", Kind.APK to "APKs", Kind.OTHER to "Other files",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageScreen(model: MainViewModel, storage: StorageModel = viewModel()) {
    val volume = model.volumes.firstOrNull() ?: return
    var tab by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(volume.root) { if (storage.analysis == null) storage.scan(volume.root) }
    LaunchedEffect(storage.error) {
        storage.error?.let {
            model.message = it
            storage.error = null
        }
    }
    val chosen = storage.chosen
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Storage") },
                    navigationIcon = { IconButton({ model.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                    actions = {
                        val at = model.volumes.indexOfFirst { it.root == storage.root }
                        if (model.volumes.size > 1) TextButton({ storage.scan(model.volumes[(at + 1) % model.volumes.size].root) }) {
                            Text(model.volumes.getOrNull(at)?.name ?: volume.name, maxLines = 1)
                        }
                        TextButton({ storage.scan(storage.root ?: volume.root) }, enabled = !storage.scanning && !storage.comparing) { Text("Rescan") }
                    },
                )
                PrimaryTabRow(tab) {
                    listOf("Overview", "Large files", "Duplicates").forEachIndexed { i, label ->
                        TabItem(tab == i, { tab = i; storage.chosen = emptySet() }, text = { Text(label) })
                    }
                }
            }
        },
        bottomBar = {
            if (chosen.isNotEmpty()) BottomAppBar {
                val size = remember(chosen, storage.analysis) { storage.analysis?.files.orEmpty().filter { it.file in chosen }.sumOf { it.size } }
                Text("${plural(chosen.size, "file")}, ${formatSize(size)}", Modifier.weight(1f).padding(start = 16.dp))
                TextButton({ storage.chosen = emptySet() }) { Text("Clear") }
                Button({ confirm = true }, Modifier.padding(end = 12.dp)) { Text("Move to trash") }
            }
        },
    ) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            val a = storage.analysis
            when {
                storage.scanning -> Working("Reading your files…", storage.status, null, storage::cancel)
                a == null -> Hint("Tap Rescan to read the storage.")
                tab == 0 -> Overview(storage.root ?: volume.root, a)
                tab == 1 -> LargeFiles(model, storage, a)
                else -> Duplicates(model, storage)
            }
        }
    }
    if (confirm) ConfirmDialog(
        "Move to trash?", "${plural(chosen.size, "file")}. The space only becomes free once the trash is emptied.", "Move to trash",
        onDismiss = { confirm = false },
    ) {
        val files = if (tab == 2) safeToDelete(storage.duplicates.orEmpty(), chosen) else chosen.toList()
        if (files.size < chosen.size) model.message = "Some files changed since the search and were left alone"
        storage.chosen = emptySet()
        if (files.isNotEmpty()) model.moveToTrash(files)
    }
}

@Composable
private fun Working(title: String, item: String, part: Float?, onCancel: () -> Unit) = Column(
    Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally,
) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(item, Modifier.padding(vertical = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (part == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ part }, Modifier.fillMaxWidth())
    TextButton(onCancel, Modifier.padding(top = 10.dp)) { Text("Cancel") }
}

@Composable
private fun Overview(root: File, a: Analysis) {
    val total = remember(a) { root.totalSpace }
    val used = remember(a) { total - root.usableSpace }
    val rows = a.usage.map { Triple(LABELS[it.kind] ?: "Other files", it.size, plural(it.count, "file")) } +
        listOf(
            Triple("Trash", a.trash, "Empty it to free the space"), Triple("Vault", a.vault, "Encrypted files"),
            Triple("Apps and system", (used - a.total - a.trash - a.vault).coerceAtLeast(0), "Can't be read by other apps"),
        )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = miniPlayerSpace)) {
        item { Text("${formatSize(used)} of ${formatSize(total)} used", Modifier.padding(16.dp), style = MaterialTheme.typography.titleLarge) }
        items(rows.filter { it.second > 0 }) { (label, size, note) ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row {
                    Text(label, Modifier.weight(1f))
                    Text(formatSize(size))
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))) {
                    Box(
                        Modifier.fillMaxWidth((size.toFloat() / used.coerceAtLeast(1)).coerceIn(0.01f, 1f)).height(8.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)),
                    )
                }
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun FileRow(model: MainViewModel, item: Item, checked: Boolean, note: String, onToggle: () -> Unit) {
    val context = LocalContext.current
    ListItem(
        headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(note, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        leadingContent = { FileIcon(item, Modifier.size(44.dp)) },
        trailingContent = { Checkbox(checked, { onToggle() }, Modifier.semantics { contentDescription = "Select ${item.name}" }) },
        modifier = Modifier.clickable { openFile(context, item, model) },
    )
}

private fun place(item: Item, root: File?) = item.file.parent.orEmpty().removePrefix(root?.path.orEmpty()).ifEmpty { "/" }

@Composable
private fun LargeFiles(model: MainViewModel, storage: StorageModel, a: Analysis) = LazyColumn(Modifier.fillMaxSize()) {
    items(a.largest, key = { it.file.path }) { item ->
        FileRow(model, item, item.file in storage.chosen, "${formatSize(item.size)} · ${place(item, storage.root)}") {
            storage.chosen = if (item.file in storage.chosen) storage.chosen - item.file else storage.chosen + item.file
        }
    }
}

@Composable
private fun Duplicates(model: MainViewModel, storage: StorageModel) {
    val groups = storage.duplicates
    when {
        storage.comparing -> Working("Comparing files…", storage.status, storage.done, storage::cancel)
        groups == null -> Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Text("Finds files with exactly the same content, even if their names differ. This can take a few minutes.")
            Button(storage::compare, Modifier.padding(top = 20.dp)) { Text("Find duplicates") }
        }
        groups.isEmpty() -> Hint("No duplicates found.")
        else -> LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.padding(16.dp)) {
                    Text("${formatSize(groups.sumOf { it.wasted })} in extra copies", style = MaterialTheme.typography.titleLarge)
                    Text("One copy of each file always stays.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(storage::suggest) { Text("Select all extra copies") }
                }
            }
            groups.forEachIndexed { i, group ->
                item(key = "h$i${group.files.first().file.path}") {
                    HorizontalDivider()
                    Header("${group.files.size} × ${formatSize(group.size)}")
                }
                items(group.files, key = { it.file.path }) { item ->
                    FileRow(model, item, item.file in storage.chosen, "${place(item, storage.root)}\n${formatDate(item.modified)}") {
                        storage.toggleDuplicate(group, item.file)
                    }
                }
            }
        }
    }
}
