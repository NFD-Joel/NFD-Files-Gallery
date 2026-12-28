package com.xaytag.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xaytag.app.R
import com.xaytag.app.core.Conflict
import com.xaytag.app.core.FileOps
import com.xaytag.app.core.Item
import com.xaytag.app.core.Kind
import com.xaytag.app.core.SortBy
import com.xaytag.app.core.formatSize
import com.xaytag.app.core.toItem
import com.xaytag.app.data.Hidden
import com.xaytag.app.data.Vault
import com.xaytag.app.data.canAskNotifications
import com.xaytag.app.data.plural
import com.xaytag.app.data.shareIntent
import com.xaytag.app.viewer.miniPlayerSpace
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Ask { NEW_FOLDER, NEW_FILE, RENAME, ZIP, DELETE, CONFLICT, DETAILS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderScreen(model: MainViewModel, dir: File) {
    val context = LocalContext.current
    val selected = model.selection
    var ask by remember { mutableStateOf<Ask?>(null) }
    val items = model.items
    val grid = remember(model.settingsVersion) { model.prefs.grid }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    fun paste(conflict: Conflict) {
        if (canAskNotifications && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (model.incoming.isNotEmpty()) model.saveIncoming(dir, conflict) else model.paste(dir, conflict)
    }

    Scaffold(
        topBar = {
            Column {
                if (selected.isEmpty()) FolderBar(model, dir, grid) { ask = it }
                else TopAppBar(
                    title = { Text("${selected.size} selected") },
                    navigationIcon = { IconButton({ model.selection = emptySet() }) { Icon(painterResource(R.drawable.close), "Clear selection") } },
                    actions = {
                        TextButton({ model.selection = items.orEmpty().mapTo(LinkedHashSet()) { it.file } }) { Text("Select all") }
                    },
                )
                PathBar(model, dir)
            }
        },
        bottomBar = {
            val clip = model.clip
            when {
                selected.isNotEmpty() -> SelectionBar(model, dir, selected.toList()) { ask = it }
                model.incoming.isNotEmpty() -> SaveBar(model, { ask = Ask.NEW_FOLDER }) { if (model.incomingConflicts(dir)) ask = Ask.CONFLICT else paste(Conflict.KEEP_BOTH) }
                clip != null -> BottomAppBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Text(
                        "${plural(clip.files.size, "item")} to ${if (clip.cut) "move" else "copy"}",
                        Modifier.weight(1f).padding(start = 16.dp),
                    )
                    TextButton({ model.clip = null }) { Text("Cancel") }
                    Button({ if (model.conflicts(dir)) ask = Ask.CONFLICT else paste(Conflict.KEEP_BOTH) }, Modifier.padding(end = 12.dp)) {
                        Text("Paste here")
                    }
                }
            }
        },
    ) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            when {
                items == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                model.blocked -> Hint("Android doesn't let other apps read this folder.")
                items.isEmpty() -> Hint("This folder is empty.")
                else -> {
                    val files = remember(items) { items.map { it.file } }
                    val click: (Item) -> Unit = {
                        when {
                            selected.isNotEmpty() -> model.toggle(it.file)
                            it.isFolder -> model.open(Screen.Folder(it.file))
                            it.kind == Kind.ZIP -> {
                                model.selection = setOf(it.file)
                            }
                            else -> openFile(context, it, model)
                        }
                    }
                    if (grid) LazyVerticalGrid(
                        GridCells.Adaptive(104.dp),
                        Modifier.fillMaxSize().dragSelect(
                            model.gridState(dir), files, selected, { at -> model.gridState(dir).indexAt(at)?.let(files::getOrNull) },
                        ) { model.selection = it },
                        model.gridState(dir), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 12.dp + miniPlayerSpace),
                    ) { items(items, key = { it.name }) { Tile(it, it.file in selected, { click(it) }, { model.toggle(it.file) }) } }
                    else LazyColumn(
                        Modifier.fillMaxSize().dragSelect(
                            model.listState(dir), files, selected, { at -> model.listState(dir).indexAt(at)?.let(files::getOrNull) },
                        ) { model.selection = it },
                        model.listState(dir), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp + miniPlayerSpace), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(items, key = { it.name }) { RowItem(it, it.file in selected, null, { click(it) }, { model.toggle(it.file) }, true) }
                    }
                }
            }
        }
    }

    val files = selected.toList()
    when (ask) {
        Ask.NEW_FOLDER -> NameDialog("New folder", "", "Create", onDismiss = { ask = null }) { model.createFolder(dir, it) }
        Ask.NEW_FILE -> NameDialog("New text file", "Note.txt", "Create", true, { ask = null }) { model.createText(dir, it) }
        Ask.RENAME -> files.singleOrNull()?.let { f -> NameDialog("Rename", f.name, "Rename", f.isFile, { ask = null }) { model.rename(f, it) } }
        Ask.ZIP -> NameDialog("Create ZIP", (files.singleOrNull()?.nameWithoutExtension ?: dir.name) + ".zip", "Create", true, { ask = null }) {
            model.zip(files, dir, it)
        }
        Ask.DELETE -> ConfirmDialog(
            "Move to trash?", "${files.singleOrNull()?.name ?: plural(files.size, "item")}. You can restore it from the trash.",
            "Move to trash", onDismiss = { ask = null },
        ) { model.moveToTrash(files) }
        Ask.CONFLICT -> AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("Some names already exist here") },
            text = {
                Column {
                    Text("What should happen with them?", Modifier.padding(bottom = 8.dp))
                    listOf(Conflict.KEEP_BOTH to "Keep both", Conflict.SKIP to "Skip them", Conflict.REPLACE to "Replace (can't be undone)").forEach { (c, label) ->
                        TextButton({ ask = null; paste(c) }, Modifier.fillMaxWidth()) {
                            Text(label, Modifier.fillMaxWidth(), color = if (c == Conflict.REPLACE) MaterialTheme.colorScheme.error else Color.Unspecified)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ ask = null }) { Text("Cancel") } },
        )
        Ask.DETAILS -> Details(files) { ask = null }
        null -> {}
    }
}

