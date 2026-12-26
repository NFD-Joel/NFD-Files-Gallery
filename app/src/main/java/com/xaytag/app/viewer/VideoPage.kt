package com.xaytag.app.viewer

import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.xaytag.app.R
import com.xaytag.app.core.formatDuration
import com.xaytag.app.core.toItem
import com.xaytag.app.data.Thumbs
import com.xaytag.app.data.VaultDataSource
import com.xaytag.app.ui.ZoomBox
import com.xaytag.app.ui.openElsewhere
import kotlinx.coroutines.delay

/** [active]: nur die sichtbare Seite hält einen Player, sonst reicht das Vorschaubild. */
@OptIn(UnstableApi::class)
@Composable
fun VideoPage(source: Source, active: Boolean, autoplay: Boolean, bars: Boolean, close: () -> Unit, onTap: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var firstFrame by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(0f) }
    var length by remember { mutableLongStateOf(0L) }
    var position by remember { mutableLongStateOf(0L) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    val thumb by produceState<ImageBitmap?>(null, source) {
        value = (source.vault?.let { it.store.thumb(it) } ?: source.file?.let { Thumbs.load(it.toItem()) })?.asImageBitmap()
    }

    DisposableEffect(active, source) {
        if (!active) return@DisposableEffect onDispose {}
        val builder = ExoPlayer.Builder(context).setSeekParameters(SeekParameters.CLOSEST_SYNC)
        source.vault?.let { entry -> builder.setMediaSourceFactory(DefaultMediaSourceFactory(DataSource.Factory { VaultDataSource(entry) })) }
        val p = builder.build()
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        p.setHandleAudioBecomingNoisy(true)
        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playing = isPlaying
                view.keepScreenOn = isPlaying
            }
            override fun onPlaybackStateChanged(state: Int) {
                ended = state == Player.STATE_ENDED
                if (state == Player.STATE_READY) length = p.duration.coerceAtLeast(0)
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) ratio = size.width * size.pixelWidthHeightRatio / size.height
            }
            override fun onRenderedFirstFrame() {
                firstFrame = true
            }
            override fun onPlayerError(error: PlaybackException) {
                failed = true
            }
        })
        p.setMediaItem(MediaItem.fromUri(source.vault?.let { Uri.fromParts("vault", it.name, null) } ?: source.file?.let(Uri::fromFile) ?: source.uri!!))
        p.playWhenReady = autoplay
        p.prepare()
        player = p
        onDispose {
            player = null
            firstFrame = false
            playing = false
            view.keepScreenOn = false
            p.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player?.pause() }
    LaunchedEffect(player) {
        while (true) {
            player?.let { position = it.currentPosition }
            delay(200)
        }
    }
    fun toggle() {
        val p = player ?: return
        if (ended) p.seekTo(0)
        if (p.isPlaying) p.pause() else p.play()
    }

    // Der Regler unten liegt außerhalb, damit Spulen nichts verschiebt.
    Box(Modifier.fillMaxSize()) {
        ZoomBox(close, onTap = onTap, over = {
            when {
                failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("This video can't be played.", color = Color.White)
                    source.file?.let { f -> TextButton({ openElsewhere(context, f) }) { Text("Open with another app") } }
                }
                !playing && bars -> IconButton(::toggle, Modifier.align(Alignment.Center).size(76.dp).background(Color(0x99000000), CircleShape)) {
                    Icon(painterResource(R.drawable.play), "Play", Modifier.size(48.dp), tint = Color.White)
                }
            }
        }) {
            val p = player
            if (p != null && !failed) AndroidView(
                factory = { TextureView(it) },
                modifier = if (ratio > 0) Modifier.aspectRatio(ratio) else Modifier.fillMaxSize(),
                update = { p.setVideoTextureView(it) },
            )
            if (!firstFrame && !failed) thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        }
        if (bars && !failed && length > 0) Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = if (source.file != null) 78.dp else 12.dp).fillMaxWidth()
                .background(Color(0x99000000)).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(::toggle) {
                if (playing) Icon(painterResource(R.drawable.pause), "Pause", tint = Color.White)
                else Icon(painterResource(R.drawable.play), "Resume", tint = Color.White)
            }
            Text(formatDuration(seeking?.let { (it * length).toLong() } ?: position), color = Color.White)
            Slider(
                seeking ?: (position.toFloat() / length).coerceIn(0f, 1f),
                {
                    seeking = it
                    player?.seekTo((it * length).toLong())
                },
                Modifier.weight(1f).padding(horizontal = 10.dp),
                onValueChangeFinished = { seeking = null },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color(0x66FFFFFF)),
            )
            Text(formatDuration(length), color = Color.White)
        }
    }
}
