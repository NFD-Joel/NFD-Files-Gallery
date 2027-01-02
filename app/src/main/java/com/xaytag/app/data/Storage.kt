package com.xaytag.app.data

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.content.ContentResolver
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.xaytag.app.core.Kind
import com.xaytag.app.core.Trash
import com.xaytag.app.core.extension
import com.xaytag.app.core.kindOf
import java.io.File
import java.io.IOException

data class Volume(val name: String, val root: File)

fun hasAllFiles(): Boolean = Environment.isExternalStorageManager()

fun volumes(context: Context): List<Volume> =
    context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { v ->
        v.directory?.takeIf { v.state == Environment.MEDIA_MOUNTED }
            ?.let { Volume(if (v.isPrimary) "Internal storage" else v.getDescription(context), it) }
    }

fun mimeOf(file: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension(file.name)) ?: "application/octet-stream"

fun shareUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

fun shareIntent(context: Context, files: List<File>): Intent {
    val uris = files.map { shareUri(context, it) }
    val types = files.map(::mimeOf).distinct()
    val type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.setType(type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(null, uris[0]).apply {
        uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) }
    }
    // Sich selbst nicht anbieten, dafür gibt es Kopieren
    return Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(context, "com.xaytag.app.SaveHere"), android.content.ComponentName(context, "com.xaytag.app.SaveToGallery")))
}

/** Meldet Änderungen an Android, damit Galerie-Apps und Immich sie sofort sehen. */
fun rescan(context: Context, files: List<File>) {
    val paths = files.flatMap { f -> if (f.isDirectory) f.walkTopDown().filter { it.isFile }.take(2000).toList() else listOf(f) }
    if (paths.isNotEmpty()) MediaScannerConnection.scanFile(context, paths.map { it.path }.toTypedArray(), null, null)
}

data class SystemTrashItem(val uri: Uri, val name: String, val folder: String, val expires: Long)

/**
 * Fotos und Videos kommen in den Papierkorb von Android, alles andere in den eigenen.
 * Nur so erkennen Immich und andere Galerien, dass ein Foto gelöscht wurde.
 */
class TrashBin(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)

    fun trashOf(file: File): Trash {
        val root = volumes(context).map { it.root }.firstOrNull { file.path.startsWith(it.path + "/") }
            ?: throw IOException("${file.name} is not on a known storage")
        return Trash(root)
    }

    fun put(file: File) {
        val media = kindOf(file.name).let { it == Kind.IMAGE || it == Kind.VIDEO }
        if (media && file.isFile && !file.name.startsWith(".")) {
            val uri = findMedia(file)
            // Frisch kopierte Dateien gelten in Android noch als unfertig und fehlen sonst im Papierkorb.
            if (uri != null) runCatching { resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null) }
            if (setTrashed(uri, true) && !file.exists()) return
        }
        if (file.exists()) trashOf(file).put(file)
    }

    private fun findMedia(file: File): Uri? = runCatching {
        resolver.query(files, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DATA}=?", arrayOf(file.canonicalPath), null)
            ?.use { if (it.moveToFirst()) ContentUris.withAppendedId(files, it.getLong(0)) else null }
    }.getOrNull()

    private fun setTrashed(uri: Uri?, trashed: Boolean): Boolean = uri != null && runCatching {
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0) }, null) > 0
    }.getOrDefault(false)

    fun systemItems(): List<SystemTrashItem> = runCatching {
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val columns = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_EXPIRES,
        )
        resolver.query(files, columns, args, null)?.use { c ->
            generateSequence { if (c.moveToNext()) c else null }.map {
                val name = it.getString(1).orEmpty().replace(Regex("^\\.trashed-\\d+-"), "")
                SystemTrashItem(ContentUris.withAppendedId(files, it.getLong(0)), name, it.getString(2).orEmpty(), it.getLong(3) * 1000)
            }.toList()
        }
    }.getOrNull().orEmpty().sortedByDescending { it.expires }

    fun restore(item: SystemTrashItem) {
        if (!setTrashed(item.uri, false)) throw IOException("Could not restore ${item.name}")
    }

    fun purge(item: SystemTrashItem) {
        if (resolver.delete(item.uri, null) < 1) throw IOException("Could not delete ${item.name}")
    }
}

/** Datei hinter einer Adresse aus einer anderen App. [pending]: die Kamera schreibt das Foto noch. */
data class Resolved(val file: File?, val pending: Boolean)

fun resolveUri(context: Context, uri: Uri): Resolved {
    if (uri.scheme == ContentResolver.SCHEME_FILE) return Resolved(uri.path?.let(::File)?.takeIf { it.canRead() }, false)
    if (uri.authority != MediaStore.AUTHORITY || !hasAllFiles()) return Resolved(null, false)
    return runCatching {
        val args = Bundle().apply { putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE) }
        val columns = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.IS_PENDING)
        context.contentResolver.query(uri, columns, args, null)?.use {
            if (!it.moveToFirst()) return@use null
            val file = it.getString(0)?.let(::File)?.takeIf { f -> f.canRead() }
            // Auch fertige, aber noch nicht eingelesene Dateien gelten als pending. Nur dieser Name heißt: wird noch geschrieben.
            Resolved(file, it.getInt(1) == 1 && (file == null || file.name.startsWith(".pending-")))
        }
    }.getOrNull() ?: Resolved(null, false)
}

fun displayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File"

val canAskNotifications: Boolean get() = Build.VERSION.SDK_INT >= 33
