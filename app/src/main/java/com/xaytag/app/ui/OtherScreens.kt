package com.xaytag.app.ui

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xaytag.app.core.WhatsApp
import com.xaytag.app.R
import com.xaytag.app.BuildConfig
import com.xaytag.app.AppActivity
import com.xaytag.app.data.plural
import com.xaytag.app.data.shareUri
import com.xaytag.app.viewer.ViewerActivity
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SimpleBar(title: String, model: MainViewModel, actions: @Composable () -> Unit = {}) = TopAppBar(
    title = { Text(title) },
    navigationIcon = { IconButton({ model.back() }) { Icon(painterResource(R.drawable.back), "Back") } },
    actions = { actions() },
)

@Composable
fun TrashScreen(model: MainViewModel) {
    val rows = model.trash
    var purge by remember { mutableStateOf<List<TrashRow>?>(null) }
    var open by remember { mutableStateOf<TrashRow?>(null) }
    Scaffold(topBar = {
        SimpleBar("Trash", model) { if (!rows.isNullOrEmpty()) TextButton({ purge = rows }) { Text("Empty") } }
    }) { insets ->
        Box(Modifier.padding(insets).fillMaxSize()) {
            when {
                rows == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                rows.isEmpty() -> Hint("The trash is empty.")
                else -> LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rows, key = { it.own?.second?.id ?: it.system!!.uri.toString() }) { row ->
                        Box {
                            Line(
                                row.name, "${row.from} · ${if (row.time > System.currentTimeMillis()) "date unknown" else relativeDate(row.time)}",
                                Modifier.card().clickable { open = row }, { TextButton({ model.restore(row) }) { Text("Restore") } },
                            ) { TypeIcon(com.xaytag.app.core.Item(File(row.from, row.name), false, 0, row.time), Modifier.size(44.dp)) }
                            DropdownMenu(open == row, { open = null }) {
                                DropdownMenuItem({ Text("Delete forever", color = MaterialTheme.colorScheme.error) }, { open = null; purge = listOf(row) })
                            }
                        }
                    }
                }
            }
        }
    }
    purge?.let { list ->
        ConfirmDialog(
            "Delete forever?", "${list.singleOrNull()?.name ?: plural(list.size, "item")}. This can't be undone.",
            "Delete", danger = true, onDismiss = { purge = null },
        ) { model.purge(list) }
    }
}

private val DEFAULT_TYPES = listOf(
    "JPEG photos" to "image/jpeg", "PNG images" to "image/png", "WebP images" to "image/webp", "HEIC photos" to "image/heic",
    "GIF images" to "image/gif", "MP4 videos" to "video/mp4", "MP3 audio" to "audio/mpeg", "OGG and Opus audio" to "audio/ogg",
    "PDF" to "application/pdf", "Word" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word 97 to 2003" to "application/msword", "Text" to "text/plain", "Markdown" to "text/markdown",
)

/** Die ganze Zeile schaltet um, nicht nur der kleine Schalter. */
@Composable
private fun SwitchRow(title: String, text: String?, on: Boolean, onChange: (Boolean) -> Unit) = ListItem(
    headlineContent = { Text(title) },
    supportingContent = text?.let { { Text(it) } },
    trailingContent = { Switch(on, null) },
    modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange),
)

