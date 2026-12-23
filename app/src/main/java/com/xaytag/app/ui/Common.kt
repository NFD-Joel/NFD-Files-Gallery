package com.xaytag.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xaytag.app.R
import com.xaytag.app.core.Item
import com.xaytag.app.core.Kind
import com.xaytag.app.core.extension
import com.xaytag.app.data.mimeOf
import com.xaytag.app.data.shareUri
import com.xaytag.app.data.thumbnail
import com.xaytag.app.viewer.ViewerActivity
import java.io.File

fun formatDate(time: Long): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(time))

fun relativeDate(time: Long): String =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

fun toast(context: Context, text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

/** Eigene Viewer zuerst, alles andere öffnet eine andere App. */
fun openFile(context: Context, item: Item, model: MainViewModel?) {
    model?.prefs?.addRecent(item.file)
    when (item.kind) {
        Kind.IMAGE, Kind.VIDEO, Kind.PDF, Kind.TEXT, Kind.MARKDOWN ->
            context.startActivity(Intent(context, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_PATH, item.file.path))
        Kind.APK -> toast(context, "Installing APKs comes in a later version")
        else -> openElsewhere(context, item.file)
    }
}

fun openElsewhere(context: Context, file: File, forceText: Boolean = false) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(shareUri(context, file), if (forceText) "text/plain" else mimeOf(file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        toast(context, "No app can open this file")
    }
}

@Composable
fun FileIcon(item: Item, modifier: Modifier = Modifier, large: Boolean = false) {
    val thumb by thumbnail(item)
    Box(modifier.clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
        val image = thumb
        if (image != null) {
            Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val colors = MaterialTheme.colorScheme
            Icon(
                painterResource(if (item.isFolder) R.drawable.folder else R.drawable.file), null,
                Modifier.fillMaxSize().padding(if (large) 16.dp else 2.dp),
                tint = if (item.isFolder) colors.primary else colors.secondary,
            )
            val ext = extension(item.name).take(4).uppercase()
            if (!item.isFolder && ext.isNotEmpty()) {
                Text(
                    ext, Modifier.offset(y = if (large) 10.dp else 5.dp), color = colors.onSecondary,
                    fontSize = if (large) 15.sp else 9.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun NameDialog(title: String, initial: String, action: String, selectBase: Boolean = false, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    val end = if (selectBase) initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length else initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, end))) }
    val focus = remember { FocusRequester() }
    fun done() {
        if (value.text.isNotBlank()) {
            onDismiss()
            onDone(value.text)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value, { value = it }, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done() }),
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton(::done) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, action: String, danger: Boolean = false, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton({ onDismiss(); onConfirm() }) {
                Text(action, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
fun InfoDialog(title: String, rows: List<Pair<String, String>>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            androidx.compose.foundation.text.selection.SelectionContainer {
                androidx.compose.foundation.lazy.LazyColumn {
                    items(rows.size) { i ->
                        Text(rows[i].first, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text(rows[i].second, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}
