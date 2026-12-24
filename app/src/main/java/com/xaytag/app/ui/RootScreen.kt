package com.xaytag.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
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
    BackHandler(model.tab == Tab.FILES && (model.stack.size > 1 || model.selection.isNotEmpty())) { model.back() }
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
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 84.dp)) {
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
        Modifier.fillMaxWidth().padding(12.dp), shape = MaterialTheme.shapes.medium,
        tonalElevation = 6.dp, shadowElevation = 6.dp,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeScreen(model: MainViewModel) {
    val context = LocalContext.current
    val main = model.volumes.firstOrNull()?.root
    Scaffold(bottomBar = { TabBar(model) }, topBar = {
        TopAppBar(
            title = { Text("NFD Files") },
            actions = {
                if (main != null) IconButton({ model.open(Screen.Search(main)) }) { Icon(Icons.Default.Search, "Search") }
                IconButton({ model.open(Screen.Settings) }) { Icon(Icons.Default.Settings, "Settings") }
            },
        )
    }) { insets ->
        LazyColumn(Modifier.padding(insets).fillMaxSize()) {
            items(model.volumes, key = { it.root.path }) { v ->
                Card({ model.open(Screen.Folder(v.root)) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    val total = remember(v, model.items) { v.root.totalSpace }
                    val free = remember(v, model.items) { v.root.usableSpace }
                    Column(Modifier.padding(16.dp)) {
                        Text(v.name, style = MaterialTheme.typography.titleMedium)
                        LinearProgressIndicator(
                            { if (total > 0) (total - free).toFloat() / total else 0f }, Modifier.fillMaxWidth().padding(vertical = 10.dp),
                        )
                        Text("${formatSize(free)} free of ${formatSize(total)}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (main != null) {
                val quick = listOf("Download" to "Downloads", "DCIM/Camera" to "Camera", "Pictures" to "Pictures", "Documents" to "Documents")
                items(quick, key = { it.first }) { (path, label) ->
                    val dir = File(main, path)
                    if (dir.isDirectory) Place(label, null) { model.open(Screen.Folder(dir)) }
                }
            }
            item {
                ListItem(
                    headlineContent = { Text("Storage and duplicates") },
                    leadingContent = { Icon(painterResource(R.drawable.storage), null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable { model.open(Screen.Storage) },
                )
            }
            item { Place("Hidden folder", Icons.Default.Lock) { model.open(Screen.Hidden) } }
            item { Place("Vault", Icons.Default.Lock) { model.open(Screen.Vault) } }
            item { Place("Trash", Icons.Default.Delete) { model.open(Screen.Trash) } }
            if (model.favorites.isNotEmpty()) {
                item { Header("Favorites") }
                items(model.favorites, key = { "f" + it.path }) { dir ->
                    Place(dir.name, Icons.Default.Star) { model.open(Screen.Folder(dir)) }
                }
            }
            if (model.recents.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Header("Recent", Modifier.weight(1f))
                        TextButton(model::clearRecents, Modifier.padding(end = 8.dp)) { Text("Clear") }
                    }
                }
                items(model.recents, key = { "r" + it.path }) { file ->
                    val item = remember(file) { file.toItem() }
                    ListItem(
                        headlineContent = { Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(file.parentFile?.name.orEmpty()) },
                        leadingContent = { FileIcon(item, Modifier.size(40.dp)) },
                        modifier = Modifier.clickable { openFile(context, item, model) },
                    )
                }
            }
        }
    }
}

@Composable
fun Header(text: String, modifier: Modifier = Modifier) = Text(
    text, modifier.padding(start = 16.dp, top = 18.dp, bottom = 6.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
)

@Composable
private fun Place(label: String, icon: ImageVector?, onClick: () -> Unit) = ListItem(
    headlineContent = { Text(label) },
    leadingContent = {
        val tint = MaterialTheme.colorScheme.primary
        if (icon == null) Icon(painterResource(R.drawable.folder), null, tint = tint) else Icon(icon, null, tint = tint)
    },
    modifier = Modifier.clickable(onClick = onClick),
)
