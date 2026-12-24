package com.xaytag.app.viewer

import android.content.Context
import android.content.Intent
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.media.ExifInterface
import android.widget.ImageView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xaytag.app.MainActivity
import com.xaytag.app.R
import com.xaytag.app.core.formatDuration
import com.xaytag.app.core.formatSize
import com.xaytag.app.data.Edited
import com.xaytag.app.data.ImageEditor
import com.xaytag.app.data.Hidden
import com.xaytag.app.data.MediaLibrary
import com.xaytag.app.data.TrashBin
import com.xaytag.app.data.Vault
import com.xaytag.app.data.shareIntent
import com.xaytag.app.ui.ConfirmDialog
import com.xaytag.app.ui.InfoDialog
import com.xaytag.app.ui.formatDate
import com.xaytag.app.ui.openElsewhere
import com.xaytag.app.ui.toast
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_SIDE = 4096

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageViewer(initial: List<Source>, start: Int, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(initial) }
    // Nur das angetippte Video startet von selbst, beim Weiterwischen bleibt es still.
    val opened = remember { initial.getOrNull(start) }
    val pager = rememberPagerState(start) { list.size }
    var bars by remember { mutableStateOf(true) }
    var turns by remember { mutableIntStateOf(0) }
    var info by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val current = list.getOrNull(pager.currentPage)
    var crop by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(current) { turns = 0 }

    /** Zeigt nach dem Speichern die neue Fassung. Eine Kopie kommt direkt hinter das Original. */
    fun edited(old: Source, result: Edited) {
        toast(context, result.message)
        val fresh = Source(result.file.name, result.file, null, stamp = System.nanoTime())
        list = if (result.file == old.file) list.map { if (it == old) fresh else it }
        else list.flatMap { if (it == old) listOf(it, fresh) else listOf(it) }
    }

    fun saveRotation() {
        val source = current ?: return
        val file = source.file ?: return
        val by = turns
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { ImageEditor.rotate(context, file, by) } }
            saving = false
            result.onSuccess { edited(source, it) }.onFailure { toast(context, it.message ?: "Could not save") }
        }
    }

    if (crop && current?.file != null) {
        CropScreen(current.file, turns, { crop = false }) {
            crop = false
            edited(current, it)
        }
        return
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(pager, key = { list[it].file?.path ?: list[it].vault?.file?.path ?: list[it].uri.toString() }, pageSpacing = 16.dp) { page ->
            val source = list[page]
            if (source.video) VideoPage(source, page == pager.settledPage, source == opened, bars) { bars = !bars }
            else ZoomImage(source, if (page == pager.currentPage) turns else 0) { bars = !bars }
        }
        AnimatedVisibility(bars, Modifier.align(Alignment.TopCenter)) {
            TopAppBar(
                title = { Text(current?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (saving) CircularProgressIndicator(Modifier.padding(end = 16.dp).size(24.dp), color = Color.White)
                    else if (turns % 4 != 0 && current?.file != null) Button(::saveRotation, Modifier.padding(end = 8.dp)) { Text("Save") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color(0x99000000), titleContentColor = Color.White,
                    navigationIconContentColor = Color.White, actionIconContentColor = Color.White,
                ),
            )
        }
        val file = current?.file
        AnimatedVisibility(bars, Modifier.align(Alignment.BottomCenter)) {
            Row(
                Modifier.fillMaxWidth().background(Color(0x99000000)).navigationBarsPadding().padding(8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                if (current?.video != true) IconButton({ turns++ }, enabled = !saving) { Icon(painterResource(R.drawable.rotate), "Rotate", tint = Color.White) }
                if (file != null) {
                    if (current.video != true) IconButton({ crop = true }, enabled = !saving) { Icon(painterResource(R.drawable.crop), "Crop", tint = Color.White) }
                    var favorite by remember(file) { mutableStateOf(false) }
                    LaunchedEffect(file) { favorite = withContext(Dispatchers.IO) { MediaLibrary.isFavorite(context, file) } }
                    IconButton({
                        val on = !favorite
                        scope.launch {
                            val error = withContext(Dispatchers.IO) { runCatching { MediaLibrary.setFavorite(context, file, on) }.exceptionOrNull() }
                            if (error == null) favorite = on else toast(context, error.message ?: "Could not change the favorite")
                        }
                    }) {
                        if (favorite) Icon(Icons.Default.Favorite, "Remove from favorites", tint = Color.White)
                        else Icon(Icons.Default.FavoriteBorder, "Add to favorites", tint = Color.White)
                    }
                    IconButton({ context.startActivity(shareIntent(context, listOf(file))) }) { Icon(Icons.Default.Share, "Share", tint = Color.White) }
                    IconButton({ info = true }) { Icon(Icons.Default.Info, "Details", tint = Color.White) }
                    IconButton({ delete = true }) { Icon(Icons.Default.Delete, "Delete", tint = Color.White) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, "More", tint = Color.White) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Show in folder") }, {
                                menu = false
                                context.startActivity(
                                    Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_FOLDER, file.parent)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                                close()
                            })
                            for (store in listOf(Hidden, Vault)) DropdownMenuItem({ Text("Move to ${store.label}") }, {
                                menu = false
                                store.pending = listOf(file)
                                context.startActivity(
                                    Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_STORE, store.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                                close()
                            })
                            DropdownMenuItem({ Text("Open with another app") }, {
                                menu = false
                                openElsewhere(context, file)
                            })
                        }
                    }
                }
            }
        }
        if (info && file != null) {
            val rows by produceState(emptyList<Pair<String, String>>(), file) { value = withContext(Dispatchers.IO) { if (current.video) videoInfo(file) else imageInfo(file) } }
            InfoDialog("Details", rows) { info = false }
        }
        if (delete && file != null) {
            ConfirmDialog("Move to trash?", file.name, "Move to trash", onDismiss = { delete = false }) {
                scope.launch {
                    val error = withContext(Dispatchers.IO) { runCatching { TrashBin(context).put(file) }.exceptionOrNull() }
                    if (error != null) toast(context, error.message ?: "Could not delete")
                    else if (list.size == 1) close()
                    else list = list.filter { it != current }
                }
            }
        }
    }
}

