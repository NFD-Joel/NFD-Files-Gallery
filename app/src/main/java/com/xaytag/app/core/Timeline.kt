package com.xaytag.app.core

import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Ein Foto oder Video, wie Android es führt. */
data class Media(
    val id: Long,
    val file: File,
    val time: Long,
    val modified: Long,
    val isVideo: Boolean,
    val duration: Long = 0,
    val favorite: Boolean = false,
    /** Kein Aufnahmedatum gefunden, [time] ist nur das Änderungsdatum. */
    val guessed: Boolean = false,
    /** Seit wann die Datei auf diesem Handy liegt. */
    val added: Long = 0,
)

enum class MediaFilter { ALL, FAVORITES, VIDEOS, SCREENSHOTS }

fun Media.isScreenshot(): Boolean =
    file.path.contains("/Screenshots/", ignoreCase = true) || file.name.startsWith("Screenshot", ignoreCase = true)

private val CHATS = Regex("(/Android/media/com\\.whatsapp[^/]*|/WhatsApp( Business)?/Media)/", RegexOption.IGNORE_CASE)
private val NOT_LOADED = Regex("/(Sent|Private|\\.[^/]+|[^/]*(Profile Photos|Stickers|WallPaper)[^/]*)/", RegexOption.IGNORE_CASE)

/** Der eigene Speicher von WhatsApp mit allem aus den Chats. Ein Ordner wie "Pictures/WhatsApp" gehört nicht dazu, dort liegt nur bewusst Gespeichertes. */
fun Media.isWhatsApp(): Boolean = CHATS.containsMatchIn(file.path)

/** ALL alles, NEW nur ab einem Tag empfangene und geladene Dateien, NONE nichts aus den Chats. */
enum class WhatsApp { ALL, NEW, NONE }

fun Media.shownFor(mode: WhatsApp, since: Long): Boolean = mode == WhatsApp.ALL || !isWhatsApp() ||
    mode == WhatsApp.NEW && added >= since && !NOT_LOADED.containsMatchIn(file.path)

fun List<Media>.filtered(filter: MediaFilter): List<Media> = when (filter) {
    MediaFilter.ALL -> this
    MediaFilter.FAVORITES -> filter { it.favorite }
    MediaFilter.VIDEOS -> filter { it.isVideo }
    MediaFilter.SCREENSHOTS -> filter { it.isScreenshot() }
}

data class Album(val dir: File, val items: List<Media>)

/** Ein Album pro Ordner, das mit dem neuesten Bild zuerst. [items] muss nach Datum sortiert sein. */
fun albums(items: List<Media>): List<Album> = items.groupBy { it.file.parentFile!! }.map { Album(it.key, it.value) }

sealed interface Cell {
    data class Day(val date: LocalDate) : Cell
    data class Photo(val media: Media) : Cell
}

/** Fügt vor jedem neuen Tag eine Überschrift ein. */
fun timeline(items: List<Media>, zone: ZoneId = ZoneId.systemDefault()): List<Cell> {
    val out = ArrayList<Cell>(items.size + 64)
    var last: LocalDate? = null
    items.forEach {
        val day = Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate()
        if (day != last) out += Cell.Day(day)
        last = day
        out += Cell.Photo(it)
    }
    return out
}

fun formatDuration(ms: Long): String {
    val s = ms.coerceAtLeast(0) / 1000
    val rest = "%02d".format(s % 60)
    return if (s >= 3600) "${s / 3600}:${"%02d".format(s / 60 % 60)}:$rest" else "${s / 60}:$rest"
}
