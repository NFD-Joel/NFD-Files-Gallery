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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.CircularProgressIndicator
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
fun TabBar(model: MainViewModel) = NavigationBar {
    NavigationBarItem(
        model.tab == Tab.FILES, { model.tab = Tab.FILES }, { Icon(painterResource(R.drawable.folder), null) }, label = { Text("Files") },
    )
    NavigationBarItem(
        model.tab == Tab.GALLERY, { model.tab = Tab.GALLERY }, { Icon(painterResource(R.drawable.photos), null) }, label = { Text("Gallery") },
    )
}

private fun dayLabel(date: LocalDate): String {
    val today = LocalDate.now()
    return when {
        date == today -> "Today"
        date == today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy"))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryScreen(model: MainViewModel, gallery: GalleryModel) {
    val context = LocalContext.current
    val album = gallery.album
    val selected = gallery.selection
    var delete by remember { mutableStateOf(false) }
    LaunchedEffect(gallery.error) {
        gallery.error?.let {
            model.message = it
            gallery.error = null
        }
    }
    LaunchedEffect(model.settingsVersion) { gallery.refresh() }
    BackHandler(selected.isNotEmpty() || album != null) {
        if (selected.isNotEmpty()) gallery.selection = emptySet() else gallery.openAlbum(null)
    }
    fun open(media: Media) {
        val list = gallery.shown()
        PagerList.sources = list.map { Source(it.file.name, it.file, null, it.isVideo) }
        context.startActivity(
            Intent(context, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_PATH, media.file.path)
                .putExtra(ViewerActivity.EXTRA_GALLERY, true),
        )
    }

    Scaffold(
        topBar = {
            Column {
                when {
                    selected.isNotEmpty() -> TopAppBar(
                        title = { Text("${selected.size} selected") },
                        navigationIcon = { IconButton({ gallery.selection = emptySet() }) { Icon(Icons.Default.Close, "Clear selection") } },
                        actions = { TextButton({ gallery.selection = gallery.shown().mapTo(LinkedHashSet()) { it.file } }) { Text("All") } },
                    )
                    album != null -> TopAppBar(
                        title = { Text(album.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        navigationIcon = { IconButton({ gallery.openAlbum(null) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                        actions = { TextButton({ model.openFromGallery(Screen.Folder(album)) }) { Text("Open folder") } },
                    )
                    else -> TopAppBar(
                        title = { Text("NFD Gallery") },
                        actions = {
                            TextButton({ gallery.showAlbums = !gallery.showAlbums }) { Text(if (gallery.showAlbums) "Photos" else "Albums") }
                            IconButton({ model.openFromGallery(Screen.Settings) }) { Icon(Icons.Default.Settings, "Settings") }
                        },
                    )
                }
                // Bleibt auch beim Auswählen stehen, sonst springen die Bilder unter dem Finger weg.
                if (album == null && !gallery.showAlbums) Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        MediaFilter.ALL to "All", MediaFilter.FAVORITES to "Favorites",
                        MediaFilter.VIDEOS to "Videos", MediaFilter.SCREENSHOTS to "Screenshots",
                    ).forEach { (f, label) -> FilterChip(gallery.filter == f, { gallery.choose(f) }, { Text(label) }) }
                }
            }
        },
        bottomBar = {
            if (selected.isNotEmpty()) GalleryActions(model, gallery, selected.toList()) { delete = true }
            else if (album == null) TabBar(model)
        },
    ) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            val cells = gallery.cells
            when {
                cells == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                gallery.showAlbums && album == null ->
                    if (gallery.albumList.isEmpty()) Hint("No photos or videos yet.") else Albums(gallery.albumList, gallery.albumsState) { gallery.openAlbum(it) }
                cells.isEmpty() -> Hint(if (gallery.filter == MediaFilter.FAVORITES) "Tap the heart on a photo to add it here." else "Nothing here yet.")
                else -> Photos(gallery, cells, if (album != null) gallery.albumState else gallery.photoState, ::open)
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
}

@Composable
private fun GalleryActions(model: MainViewModel, gallery: GalleryModel, files: List<File>, onDelete: () -> Unit) {
    val context = LocalContext.current
    var more by remember { mutableStateOf(false) }
    fun take(cut: Boolean) {
        more = false
        gallery.selection = emptySet()
        model.clip = Clip(files, cut)
        model.goHome()
        model.tab = Tab.FILES
        model.message = "Open the target folder and tap \"Paste here\""
    }
    BottomAppBar {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            TextButton({
                if (files.size > 200) toast(context, "Android can't share that many files at once")
                else context.startActivity(shareIntent(context, files))
            }) { Text("Share") }
            TextButton({ gallery.favorite(files, true) }) { Text("Favorite") }
            TextButton(onDelete) { Text("Delete") }
            Box {
                TextButton({ more = true }) { Text("More") }
                DropdownMenu(more, { more = false }) {
                    DropdownMenuItem({ Text("Remove from favorites") }, { more = false; gallery.favorite(files, false) })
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
                        { if (gallery.selection.isEmpty()) onOpen(cell.media) else gallery.toggle(cell.media.file) },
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
            Icon(Icons.Default.PlayArrow, null, Modifier.size(16.dp), tint = Color.White)
            Text(formatDuration(media.duration), color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
        if (media.favorite) Icon(Icons.Default.Favorite, "Favorite", Modifier.align(Alignment.BottomStart).padding(5.dp).size(16.dp), tint = Color.White)
        if (selected) Icon(
            Icons.Default.CheckCircle, "Selected",
            Modifier.align(Alignment.TopEnd).padding(4.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(50)),
            tint = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun Albums(albums: List<Album>, state: LazyGridState, onOpen: (File) -> Unit) {
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize(), state, contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(albums, key = { it.dir.path }) { album ->
            val thumb by mediaThumbnail(album.items.first())
            Column(Modifier.clip(RoundedCornerShape(14.dp)).clickable { onOpen(album.dir) }) {
                Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Text(album.dir.name, Modifier.padding(start = 4.dp, top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    plural(album.items.size, "item"), Modifier.padding(start = 4.dp, bottom = 6.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
            ) { Text(label, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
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
