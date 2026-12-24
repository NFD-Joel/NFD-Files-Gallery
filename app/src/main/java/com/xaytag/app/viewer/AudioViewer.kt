package com.xaytag.app.viewer

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xaytag.app.R
import com.xaytag.app.core.formatDuration
import com.xaytag.app.data.Audio
import com.xaytag.app.data.Track
import com.xaytag.app.ui.Hint
import com.xaytag.app.ui.toast
import kotlinx.coroutines.delay

private fun cover(track: Track?): ImageBitmap? = track?.artwork?.let { data ->
    runCatching {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, size)
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / sample > 1200) sample *= 2
        BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()
}

@Composable
private fun position(): Long {
    var now by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Audio.player, Audio.track?.id) {
        while (true) {
            now = Audio.player?.currentPosition ?: 0
            delay(300)
        }
    }
    return now
}

/** [list] leer: nur anzeigen, was gerade läuft (aus der Benachrichtigung oder der Leiste unten). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AudioViewer(list: List<Source>, start: Int, close: () -> Unit) {
    val context = LocalContext.current
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!started && list.isNotEmpty()) Audio.play(context, list, start)
        started = true
    }
    LaunchedEffect(Audio.error) {
        Audio.error?.let {
            toast(context, it)
            Audio.error = null
        }
    }
    val track = Audio.track
    val art = remember(track?.artwork) { cover(track) }
    val now = position()
    var seeking by remember { mutableStateOf<Float?>(null) }
    val length = track?.length ?: 0
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Audio") },
            navigationIcon = { IconButton(close) { Icon(painterResource(R.drawable.back), "Back") } },
            actions = { if (track != null) TextButton({ Audio.stop(); close() }) { Text("Stop") } },
        )
    }) { insets ->
        if (track == null && list.isEmpty()) {
            Box(Modifier.padding(insets)) { Hint("Nothing is playing.") }
            return@Scaffold
        }
        Column(
            Modifier.padding(insets).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.widthIn(max = 380.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(painterResource(R.drawable.music), null, Modifier.size(120.dp), tint = MaterialTheme.colorScheme.primary)
            }
            Text(
                track?.title ?: list.getOrNull(start)?.name.orEmpty(), Modifier.padding(top = 24.dp), style = MaterialTheme.typography.titleLarge,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            )
            Text(track?.artist.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Slider(
                seeking ?: if (length > 0) (now.toFloat() / length).coerceIn(0f, 1f) else 0f, { seeking = it }, Modifier.padding(top = 12.dp),
                onValueChangeFinished = {
                    seeking?.let { Audio.player?.seekTo((it * length).toLong()) }
                    seeking = null
                },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(seeking?.let { (it * length).toLong() } ?: now), style = MaterialTheme.typography.bodySmall)
                Text(formatDuration(length), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                TextButton(Audio::nextSpeed) { Text(Audio.speed.toString().removeSuffix(".0") + "×") }
                IconButton({ Audio.player?.seekToPrevious() }) { Icon(painterResource(R.drawable.skip_previous), "Previous") }
                FilledIconButton(Audio::toggle, Modifier.size(72.dp), shape = RoundedCornerShape(24.dp), colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)) {
                    if (Audio.playing) Icon(painterResource(R.drawable.pause), "Pause", Modifier.size(34.dp))
                    else Icon(painterResource(R.drawable.play), "Play", Modifier.size(34.dp))
                }
                IconButton({ Audio.player?.seekToNext() }, enabled = Audio.hasNext) { Icon(painterResource(R.drawable.skip_next), "Next") }
                IconButton(Audio::toggleRepeat) {
                    Icon(
                        painterResource(R.drawable.repeat), if (Audio.repeat) "Stop repeating" else "Repeat this file",
                        tint = if (Audio.repeat) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Platz am Listenende, damit die Leiste keine Dateien verdeckt. */
val miniPlayerSpace get() = if (Audio.track != null) 150.dp else 0.dp

/** Kleine Leiste im Dateimanager und in der Galerie, solange etwas geladen ist. */
@Composable
fun MiniPlayer(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val track = Audio.track ?: return
    val now = position()
    Surface(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, shadowElevation = 3.dp,
    ) {
        Column(
            Modifier.clickable { context.startActivity(Intent(context, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_PLAYER, true)) },
        ) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.music), null, tint = MaterialTheme.colorScheme.primary)
                Text(track.title, Modifier.weight(1f).padding(horizontal = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(Audio::toggle) {
                    if (Audio.playing) Icon(painterResource(R.drawable.pause), "Pause audio") else Icon(painterResource(R.drawable.play), "Resume audio")
                }
                IconButton(Audio::stop) { Icon(painterResource(R.drawable.close), "Stop audio") }
            }
            if (track.length > 0) LinearProgressIndicator({ (now.toFloat() / track.length).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        }
    }
}
