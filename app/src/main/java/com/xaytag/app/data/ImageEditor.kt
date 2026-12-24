package com.xaytag.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.media.ExifInterface
import android.media.MediaScannerConnection
import com.xaytag.app.core.CropRect
import com.xaytag.app.core.Drawn
import com.xaytag.app.core.PhotoEdit
import com.xaytag.app.core.Shape
import com.xaytag.app.core.PART_PREFIX
import com.xaytag.app.core.freeFile
import com.xaytag.app.core.patchJpegOrientation
import com.xaytag.app.core.rotatedOrientation
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Ergebnis: [file] ist die gespeicherte Datei, [message] die Meldung dazu. */
data class Edited(val file: File, val message: String)

object ImageEditor {
    private val TAGS = listOf(
        "DateTime", "DateTimeOriginal", "DateTimeDigitized", "OffsetTime", "OffsetTimeOriginal", "OffsetTimeDigitized",
        "SubSecTime", "SubSecTimeOriginal", "SubSecTimeDigitized", "Make", "Model", "FNumber", "ExposureTime", "FocalLength",
        "PhotographicSensitivity", "ISOSpeedRatings", "Flash", "WhiteBalance", "GPSLatitude", "GPSLatitudeRef", "GPSLongitude",
        "GPSLongitudeRef", "GPSAltitude", "GPSAltitudeRef", "GPSTimeStamp", "GPSDateStamp",
    )

    private fun mime(file: File): String {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return options.outMimeType ?: throw IOException("This picture can't be edited")
    }

    /** Dreht die Datei selbst, damit sie überall gedreht erscheint. */
    suspend fun rotate(context: Context, file: File, turns: Int): Edited {
        val by = Math.floorMod(turns, 4)
        if (by == 0) return Edited(file, "Nothing to save")
        return when (mime(file)) {
            "image/jpeg" -> {
                replace(context, file) { temp ->
                    file.copyTo(temp, overwrite = true)
                    // Verlustfrei: nur die Angabe zur Ausrichtung ändert sich.
                    if (patchJpegOrientation(temp) { rotatedOrientation(it, by) } == null) ExifInterface(temp).apply {
                        val old = getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
                        setAttribute(ExifInterface.TAG_ORIENTATION, rotatedOrientation(old, by).toString())
                        saveAttributes()
                    }
                }
                Edited(file, "Rotation saved")
            }
            "image/png", "image/webp" -> {
                replace(context, file) { temp -> encode(context, file, temp, PhotoEdit(by), mime(file)) }
                Edited(file, "Rotation saved")
            }
            else -> {
                val copy = crop(context, file, CropRect(), by, false, "rotated")
                Edited(copy.file, "Android can't change this format. Saved a rotated JPEG as ${copy.file.name}")
            }
        }
    }

    /** [rect] gilt für das schon gedrehte Bild. */
    suspend fun crop(context: Context, file: File, rect: CropRect, turns: Int, replace: Boolean, suffix: String = "cropped"): Edited =
        edit(context, file, PhotoEdit(turns, rect.beforeTurns(turns)), replace, suffix)

    suspend fun edit(context: Context, file: File, edit: PhotoEdit, replace: Boolean, suffix: String = "edited"): Edited {
        if (replace && edit.onlyTurned) return rotate(context, file, edit.turns)
        val type = mime(file)
        val keepsType = type == "image/jpeg" || type == "image/png" || type == "image/webp"
        val dir = file.parentFile!!
        if (replace && keepsType) {
            val temp = freeFile(dir, "$PART_PREFIX${file.name}")
            try {
                encode(context, file, temp, edit, type)
                keepDate(file, temp)
                val favorite = MediaLibrary.isFavorite(context, file)
                // Das Original bleibt 30 Tage im Papierkorb.
                TrashBin(context).put(file)
                val target = freeFile(dir, file.name)
                if (!temp.renameTo(target)) throw IOException("Could not save. The original is in the trash.")
                publish(context, target, favorite)
                return Edited(target, "Saved. The original is in the trash")
            } finally {
                temp.delete()
            }
        }
        val extension = if (keepsType) file.extension else "jpg"
        val temp = freeFile(dir, "$PART_PREFIX${file.nameWithoutExtension}.$extension")
        try {
            encode(context, file, temp, edit, if (keepsType) type else "image/jpeg")
            keepDate(file, temp)
            val target = freeFile(dir, "${file.nameWithoutExtension}_$suffix.$extension")
            if (!temp.renameTo(target)) throw IOException("Could not save the picture")
            publish(context, target, false)
            return Edited(target, "Saved as ${target.name}")
        } finally {
            temp.delete()
        }
    }

