package com.xaytag.app.core

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

private val NAME_DATE = Regex(
    "(?<!\\d)((?:19|20)\\d{2})[-_.]?(0[1-9]|1[0-2])[-_.]?(0[1-9]|[12]\\d|3[01])" +
        "(?:(?: at |[-_. ])?([01]\\d|2[0-3])[-_.:]?([0-5]\\d)[-_.:]?([0-5]\\d)|(?!\\d))",
)
private val NAME_MILLIS = Regex("(?<!\\d)(1\\d{12})(?!\\d)")
private val WHATSAPP_NUMBER = Regex("-WA(\\d{4,})")

private fun plausible(date: LocalDate) = date.year >= 1990 && date <= LocalDate.now().plusDays(1)

/**
 * Aufnahmezeit aus Dateinamen wie IMG_20231224_153012.jpg oder IMG-20231224-WA0007.jpg.
 * Steht dort nur ein Tag, hilft [modified] bei der Uhrzeit, wenn es derselbe Tag ist.
 */
fun timeFromName(name: String, modified: Long, zone: ZoneId = ZoneId.systemDefault()): Long? {
    NAME_DATE.find(name)?.let { m ->
        val (y, mo, d, h, mi, s) = m.destructured
        val date = runCatching { LocalDate.of(y.toInt(), mo.toInt(), d.toInt()) }.getOrNull()?.takeIf(::plausible) ?: return@let
        if (h.isNotEmpty()) {
            // Pixel-Kameras schreiben die Weltzeit in den Namen.
            val from = if (name.startsWith("PXL_")) ZoneOffset.UTC else zone
            return date.atTime(h.toInt(), mi.toInt(), s.toInt()).atZone(from).toInstant().toEpochMilli()
        }
        if (Instant.ofEpochMilli(modified).atZone(zone).toLocalDate() == date) return modified
        val order = WHATSAPP_NUMBER.find(name)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        return date.atTime(LocalTime.NOON).atZone(zone).toInstant().toEpochMilli() + order.coerceAtMost(9999) * 1000
    }
    return NAME_MILLIS.find(name)?.groupValues?.get(1)?.toLong()
        ?.takeIf { plausible(Instant.ofEpochMilli(it).atZone(zone).toLocalDate()) }
}

/** EXIF "2023:12:24 15:30:12", ohne Zeitzone, also Ortszeit. */
fun timeFromExif(value: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val n = value?.let { Regex("^(\\d{4}):(\\d{2}):(\\d{2}) (\\d{2}):(\\d{2}):(\\d{2})").find(it) }?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
    return runCatching { LocalDateTime.of(n[0], n[1], n[2], n[3], n[4], n[5]) }.getOrNull()
        ?.takeIf { plausible(it.toLocalDate()) }?.atZone(zone)?.toInstant()?.toEpochMilli()
}

/** Aufnahmezeit eines Videos: "20231224T183012.000Z". Ohne Angabe steht dort oft 1904. */
fun timeFromVideo(value: String?): Long? {
    val n = value?.let { Regex("^(\\d{4})(\\d{2})(\\d{2})T(\\d{2})(\\d{2})(\\d{2})").find(it) }?.groupValues?.drop(1)?.map { it.toInt() } ?: return null
    return runCatching { LocalDateTime.of(n[0], n[1], n[2], n[3], n[4], n[5]) }.getOrNull()
        ?.takeIf { plausible(it.toLocalDate()) }?.toInstant(ZoneOffset.UTC)?.toEpochMilli()
}
