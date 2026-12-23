package com.xaytag.app.data

import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.util.LruCache
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import com.xaytag.app.core.Item
import com.xaytag.app.core.Kind
import com.xaytag.app.core.Media
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

object Thumbs {
    private val limit = Semaphore(4)
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount / 1024
    }

    private fun key(item: Item) = "${item.file.path}|${item.modified}|${item.size}"
    fun clear() = cache.evictAll()
    fun cached(key: String): Bitmap? = cache.get(key)
    fun cached(item: Item): Bitmap? = cached(key(item))

    suspend fun load(key: String, create: () -> Bitmap?): Bitmap? = cached(key) ?: withContext(Dispatchers.IO) {
        limit.withPermit { runCatching(create).getOrNull()?.also { cache.put(key, it) } }
    }

    suspend fun load(item: Item): Bitmap? = load(key(item)) {
        val size = Size(384, 384)
        when (item.kind) {
            Kind.IMAGE -> ThumbnailUtils.createImageThumbnail(item.file, size, null)
            Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(item.file, size, null)
            else -> null
        }
    }
}

private fun Thumbs.key(media: Media) = "m${media.id}|${media.modified}"

/** Für die Galerie: Android hält diese Vorschaubilder schon fertig bereit. */
@Composable
fun mediaThumbnail(media: Media): State<ImageBitmap?> {
    val context = LocalContext.current
    return produceState(Thumbs.cached(Thumbs.key(media))?.asImageBitmap(), media.id, media.modified) {
        value = Thumbs.load(Thumbs.key(media)) {
            runCatching { context.contentResolver.loadThumbnail(MediaLibrary.uri(media), Size(384, 384), null) }
                .getOrElse {
                    if (media.isVideo) ThumbnailUtils.createVideoThumbnail(media.file, Size(384, 384), null)
                    else ThumbnailUtils.createImageThumbnail(media.file, Size(384, 384), null)
                }
        }?.asImageBitmap()
    }
}

@Composable
fun thumbnail(item: Item): State<ImageBitmap?> =
    produceState(Thumbs.cached(item)?.asImageBitmap(), item) {
        value = if (item.kind == Kind.IMAGE || item.kind == Kind.VIDEO) Thumbs.load(item)?.asImageBitmap() else null
    }
