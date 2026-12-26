package com.xaytag.app.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.core.content.edit
import com.xaytag.app.core.Media
import com.xaytag.app.core.timeFromExif
import com.xaytag.app.core.timeFromName
import com.xaytag.app.core.timeFromVideo
import java.io.File
import java.io.IOException

/** Liest Fotos und Videos aus dem Verzeichnis, das Android selbst führt. */
object MediaLibrary {
    val files: Uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
    fun uri(media: Media): Uri = ContentUris.withAppendedId(files, media.id)

    fun load(context: Context): List<Media> {
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.MediaColumns.DURATION, MediaStore.MediaColumns.IS_FAVORITE,
            MediaStore.MediaColumns.DATE_ADDED,
        )
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?,?)")
            putStringArray(
                android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(), MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString()),
            )
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val out = ArrayList<Media>()
        val known = dates(context)
        context.contentResolver.query(files, columns, args, null)?.use { c ->
            while (c.moveToNext()) {
                val file = File(c.getString(1) ?: continue)
                // Beginnt mit Punkt: versteckt, gelöscht oder wird gerade noch geschrieben.
                if (file.name.startsWith(".") || file.parentFile == null) continue
                // Noch nicht eingelesene Dateien haben hier kein Datum.
                val modified = (c.getLong(3) * 1000).takeIf { it > 0 } ?: file.lastModified()
                // Android lässt das Aufnahmedatum leer, wenn die Zeitzone nicht zum Änderungsdatum passt,
                // also bei fast allen kopierten, wiederhergestellten und per WhatsApp erhaltenen Bildern.
                val cached = known.getLong(dateKey(c.getLong(0), modified), -1)
                val time = c.getLong(2).takeIf { it > 0 } ?: timeFromName(file.name, modified) ?: cached.takeIf { it > 0 }
                out += Media(
                    c.getLong(0), file, time ?: modified, modified,
                    c.getInt(4) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO, c.getLong(5), c.getInt(6) == 1,
                    guessed = time == null && cached < 0, added = c.getLong(7) * 1000,
                )
            }
        }
        out.sortWith(compareByDescending<Media> { it.time }.thenByDescending { it.id })
        return out
    }

    private fun dates(context: Context) = context.getSharedPreferences("dates", Context.MODE_PRIVATE)
    private fun dateKey(id: Long, modified: Long) = "$id|$modified"

    /** Liest fehlende Aufnahmedaten aus den Dateien selbst und merkt sie sich. true: es gibt Neues. */
    fun readDates(context: Context, list: List<Media>, check: () -> Unit): Boolean {
        val missing = list.filter { it.guessed }
        missing.chunked(100).forEach { part ->
            check()
            dates(context).edit {
                part.forEach { m ->
                    val time = runCatching {
                        if (m.isVideo) MediaMetadataRetriever().use {
                            it.setDataSource(m.file.path)
                            timeFromVideo(it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
                        } else ExifInterface(m.file).let {
                            timeFromExif(it.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)) ?: timeFromExif(it.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED))
                        }
                    }.getOrNull()
                    putLong(dateKey(m.id, m.modified), time ?: 0)
                }
            }
        }
        return missing.isNotEmpty()
    }

    private fun find(context: Context, file: File): Pair<Uri, Boolean>? {
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DATA}=?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(file.path))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        return context.contentResolver.query(files, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.IS_FAVORITE), args, null)
            ?.use { if (it.moveToFirst()) ContentUris.withAppendedId(files, it.getLong(0)) to (it.getInt(1) == 1) else null }
    }

    fun isFavorite(context: Context, file: File): Boolean = runCatching { find(context, file)?.second }.getOrNull() ?: false

    /** Android merkt sich Favoriten selbst. Die Datei bleibt unverändert. */
    fun setFavorite(context: Context, file: File, favorite: Boolean) {
        val uri = find(context, file)?.first ?: throw IOException("Android doesn't list ${file.name} yet")
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_FAVORITE, if (favorite) 1 else 0) }
        if (context.contentResolver.update(uri, values, null) < 1) throw IOException("Could not change the favorite")
    }
}
