package com.xaytag.app.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.alpha
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xaytag.app.R
import com.xaytag.app.core.Album
import com.xaytag.app.core.Cell
import com.xaytag.app.core.Media
import com.xaytag.app.core.MediaFilter
import com.xaytag.app.core.formatDuration
import com.xaytag.app.data.Hidden
import com.xaytag.app.data.Vault
import com.xaytag.app.data.mediaThumbnail
import com.xaytag.app.data.plural
import com.xaytag.app.data.shareIntent
import com.xaytag.app.viewer.PagerList
import com.xaytag.app.viewer.Source
import com.xaytag.app.viewer.ViewerActivity
import com.xaytag.app.viewer.miniPlayerSpace
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch

/** Umschalter zwischen Dateimanager und Galerie. */
@Composable
fun TabBar(model: MainViewModel) {
    val colors = MaterialTheme.colorScheme
    val look = NavigationBarItemDefaults.colors(
        selectedIconColor = colors.onPrimaryContainer, indicatorColor = colors.primaryContainer, selectedTextColor = colors.primary,
        unselectedIconColor = colors.onSurfaceVariant, unselectedTextColor = colors.onSurfaceVariant,
    )
    NavigationBar(containerColor = colors.surfaceContainerLow, tonalElevation = 0.dp) {
        NavigationBarItem(
            model.tab == Tab.FILES, { model.tab = Tab.FILES }, { Icon(painterResource(R.drawable.folder), null) }, label = { Text("Files") }, colors = look,
        )
        NavigationBarItem(
            model.tab == Tab.GALLERY, { model.tab = Tab.GALLERY }, { Icon(painterResource(R.drawable.photos), null) }, label = { Text("Gallery") }, colors = look,
        )
    }
}

private fun dayLabel(date: LocalDate): String {
    val today = LocalDate.now()
    return when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy"))
    }
}

@Composable
fun GalleryScreen(model: MainViewModel, gallery: GalleryModel) {
    val context = LocalContext.current
    val album = gallery.album
    val adding = gallery.adding
    val selected = gallery.selection
    var delete by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<File?>(null) }
    var remove by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(gallery.error) {
        gallery.error?.let {
            model.message = it
            gallery.error = null
        }
    }
    LaunchedEffect(model.settingsVersion) { gallery.refresh() }
    BackHandler(selected.isNotEmpty() || album != null || adding != null || gallery.showAlbums) {
        if (selected.isNotEmpty()) gallery.selection = emptySet()
        else if (adding != null) gallery.stopAdding()
        else if (album != null) gallery.openAlbum(null)
        else gallery.choose(MediaFilter.ALL)
    }
    fun open(media: Media, edit: Boolean = false) {
        val list = gallery.shown()
        PagerList.sources = list.map { Source(it.file.name, it.file, null, it.isVideo) }
        context.startActivity(
            Intent(context, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_PATH, media.file.path)
                .putExtra(ViewerActivity.EXTRA_GALLERY, true).putExtra(ViewerActivity.EXTRA_EDIT, edit),
        )
    }

    Scaffold(
        topBar = { GalleryHeader(model, gallery, { rename = album }, { remove = album }) },
        bottomBar = {
            val files = selected.toList()
            if (adding != null) Actions {
                Action(R.drawable.move, "Move here", enabled = files.isNotEmpty()) { gallery.put(files, adding, true); gallery.stopAdding() }
                Action(R.drawable.copy, "Copy here", enabled = files.isNotEmpty()) { gallery.put(files, adding, false); gallery.stopAdding() }
            } else if (files.isNotEmpty()) GalleryActions(model, gallery, files, { sort = true }, { open(it, true) }) { delete = true }
            else if (album == null) TabBar(model)
        },
    ) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            val cells = gallery.cells
            when {
                cells == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                gallery.showAlbums && album == null -> AlbumGrid(gallery.albumList, gallery.albumsState, { naming = true }) { gallery.openAlbum(it) }
                cells.isEmpty() && album != null -> Column(Modifier.align(Alignment.Center).padding(32.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    Text("This album is empty.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (gallery.isOwn(album)) Button({ gallery.addTo(album) }, shape = RoundedCornerShape(16.dp)) { Text("Choose photos") }
                }
                cells.isEmpty() -> Hint(if (gallery.filter == MediaFilter.FAVORITES) "Tap the heart on a photo to add it here." else "Nothing here yet.")
                else -> Photos(gallery, cells, if (album != null) gallery.albumState else gallery.photoState) { open(it) }
            }
        }
    }
    if (delete) {
        val files = selected.toList()
        ConfirmDialog(
            "Move to trash?", "${files.singleOrNull()?.name ?: plural(files.size, "item")}. You can restore it from the trash for 30 days.",
            "Move to trash", onDismiss = { delete = false },
        ) {
            gallery.selection = emptySet()
            model.moveToTrash(files)
        }
    }
    if (sort) {
        val files = selected.toList()
        AlbumSheet(files.size, { sort = false }) { dir, move -> sort = false; gallery.put(files, dir, move) }
    }
    if (naming) NameDialog("New album", "", "Create", onDismiss = { naming = false }) { gallery.create(it) }
    rename?.let { dir -> NameDialog("Rename album", dir.name, "Rename", onDismiss = { rename = null }) { gallery.rename(dir, it) } }
    remove?.let { dir ->
        val count = gallery.shown().size
        ConfirmDialog(
            "Delete album?", if (count == 0) dir.name else "${dir.name} and its ${plural(count, "item")} move to the trash. You can restore them for 30 days.",
            "Delete album", true, { remove = null },
        ) { gallery.delete(dir) }
    }
}

