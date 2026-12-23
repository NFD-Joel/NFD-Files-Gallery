package com.xaytag.app.core

import java.io.File

enum class SortBy { NAME, DATE, SIZE, TYPE }

data class Item(val file: File, val isFolder: Boolean, val size: Long, val modified: Long) {
    val name: String get() = file.name
    val kind: Kind = if (isFolder) Kind.FOLDER else kindOf(file.name)
}

fun File.toItem(): Item = isDirectory.let { Item(this, it, if (it) 0 else length(), lastModified()) }

/** null: Android lässt den Ordner nicht lesen. */
fun listFolder(dir: File, showHidden: Boolean, sortBy: SortBy, descending: Boolean): List<Item>? =
    dir.listFiles()?.filter { it.name !in OWN_DIRS && (showHidden || !it.name.startsWith(".")) }
        ?.map { it.toItem() }?.let { sorted(it, sortBy, descending) }

/** Ordner stehen immer oben. */
fun sorted(items: List<Item>, sortBy: SortBy, descending: Boolean): List<Item> {
    val byName = Comparator<Item> { a, b -> NaturalOrder.compare(a.name, b.name) }
    val main: Comparator<Item> = when (sortBy) {
        SortBy.NAME -> byName
        SortBy.DATE -> compareBy { it.modified }
        SortBy.SIZE -> compareBy { it.size }
        SortBy.TYPE -> compareBy { extension(it.name) }
    }
    val order = if (descending) main.reversed() else main
    return items.sortedWith(compareByDescending<Item> { it.isFolder }.then(order).then(byName))
}

/** Sucht in allen Unterordnern. [found] liefert false, wenn die Suche enden soll. */
fun search(dir: File, query: String, showHidden: Boolean, found: (Item) -> Boolean) {
    val needle = query.trim()
    if (needle.isEmpty()) return
    dir.walkTopDown()
        .onEnter { it == dir || (it.name !in OWN_DIRS && (showHidden || !it.name.startsWith("."))) }
        .forEach {
            if (it == dir || (!showHidden && it.name.startsWith("."))) return@forEach
            if (!found(if (it.name.contains(needle, ignoreCase = true)) it.toItem() else return@forEach)) return
        }
}