    /** Erst fertig schreiben und prüfen, dann in einem Schritt austauschen. */
    private suspend fun replace(context: Context, file: File, write: (File) -> Unit) {
        val temp = freeFile(file.parentFile!!, "$PART_PREFIX${file.name}")
        try {
            write(temp)
            val check = BitmapFactory.Options().apply { inSampleSize = 16 }
            if (BitmapFactory.decodeFile(temp.path, check) == null) throw IOException("Could not save the picture")
            keepDate(file, temp)
            val favorite = MediaLibrary.isFavorite(context, file)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            publish(context, file, favorite)
        } finally {
            temp.delete()
        }
    }

    /** Eine Sekunde später: die Reihenfolge bleibt, und Android merkt trotzdem, dass sich etwas geändert hat. */
    private fun keepDate(from: File, to: File) {
        to.setLastModified(from.lastModified() / 1000 * 1000 + 1000)
    }

    private suspend fun publish(context: Context, file: File, favorite: Boolean) {
        withTimeoutOrNull(8000) {
            suspendCancellableCoroutine { c ->
                MediaScannerConnection.scanFile(context, arrayOf(file.path), null) { _, _ -> if (c.isActive) c.resume(Unit) }
            }
        }
        if (favorite) runCatching { MediaLibrary.setFavorite(context, file, true) }
    }

    private fun encode(context: Context, source: File, target: File, edit: PhotoEdit, type: String) {
        val part = edit.crop
        val turns = edit.turns
        val paints = edit.marks.isNotEmpty() || !edit.tone.isPlain
        try {
            var longest = 1f
            var left = 0
            var top = 0
            var bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(source)) { decoder, info, _ ->
                if (info.isAnimated) throw IOException("Animated pictures can't be edited")
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                longest = maxOf(w, h).toFloat()
                decoder.isMutableRequired = paints
                if (!part.isFull) {
                    val l = (part.left * w).toInt().coerceIn(0, w - 1)
                    val t = (part.top * h).toInt().coerceIn(0, h - 1)
                    left = l
                    top = t
                    decoder.crop = Rect(l, t, Math.round(part.right * w).coerceIn(l + 1, w), Math.round(part.bottom * h).coerceIn(t + 1, h))
                }
            }
            if (paints) {
                // Die Helligkeitskarte von HDR-Fotos passt nicht mehr zu dem, was darübergemalt wird.
                if (android.os.Build.VERSION.SDK_INT >= 34) bitmap.gainmap = null
                val hidden = edit.marks.filterIsInstance<Drawn>().filter { it.shape == Shape.HIDE }.associateWith { PhotoPainter.blocks(bitmap, it, longest, left, top) }
                PhotoPainter.tint(bitmap, edit.tone)
                val canvas = Canvas(bitmap)
                canvas.translate(-left.toFloat(), -top.toFloat())
                PhotoPainter(context).draw(canvas, edit.marks, longest, edit.tone) { hidden[it] }
            }
            if (Math.floorMod(turns, 4) != 0) {
                bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(turns % 4 * 90f) }, false)
            }
            FileOutputStream(target).use { out ->
                val ok = when (type) {
                    "image/png" -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    "image/webp" -> bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 96, out)
                    else -> bitmap.compress(Bitmap.CompressFormat.JPEG, 96, out)
                }
                out.fd.sync()
                if (!ok) throw IOException("Could not save the picture")
            }
        } catch (_: OutOfMemoryError) {
            throw IOException("This picture is too large to edit on this phone")
        }
        // Aufnahmedatum, Ort und Kamera übernehmen. Die Pixel liegen schon richtig, also ohne Ausrichtung.
        if (type == "image/jpeg") runCatching {
            val old = ExifInterface(source)
            ExifInterface(target).apply {
                TAGS.forEach { tag -> old.getAttribute(tag)?.let { setAttribute(tag, it) } }
                setAttribute(ExifInterface.TAG_ORIENTATION, "1")
                saveAttributes()
            }
        }
    }
}
