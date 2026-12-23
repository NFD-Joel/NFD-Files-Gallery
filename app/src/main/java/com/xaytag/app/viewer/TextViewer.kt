package com.xaytag.app.viewer

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.xaytag.app.core.Block
import com.xaytag.app.core.FileOps
import com.xaytag.app.core.TextContent
import com.xaytag.app.core.parseInline
import com.xaytag.app.core.parseMarkdown
import com.xaytag.app.core.readText
import com.xaytag.app.ui.ConfirmDialog
import com.xaytag.app.ui.Hint
import com.xaytag.app.ui.toast
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class Opened(val content: TextContent?, val error: String?, val modified: Long)

/** Größere Texte nur anzeigen: ein Eingabefeld wird damit unbenutzbar langsam. */
private const val MAX_EDIT = 200_000

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextViewer(source: Source, markdown: Boolean, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableStateOf(0) }
    val opened by produceState<Opened?>(null, source, reload) {
        value = withContext(Dispatchers.IO) {
            val modified = source.file?.lastModified() ?: 0
            runCatching { source.open(context).use(::readText) }.fold(
                { Opened(it, if (it == null) "This is not a text file." else null, modified) },
                { Opened(null, "This file can't be opened.", 0) },
            )
        }
    }
    var draft by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val content = opened?.content
    val editing = draft != null
    val changed = draft != null && draft != content?.text
    fun leave() {
        when {
            changed -> discard = true
            editing -> draft = null
            else -> close()
        }
    }
    BackHandler(editing, ::leave)

    fun save() {
        val file = source.file ?: return
        val text = draft ?: return
        val old = opened ?: return
        saving = true
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching {
                    if (file.lastModified() != old.modified) throw IOException("The file was changed by another app. Copy your text and open it again.")
                    FileOps.writeSafely(file, old.content!!.encode(text))
                }.exceptionOrNull()
            }
            saving = false
            if (error != null) toast(context, error.message ?: "Could not save")
            else {
                draft = null
                reload++
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                when {
                    content == null -> {}
                    editing -> TextButton(::save, enabled = changed && !saving) { Text("Save") }
                    source.file != null && !content.truncated && content.text.length <= MAX_EDIT ->
                        TextButton({ draft = content.text }) { Text("Edit") }
                }
            },
        )
    }) { insets ->
        Column(Modifier.padding(insets).fillMaxSize().imePadding()) {
            val text = draft
            when {
                opened == null -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
                content == null -> Hint(opened?.error.orEmpty())
                text != null -> BasicTextField(
                    text, { draft = it }, Modifier.fillMaxSize().padding(16.dp),
                    textStyle = TextStyle(MaterialTheme.colorScheme.onSurface, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                )
                else -> {
                    if (content.truncated) Text(
                        "Large file: showing the first part, read only.", Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    )
                    if (markdown) MarkdownText(content.text) else PlainText(content.text)
                }
            }
        }
    }
    if (discard) ConfirmDialog("Discard changes?", "Your changes are not saved.", "Discard", true, { discard = false }) { draft = null }
}

@Composable
private fun PlainText(text: String) {
    // In Stücken, damit auch lange Dateien flüssig scrollen.
    val parts = remember(text) { text.split("\n").chunked(40).map { it.joinToString("\n") } }
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            items(parts) { Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun styled(text: String): AnnotatedString {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    return remember(text, colors) {
        buildAnnotatedString {
            parseInline(text).forEach { s ->
                val style = SpanStyle(
                    fontWeight = if (s.bold) FontWeight.Bold else null,
                    fontStyle = if (s.italic) FontStyle.Italic else null,
                    fontFamily = if (s.code) FontFamily.Monospace else null,
                    background = if (s.code) colors.surfaceVariant else androidx.compose.ui.graphics.Color.Unspecified,
                    color = if (s.link != null) colors.primary else androidx.compose.ui.graphics.Color.Unspecified,
                    textDecoration = when {
                        s.strike -> TextDecoration.LineThrough
                        s.link != null -> TextDecoration.Underline
                        else -> null
                    },
                )
                val link = s.link?.takeIf { it.startsWith("https://") || it.startsWith("http://") || it.startsWith("mailto:") }
                if (link == null) withStyle(style) { append(s.text) }
                else withLink(LinkAnnotation.Clickable(link) {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }.onFailure { toast(context, "No app can open this link") }
                }) { withStyle(style) { append(s.text) } }
            }
        }
    }
}

@Composable
private fun MarkdownText(source: String) {
    val blocks = remember(source) { parseMarkdown(source) }
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    SelectionContainer {
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            items(blocks) { b ->
                when (b) {
                    is Block.Heading -> Text(
                        styled(b.text), Modifier.padding(top = 14.dp, bottom = 6.dp), fontWeight = FontWeight.Bold,
                        style = when (b.level) { 1 -> type.headlineMedium; 2 -> type.headlineSmall; 3 -> type.titleLarge; else -> type.titleMedium },
                    )
                    is Block.Paragraph -> Text(styled(b.text), Modifier.padding(vertical = 5.dp), style = type.bodyLarge)
                    is Block.ListItem -> Row(Modifier.padding(start = (b.indent * 18).dp, top = 2.dp, bottom = 2.dp)) {
                        Text(b.marker, Modifier.width(28.dp), style = type.bodyLarge)
                        Text(styled(b.text), style = type.bodyLarge)
                    }
                    is Block.Quote -> Row(Modifier.height(IntrinsicSize.Min).padding(vertical = 6.dp)) {
                        Box(Modifier.width(4.dp).fillMaxHeight().background(colors.primary))
                        Text(styled(b.text), Modifier.padding(start = 12.dp), style = type.bodyLarge, color = colors.onSurfaceVariant)
                    }
                    is Block.Code -> Box(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp).background(colors.surfaceVariant, RoundedCornerShape(8.dp))
                            .horizontalScroll(rememberScrollState()).padding(12.dp),
                    ) { Text(b.text, fontFamily = FontFamily.Monospace, style = type.bodyMedium, softWrap = false) }
                    is Block.Table -> Column(Modifier.padding(vertical = 6.dp).horizontalScroll(rememberScrollState())) {
                        b.rows.forEachIndexed { r, row ->
                            Row { row.forEach { Text(styled(it), Modifier.width(140.dp).padding(6.dp), fontWeight = if (r == 0) FontWeight.Bold else null) } }
                            HorizontalDivider(Modifier.width((140 * row.size).dp))
                        }
                    }
                    Block.Rule -> HorizontalDivider(Modifier.padding(vertical = 12.dp))
                }
            }
        }
    }
}
