package com.xaytag.app.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object Zip {
    private const val RESERVE = 50_000_000L

    fun pack(sources: List<File>, target: File, progress: Progress = Progress()): File {
        val temp = freeFile(target.parentFile!!, "$PART_PREFIX${target.name}")
        try {
            ZipOutputStream(FileOutputStream(temp).buffered(1 shl 16)).use { zip ->
                sources.forEach { add(zip, it, it.name, progress) }
            }
            val free = freeFile(target.parentFile!!, target.name)
            if (!temp.renameTo(free)) throw IOException("Could not create ${target.name}")
            return free
        } finally {
            temp.delete()
        }
    }

    private fun add(zip: ZipOutputStream, file: File, path: String, progress: Progress) {
        progress.check()
        if (java.nio.file.Files.isSymbolicLink(file.toPath())) return
        if (file.isDirectory) {
            zip.putNextEntry(ZipEntry("$path/").apply { time = file.lastModified() })
            zip.closeEntry()
            val children = file.listFiles() ?: throw IOException("Cannot read ${file.name}")
            children.sortedBy { it.name }.forEach { add(zip, it, "$path/${it.name}", progress) }
            return
        }
        progress.item(file.name)
        zip.putNextEntry(ZipEntry(path).apply { time = file.lastModified() })
        FileInputStream(file).use { copy(it, zip, progress) {} }
        zip.closeEntry()
    }

    /** Entpackt immer in einen neuen Ordner. Überschreibt nichts und schreibt nie außerhalb davon. */
    fun unpack(archive: File, parent: File, progress: Progress = Progress()): File {
        val name = archive.name.substringBeforeLast('.').ifEmpty { "Archive" }
        val target = freeFile(parent, name)
        open(archive).use { zip ->
            if (!target.mkdir()) throw IOException("Could not create $name")
            try {
                val base = target.canonicalPath + "/"
                for (entry in zip.entries()) {
                    progress.check()
                    val parts = entry.name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
                    if (parts.isEmpty()) continue
                    if (parts.any { it == ".." }) throw IOException("Unsafe path in archive: ${entry.name}")
                    val file = File(target, parts.joinToString("/") { cleanName(it) })
                    if (!(file.canonicalPath + "/").startsWith(base)) throw IOException("Unsafe path in archive: ${entry.name}")
                    if (entry.isDirectory) {
                        file.mkdirs()
                        continue
                    }
                    progress.item(file.name)
                    file.parentFile!!.mkdirs()
                    val free = freeFile(file.parentFile!!, file.name)
                    var sinceCheck = 0L
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(free).use { out ->
                            copy(input, out, progress) { n ->
                                sinceCheck += n
                                if (sinceCheck > 8_000_000) {
                                    sinceCheck = 0
                                    if (target.usableSpace < RESERVE) throw IOException("Not enough space to unpack")
                                }
                            }
                        }
                    }
                    if (entry.time > 0) free.setLastModified(entry.time)
                }
            } catch (e: Exception) {
                target.deleteRecursively()
                throw e
            }
        }
        return target
    }

    private fun open(archive: File): ZipFile = try {
        ZipFile(archive)
    } catch (first: Exception) {
        // Ältere Windows-Archive speichern Umlaute nicht als UTF-8.
        runCatching { ZipFile(archive, Charset.forName("IBM437")) }.getOrNull()
            ?: throw IOException("Cannot open this archive: ${first.message}")
    }

    private inline fun copy(input: java.io.InputStream, out: java.io.OutputStream, progress: Progress, each: (Int) -> Unit) {
        val buffer = ByteArray(1 shl 16)
        while (true) {
            progress.check()
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            each(n)
            progress.bytes(n.toLong())
        }
    }
}
