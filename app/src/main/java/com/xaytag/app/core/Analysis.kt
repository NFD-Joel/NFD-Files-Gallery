package com.xaytag.app.core

import java.io.File
import java.security.MessageDigest

data class Usage(val kind: Kind, val size: Long, val count: Int)

data class Analysis(val usage: List<Usage>, val largest: List<Item>, val files: List<Item>, val trash: Long, val vault: Long = 0) {
    val total get() = usage.sumOf { it.size }
}

/** Liest alle sichtbaren Dateien eines Speichers. Der Papierkorb wird getrennt gezählt. */
fun analyze(root: File, progress: Progress = Progress(), top: Int = 200): Analysis {
    val files = ArrayList<Item>()
    var trash = 0L
    var vault = 0L
    root.walkTopDown()
        .onEnter { dir ->
            progress.check()
            if (dir.name == TRASH_DIR) {
                trash += FileOps.totalSize(listOf(dir), progress)
                false
            } else if (dir.name == VAULT_DIR) {
                vault += FileOps.totalSize(listOf(dir), progress)
                false
            } else true
        }
        .forEach {
            if (!it.isFile) return@forEach
            val item = it.toItem()
            // So nennt Android gelöschte Fotos und Videos.
            if (it.name.startsWith(".trashed-")) trash += item.size else files += item
            progress.item(it.parentFile?.name.orEmpty())
        }
    val usage = files.groupBy { it.kind }.map { (kind, list) -> Usage(kind, list.sumOf { it.size }, list.size) }.sortedByDescending { it.size }
    return Analysis(usage, files.sortedByDescending { it.size }.take(top), files, trash, vault)
}

data class DuplicateGroup(val size: Long, val files: List<Item>) {
    val wasted get() = size * (files.size - 1)
}

private const val HEAD = 64 * 1024

private fun hash(file: File, limit: Long, progress: Progress): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(1 shl 18)
        var left = limit
        while (left > 0) {
            progress.check()
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) break
            digest.update(buffer, 0, n)
            progress.bytes(n.toLong())
            left -= n
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * Gleich heißt: der ganze Inhalt stimmt überein. Größe und Dateianfang sparen nur Zeit.
 * Kleine Dateien und versteckte Ordner bleiben außen vor.
 */
fun findDuplicates(files: List<Item>, progress: Progress = Progress(), smallest: Long = 10_000): List<DuplicateGroup> {
    fun split(list: List<Item>, limit: Long): List<List<Item>> = list
        .groupBy { item ->
            progress.item(item.name)
            // Nicht lesbar oder inzwischen geändert: gehört zu keiner Gruppe.
            runCatching { if (item.file.length() == item.size) hash(item.file, limit, progress) else null }
                .onFailure { if (it is CancelledException) throw it }.getOrNull()
        }
        .filter { (key, group) -> key != null && group.size > 1 }.values.toList()

    return files.filter { it.size >= smallest && !it.file.path.contains("/.") }
        .groupBy { it.size }.values.filter { it.size > 1 }
        .flatMap { split(it, HEAD.toLong()) }
        .flatMap { group -> if (group.first().size <= HEAD) listOf(group) else split(group, Long.MAX_VALUE) }
        .map { group -> DuplicateGroup(group.first().size, group.sortedWith(KEEP_FIRST)) }
        .sortedByDescending { it.wasted }
}

/** Zuerst steht, was man eher behält: Kamera-Ordner, dann die älteste Datei, dann der kürzere Pfad. */
private val KEEP_FIRST = compareBy<Item>({ if (it.file.path.contains("/DCIM/")) 0 else 1 }, { it.modified }, { it.file.path.length }, { it.file.path })

/**
 * Letzte Prüfung direkt vor dem Löschen: Von jeder Gruppe muss eine unveränderte Datei übrig bleiben.
 * Liefert nur, was gefahrlos gelöscht werden darf.
 */
fun safeToDelete(groups: List<DuplicateGroup>, chosen: Set<File>): List<File> = groups.flatMap { group ->
    val keep = group.files.filter { it.file !in chosen }
    val stillThere = keep.any { it.file.isFile && it.file.length() == it.size && it.file.lastModified() == it.modified }
    if (stillThere) group.files.map { it.file }.filter { it in chosen } else emptyList()
}