private sealed interface Picture {
    data class Ready(val drawable: Drawable) : Picture
    data class Failed(val reason: String) : Picture
}

private fun decode(context: Context, source: Source): Drawable {
    val from = source.vault?.let { ImageDecoder.createSource(java.nio.ByteBuffer.wrap(it.store.bytes(it))) }
        ?: source.file?.let { ImageDecoder.createSource(it) } ?: ImageDecoder.createSource(context.contentResolver, source.uri!!)
    return ImageDecoder.decodeDrawable(from) { decoder, header, _ ->
        val longest = max(header.size.width, header.size.height)
        if (longest > MAX_SIDE) {
            val f = MAX_SIDE.toFloat() / longest
            decoder.setTargetSize(max(1, (header.size.width * f).toInt()), max(1, (header.size.height * f).toInt()))
        }
    }
}

@Composable
private fun ZoomImage(source: Source, turns: Int, onTap: () -> Unit) {
    val context = LocalContext.current
    // Die Kamera schreibt ein Foto oft erst vorläufig und Sekunden später endgültig. Dann neu laden.
    var version by remember(source) { mutableIntStateOf(0) }
    LaunchedEffect(source) {
        val file = source.file ?: return@LaunchedEffect
        fun state() = file.lastModified() to file.length()
        var seen = state()
        if (System.currentTimeMillis() - seen.first > 60_000) return@LaunchedEffect
        repeat(60) {
            delay(500)
            val now = state()
            if (now != seen && now.second > 0) {
                seen = now
                version++
            }
        }
    }
    val picture by produceState<Picture?>(null, source, version) {
        if (version == 0) value = null
        val old = value
        val new = withContext(Dispatchers.IO) {
            var last: Throwable? = null
            // Nur eine Adresse ohne Datei kann noch im Entstehen sein, etwa direkt aus der Kamera.
            repeat(if (source.uri != null) 12 else 1) {
                runCatching { decode(context, source) }.onSuccess { return@withContext Picture.Ready(it) as Picture }.onFailure { last = it }
                if (source.uri != null) delay(400)
            }
            Picture.Failed(if (last is SecurityException) "No permission to open this picture." else "This picture can't be shown.")
        }
        // Gerade beim Überschreiben erwischt: das alte Bild stehen lassen.
        value = if (new is Picture.Failed && old is Picture.Ready && version > 0) old else new
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(turns) { scale = 1f; offset = Offset.Zero }

    fun zoomTo(target: Float, at: Offset, pan: Offset = Offset.Zero) {
        val new = target.coerceIn(1f, 10f)
        val c = at - Offset(size.width / 2f, size.height / 2f)
        val moved = (offset - c) * (new / scale) + c + pan
        val limitX = size.width * (new - 1) / 2
        val limitY = size.height * (new - 1) / 2
        scale = new
        offset = Offset(moved.x.coerceIn(-limitX, limitX), moved.y.coerceIn(-limitY, limitY))
    }

    Box(
        Modifier.fillMaxSize().onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onTap() }, onDoubleTap = { zoomTo(if (scale > 1.05f) 1f else 2.5f, it) })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        // Nicht vergrößert und ein Finger: das Wischen gehört dem Blättern.
                        if (fingers > 0 && (scale > 1.01f || fingers > 1)) {
                            val center = event.calculateCentroid(useCurrent = false)
                            if (center != Offset.Unspecified) zoomTo(scale * event.calculateZoom(), center, event.calculatePan())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        when (val p = picture) {
            null -> CircularProgressIndicator(color = Color.White)
            is Picture.Failed -> Text(p.reason, color = Color.White)
            is Picture.Ready -> {
                val w = p.drawable.intrinsicWidth.toFloat()
                val h = p.drawable.intrinsicHeight.toFloat()
                val sideways = turns % 2 != 0 && size.width > 0 && w > 0 && h > 0
                // Quer gedreht muss das Bild neu eingepasst werden.
                val fit = if (sideways) min(size.width / h, size.height / w) / min(size.width / w, size.height / h) else 1f
                AndroidView(
                    factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = scale * fit
                        scaleY = scale * fit
                        translationX = offset.x
                        translationY = offset.y
                        rotationZ = turns * 90f
                    },
                    update = {
                        if (it.drawable !== p.drawable) {
                            it.setImageDrawable(p.drawable)
                            (p.drawable as? AnimatedImageDrawable)?.start()
                        }
                    },
                )
            }
        }
    }
}

