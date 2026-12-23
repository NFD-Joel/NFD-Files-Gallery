package com.xaytag.app.data

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.xaytag.app.viewer.Source
import com.xaytag.app.viewer.ViewerActivity
import java.io.File

/** Spielt weiter, wenn die App zu oder der Bildschirm aus ist, und zeigt die Steuerung in der Benachrichtigung. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()
        player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        player.setHandleAudioBecomingNoisy(true)
        player.setWakeMode(C.WAKE_MODE_LOCAL)
        player.addListener(object : Player.Listener {
            // Dateien ohne Titel, etwa Sprachnachrichten, zeigen ihren Namen.
            override fun onPlaybackStateChanged(state: Int) = nameIt()
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) = nameIt()
            private fun nameIt() {
                val item = player.currentMediaItem ?: return
                if (player.playbackState != Player.STATE_READY || !player.mediaMetadata.title.isNullOrBlank()) return
                val meta = item.mediaMetadata.buildUpon().setTitle(item.mediaMetadata.extras?.getString(NAME) ?: "Audio").build()
                player.replaceMediaItem(player.currentMediaItemIndex, item.buildUpon().setMediaMetadata(meta).build())
            }
        })
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, ViewerActivity::class.java).putExtra(ViewerActivity.EXTRA_PLAYER, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(object : MediaSession.Callback {
            // Die Adresse geht auf dem Weg zum Dienst verloren und wird hier wieder eingesetzt.
            override fun onAddMediaItems(
                mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
            ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
                if (controller.packageName != packageName) mutableListOf()
                else mediaItems.map { it.buildUpon().setUri(it.requestMetadata.mediaUri).build() }.toMutableList(),
            )
        }).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    /** App aus der Übersicht gewischt: nur beenden, wenn gerade nichts läuft. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        const val NAME = "name"
    }
}

data class Track(val id: String, val title: String, val artist: String?, val artwork: ByteArray?, val length: Long)

/** Zustand der Wiedergabe für alle Bildschirme. Nur vom Hauptthread benutzen. */
object Audio {
    private var stopService: (() -> Unit)? = null
    private var future: ListenableFuture<MediaController>? = null
    var player by mutableStateOf<MediaController?>(null)
        private set
    var track by mutableStateOf<Track?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var repeat by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var hasNext by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) = update(p)
        override fun onPlayerError(e: PlaybackException) {
            error = "This audio file can't be played"
        }
    }

    private fun update(p: Player) {
        val item = p.currentMediaItem
        val meta = p.mediaMetadata
        track = item?.let {
            Track(
                it.mediaId, meta.title?.toString()?.ifBlank { null } ?: it.mediaMetadata.extras?.getString(PlaybackService.NAME) ?: "Audio",
                meta.artist?.toString()?.ifBlank { null }, meta.artworkData, p.duration.takeIf { d -> d != C.TIME_UNSET } ?: 0,
            )
        }
        playing = p.isPlaying
        repeat = p.repeatMode == Player.REPEAT_MODE_ONE
        speed = p.playbackParameters.speed
        hasNext = p.hasNextMediaItem()
    }

    private fun id(source: Source) = source.file?.path ?: source.uri.toString()

    /** Läuft [index] schon, geht es ohne Unterbrechung weiter. */
    fun play(context: Context, sources: List<Source>, index: Int) {
        val app = context.applicationContext
        val items = sources.map { s ->
            MediaItem.Builder().setMediaId(id(s))
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(s.file?.let(Uri::fromFile) ?: s.uri).build())
                .setMediaMetadata(
                    MediaMetadata.Builder().setExtras(android.os.Bundle().apply { putString(PlaybackService.NAME, File(s.name).nameWithoutExtension) }).build(),
                ).build()
        }
        connect(app) { p ->
            if (p.currentMediaItem?.mediaId != items[index].mediaId || p.playbackState == Player.STATE_IDLE) {
                p.setMediaItems(items, index, 0)
                p.prepare()
            } else if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            p.play()
        }
    }

    private fun connect(app: Context, then: (MediaController) -> Unit) {
        player?.takeIf { it.isConnected }?.let { return then(it) }
        future?.let { MediaController.releaseFuture(it) }
        stopService = { app.stopService(Intent(app, PlaybackService::class.java)) }
        val next = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        future = next
        next.addListener({
            if (future !== next) return@addListener
            runCatching { next.get() }.onSuccess {
                player = it
                it.addListener(listener)
                then(it)
            }.onFailure { error = "Could not start the player" }
        }, ContextCompat.getMainExecutor(app))
    }

    fun toggle() {
        val p = player ?: return
        if (p.isPlaying) p.pause()
        else {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        }
    }

    fun toggleRepeat() {
        player?.let { it.repeatMode = if (repeat) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE }
    }

    fun nextSpeed() {
        val steps = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)
        player?.setPlaybackSpeed(steps[(steps.indexOf(speed) + 1) % steps.size])
    }

    fun stop() {
        player?.run {
            removeListener(listener)
            stop()
            clearMediaItems()
        }
        future?.let { MediaController.releaseFuture(it) }
        // Ohne das bliebe der Dienst nach dem Stoppen im Speicher.
        stopService?.invoke()
        stopService = null
        future = null
        player = null
        track = null
        playing = false
    }
}
