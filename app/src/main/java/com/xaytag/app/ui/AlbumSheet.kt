package com.xaytag.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xaytag.app.R
import com.xaytag.app.core.Album
import com.xaytag.app.core.isWhatsApp
import com.xaytag.app.data.Albums
import com.xaytag.app.data.MediaLibrary
import com.xaytag.app.data.Prefs
import com.xaytag.app.data.mediaThumbnail
import com.xaytag.app.data.plural
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Album auswählen oder gleich ein neues anlegen. Verschieben ist voreingestellt, weil es ums Sortieren geht. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumSheet(count: Int, onDismiss: () -> Unit, onPick: (File, Boolean) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs(context) }
    val colors = MaterialTheme.colorScheme
    var move by remember { mutableStateOf(true) }
    var naming by remember { mutableStateOf(false) }
    val list by produceState<List<Album>>(emptyList()) {
        value = withContext(Dispatchers.IO) { runCatching { withOwn(com.xaytag.app.core.albums(MediaLibrary.load(context).filterNot { it.isWhatsApp() }), prefs) }.getOrDefault(emptyList()) }
    }
    if (naming) return NameDialog("New album", "", "Create", onDismiss = onDismiss) { name ->
        runCatching { Albums.create(prefs, name) }.onSuccess { onPick(it, move) }.onFailure { toast(context, it.message ?: "Could not create the album") }
    }
    ModalBottomSheet(
        onDismiss, sheetState = rememberModalBottomSheetState(true), containerColor = colors.background, dragHandle = null, shape = RoundedCornerShape(28.dp, 28.dp, 0.dp, 0.dp),
    ) {
        LazyColumn(Modifier.navigationBarsPadding(), contentPadding = PaddingValues(16.dp, 22.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Column(Modifier.padding(4.dp, 0.dp, 4.dp, 8.dp)) {
                    Text("Put ${plural(count, "item")} in an album", style = MaterialTheme.typography.titleLarge)
                    Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(8.dp)) {
                        Choice("Move", move) { move = true }
                        Choice("Copy", !move) { move = false }
                    }
                }
            }
            item { Line("New album", null, Modifier.card().clickable { naming = true }) { Square(R.drawable.plus, on = true) } }
            items(list, key = { it.dir.path }) { a ->
                Line(a.dir.name, plural(a.items.size, "item"), Modifier.card().clickable { onDismiss(); onPick(a.dir, move) }) { Cover(a, Modifier.size(44.dp)) }
            }
        }
    }
}

/** Auch leere, selbst angelegte Alben zeigen, ganz vorne. */
fun withOwn(list: List<Album>, prefs: Prefs): List<Album> {
    val known = list.mapTo(HashSet()) { it.dir }
    return prefs.albums.filter { it !in known && it.isDirectory }.map { Album(it, emptyList()) } + list
}

@Composable
fun Cover(album: Album, modifier: Modifier) = Box(modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), androidx.compose.ui.Alignment.Center) {
    val first = album.items.firstOrNull()
    if (first == null) Icon(androidx.compose.ui.res.painterResource(R.drawable.photos), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    else {
        val thumb by mediaThumbnail(first)
        thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}
