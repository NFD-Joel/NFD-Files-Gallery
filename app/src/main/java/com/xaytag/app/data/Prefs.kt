package com.xaytag.app.data

import android.content.Context
import androidx.core.content.edit
import com.xaytag.app.core.SortBy
import java.io.File

class Prefs(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var showHidden by bool("hidden", false)
    var grid by bool("grid", false)
    var descending by bool("descending", false)
    var sortBy: SortBy
        get() = SortBy.entries.firstOrNull { it.name == p.getString("sort", null) } ?: SortBy.NAME
        set(v) = p.edit { putString("sort", v.name) }

    /** 0 = nie automatisch leeren. */
    var trashDays: Int
        get() = p.getInt("trashDays", 30)
        set(v) = p.edit { putInt("trashDays", v) }
    var showWhatsApp by bool("showWhatsApp", true)
    var galleryColumns: Int
        get() = p.getInt("galleryColumns", 4)
        set(v) = p.edit { putInt("galleryColumns", v) }
    var favorites: List<File>
        get() = files("favorites")
        set(v) = store("favorites", v)
    /** Selbst angelegte Alben, damit auch leere erscheinen. */
    var albums: List<File>
        get() = files("albums")
        set(v) = store("albums", v)
    val recents: List<File> get() = files("recents").filter { it.isFile }

    fun addRecent(file: File) = store("recents", (listOf(file) + files("recents")).distinct().take(20))
    /** Nach dem Verschieben in den Tresor soll auch der Name nicht mehr auftauchen. */
    fun forget(gone: List<File>) = store("recents", files("recents") - gone.toSet())
    fun clearRecents() = store("recents", emptyList())

    private fun files(key: String) = p.getString(key, "").orEmpty().split('\n').filter { it.isNotEmpty() }.map(::File)
    private fun store(key: String, list: List<File>) = p.edit { putString(key, list.joinToString("\n") { it.path }) }

    private fun bool(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>) = p.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            p.edit { putBoolean(key, value) }
    }
}