private fun videoInfo(file: File): List<Pair<String, String>> {
    val rows = mutableListOf(
        "Name" to file.name, "Folder" to file.parent.orEmpty(),
        "Size" to formatSize(file.length()), "Modified" to formatDate(file.lastModified()),
    )
    runCatching {
        android.media.MediaMetadataRetriever().use { r ->
            r.setDataSource(file.path)
            fun tag(key: Int) = r.extractMetadata(key)
            tag(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { rows += "Length" to formatDuration(it) }
            val w = tag(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val h = tag(android.media.MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            if (w != null && h != null) rows += "Resolution" to "$w × $h"
        }
    }
    return rows
}

private fun imageInfo(file: File): List<Pair<String, String>> {
    val rows = mutableListOf(
        "Name" to file.name, "Folder" to file.parent.orEmpty(),
        "Size" to formatSize(file.length()), "Modified" to formatDate(file.lastModified()),
    )
    runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth > 0) rows += "Resolution" to "${bounds.outWidth} × ${bounds.outHeight}"
    }
    runCatching {
        val exif = ExifInterface(file)
        fun tag(name: String) = exif.getAttribute(name)?.trim()?.takeIf { it.isNotEmpty() }
        tag(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { rows += "Taken" to it.replaceFirst(":", "-").replaceFirst(":", "-") }
        listOfNotNull(tag(ExifInterface.TAG_MAKE), tag(ExifInterface.TAG_MODEL)).takeIf { it.isNotEmpty() }?.let { rows += "Camera" to it.joinToString(" ") }
        val shot = listOfNotNull(
            tag(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" },
            exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }
                ?.let { if (it < 0.5) "1/${Math.round(1 / it)} s" else "$it s" },
            tag(ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { "ISO $it" },
        )
        if (shot.isNotEmpty()) rows += "Exposure" to shot.joinToString("  ")
        val place = FloatArray(2)
        if (exif.getLatLong(place)) rows += "Location" to "${place[0]}, ${place[1]}"
    }
    return rows
}
