package com.xaytag.app.core

import java.io.File

/** Zeichen, die Android oder Windows in Dateinamen nicht erlauben. */
private val FORBIDDEN = Regex("[\\\\/:*?\"<>|\\u0000-\\u001f\\u007f]")

fun isValidName(name: String): Boolean =
    name.isNotBlank() && name != "." && name != ".." && name == name.trim() &&
        !FORBIDDEN.containsMatchIn(name) && name.toByteArray().size <= 240

fun cleanName(name: String): String = name.replace(FORBIDDEN, "_").trim().ifEmpty { "_" }

/** Name für eine Datei aus einer anderen App. Dem, was sie schickt, ist nicht zu trauen. [ext] kommt dazu, wenn keine Endung da ist. */
fun incomingName(name: String?, ext: String?): String {
    var n = name.orEmpty().substringAfterLast('/').let { if (it.isBlank()) "" else cleanName(it) }.trimStart('.').trim().ifEmpty { "Shared file" }
    if (ext != null && !Regex(".+\\.[A-Za-z0-9]{1,8}").matches(n)) n += ".$ext"
    val end = n.substringAfterLast('.', "").let { if (it.isEmpty() || it.length > 10) "" else ".$it" }
    var base = n.removeSuffix(end)
    while ((base + end).toByteArray().size > 200) base = base.dropLast(1)
    return (base.trim() + end).ifEmpty { "Shared file" }
}

/** Freier Name im Ordner: "Foto.jpg" wird bei Bedarf zu "Foto (1).jpg". */
fun freeFile(dir: File, name: String): File {
    val first = File(dir, name)
    if (!first.exists()) return first
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val base = name.substring(0, dot)
    val ext = name.substring(dot)
    var n = 1
    while (true) {
        val candidate = File(dir, "$base ($n)$ext")
        if (!candidate.exists()) return candidate
        n++
    }
}

/** Sortiert Zahlen nach Wert: Bild2 kommt vor Bild10. */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i] in '0'..'9' && b[j] in '0'..'9') {
                val si = i
                val sj = j
                while (i < a.length && a[i] in '0'..'9') i++
                while (j < b.length && b[j] in '0'..'9') j++
                val x = a.substring(si, i).trimStart('0')
                val y = b.substring(sj, j).trimStart('0')
                if (x.length != y.length) return x.length - y.length
                x.compareTo(y).let { if (it != 0) return it }
            } else {
                val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }
}

fun formatSize(bytes: Long): String {
    if (bytes < 1000) return "$bytes B"
    var value = bytes.toDouble()
    var unit = -1
    while (value >= 999.95 && unit < 4) {
        value /= 1000
        unit++
    }
    return String.format(java.util.Locale.US, "%.1f %s", value, listOf("kB", "MB", "GB", "TB", "PB")[unit])
}