/** Beim Auswählen gleich hoch wie sonst, damit die Bilder nicht unter dem Finger wegspringen. */
@Composable
private fun GalleryHeader(model: MainViewModel, gallery: GalleryModel, onRename: () -> Unit, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val album = gallery.album
    val adding = gallery.adding
    val count = gallery.selection.size
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.background(colors.background).statusBarsPadding().padding(top = 10.dp, bottom = 10.dp)) {
        Row(Modifier.padding(start = 6.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                adding != null -> {
                    IconButton(gallery::stopAdding) { Icon(painterResource(R.drawable.close), "Cancel") }
                    Text(if (count > 0) "$count selected" else "Add to ${adding.name}", Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                count > 0 -> {
                    IconButton({ gallery.selection = emptySet() }) { Icon(painterResource(R.drawable.close), "Clear selection") }
                    Text("$count selected", Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleLarge)
                    TextButton({ gallery.selection = gallery.shown().mapTo(LinkedHashSet()) { it.file } }) { Text("Select all") }
                }
                album != null -> {
                    IconButton({ gallery.openAlbum(null) }) { Icon(painterResource(R.drawable.back), "Back") }
                    Text(album.name, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val own = remember(album) { gallery.isOwn(album) }
                    if (own) IconButton({ gallery.addTo(album) }) { Icon(painterResource(R.drawable.plus), "Add photos") }
                    if (own) IconButton(onRename) { Icon(painterResource(R.drawable.edit), "Rename album") }
                    Box {
                        IconButton({ menu = true }) { Icon(painterResource(R.drawable.more), "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Open folder") }, { menu = false; model.openFromGallery(Screen.Folder(album)) })
                            if (own) DropdownMenuItem({ Text("Delete album", color = colors.error) }, { menu = false; onRemove() })
                        }
                    }
                }
                else -> {
                    Text("Gallery", Modifier.weight(1f).padding(start = 14.dp), style = MaterialTheme.typography.headlineLarge)
                    IconButton({ model.openFromGallery(Screen.Settings) }) { Icon(painterResource(R.drawable.settings), "Settings") }
                }
            }
        }
        if (album == null) Row(
            Modifier.fillMaxWidth().alpha(if (count > 0 && adding == null) 0.4f else 1f).horizontalScroll(rememberScrollState()).padding(20.dp, 8.dp, 20.dp, 0.dp),
            Arrangement.spacedBy(8.dp),
        ) {
            val free = count == 0
            Choice("All", !gallery.showAlbums && gallery.filter == MediaFilter.ALL, free) { gallery.choose(MediaFilter.ALL) }
            if (adding == null) Choice("Albums", gallery.showAlbums, free, gallery::openAlbums)
            listOf(MediaFilter.FAVORITES to "Favorites", MediaFilter.VIDEOS to "Videos", MediaFilter.SCREENSHOTS to "Screenshots")
                .forEach { (f, label) -> Choice(label, !gallery.showAlbums && gallery.filter == f, free) { gallery.choose(f) } }
        }
    }
}

