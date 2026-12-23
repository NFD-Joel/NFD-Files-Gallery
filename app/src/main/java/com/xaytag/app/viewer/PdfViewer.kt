package com.xaytag.app.viewer

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xaytag.app.data.Vault
import com.xaytag.app.data.shareIntent
import com.xaytag.app.ui.Hint
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** PdfRenderer verträgt nur einen Zugriff gleichzeitig. */
private class Pdf(descriptor: ParcelFileDescriptor, private val temp: File?) {
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Throwable) {
        descriptor.close()
        temp?.delete()
        throw e
    }
    private val lock = Mutex()
    private var closed = false
    val ratios: List<Float> = List(renderer.pageCount) { i -> renderer.openPage(i).use { it.width.toFloat() / it.height } }

    suspend fun render(page: Int, width: Int): Bitmap? = withContext(Dispatchers.IO) {
        lock.withLock {
            if (closed) return@withLock null
            runCatching {
                renderer.openPage(page).use {
                    val height = (width / ratios[page]).toInt().coerceAtLeast(1)
                    val fit = if (height > 6000) 6000f / height else 1f
                    val bitmap = Bitmap.createBitmap((width * fit).toInt().coerceAtLeast(1), (height * fit).toInt(), Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    it.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }.getOrNull()
        }
    }

    suspend fun close() = lock.withLock {
        if (!closed) {
            closed = true
            renderer.close()
            temp?.delete()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfViewer(source: Source, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val result by produceState<Result<Pdf>?>(null, source) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (source.vault != null) return@runCatching Pdf(Vault.descriptor(context, source.vault), null)
                if (source.file != null) return@runCatching Pdf(ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY), null)
                // Manche Apps liefern nur einen Datenstrom, PdfRenderer braucht aber eine echte Datei.
                val temp = File.createTempFile("view", ".pdf", context.cacheDir)
                try {
                    source.open(context).use { input -> temp.outputStream().use { input.copyTo(it) } }
                    Pdf(ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY), temp)
                } catch (e: IOException) {
                    temp.delete()
                    throw e
                }
            }
        }
    }
    val pdf = result?.getOrNull()
    DisposableEffect(pdf) {
        onDispose { if (pdf != null) kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch { pdf.close() } }
    }
    val list = rememberLazyListState()
    var jump by remember { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = {
                if (pdf != null) TextButton({ jump = true }) { Text("${list.firstVisibleItemIndex + 1} / ${pdf.ratios.size}") }
                source.file?.let { f -> IconButton({ context.startActivity(shareIntent(context, listOf(f))) }) { Icon(Icons.Default.Share, "Share") } }
            },
        )
    }) { insets ->
        Box(Modifier.padding(insets).fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant)) {
            val failure = result?.exceptionOrNull()
            when {
                failure is SecurityException -> Hint("This PDF is protected with a password. That isn't supported yet.")
                failure != null -> Hint("This PDF can't be opened. It may be damaged.")
                pdf == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> Pages(pdf, list)
            }
        }
    }
    if (jump && pdf != null) {
        var text by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { jump = false },
            title = { Text("Go to page") },
            text = {
                OutlinedTextField(
                    text, { t -> text = t.filter { it.isDigit() }.take(6) }, singleLine = true,
                    placeholder = { Text("1 to ${pdf.ratios.size}") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = {
                TextButton({
                    jump = false
                    text.toIntOrNull()?.let { n -> scope.launch { list.scrollToItem((n - 1).coerceIn(pdf.ratios.indices)) } }
                }) { Text("Go") }
            },
            dismissButton = { TextButton({ jump = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Pages(pdf: Pdf, list: androidx.compose.foundation.lazy.LazyListState) {
    val scope = rememberCoroutineScope()
    val sideways = rememberScrollState()
    var scale by remember { mutableFloatStateOf(1f) }
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                do {
                    // Vor dem Scrollen abfangen, damit zwei Finger nur vergrößern.
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1) {
                        val new = (scale * event.calculateZoom()).coerceIn(1f, 5f)
                        val ratio = new / scale
                        val at = event.calculateCentroid(useCurrent = false)
                        if (ratio != 1f && at != Offset.Unspecified) {
                            val x = (sideways.value + at.x) * ratio - at.x
                            val y = (list.firstVisibleItemScrollOffset + at.y) * (ratio - 1)
                            scale = new
                            scope.launch {
                                withFrameNanos {}
                                sideways.scrollTo(x.toInt())
                            }
                            list.dispatchRawDelta(y)
                        }
                        event.changes.forEach { it.consume() }
                    }
                } while (event.changes.any { it.pressed })
            }
        },
    ) {
        val width = maxWidth * scale
        val pixels = with(LocalDensity.current) { width.toPx() }.toInt().coerceIn(1, 3000)
        Box(Modifier.horizontalScroll(sideways, enabled = scale > 1f)) {
            LazyColumn(Modifier.width(width).fillMaxHeight(), list) {
                items(pdf.ratios.size) { i -> Page(pdf, i, pixels) }
            }
        }
    }
}

@Composable
private fun Page(pdf: Pdf, index: Int, width: Int) {
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    androidx.compose.runtime.LaunchedEffect(width) {
        // Während des Zoomens nicht bei jedem Schritt neu zeichnen.
        if (bitmap != null) delay(200)
        pdf.render(index, width)?.let { bitmap = it }
    }
    Box(Modifier.fillMaxWidth().padding(bottom = 6.dp).aspectRatio(pdf.ratios[index]).background(Color.White)) {
        bitmap?.let { Image(it.asImageBitmap(), "Page ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
    }
}
