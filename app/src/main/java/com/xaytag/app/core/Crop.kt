package com.xaytag.app.core

import kotlin.math.max
import kotlin.math.min

/** Ausschnitt in Anteilen des Bildes, 0 bis 1. */
data class CropRect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width get() = right - left
    val height get() = bottom - top
    val isFull get() = left < 0.001f && top < 0.001f && right > 0.999f && bottom > 0.999f

    fun moved(dx: Float, dy: Float): CropRect {
        val x = dx.coerceIn(-left, 1 - right)
        val y = dy.coerceIn(-top, 1 - bottom)
        return CropRect(left + x, top + y, right + x, bottom + y)
    }

    /**
     * Zieht an einer Ecke oder Kante. [sideX] und [sideY]: -1 links/oben, 1 rechts/unten, 0 unbewegt.
     * [aspect] ist Breite zu Höhe in Anteilen, null = frei. Mit festem Verhältnis zählen nur die Ecken.
     */
    fun resized(sideX: Int, sideY: Int, dx: Float, dy: Float, aspect: Float? = null, smallest: Float = 0.05f): CropRect {
        if (aspect == null) return CropRect(
            if (sideX < 0) (left + dx).coerceIn(0f, right - smallest) else left,
            if (sideY < 0) (top + dy).coerceIn(0f, bottom - smallest) else top,
            if (sideX > 0) (right + dx).coerceIn(left + smallest, 1f) else right,
            if (sideY > 0) (bottom + dy).coerceIn(top + smallest, 1f) else bottom,
        )
        if (sideX == 0 || sideY == 0) return this
        val roomX = if (sideX < 0) right else 1 - left
        val roomY = if (sideY < 0) bottom else 1 - top
        val limit = min(roomX, roomY * aspect)
        // Die stärkere Bewegung gibt die Größe vor.
        val byX = width + dx * sideX
        val byY = (height + dy * sideY) * aspect
        val w = (if (kotlin.math.abs(byX - width) >= kotlin.math.abs(byY - width)) byX else byY).coerceIn(min(smallest, limit), limit)
        val h = w / aspect
        return CropRect(
            if (sideX < 0) right - w else left, if (sideY < 0) bottom - h else top,
            if (sideX < 0) right else left + w, if (sideY < 0) bottom else top + h,
        )
    }

    /** Rechnet einen Ausschnitt des um [turns] mal 90 Grad gedrehten Bildes auf das ungedrehte zurück. */
    fun beforeTurns(turns: Int): CropRect {
        var r = this
        repeat(Math.floorMod(turns, 4)) { r = CropRect(r.top, 1 - r.right, r.bottom, 1 - r.left) }
        return r
    }

    companion object {
        /** Größter mittiger Ausschnitt mit diesem Verhältnis. */
        fun centered(aspect: Float): CropRect {
            val w = min(1f, aspect)
            val h = min(1f, 1 / max(aspect, 0.0001f))
            return CropRect((1 - w) / 2, (1 - h) / 2, (1 + w) / 2, (1 + h) / 2)
        }
    }
}
