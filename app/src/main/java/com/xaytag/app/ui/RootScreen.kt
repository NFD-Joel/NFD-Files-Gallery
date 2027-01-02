package com.xaytag.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.background
import com.xaytag.app.viewer.miniPlayerSpace
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xaytag.app.R
import com.xaytag.app.core.formatSize
import com.xaytag.app.core.toItem
import com.xaytag.app.data.Operations
import com.xaytag.app.viewer.MiniPlayer
import java.io.File
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

@Composable
fun RootScreen(model: MainViewModel, gallery: GalleryModel) {
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        snapshotFlow { model.message }.filterNotNull().collect { text ->
            model.message = null
            snackbar.currentSnackbarData?.dismiss()
            launch { snackbar.showSnackbar(text) }
        }
    }
    // Wer nur kurz etwas speichern wollte, geht mit einem Schritt zurück in die andere App, statt Ordner für Ordner.
    val visitor = model.tab == Tab.FILES && model.visiting && model.selection.isEmpty() && model.stack.size <= 2
    BackHandler(visitor) { model.cancelIncoming() }
    BackHandler(!visitor && model.tab == Tab.FILES && (model.stack.size > 1 || model.selection.isNotEmpty())) { model.back() }
    Box(Modifier.fillMaxSize()) {
        if (!model.access) AccessScreen()
        else if (model.tab == Tab.GALLERY) GalleryScreen(model, gallery)
        else when (val s = model.screen) {
            Screen.Home -> HomeScreen(model)
            is Screen.Folder -> FolderScreen(model, s.dir)
            is Screen.Search -> SearchScreen(model, s.dir)
            Screen.Trash -> TrashScreen(model)
            Screen.Settings -> SettingsScreen(model)
            Screen.Storage -> StorageScreen(model)
            Screen.Vault -> VaultScreen(model)
            Screen.Hidden -> HiddenScreen(model)
        }
        if (model.access && model.toGallery && model.incoming.isNotEmpty()) SaveToAlbum(model)
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp)) {
            SnackbarHost(snackbar)
            RunningCard()
            if (model.selection.isEmpty() && gallery.selection.isEmpty()) MiniPlayer()
        }
    }
}

@Composable
private fun RunningCard() {
    val running by Operations.running.collectAsState()
    val state = running ?: return
    Surface(
        Modifier.fillMaxWidth().padding(12.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 3.dp,
    ) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
                Text(state.title + if (state.total > 0) "  ${formatSize(state.done)} of ${formatSize(state.total)}" else "")
                Text(state.item, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                if (state.total > 0) {
                    LinearProgressIndicator({ (state.done.toFloat() / state.total).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 6.dp))
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                }
            }
            TextButton(Operations::cancel) { Text("Cancel") }
        }
    }
}

@Composable
private fun AccessScreen() {
    val context = LocalContext.current
    Scaffold { insets ->
        Column(Modifier.padding(insets).padding(24.dp).fillMaxSize(), verticalArrangement = Arrangement.Center) {
            Text("NFD Files needs access to your files", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Allow \"All files access\" on the next screen. The app has no internet permission, so nothing can leave your phone through it.",
                Modifier.padding(vertical = 16.dp),
            )
            Text(
                "GrapheneOS: don't use Storage Scopes for this app. With Storage Scopes your folders look empty.",
                Modifier.padding(bottom = 24.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button({
                val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
                runCatching { context.startActivity(app) }
                    .onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
            }) { Text("Open settings") }
        }
    }
}

@Composable
private fun HomeScreen(model: MainViewModel) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val main = model.volumes.firstOrNull()?.root
    Scaffold(bottomBar = { Column { if (model.incoming.isNotEmpty()) SaveBar(model); TabBar(model) } }, topBar = {
        Row(Modifier.background(colors.background).statusBarsPadding().padding(20.dp, 10.dp, 10.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Files", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
            if (main != null) IconButton({ model.open(Screen.Search(main)) }) { Icon(painterResource(R.drawable.search), "Search") }
            IconButton({ model.open(Screen.Settings) }) { Icon(painterResource(R.drawable.settings), "Settings") }
        }
    }) { insets ->
        LazyColumn(Modifier.padding(insets).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp + miniPlayerSpace), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(model.volumes, key = { it.root.path }) { v ->
                val total = remember(v, model.items) { v.root.totalSpace }
                val free = remember(v, model.items) { v.root.usableSpace }
                Column(Modifier.fillMaxWidth().card().clickable { model.open(Screen.Folder(v.root)) }.padding(18.dp, 16.dp)) {
                    Text(v.name, style = MaterialTheme.typography.titleMedium)
                    Bar(if (total > 0) (total - free).toFloat() / total else 0f, Modifier.padding(vertical = 12.dp))
                    Text("${formatSize(free)} free of ${formatSize(total)}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            val places = buildList {
                if (main != null) for ((path, label, icon) in listOf(
                    Triple("Download", "Downloads", R.drawable.folder), Triple("DCIM/Camera", "Camera", R.drawable.folder),
                    Triple("Pictures", "Pictures", R.drawable.folder), Triple("Documents", "Documents", R.drawable.folder),
                )) File(main, path).takeIf { it.isDirectory }?.let { add(Triple(label, icon, Screen.Folder(it))) }
                add(Triple("Storage", R.drawable.storage, Screen.Storage))
                add(Triple("Hidden folder", R.drawable.hidden, Screen.Hidden))
                add(Triple("Vault", R.drawable.lock, Screen.Vault))
                add(Triple("Trash", R.drawable.trash, Screen.Trash))
            }
            items(places.chunked(2)) { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { (label, icon, target) ->
                        Row(Modifier.weight(1f).card().clickable { model.open(target) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Square(icon)
                            Text(label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            if (model.favorites.isNotEmpty()) {
                item { Header("Favorites") }
                items(model.favorites, key = { "f" + it.path }) { dir ->
                    Line(dir.name, null, Modifier.card().clickable { model.open(Screen.Folder(dir)) }) { Square(R.drawable.star) }
                }
            }
            if (model.recents.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Header("Recent", Modifier.weight(1f))
                        TextButton(model::clearRecents) { Text("Clear") }
                    }
                }
                items(model.recents, key = { "r" + it.path }) { file ->
                    val item = remember(file) { file.toItem() }
                    Line(file.name, file.parentFile?.name, Modifier.card().clickable { openFile(context, item, model) }) { FileIcon(item, Modifier.size(44.dp)) }
                }
            }
        }
    }
}

@Composable
fun Header(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)
