package com.xaytag.app.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.xaytag.app.MainActivity
import com.xaytag.app.R
import com.xaytag.app.core.CancelledException
import com.xaytag.app.core.Progress
import com.xaytag.app.core.formatSize
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class Running(val title: String, val item: String = "", val done: Long = 0, val total: Long = 0)

/** Führt immer nur einen Vorgang gleichzeitig aus, unabhängig vom offenen Bildschirm. */
object Operations {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _running = MutableStateFlow<Running?>(null)
    val running = _running.asStateFlow()
    private val _finished = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val finished = _finished.asSharedFlow()
    @Volatile private var progress: Progress? = null

    fun cancel() {
        progress?.cancelled = true
    }

    /** [work] liefert die Meldung für den Nutzer. false: es läuft schon etwas. */
    fun start(context: Context, title: String, total: (Progress) -> Long = { 0 }, work: (Progress) -> String): Boolean {
        val app = context.applicationContext
        val state = Running(title)
        if (!_running.compareAndSet(null, state)) return false
        val current = object : Progress() {
            private var done = 0L
            private var item = ""
            private var last = 0L
            var all = 0L
            override fun item(name: String) {
                item = name
                publish(false)
            }
            override fun bytes(count: Long) {
                done += count
                publish(false)
            }
            fun publish(force: Boolean) {
                val now = System.nanoTime()
                if (!force && now - last < 100_000_000) return
                last = now
                _running.value = Running(title, item, done, all)
            }
        }
        progress = current
        scope.launch {
            // Kurze Vorgänge brauchen keine Benachrichtigung.
            val service = launch {
                delay(700)
                runCatching { app.startForegroundService(Intent(app, OperationService::class.java)) }
            }
            val message = try {
                current.all = total(current)
                current.publish(true)
                work(current)
            } catch (_: CancelledException) {
                "Cancelled"
            } catch (e: Exception) {
                e.message ?: "Something went wrong"
            }
            service.cancel()
            progress = null
            _running.value = null
            _finished.emit(message)
        }
        return true
    }
}

class OperationService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(Operations.running.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        scope.launch {
            while (true) {
                val state = Operations.running.value ?: break
                getSystemService(NotificationManager::class.java).notify(1, notification(state))
                delay(500)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    /** Android erlaubt höchstens sechs Stunden am Tag. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Operations.cancel()
        stopSelf()
    }

    private fun notification(state: Running?): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("work", "File operations", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = Notification.Builder(this, "work")
            .setSmallIcon(R.drawable.folder)
            .setContentTitle(state?.title ?: "Working")
            .setContentIntent(open)
            .setOngoing(true)
        if (state != null && state.total > 0) {
            builder.setContentText("${formatSize(state.done)} of ${formatSize(state.total)}")
            builder.setProgress(1000, (state.done * 1000 / state.total).toInt().coerceIn(0, 1000), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }
}

fun plural(count: Int, noun: String) = if (count == 1) "1 $noun" else "$count ${noun}s"

/** Legt alles in den Papierkorb und zählt, was nicht ging. */
fun trashAll(context: Context, files: List<File>, progress: Progress = Progress()): String {
    val bin = TrashBin(context)
    var error: String? = null
    var count = 0
    files.forEach {
        progress.check()
        progress.item(it.name)
        runCatching { bin.put(it) }.onSuccess { count++ }.onFailure { e -> error = e.message }
    }
    return if (error == null) "Moved ${plural(count, "item")} to the trash" else "$count of ${files.size} moved to the trash. $error"
}