/** Was aus einer anderen App kam. [onSave] fehlt, solange kein Ordner offen ist. */
@Composable
fun SaveBar(model: MainViewModel, onFolder: (() -> Unit)? = null, onSave: (() -> Unit)? = null) = Column(
    Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).then(if (onSave != null) Modifier.navigationBarsPadding() else Modifier).padding(18.dp, 12.dp, 12.dp, 8.dp),
) {
    val list = model.incoming
    val size = list.sumOf { it.size }
    Text(list.singleOrNull()?.name ?: plural(list.size, "file"), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(
        (if (size > 0) formatSize(size) + ", " else "") + if (onSave != null) "open another folder or save it here" else "open a folder to save it",
        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
    )
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.End, Alignment.CenterVertically) {
        TextButton({ model.incoming = emptyList() }) { Text("Cancel") }
        if (onFolder != null) TextButton(onFolder) { Text("New folder") }
        if (onSave != null) Button(onSave, Modifier.padding(start = 6.dp)) { Text("Save here") }
    }
}

@Composable
private fun Details(files: List<File>, onDismiss: () -> Unit) {
    val size by produceState<Long?>(null, files) {
        value = withContext(Dispatchers.IO) { runCatching { FileOps.totalSize(files) }.getOrDefault(0) }
    }
    val sizeText = size?.let { "${formatSize(it)} ($it bytes)" } ?: "Counting…"
    val one = files.singleOrNull()
    val rows = if (one != null) {
        listOf("Name" to one.name, "Folder" to one.parent.orEmpty(), "Size" to sizeText, "Modified" to formatDate(one.lastModified()))
    } else listOf("Selected" to plural(files.size, "item"), "Size" to sizeText)
    InfoDialog("Details", rows, onDismiss)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FolderBar(model: MainViewModel, dir: File, grid: Boolean, onAsk: (Ask) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val sort = remember(model.settingsVersion) { model.prefs.sortBy to model.prefs.descending }
    val hidden = remember(model.settingsVersion) { model.prefs.showHidden }
    val rootName = model.volumes.firstOrNull { it.root == dir }?.name
    TopAppBar(
        title = { Text(rootName ?: dir.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton({ model.back() }) { Icon(painterResource(R.drawable.back), "Back") } },
        actions = {
            IconButton({ model.open(Screen.Search(dir)) }) { Icon(painterResource(R.drawable.search), "Search") }
            IconButton({ model.prefs.grid = !grid; model.changed() }) {
                if (grid) Icon(painterResource(R.drawable.list), "Show as list") else Icon(painterResource(R.drawable.grid), "Show as grid")
            }
            Box {
                IconButton({ menu = true }) { Icon(painterResource(R.drawable.more), "More") }
                DropdownMenu(menu, { menu = false }) {
                    fun pick(action: () -> Unit) = { menu = false; action() }
                    DropdownMenuItem({ Text("New folder") }, pick { onAsk(Ask.NEW_FOLDER) })
                    DropdownMenuItem({ Text("New text file") }, pick { onAsk(Ask.NEW_FILE) })
                    DropdownMenuItem(
                        { Text(if (dir in model.favorites) "Remove from favorites" else "Add to favorites") }, pick { model.toggleFavorite(dir) },
                    )
                    HorizontalDivider()
                    listOf(SortBy.NAME to "Name", SortBy.DATE to "Date", SortBy.SIZE to "Size", SortBy.TYPE to "Type").forEach { (by, label) ->
                        val mark = if (sort.first == by) if (sort.second) "  ↓" else "  ↑" else ""
                        DropdownMenuItem({ Text("Sort by ${label.lowercase()}$mark") }, pick { model.setSort(by) })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(
                        { Text(if (hidden) "Hide hidden files" else "Show hidden files") }, pick { model.prefs.showHidden = !hidden; model.changed() },
                    )
                }
            }
        },
    )
}

@Composable
private fun PathBar(model: MainViewModel, dir: File) {
    val root = model.volumes.map { it.root }.firstOrNull { dir == it || dir.path.startsWith(it.path + "/") }
    val parts = generateSequence(dir) { if (it == root) null else it.parentFile }.toList().reversed()
    val scroll = rememberScrollState()
    LaunchedEffect(dir, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).horizontalScroll(scroll).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(model::goHome) { Text("Home") }
        parts.forEach { part ->
            Text("›", color = MaterialTheme.colorScheme.outline)
            TextButton({ if (part != dir) model.jumpTo(part) }) {
                Text(model.volumes.firstOrNull { it.root == part }?.name ?: part.name, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SelectionBar(model: MainViewModel, dir: File, files: List<File>, onAsk: (Ask) -> Unit) {
    val context = LocalContext.current
    var more by remember { mutableStateOf(false) }
    fun take(cut: Boolean) {
        model.clip = Clip(files, cut)
        model.selection = emptySet()
    }
    val one = files.singleOrNull()
    Actions {
        Action(R.drawable.copy, "Copy") { take(false) }
        Action(R.drawable.move, "Move") { take(true) }
        if (one != null) Action(R.drawable.edit, "Rename") { onAsk(Ask.RENAME) }
        if (files.all { it.isFile }) Action(R.drawable.share, "Share") {
            if (files.size > 200) toast(context, "Android can't share that many files at once")
            else context.startActivity(shareIntent(context, files))
        }
        Action(R.drawable.trash, "Delete") { onAsk(Ask.DELETE) }
        Box(Modifier.weight(1f)) {
            Row { Action(R.drawable.more, "More") { more = true } }
            DropdownMenu(more, { more = false }) {
                fun pick(action: () -> Unit) = { more = false; action() }
                if (one != null && one.isFile) {
                    if (one.toItem().kind == Kind.ZIP) DropdownMenuItem({ Text("Unpack here") }, pick { model.unzip(one) })
                    DropdownMenuItem({ Text("Open with another app") }, pick { openElsewhere(context, one) })
                    DropdownMenuItem({ Text("Open as text") }, pick {
                        context.startActivity(
                            android.content.Intent(context, com.xaytag.app.viewer.ViewerActivity::class.java)
                                .putExtra(com.xaytag.app.viewer.ViewerActivity.EXTRA_PATH, one.path)
                                .putExtra(com.xaytag.app.viewer.ViewerActivity.EXTRA_AS_TEXT, true),
                        )
                    })
                }
                for (store in listOf(Hidden, Vault)) DropdownMenuItem({ Text("Move to ${store.label}") }, pick { model.askStore(store, files) })
                DropdownMenuItem({ Text("Create ZIP") }, pick { onAsk(Ask.ZIP) })
                DropdownMenuItem({ Text("Details") }, pick { onAsk(Ask.DETAILS) })
            }
        }
    }
}

/** Zarte Markierung, auf der die normale Schrift in jedem Farbschema lesbar bleibt. */
@Composable
fun markColor() = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f).compositeOver(MaterialTheme.colorScheme.surfaceContainerLow)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RowItem(item: Item, selected: Boolean, place: String?, onClick: () -> Unit, onLongClick: () -> Unit, dragged: Boolean = false) {
    Line(
        item.name, place ?: if (item.isFolder) formatDate(item.modified) else "${formatSize(item.size)} · ${formatDate(item.modified)}",
        Modifier.card(selected).then(if (dragged) Modifier.selectable(onClick, onLongClick) else Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)),
        if (selected) ({ Mark() }) else null,
    ) { FileIcon(item, Modifier.size(44.dp)) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Tile(item: Item, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    Column(
        Modifier.padding(3.dp)
            .background(if (selected) markColor() else Color.Transparent, RoundedCornerShape(18.dp))
            .selectable(onClick, onLongClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            FileIcon(item, Modifier.fillMaxWidth().aspectRatio(1f), large = true)
            if (selected) Mark(Modifier.align(Alignment.TopEnd).padding(5.dp))
        }
        Text(
            item.name, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun Hint(text: String) = Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(model: MainViewModel, dir: File) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Scaffold(topBar = {
        TopAppBar(
            title = {
                TextField(
                    model.query, model::runSearch, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                    placeholder = { Text("Search in ${model.volumes.firstOrNull { it.root == dir }?.name ?: dir.name}") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
            },
            navigationIcon = { IconButton({ model.back() }) { Icon(painterResource(R.drawable.back), "Back") } },
        )
    }) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            when {
                model.searching -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                model.hits.isEmpty() -> Hint(if (model.query.isBlank()) "Type part of a file name." else "Nothing found.")
                else -> LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(model.hits, key = { it.file.path }) { item ->
                        RowItem(item, false, item.file.parent.orEmpty().removePrefix(dir.path).ifEmpty { "/" }, {
                            if (item.isFolder) model.open(Screen.Folder(item.file)) else openFile(context, item, model)
                        }, { item.file.parentFile?.let { model.open(Screen.Folder(it)) } })
                    }
                    item { Hint("Hold a result to open its folder.") }
                }
            }
        }
    }
}
