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
import com.xaytag.app.core.Item
import com.xaytag.app.core.Kind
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
    fun cached(item: Item): Bitmap? = cache.get(key(item))

    suspend fun load(item: Item): Bitmap? = cached(item) ?: withContext(Dispatchers.IO) {
        limit.withPermit {
            runCatching {
                val size = Size(384, 384)
                when (item.kind) {
                    Kind.IMAGE -> ThumbnailUtils.createImageThumbnail(item.file, size, null)
                    Kind.VIDEO -> ThumbnailUtils.createVideoThumbnail(item.file, size, null)
                    else -> null
                }
            }.getOrNull()?.also { cache.put(key(item), it) }
        }
    }
}

@Composable
fun thumbnail(item: Item): State<ImageBitmap?> =
    produceState(Thumbs.cached(item)?.asImageBitmap(), item) {
        value = if (item.kind == Kind.IMAGE || item.kind == Kind.VIDEO) Thumbs.load(item)?.asImageBitmap() else null
    }
