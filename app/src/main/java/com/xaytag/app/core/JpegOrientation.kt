package com.xaytag.app.core

import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile

/**
 * Ändert in einer JPEG-Datei nur die zwei Bytes, in denen die Ausrichtung steht.
 * Alles andere bleibt Bit für Bit gleich, auch HDR-Daten und Bewegtbilder von Pixel-Kameras.
 * Liefert die alte Ausrichtung, oder null, wenn die Datei keine solche Angabe hat (dann ist sie unverändert).
 */
fun patchJpegOrientation(file: File, change: (Int) -> Int): Int? = try {
    RandomAccessFile(file, "rw").use { patch(it, change) }
} catch (_: EOFException) {
    // Abgeschnittene Datei. Geschrieben wird erst ganz am Ende, also ist sie noch unverändert.
    null
}

private fun patch(f: RandomAccessFile, change: (Int) -> Int): Int? {
    if (f.length() < 4 || f.readUnsignedShort() != 0xFFD8) return null
    while (f.filePointer + 4 < f.length()) {
        val marker = f.readUnsignedShort()
        if (marker !in 0xFFE0..0xFFEF && marker != 0xFFFE) return null
        val length = f.readUnsignedShort()
        val next = f.filePointer + length - 2
        if (marker == 0xFFE1 && length > 16) {
            val head = ByteArray(6)
            f.readFully(head)
            if (String(head, Charsets.ISO_8859_1) == "Exif\u0000\u0000") return patchTiff(f, f.filePointer, next, change)
        }
        f.seek(next)
    }
    return null
}

private fun patchTiff(f: RandomAccessFile, base: Long, end: Long, change: (Int) -> Int): Int? {
    val little = when (f.readUnsignedShort()) { 0x4949 -> true; 0x4D4D -> false; else -> return null }
    fun u16() = f.readUnsignedShort().let { if (little) (it shr 8) or ((it and 0xFF) shl 8) else it }
    fun u32() = f.readInt().let { if (little) Integer.reverseBytes(it) else it }.toLong() and 0xFFFFFFFFL
    if (u16() != 42) return null
    val ifd = base + u32()
    if (ifd + 2 > end) return null
    f.seek(ifd)
    repeat(u16()) { i ->
        val entry = ifd + 2 + i * 12
        if (entry + 12 > end) return null
        f.seek(entry)
        if (u16() == 0x0112) {
            if (u16() != 3 || u32() != 1L) return null
            val at = f.filePointer
            val old = u16()
            val new = change(old)
            f.seek(at)
            f.writeShort(if (little) (new shl 8) or (new shr 8) else new)
            return old
        }
    }
    return null
}
