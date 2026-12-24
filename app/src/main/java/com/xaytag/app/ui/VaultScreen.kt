package com.xaytag.app.ui

import android.app.Activity
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.withResumed
import com.xaytag.app.core.FileOps
import com.xaytag.app.core.Item
import com.xaytag.app.core.Kind
import com.xaytag.app.data.Hidden
import com.xaytag.app.data.SecretStore
import com.xaytag.app.data.Vault
import com.xaytag.app.data.VaultEntry
import com.xaytag.app.data.plural
import com.xaytag.app.viewer.PagerList
import com.xaytag.app.viewer.Source
import com.xaytag.app.viewer.ViewerActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MIN_LENGTH = 8

/** Android bricht die Abfrage sofort ab, solange die App nach dem Zurückkehren noch nicht ganz vorne ist. */
@Composable
private fun WhenInFront(on: Boolean, action: () -> Unit) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        owner.lifecycle.withResumed {}
        delay(300)
        owner.lifecycle.withResumed(action)
    }
}

@Composable
fun HiddenScreen(model: MainViewModel) {
    val activity = LocalContext.current as Activity
    DisposableEffect(Unit) {
        SecretStore.protect(activity, true)
        onDispose { SecretStore.protect(activity, false) }
    }
    if (Hidden.unlocked) return OpenStore(model, Hidden)
    var note by remember { mutableStateOf<String?>(null) }
    var secure by remember { mutableStateOf(Hidden.phoneIsSecure(activity)) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { secure = Hidden.phoneIsSecure(activity) }
    fun ask() {
        note = null
        Hidden.unlock(activity) { note = it }
    }
    WhenInFront(secure) { ask() }
    Page(model, "Hidden folder") {
        Icon(Icons.Default.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
        if (secure) {
            Text("Open it with your fingerprint. If that doesn't work, use your phone's PIN, pattern or password.")
            note?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(::ask, Modifier.fillMaxWidth()) { Text("Open hidden folder") }
        } else {
            Text("Set up a PIN, pattern or password for your phone first. The hidden folder uses the same lock.")
            Button(
                { activity.startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) }, Modifier.fillMaxWidth(),
            ) { Text("Open security settings") }
        }
    }
}

@Composable
fun VaultScreen(model: MainViewModel) {
    val activity = LocalContext.current as Activity
    DisposableEffect(Unit) {
        SecretStore.protect(activity, true)
        onDispose { SecretStore.protect(activity, false) }
    }
    val exists = remember(Vault.unlocked) { Vault.exists() }
    when {
        Vault.unlocked -> OpenStore(model, Vault)
        exists -> LockedVault(model)
        else -> NewVault(model)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(model: MainViewModel, title: String, content: @Composable () -> Unit) = Scaffold(topBar = {
    TopAppBar(
        title = { Text(title) },
        navigationIcon = {
            IconButton({ Vault.pending = emptyList(); Hidden.pending = emptyList(); model.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
        },
    )
}) { insets ->
    Column(
        Modifier.padding(insets).fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(24.dp),
        Arrangement.spacedBy(14.dp),
    ) { content() }
}

@Composable
private fun Password(value: String, label: String, last: Boolean, enabled: Boolean = true, onDone: () -> Unit = {}, onChange: (String) -> Unit) =
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
    )

private fun problem(a: String, b: String): String? = when {
    a.length < MIN_LENGTH -> "Use at least $MIN_LENGTH characters. A few random words are easy to remember and hard to guess."
    a != b -> "The passwords don't match yet."
    else -> null
}

@Composable
private fun NewVault(model: MainViewModel) = Page(model, "Set up vault") {
    val scope = rememberCoroutineScope()
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Text("Files in the vault are encrypted. They disappear from the gallery, from Files and from other apps.")
    Text(
        "If you forget this password, the files are gone. Nobody can recover them. Write it down or keep it in a password manager.",
        color = MaterialTheme.colorScheme.error,
    )
    Password(a, "New password", false, !busy) { a = it }
    Password(b, "Repeat password", true, !busy) { b = it }
    problem(a, b)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    Button(
        {
            busy = true
            scope.launch {
                val error = withContext(Dispatchers.IO) { runCatching { Vault.create(a.toCharArray()) }.exceptionOrNull() }
                busy = false
                if (error != null) model.message = error.message ?: "Could not create the vault"
            }
        },
        Modifier.fillMaxWidth(), enabled = !busy && problem(a, b) == null,
    ) { Text(if (busy) "Creating…" else "Create vault") }
}

@Composable
private fun LockedVault(model: MainViewModel) = Page(model, "Vault") {
    val activity = LocalContext.current as Activity
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var forgot by remember { mutableStateOf(false) }
    val finger = remember { Vault.hasFingerprint(activity) }
    fun ask() = Vault.unlockWithFingerprint(activity) { note = it }
    WhenInFront(finger) { ask() }
    fun unlock() {
        if (busy || password.isEmpty()) return
        busy = true
        note = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { Vault.unlock(password.toCharArray()) } }
            busy = false
            password = ""
            note = result.fold({ if (it) null else "Wrong password" }, { it.message })
        }
    }
    Icon(Icons.Default.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
    if (Vault.pending.isNotEmpty()) Text("Unlock the vault to move ${plural(Vault.pending.size, "item")} into it.")
    Password(password, "Password", true, !busy, ::unlock) { password = it }
    note?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(::unlock, Modifier.fillMaxWidth(), enabled = !busy && password.isNotEmpty()) { Text(if (busy) "Checking…" else "Unlock") }
    if (finger) OutlinedButton(::ask, Modifier.fillMaxWidth(), enabled = !busy) { Text("Use fingerprint") }
    TextButton({ forgot = true }, enabled = !busy) { Text("Forgot password?") }
    if (forgot) {
        var word by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { forgot = false },
            title = { Text("Delete the vault?") },
            text = {
                Column {
                    Text("The password can't be reset. You can only delete the vault with everything in it and start again. Type DELETE to do that.")
                    OutlinedTextField(word, { word = it }, Modifier.padding(top = 12.dp), singleLine = true)
                }
            },
            confirmButton = {
                TextButton({
                    forgot = false
                    scope.launch {
                        val error = withContext(Dispatchers.IO) { runCatching { Vault.destroy(activity) }.exceptionOrNull() }
                        model.message = error?.message ?: "Vault deleted"
                        model.back()
                    }
                }, enabled = word == "DELETE") { Text("Delete vault", color = if (word == "DELETE") MaterialTheme.colorScheme.error else Color.Unspecified) }
            },
            dismissButton = { TextButton({ forgot = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OpenStore(model: MainViewModel, store: SecretStore) {
    val activity = LocalContext.current as Activity
    val entries = store.entries
    val grid = rememberLazyGridState()
    var selected by remember { mutableStateOf<Set<VaultEntry>>(emptySet()) }
    var menu by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var change by remember { mutableStateOf(false) }
    var finger by remember { mutableStateOf(Vault.hasFingerprint(activity)) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { store.refresh() } }
    LaunchedEffect(entries) { selected = selected.filterTo(LinkedHashSet()) { it in entries.orEmpty() } }
    androidx.activity.compose.BackHandler(selected.isNotEmpty()) { selected = emptySet() }

    fun open(entry: VaultEntry) {
        val kind = entry.kind
        if (kind == Kind.ZIP || kind == Kind.APK || kind == Kind.OTHER) {
            model.message = "Restore this file to open it"
            return
        }
        val pages = entries.orEmpty().filter { it.kind == Kind.IMAGE || it.kind == Kind.VIDEO }
        val list = if (entry in pages) pages else listOf(entry)
        PagerList.sources = list.map { Source(it.name, null, null, it.kind == Kind.VIDEO, vault = it) }
        activity.startActivity(Intent(activity, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_VAULT, list.indexOf(entry)))
    }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) TopAppBar(
                title = { Text("${selected.size} selected") },
                navigationIcon = { IconButton({ selected = emptySet() }) { Icon(Icons.Default.Close, "Clear selection") } },
                actions = { TextButton({ selected = entries.orEmpty().toSet() }) { Text("All") } },
            ) else TopAppBar(
                title = { Text(store.label.replaceFirstChar { it.uppercase() }) },
                navigationIcon = { IconButton({ model.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    IconButton({ store.lock(); model.back() }) { Icon(Icons.Default.Lock, "Lock ${store.label}") }
                    if (store == Vault) Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            if (finger) DropdownMenuItem({ Text("Turn off fingerprint") }, { menu = false; Vault.forgetFingerprint(activity); finger = false })
                            else DropdownMenuItem({ Text("Unlock with fingerprint") }, {
                                menu = false
                                if (Vault.canUseFingerprint(activity)) Vault.addFingerprint(activity) { model.message = it; finger = Vault.hasFingerprint(activity) }
                                else model.message = "Set up a fingerprint in Android's settings first"
                            })
                            DropdownMenuItem({ Text("Change password") }, { menu = false; change = true })
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (selected.isNotEmpty()) BottomAppBar {
                Button({
                    model.restoreFrom(store, selected.toList())
                    selected = emptySet()
                }, Modifier.weight(1f).padding(horizontal = 12.dp)) { Text("Restore") }
                OutlinedButton({ delete = true }, Modifier.weight(1f).padding(horizontal = 12.dp)) { Text("Delete forever") }
            }
        },
    ) { insets ->
        Column(Modifier.padding(insets).fillMaxSize()) {
            if (store.damaged > 0) Text(
                "${plural(store.damaged, "file")} in the ${store.label} can't be read. They are kept, not deleted.", Modifier.padding(16.dp),
                color = MaterialTheme.colorScheme.error,
            )
            when {
                entries == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                entries.isEmpty() -> Hint("Nothing here yet. Select files in Files or Gallery, then tap More and \"Move to ${store.label}\".")
                else -> LazyVerticalGrid(
                    GridCells.Adaptive(108.dp),
                    Modifier.fillMaxSize().dragSelect(grid, entries, selected, { at -> grid.indexAt(at)?.let(entries::getOrNull) }) { selected = it }, grid, contentPadding = PaddingValues(8.dp)) {
                    items(entries, key = { it.file.name }) { e ->
                        VaultTile(e, e in selected, { if (selected.isEmpty()) open(e) else selected = if (e in selected) selected - e else selected + e }) {
                            selected = if (e in selected) selected - e else selected + e
                        }
                    }
                }
            }
        }
    }

    val waiting = store.pending
    if (waiting.isNotEmpty()) {
        val count by produceState<Int?>(null, waiting) { value = withContext(Dispatchers.IO) { store.filesIn(waiting).size } }
        ConfirmDialog(
            "Move to ${store.label}?",
            "${count?.let { plural(it, "file") } ?: "Counting…"}. Each original is deleted right after its encrypted copy has been checked.\n\n" +
                (if (store == Hidden) "Uninstalling NFD Files, clearing its data or resetting the phone deletes the hidden folder. It isn't part of phone backups. " else "") +
                "Copies elsewhere stay readable, for example on your Immich server or in another trash.",
            "Move to ${store.label}", onDismiss = { store.pending = emptyList() },
        ) { model.moveToStore(store, waiting) }
    }
    if (delete) ConfirmDialog(
        "Delete forever?", "${plural(selected.size, "file")}. There is no trash here, this can't be undone.", "Delete", true, { delete = false },
    ) {
        model.deleteFrom(store, selected.toList())
        selected = emptySet()
    }
    if (change) ChangePassword(model) { change = false }
}

@Composable
private fun ChangePassword(model: MainViewModel, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var old by remember { mutableStateOf("") }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("Change password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Password(old, "Current password", false, !busy) { old = it }
                Password(a, "New password", false, !busy) { a = it }
                Password(b, "Repeat password", true, !busy) { b = it }
                Text(note ?: problem(a, b).orEmpty(), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { Vault.changePassword(old.toCharArray(), a.toCharArray()) } }
                    busy = false
                    if (r.getOrNull() == true) {
                        model.message = "Password changed"
                        close()
                    } else note = r.exceptionOrNull()?.message ?: "The current password is wrong"
                }
            }, enabled = !busy && old.isNotEmpty() && problem(a, b) == null) { Text(if (busy) "Saving…" else "Change") }
        },
        dismissButton = { TextButton(close, enabled = !busy) { Text("Cancel") } },
    )
}

@Composable
private fun VaultTile(entry: VaultEntry, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val thumb by produceState<ImageBitmap?>(null, entry) { value = entry.store.thumb(entry)?.asImageBitmap() }
    Column(
        Modifier.padding(3.dp).clip(RoundedCornerShape(10.dp)).background(if (selected) markColor() else Color.Transparent)
            .selectable(onClick, onLongClick).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)), Alignment.Center) {
            val image = thumb
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else TypeIcon(Item(entry.file.resolveSibling(entry.name), false, entry.size, entry.modified), Modifier.fillMaxSize(), true)
            if (entry.kind == Kind.VIDEO) Icon(Icons.Default.PlayArrow, null, Modifier.size(36.dp).background(Color(0x99000000), RoundedCornerShape(50)), tint = Color.White)
            if (selected) Icon(Icons.Default.CheckCircle, "Selected", Modifier.align(Alignment.TopEnd).padding(4.dp), tint = MaterialTheme.colorScheme.primary)
        }
        Text(entry.name, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
}
