package com.xaytag.app.core

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class Conflict { KEEP_BOTH, REPLACE, SKIP }

class CancelledException : IOException("Cancelled")

/** Meldet Fortschritt und fragt nach, ob abgebrochen wurde. */
open class Progress {
    @Volatile var cancelled = false
    open fun item(name: String) {}
    open fun bytes(count: Long) {}
    fun check() {
        if (cancelled) throw CancelledException()
    }
}

const val PART_PREFIX = ".nfdpart-"

object FileOps {
    fun totalSize(files: List<File>, progress: Progress = Progress()): Long =
        files.sumOf { f -> f.walkTopDown().onEnter { progress.check(); true }.filter { it.isFile }.sumOf { it.length() } }

    /** Liefert die neuen Dateien zurück. Das Original bleibt immer unberührt. */
    fun copy(sources: List<File>, target: File, conflict: Conflict, progress: Progress = Progress()): List<File> {
        checkTarget(sources, target)
        val need = totalSize(sources, progress)
        if (need > target.usableSpace) {
            throw IOException("Not enough space: ${formatSize(need)} needed, ${formatSize(target.usableSpace)} free")
        }
        return sources.mapNotNull { copyOne(it, target, conflict, progress).first }
    }

    /** Verschiebt. Muss dafür kopiert werden, wird das Original erst nach vollständiger Kopie gelöscht. */
    fun move(sources: List<File>, target: File, conflict: Conflict, progress: Progress = Progress()): List<File> {
        checkTarget(sources, target)
        return sources.mapNotNull { source ->
            progress.check()
            if (source.parentFile?.canonicalFile == target.canonicalFile) return@mapNotNull source
            val existing = File(target, source.name)
            val dest = when {
                !existing.exists() -> existing
                conflict == Conflict.SKIP -> return@mapNotNull null
                conflict == Conflict.KEEP_BOTH -> freeFile(target, source.name)
                else -> null
            }
            progress.item(source.name)
            if (dest != null && source.renameTo(dest)) return@mapNotNull dest
            if (dest == null && source.isFile && existing.isFile && sameVolume(source, existing)) {
                Files.move(source.toPath(), existing.toPath(), StandardCopyOption.REPLACE_EXISTING)
                return@mapNotNull existing
            }
            val need = totalSize(listOf(source), progress)
            if (need > target.usableSpace) throw IOException("Not enough space for ${source.name}")
            val (copied, complete) = copyOne(source, target, conflict, progress)
            if (complete) deleteForever(source)
            copied
        }
    }

    /** Legt Daten aus einer anderen App ab. null: übersprungen. Erscheint erst, wenn alles da ist. */
    fun receive(name: String, input: () -> java.io.InputStream, dir: File, conflict: Conflict, progress: Progress = Progress()): File? {
        if (!dir.isDirectory) throw IOException("The target folder does not exist")
        progress.check()
        val wanted = File(dir, name)
        if (wanted.exists() && conflict == Conflict.SKIP) return null
        progress.item(name)
        val temp = freeFile(dir, "$PART_PREFIX${name.take(60)}")
        try {
            input().use { from ->
                FileOutputStream(temp).use { to ->
                    val buffer = ByteArray(1 shl 18)
                    while (true) {
                        progress.check()
                        val n = from.read(buffer)
                        if (n < 0) break
                        to.write(buffer, 0, n)
                        progress.bytes(n.toLong())
                    }
                    to.fd.sync()
                }
            }
            val target = if (wanted.isDirectory || wanted.exists() && conflict == Conflict.KEEP_BOTH) freeFile(dir, name) else wanted
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally {
            temp.delete()
        }
    }

    fun rename(file: File, newName: String): File {
        if (!isValidName(newName)) throw IOException("This name is not allowed")
        val target = File(file.parentFile, newName)
        if (target.name == file.name) return file
        if (target.exists()) {
            // Nur Groß- und Kleinschreibung geändert: der Speicher hält beide Namen für dieselbe Datei.
            if (!newName.equals(file.name, ignoreCase = true) || !Files.isSameFile(file.toPath(), target.toPath())) {
                throw IOException("\"$newName\" already exists")
            }
            val temp = freeFile(file.parentFile!!, "$PART_PREFIX$newName")
            if (!file.renameTo(temp)) throw IOException("Could not rename ${file.name}")
            if (!temp.renameTo(target)) {
                temp.renameTo(file)
                throw IOException("Could not rename ${file.name}")
            }
            return target
        }
        if (!file.renameTo(target)) throw IOException("Could not rename ${file.name}")
        return target
    }

    fun createFolder(parent: File, name: String): File {
        if (!isValidName(name)) throw IOException("This name is not allowed")
        val dir = File(parent, name)
        if (dir.exists()) throw IOException("\"$name\" already exists")
        if (!dir.mkdir()) throw IOException("Could not create the folder")
        return dir
    }

    fun createFile(parent: File, name: String): File {
        if (!isValidName(name)) throw IOException("This name is not allowed")
        val file = File(parent, name)
        if (!file.createNewFile()) throw IOException("\"$name\" already exists")
        return file
    }

    fun deleteForever(file: File) {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory) file.listFiles()?.forEach { deleteForever(it) }
        if (!file.delete() && file.exists()) throw IOException("Could not delete ${file.name}")
    }

