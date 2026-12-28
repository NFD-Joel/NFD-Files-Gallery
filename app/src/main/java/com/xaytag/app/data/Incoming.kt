package com.xaytag.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import com.xaytag.app.core.incomingName
import java.io.IOException
import java.io.InputStream

/** Eine Datei, die eine andere App geteilt hat und die noch einen Ordner sucht. */
class Incoming(val name: String, val size: Long, val open: () -> InputStream)

/** Liest, was geteilt wurde. Nur content-Adressen, die andere App muss die Datei selbst freigeben. */
fun readShared(context: Context, intent: Intent): List<Incoming> {
    val uris = if (intent.action == Intent.ACTION_SEND_MULTIPLE) IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
    else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
    val resolver = context.contentResolver
    val files = uris.filterNotNull().distinct().filter { it.scheme == "content" && it.authority?.substringAfter('@')?.startsWith(context.packageName) != true }.mapNotNull { uri ->
        runCatching {
            var name: String? = null
            var size = 0L
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst()) {
                        name = it.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { c -> c >= 0 }?.let(it::getString)
                        size = it.getColumnIndex(OpenableColumns.SIZE).takeIf { c -> c >= 0 }?.let(it::getLong) ?: 0
                    }
                }
            }
            val type = resolver.getType(uri) ?: intent.type
            Incoming(incomingName(name ?: uri.lastPathSegment, type?.let(MimeTypeMap.getSingleton()::getExtensionFromMimeType)), maxOf(0, size)) { resolver.openInputStream(uri) ?: throw IOException("The other app no longer shares this file") }
        }.getOrNull()
    }
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
    if (uris.isNotEmpty() || text.isNullOrBlank()) return files
    val bytes = text.toByteArray()
    val title = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.takeIf { it.isNotBlank() }?.take(80)?.replace('.', ' ') ?: "Shared text"
    return listOf(Incoming(incomingName(title, "txt"), bytes.size.toLong()) { bytes.inputStream() })
}
