package com.xaytag.app.core

import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.UUID

const val TRASH_DIR = ".NFDTrash"

data class TrashEntry(val id: String, val content: File, val original: File, val deletedAt: Long)

/**
 * Papierkorb eines Speichers. Er liegt auf demselben Speicher, damit Löschen nur ein Umbenennen ist.
 * Aufbau: .NFDTrash/<id>/info und .NFDTrash/<id>/content/<Name>
 */
class Trash(private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private val dir = File(root, TRASH_DIR)

    fun put(file: File): TrashEntry {
        val path = file.canonicalPath
        if (path == root.canonicalPath || path == dir.canonicalPath || path.startsWith(dir.canonicalPath + "/")) {
            throw IOException("${file.name} cannot be moved to the trash")
        }
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create the trash")
        File(dir, ".nomedia").createNewFile()
        val slot = File(dir, UUID.randomUUID().toString())
        val content = File(slot, "content")
        if (!content.mkdirs()) throw IOException("Could not create the trash")
        val time = now()
        val info = Properties().apply {
            setProperty("path", file.absolutePath)
            setProperty("time", time.toString())
        }
        File(slot, "info").writer().use { info.store(it, null) }
        val target = File(content, file.name)
        if (!file.renameTo(target)) {
            slot.deleteRecursively()
            throw IOException("Could not move ${file.name} to the trash")
        }
        return TrashEntry(slot.name, target, file, time)
    }

    fun list(): List<TrashEntry> = dir.listFiles().orEmpty().mapNotNull { slot ->
        val content = File(slot, "content").listFiles()?.firstOrNull() ?: return@mapNotNull null
        val info = Properties()
        runCatching { File(slot, "info").reader().use { info.load(it) } }
        val original = info.getProperty("path")?.let(::File) ?: File(root, content.name)
        // Ohne lesbares Datum nie automatisch löschen.
        TrashEntry(slot.name, content, original, info.getProperty("time")?.toLongOrNull() ?: Long.MAX_VALUE)
    }.sortedByDescending { it.deletedAt }

    fun restore(entry: TrashEntry): File {
        val parent = entry.original.parentFile ?: root
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Could not create ${parent.name}")
        val target = freeFile(parent, entry.original.name)
        if (!entry.content.renameTo(target)) throw IOException("Could not restore ${entry.original.name}")
        File(dir, entry.id).deleteRecursively()
        return target
    }

    fun purge(entry: TrashEntry) = FileOps.deleteForever(File(dir, entry.id))

    /** Löscht endgültig, was älter als [days] Tage ist. */
    fun purgeOld(days: Int) {
        val limit = now() - days * 86_400_000L
        list().filter { it.deletedAt < limit }.forEach { runCatching { purge(it) } }
    }
}
