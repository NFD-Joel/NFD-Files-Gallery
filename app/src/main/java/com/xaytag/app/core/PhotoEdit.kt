package com.xaytag.app.core

import kotlin.math.hypot
import kotlin.math.max

/*
 * Alles, was auf ein Foto gemalt wird. Gemessen in Anteilen der längeren Bildseite, auf dem ungedrehten, ganzen Bild.
 * So passt es in der kleinen Vorschau genauso wie beim Speichern in voller Größe, auch nach Drehen und Zuschneiden.
 */

enum class Shape { PEN, MARKER, LINE, ARROW, BOX, CIRCLE, HIDE }

sealed interface Mark

/** [points]: x und y abwechselnd. Bei Formen zählen nur der erste und der letzte Punkt. */
data class Drawn(val shape: Shape, val points: List<Float>, val color: Int, val width: Float) : Mark {
    val x1 get() = points[0]
    val y1 get() = points[1]
    val x2 get() = points[points.size - 2]
    val y2 get() = points[points.size - 1]
}

/** Text um den Mittelpunkt [x], [y]. [filled]: auf einem farbigen Feld. */
data class Label(val text: String, val x: Float, val y: Float, val size: Float, val angle: Float, val color: Int, val filled: Boolean) : Mark

/** Alle Werte von -1 bis 1, 0 lässt das Bild, wie es ist. */
data class Tone(val brightness: Float = 0f, val contrast: Float = 0f, val color: Float = 0f, val warmth: Float = 0f) {
    val isPlain get() = this == Tone()

    /** Farbmatrix mit vier Zeilen zu fünf Werten, wie Android sie erwartet. */
    fun matrix(): FloatArray {
        val c = 1 + contrast * 0.6f
        val s = 1 + color
        val gain = floatArrayOf(c * (1 + warmth * 0.18f), c, c * (1 - warmth * 0.18f))
        val shift = 127.5f * (1 - c) + brightness * 80
        val light = floatArrayOf(0.213f, 0.715f, 0.072f)
        val out = FloatArray(20)
        for (i in 0..2) {
            for (j in 0..2) out[i * 5 + j] = gain[i] * ((1 - s) * light[j] + if (i == j) s else 0f)
            out[i * 5 + 4] = shift
        }
        out[18] = 1f
        return out
    }
}

/** [crop] gilt für das ungedrehte Bild, [turns] kommt danach. */
data class PhotoEdit(val turns: Int = 0, val crop: CropRect = CropRect(), val marks: List<Mark> = emptyList(), val tone: Tone = Tone()) {
    private val turned get() = Math.floorMod(turns, 4) != 0
    val isPlain get() = !turned && crop.isFull && marks.isEmpty() && tone.isPlain
    val onlyTurned get() = turned && crop.isFull && marks.isEmpty() && tone.isPlain
}

/** Rückgängig und Wiederholen. Änderungen mit gleichem [key] zählen als ein Schritt, etwa beim Ziehen. */
class Steps<T>(first: T) {
    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()
    private var last: Any? = null
    var now = first
        private set
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun set(next: T, key: Any? = null) {
        if (next == now) return
        if (key == null || key != last) past.addLast(now)
        last = key
        future.clear()
        now = next
    }

    fun undo() {
        last = null
        future.addLast(now)
        now = past.removeLast()
    }

    fun redo() {
        last = null
        past.addLast(now)
        now = future.removeLast()
    }
}

/** Lage des Bildes auf dem Bildschirm: Seiten [w] und [h] in Anteilen, [k] Pixel je Anteil, [ox] und [oy] die Ecke des ganzen gedrehten Bildes. */
data class Frame(val w: Float, val h: Float, val turns: Int, val k: Float, val ox: Float, val oy: Float) {
    private val t = Math.floorMod(turns, 4)
    val wide get() = if (t % 2 == 0) w else h
    val high get() = if (t % 2 == 0) h else w

    fun toPhoto(px: Float, py: Float): Pair<Float, Float> {
        val x = (px - ox) / k
        val y = (py - oy) / k
        return when (t) {
            1 -> y to h - x
            2 -> w - x to h - y
            3 -> w - y to x
            else -> x to y
        }
    }

    fun toScreen(x: Float, y: Float): Pair<Float, Float> {
        val (a, b) = when (t) {
            1 -> h - y to x
            2 -> w - x to h - y
            3 -> y to w - x
            else -> x to y
        }
        return a * k + ox to b * k + oy
    }

    companion object {
        /** Passt den Ausschnitt [crop] mittig in eine Fläche ein. [zoom] und Verschiebung kommen vom Nutzer. */
        fun fit(w: Float, h: Float, turns: Int, crop: CropRect, width: Float, height: Float, zoom: Float = 1f, dx: Float = 0f, dy: Float = 0f): Frame {
            val plain = Frame(w, h, turns, 1f, 0f, 0f)
            val c = crop.beforeTurns(-turns)
            val k = minOf(width / (c.width * plain.wide), height / (c.height * plain.high)) * zoom
            return Frame(w, h, turns, k, width / 2 + dx - (c.left + c.right) / 2 * plain.wide * k, height / 2 + dy - (c.top + c.bottom) / 2 * plain.high * k)
        }
    }
}

private fun near(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val length = dx * dx + dy * dy
    val t = if (length == 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / length).coerceIn(0f, 1f)
    return hypot(ax + t * dx - px, ay + t * dy - py)
}

/** Trifft der Radierer? Kästen und Kreise nur am Rand, damit man darin weiter radieren kann. */
fun Drawn.isHit(x: Float, y: Float, radius: Float): Boolean {
    val reach = radius + width / 2
    return when (shape) {
        Shape.PEN, Shape.MARKER -> if (points.size == 2) hypot(x1 - x, y1 - y) <= reach
        else (0..points.size - 4 step 2).any { near(x, y, points[it], points[it + 1], points[it + 2], points[it + 3]) <= reach }
        Shape.LINE, Shape.ARROW -> near(x, y, x1, y1, x2, y2) <= reach
        Shape.HIDE -> x in minOf(x1, x2) - radius..max(x1, x2) + radius && y in minOf(y1, y2) - radius..max(y1, y2) + radius
        Shape.BOX -> listOf(floatArrayOf(x1, y1, x2, y1), floatArrayOf(x2, y1, x2, y2), floatArrayOf(x2, y2, x1, y2), floatArrayOf(x1, y2, x1, y1))
            .any { near(x, y, it[0], it[1], it[2], it[3]) <= reach }
        Shape.CIRCLE -> {
            val cx = (x1 + x2) / 2
            val cy = (y1 + y2) / 2
            val rx = kotlin.math.abs(x2 - x1) / 2
            val ry = kotlin.math.abs(y2 - y1) / 2
            (0 until 48).any { i ->
                val a = i * Math.PI / 24
                val b = (i + 1) * Math.PI / 24
                near(x, y, cx + rx * kotlin.math.cos(a).toFloat(), cy + ry * kotlin.math.sin(a).toFloat(), cx + rx * kotlin.math.cos(b).toFloat(), cy + ry * kotlin.math.sin(b).toFloat()) <= reach
            }
        }
    }
}