@Composable
fun SettingsScreen(model: MainViewModel) {
    val context = LocalContext.current
    var check by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { check++ }
    val hidden = remember(model.settingsVersion) { model.prefs.showHidden }
    val days = remember(model.settingsVersion) { model.prefs.trashDays }
    var daysMenu by remember { mutableStateOf(false) }
    Scaffold(topBar = { SimpleBar("Settings", model) }) { insets ->
        LazyColumn(Modifier.padding(insets).fillMaxSize()) {
            item { Header("App icons", Modifier.padding(start = 12.dp)) }
            item {
                val icon = rememberAppIcon("com.xaytag.app.MainActivity", "com.xaytag.app.Icon")
                var now by remember { mutableStateOf(icon.current) }
                IconPicker("Icon of NFD Files", R.drawable.ic_fg, icon, now) { now = it }
            }
            item {
                val icon = rememberAppIcon("com.xaytag.app.GalleryLauncher", "com.xaytag.app.Gallery")
                var now by remember { mutableStateOf(icon.current) }
                SwitchRow("Own icon for NFD Gallery", "The gallery stays available inside NFD Files.", now != null) {
                    if (it) icon.show() else icon.choose(null)
                    now = icon.current
                }
                if (now != null) IconPicker("Icon of NFD Gallery", R.drawable.ic_gallery_fg, icon, now) { now = it }
            }
            item { Header("Set as default", Modifier.padding(start = 12.dp)) }
            item {
                Text(
                    "Android asks once per file type. Tap a type, choose NFD and then \"Always\".",
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
            items(DEFAULT_TYPES, key = { it.second }) { (label, mime) ->
                val current = remember(check) { currentDefault(context, mime) }
                val own = current?.first == context.packageName
                ListItem(
                    headlineContent = { Text(label) },
                    supportingContent = {
                        Text(if (own) "NFD is the default" else if (current != null) "Now: ${current.second}. Tap to open its settings" else "Not set")
                    },
                    trailingContent = { if (own) Icon(painterResource(R.drawable.check), null, tint = MaterialTheme.colorScheme.primary) },
                    modifier = Modifier.clickable(enabled = !own) {
                        if (current != null) {
                            toast(context, "Open \"Open by default\" there and clear the defaults")
                            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${current.first}")))
                        } else {
                            val sample = File(context.cacheDir, ViewerActivity.SAMPLE).apply { writeText("sample") }
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW).setDataAndType(shareUri(context, sample), mime)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                            )
                        }
                    },
                )
            }
            item { Header("Gallery", Modifier.padding(start = 12.dp)) }
            item {
                val whatsApp = remember(model.settingsVersion) { model.prefs.whatsApp }
                var menu by remember { mutableStateOf(false) }
                val names = mapOf(WhatsApp.ALL to "Everything", WhatsApp.NEW to "Only new downloads", WhatsApp.NONE to "Nothing")
                Box {
                    ListItem(
                        headlineContent = { Text("Show WhatsApp media") },
                        supportingContent = {
                            Text(names.getValue(whatsApp) + when (whatsApp) {
                                WhatsApp.ALL -> ""
                                WhatsApp.NEW -> ". Photos and videos you download in WhatsApp from now on appear here, older ones stay hidden."
                                WhatsApp.NONE -> ". They stay on your phone and in Files."
                            })
                        },
                        modifier = Modifier.clickable { menu = true },
                    )
                    DropdownMenu(menu, { menu = false }) {
                        names.forEach { (mode, name) -> DropdownMenuItem({ Text(name) }, { menu = false; if (mode != whatsApp) { model.prefs.whatsApp = mode; model.changed() } }) }
                    }
                }
            }
            item { Header("Files", Modifier.padding(start = 12.dp)) }
            item {
                SwitchRow("Show hidden files", null, hidden) { model.prefs.showHidden = it; model.changed() }
            }
            item {
                Box {
                    ListItem(
                        headlineContent = { Text("Empty trash automatically") },
                        supportingContent = {
                            Text((if (days == 0) "Never" else "After $days days") + ". Photos and videos always follow Android's own 30 days.")
                        },
                        modifier = Modifier.clickable { daysMenu = true },
                    )
                    DropdownMenu(daysMenu, { daysMenu = false }) {
                        listOf(7, 30, 90, 0).forEach {
                            DropdownMenuItem({ Text(if (it == 0) "Never" else "After $it days") }, { daysMenu = false; model.prefs.trashDays = it; model.changed() })
                        }
                    }
                }
            }
            item { Header("Quick settings tiles", Modifier.padding(start = 12.dp)) }
            item { TileList { model.message = it } }
            item { Header("About", Modifier.padding(start = 12.dp)) }
            item { ListItem(headlineContent = { Text("NFD Files ${BuildConfig.VERSION_NAME}") }, supportingContent = { Text("No internet permission, no Google services") }) }
        }
    }
}

/** Paket und Name der Standard-App. null, wenn Android noch nachfragt. */
private fun currentDefault(context: android.content.Context, mime: String): Pair<String, String>? {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://${context.packageName}.files/x"), mime)
    val pm = context.packageManager
    val best = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY) ?: return null
    val candidates = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    // Der Auswahldialog von Android gehört selbst nicht zu den möglichen Apps.
    if (candidates.none { it.activityInfo.packageName == best.activityInfo.packageName }) return null
    return best.activityInfo.packageName to best.loadLabel(pm).toString()
}
