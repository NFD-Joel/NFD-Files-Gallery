package com.xaytag.app.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Environment
import com.xaytag.app.core.Conflict
import com.xaytag.app.core.FileOps
import com.xaytag.app.core.Progress
import com.xaytag.app.core.isValidName
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Ein Album ist ein echter Ordner in "Pictures". So sehen es auch andere Apps, und es bleibt nach einer Neuinstallation. */
object Albums {
    /** Hier liegt, was in kein Album soll. */
    val home: File get() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)

    /** Ordner, die Kamera, Bildschirmfotos oder andere Apps brauchen, lassen sich nicht umbenennen oder löschen. */
    fun isOwn(dir: File, prefs: Prefs) = dir in prefs.albums || dir.parentFile == home && dir.name !in setOf("Screenshots", "Camera", ".thumbnails")

    fun create(prefs: Prefs, name: String): File {
        val clean = name.trim()
        if (!isValidName(clean) || clean.startsWith(".")) throw IOException("This name is not allowed")
        home.mkdirs()
        val dir = File(home, clean)
        if (!dir.isDirectory) FileOps.createFolder(home, clean)
        prefs.albums = (prefs.albums + dir).distinct()
        return dir
    }

    fun rename(context: Context, prefs: Prefs, dir: File, name: String): File {
        val clean = name.trim()
        if (clean.startsWith(".")) throw IOException("This name is not allowed")
        val marked = dir.listFiles().orEmpty().filter { MediaLibrary.isFavorite(context, it) }.map { it.name }
        val old = dir.listFiles().orEmpty().toList()
        val new = FileOps.rename(dir, clean)
        prefs.albums = prefs.albums.map { if (it == dir) new else it }
        prefs.favorites = prefs.favorites.map { if (it == dir) new else it }
        scan(context, old + new.listFiles().orEmpty())
        marked.forEach { runCatching { MediaLibrary.setFavorite(context, File(new, it), true) } }
        return new
    }

    /** Liefert die Dateien an ihrem neuen Ort. Aufnahmedatum und Favoriten bleiben. */
    fun put(context: Context, files: List<File>, dir: File, move: Boolean, progress: Progress = Progress()): List<File> {
        val marked = if (move) files.filter { MediaLibrary.isFavorite(context, it) }.toSet() else emptySet()
        val out = ArrayList<File>()
        val favorites = ArrayList<File>()
        try {
            files.forEach { f ->
                val new = (if (move) FileOps.move(listOf(f), dir, Conflict.KEEP_BOTH, progress) else FileOps.copy(listOf(f), dir, Conflict.KEEP_BOTH, progress)).singleOrNull()
                if (new != null) {
                    out += new
                    if (f in marked) favorites += new
                }
            }
        } finally {
            scan(context, out + if (move) files else emptyList())
            favorites.forEach { runCatching { MediaLibrary.setFavorite(context, it, true) } }
        }
        return out
    }

    fun message(count: Int, dir: File, move: Boolean) = "${if (move) "Moved" else "Copied"} ${plural(count, "item")} to ${dir.name}"

    /** Bilder kommen in den Papierkorb. Der Ordner verschwindet nur, wenn sonst nichts darin liegt. */
    fun delete(context: Context, prefs: Prefs, dir: File, files: List<File>, progress: Progress): String {
        val text = if (files.isEmpty()) "Album deleted" else trashAll(context, files, progress)
        prefs.albums = prefs.albums - dir
        // Klappt nur, wenn er leer ist.
        dir.delete()
        return text
    }

    /** Wartet, bis Android die Dateien kennt. */
    private fun scan(context: Context, files: List<File>) {
        val paths = files.filter { !it.isDirectory }.map { it.path }.distinct()
        if (paths.isEmpty()) return
        val left = CountDownLatch(paths.size)
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ -> left.countDown() }
        left.await(10, TimeUnit.SECONDS)
    }
}