@Composable
private fun GalleryActions(model: MainViewModel, gallery: GalleryModel, files: List<File>, onAlbum: () -> Unit, onEdit: (Media) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    var more by remember { mutableStateOf(false) }
    val media = remember(files, gallery.cells) { val set = files.toSet(); gallery.shown().filter { it.file in set } }
    val liked = media.isNotEmpty() && media.all { it.favorite }
    fun take(cut: Boolean) {
        more = false
        gallery.selection = emptySet()
        model.clip = Clip(files, cut)
        model.goHome()
        model.tab = Tab.FILES
        model.message = "Open the target folder and tap \"Paste here\""
    }
    Actions {
        Action(R.drawable.share, "Share") {
            if (files.size > 200) toast(context, "Android can't share that many files at once")
            else context.startActivity(shareIntent(context, files))
        }
        val one = media.singleOrNull()?.takeIf { !it.isVideo }
        if (one != null) Action(R.drawable.edit, "Edit") { gallery.selection = emptySet(); onEdit(one) }
        Action(if (liked) R.drawable.heart_full else R.drawable.heart, "Favorite", liked) { gallery.favorite(files, !liked) }
        Action(R.drawable.album, "Album", onClick = onAlbum)
        Action(R.drawable.trash, "Delete", onClick = onDelete)
        Box(Modifier.weight(1f)) {
            Row { Action(R.drawable.more, "More") { more = true } }
            DropdownMenu(more, { more = false }) {
                for (store in listOf(Hidden, Vault)) DropdownMenuItem({ Text("Move to ${store.label}") }, {
                    more = false
                    gallery.selection = emptySet()
                    store.pending = files
                    model.openFromGallery(if (store == Hidden) Screen.Hidden else Screen.Vault)
                })
                DropdownMenuItem({ Text("Copy to…") }, { take(false) })
                DropdownMenuItem({ Text("Move to…") }, { take(true) })
            }
        }
    }
}

@Composable
private fun Photos(gallery: GalleryModel, cells: List<Cell>, state: LazyGridState, onOpen: (Media) -> Unit) {
    var pinch by remember { mutableFloatStateOf(1f) }
    val selected = gallery.selection
    val files = remember(cells) { cells.mapNotNull { (it as? Cell.Photo)?.media?.file } }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Fixed(gallery.columns),
            Modifier.fillMaxSize().dragSelect(
                state, files, selected, { at -> state.indexAt(at)?.let { (cells.getOrNull(it) as? Cell.Photo)?.media?.file } },
            ) { gallery.selection = it }.pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pinch = 1f
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.count { it.pressed } > 1) {
                            pinch *= event.calculateZoom()
                            if (pinch > 1.35f) { gallery.zoom(-1); pinch = 1f }
                            if (pinch < 0.74f) { gallery.zoom(1); pinch = 1f }
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
            state,
            contentPadding = PaddingValues(bottom = miniPlayerSpace),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items(
                cells,
                key = { if (it is Cell.Day) "d${it.date}" else (it as Cell.Photo).media.id },
                span = { if (it is Cell.Day) GridItemSpan(maxLineSpan) else GridItemSpan(1) },
                contentType = { it is Cell.Day },
            ) { cell ->
                when (cell) {
                    is Cell.Day -> Text(
                        dayLabel(cell.date), Modifier.padding(start = 12.dp, top = 16.dp, bottom = 8.dp), style = MaterialTheme.typography.titleSmall,
                    )
                    is Cell.Photo -> Photo(
                        cell.media, cell.media.file in selected,
                        { if (gallery.selection.isEmpty() && gallery.adding == null) onOpen(cell.media) else gallery.toggle(cell.media.file) },
                        { gallery.toggle(cell.media.file) },
                    )
                }
            }
        }
        if (cells.size > 120) FastScroll(cells, state)
    }
}