    /** Ersetzt den Inhalt erst, wenn der neue vollständig auf dem Speicher liegt. */
    fun writeSafely(target: File, content: ByteArray) {
        val temp = freeFile(target.parentFile!!, "$PART_PREFIX${target.name}")
        try {
            FileOutputStream(temp).use {
                it.write(content)
                it.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun checkTarget(sources: List<File>, target: File) {
        if (!target.isDirectory) throw IOException("The target folder does not exist")
        val path = target.canonicalPath
        sources.forEach {
            if (!it.exists()) throw IOException("${it.name} no longer exists")
            val source = it.canonicalPath
            if (it.isDirectory && (path == source || path.startsWith("$source/"))) {
                throw IOException("\"${it.name}\" cannot be put inside itself")
            }
        }
    }

    private fun sameVolume(a: File, b: File): Boolean =
        runCatching { Files.getFileStore(a.toPath()) == Files.getFileStore(b.toPath()) }.getOrDefault(false)

    /** Zweiter Wert: ob wirklich alles kopiert wurde. Nur dann darf beim Verschieben gelöscht werden. */
    private fun copyOne(source: File, dir: File, conflict: Conflict, progress: Progress): Pair<File?, Boolean> {
        progress.check()
        if (Files.isSymbolicLink(source.toPath())) return null to false
        val wanted = File(dir, source.name)
        val sameFile = wanted.exists() && wanted.canonicalPath == source.canonicalPath
        val target = when {
            !wanted.exists() -> wanted
            sameFile || conflict == Conflict.KEEP_BOTH -> freeFile(dir, source.name)
            conflict == Conflict.SKIP -> return null to false
            wanted.isDirectory != source.isDirectory -> freeFile(dir, source.name)
            else -> wanted
        }
        if (source.isDirectory) {
            val children = source.listFiles() ?: throw IOException("Cannot read ${source.name}")
            if (!target.isDirectory && !target.mkdir()) throw IOException("Could not create ${target.name}")
            var complete = true
            children.forEach { if (!copyOne(it, target, conflict, progress).second) complete = false }
            return target to complete
        }
        copyFile(source, target, progress)
        return target to true
    }

    private fun copyFile(source: File, target: File, progress: Progress) {
        progress.item(source.name)
        val temp = freeFile(target.parentFile!!, "$PART_PREFIX${target.name}")
        try {
            FileInputStream(source).use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(1 shl 20)
                    while (true) {
                        progress.check()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        progress.bytes(n.toLong())
                    }
                    output.fd.sync()
                }
            }
            if (temp.length() != source.length()) throw IOException("${source.name} changed while copying")
            temp.setLastModified(source.lastModified())
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }
}