@Composable
private fun Photo(media: Media, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val thumb by mediaThumbnail(media)
    Box(
        Modifier.aspectRatio(1f).background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = media.file.name }
            .selectable(onClick, onLongClick),
    ) {
        thumb?.let { Image(it, null, Modifier.fillMaxSize().padding(if (selected) 10.dp else 0.dp), contentScale = ContentScale.Crop) }
        if (media.isVideo) Row(
            Modifier.align(Alignment.BottomEnd).padding(4.dp).background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(end = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.play), null, Modifier.size(16.dp), tint = Color.White)
            Text(formatDuration(media.duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
        if (media.favorite) Icon(painterResource(R.drawable.heart_full), "Favorite", Modifier.align(Alignment.BottomStart).padding(5.dp).size(16.dp), tint = Color.White)
        if (selected) Mark(Modifier.align(Alignment.TopEnd).padding(4.dp))
    }
}

@Composable
private fun AlbumGrid(albums: List<Album>, state: LazyGridState, onNew: () -> Unit, onOpen: (File) -> Unit) {
    val colors = MaterialTheme.colorScheme
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), state, contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp + miniPlayerSpace),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "new") {
            Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = onNew)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).background(colors.surfaceContainerLow, RoundedCornerShape(18.dp)), Alignment.Center) {
                    Icon(painterResource(R.drawable.plus), null, Modifier.size(34.dp), tint = colors.primary)
                }
                Text("New album", Modifier.padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleMedium, color = colors.primary)
                Text("", style = MaterialTheme.typography.bodySmall)
            }
        }
        items(albums, key = { it.dir.path }) { album ->
            Column(Modifier.clip(RoundedCornerShape(18.dp)).clickable { onOpen(album.dir) }) {
                Cover(album, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)))
                Text(album.dir.name, Modifier.padding(start = 4.dp, top = 8.dp), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(plural(album.items.size, "item"), Modifier.padding(start = 4.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

/** Griff am rechten Rand, um schnell zu einem Datum zu springen. */
@Composable
private fun FastScroll(cells: List<Cell>, state: LazyGridState) {
    val scope = rememberCoroutineScope()
    val list by rememberUpdatedState(cells)
    var drag by remember { mutableStateOf<Float?>(null) }
    val position by remember { derivedStateOf { state.firstVisibleItemIndex.toFloat() / (list.size - state.layoutInfo.visibleItemsInfo.size).coerceAtLeast(1) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val track = with(LocalDensity.current) { (maxHeight - 56.dp).toPx() }
        val at = ((drag ?: position).coerceIn(0f, 1f) * track).toInt()
        if (drag != null) {
            val index = ((drag ?: 0f) * list.lastIndex).toInt().coerceIn(list.indices)
            val label = remember(index, list) {
                (list.subList(0, index + 1).lastOrNull { it is Cell.Day } as? Cell.Day)?.date?.format(DateTimeFormatter.ofPattern("MMM yyyy")).orEmpty()
            }
            Surface(
                Modifier.align(Alignment.TopEnd).offset { IntOffset(-160, at) }.padding(top = 10.dp),
                shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary,
            ) { Text(label, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onPrimary) }
        }
        Box(
            Modifier.align(Alignment.TopEnd).offset { IntOffset(0, at) }.size(32.dp, 56.dp)
                .pointerInput(track) {
                    detectVerticalDragGestures(
                        onDragStart = { drag = position }, onDragEnd = { drag = null }, onDragCancel = { drag = null },
                    ) { change, amount ->
                        change.consume()
                        val next = ((drag ?: position) + amount / track).coerceIn(0f, 1f)
                        drag = next
                        scope.launch { state.scrollToItem((next * list.lastIndex).toInt().coerceIn(list.indices)) }
                    }
                },
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier.padding(end = 4.dp).width(6.dp).fillMaxHeight().padding(vertical = 6.dp)
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f), RoundedCornerShape(50)),
            )
        }
    }
}
