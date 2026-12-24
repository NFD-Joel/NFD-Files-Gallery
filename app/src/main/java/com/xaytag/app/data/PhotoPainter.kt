package com.xaytag.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.xaytag.app.R
import com.xaytag.app.core.Drawn
import com.xaytag.app.core.Label
import com.xaytag.app.core.Mark
import com.xaytag.app.core.Shape
import com.xaytag.app.core.Tone
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Verpixelte Stelle: Mittelwerte großer Felder. Aus ihnen lässt sich der Inhalt nicht zurückrechnen, anders als beim Weichzeichnen. */
class Blocks(val columns: Int, val rows: Int, val colors: IntArray)

/** Malt Markierungen. Vorschau und Speichern benutzen denselben Weg, deshalb sieht beides gleich aus. */
class PhotoPainter(context: Context) {
    private val font: Typeface = ResourcesCompat.getFont(context, R.font.figtree_bold) ?: Typeface.DEFAULT_BOLD
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = font; textAlign = Paint.Align.CENTER }

    /** [canvas] steht auf der linken oberen Ecke des ungedrehten Bildes, [k] sind Pixel je Anteil. */
    fun draw(canvas: Canvas, marks: List<Mark>, k: Float, tone: Tone, blocks: (Drawn) -> Blocks?) {
        // Verpixeltes gehört zum Bild, alles Gemalte liegt darüber.
        val filter = filter(tone)
        marks.forEach { if (it is Drawn && it.shape == Shape.HIDE) hide(canvas, it, k, blocks(it), filter) }
        marks.forEach {
            when (it) {
                is Drawn -> if (it.shape != Shape.HIDE) draw(canvas, it, k)
                is Label -> draw(canvas, it, k)
            }
        }
    }

    private fun hide(canvas: Canvas, m: Drawn, k: Float, blocks: Blocks?, filter: ColorMatrixColorFilter?) {
        val l = min(m.x1, m.x2) * k
        val t = min(m.y1, m.y2) * k
        val r = max(m.x1, m.x2) * k
        val b = max(m.y1, m.y2) * k
        val p = Paint()
        if (blocks == null) {
            p.color = 0xFF808080.toInt()
            canvas.drawRect(l, t, r, b, p)
            return
        }
        p.colorFilter = filter
        for (y in 0 until blocks.rows) for (x in 0 until blocks.columns) {
            p.color = blocks.colors[y * blocks.columns + x]
            canvas.drawRect(l + (r - l) * x / blocks.columns, t + (b - t) * y / blocks.rows, l + (r - l) * (x + 1) / blocks.columns, t + (b - t) * (y + 1) / blocks.rows, p)
        }
    }

    private fun draw(canvas: Canvas, m: Drawn, k: Float) {
        val p = m.points
        stroke.color = m.color
        stroke.alpha = if (m.shape == Shape.MARKER) 110 else 255
        stroke.strokeWidth = m.width * k
        val x1 = m.x1 * k; val y1 = m.y1 * k; val x2 = m.x2 * k; val y2 = m.y2 * k
        when (m.shape) {
            Shape.PEN, Shape.MARKER -> {
                val path = Path().apply {
                    moveTo(x1, y1)
                    if (p.size == 2) lineTo(x1 + 0.1f, y1)
                    // Weiche Kurve durch die Mitten zwischen den Punkten.
                    for (i in 2 until p.size step 2) {
                        val a = p[i] * k; val b = p[i + 1] * k
                        if (i + 3 < p.size) quadTo(a, b, (a + p[i + 2] * k) / 2, (b + p[i + 3] * k) / 2) else lineTo(a, b)
                    }
                }
                canvas.drawPath(path, stroke)
            }
            Shape.LINE -> canvas.drawLine(x1, y1, x2, y2, stroke)
            Shape.ARROW -> {
                val angle = atan2(y2 - y1, x2 - x1)
                val head = min(max(m.width * 4.5f, 0.03f) * k, kotlin.math.hypot(x2 - x1, y2 - y1) * 0.6f)
                val path = Path().apply {
                    moveTo(x1, y1); lineTo(x2, y2)
                    moveTo(x2 - head * cos(angle - 0.5f), y2 - head * sin(angle - 0.5f)); lineTo(x2, y2)
                    lineTo(x2 - head * cos(angle + 0.5f), y2 - head * sin(angle + 0.5f))
                }
                canvas.drawPath(path, stroke)
            }
            Shape.BOX -> canvas.drawRect(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2), stroke)
            Shape.CIRCLE -> canvas.drawOval(min(x1, x2), min(y1, y2), max(x1, x2), max(y1, y2), stroke)
            Shape.HIDE -> {}
        }
    }

    /** Halbe Breite und halbe Höhe des Textes in Anteilen, mit etwas Rand. */
    fun half(m: Label): Pair<Float, Float> {
        letters.textSize = 100f
        val lines = m.text.split('\n')
        val w = lines.maxOf { letters.measureText(it) } / 100
        return (w / 2 + 0.35f) * m.size to (lines.size * LINE / 2 + 0.15f) * m.size
    }

    private fun draw(canvas: Canvas, m: Label, k: Float) {
        val (hw, hh) = half(m)
        canvas.save()
        canvas.translate(m.x * k, m.y * k)
        canvas.rotate(m.angle)
        if (m.filled) {
            fill.color = m.color
            val round = m.size * k * 0.3f
            canvas.drawRoundRect(RectF(-hw * k, -hh * k, hw * k, hh * k), round, round, fill)
        }
        val light = (Color.red(m.color) * 0.3f + Color.green(m.color) * 0.59f + Color.blue(m.color) * 0.11f) > 150
        letters.color = if (!m.filled) m.color else if (light) 0xFF202124.toInt() else Color.WHITE
        letters.textSize = m.size * k
        val lines = m.text.split('\n')
        val step = m.size * k * LINE
        val middle = (letters.ascent() + letters.descent()) / 2
        lines.forEachIndexed { i, line -> canvas.drawText(line, 0f, (i - (lines.size - 1) / 2f) * step - middle, letters) }
        canvas.restore()
    }

    companion object {
        private const val LINE = 1.2f
        /** Kantenlänge eines Feldes in Anteilen der längeren Bildseite. */
        private const val BLOCK = 1 / 48f

        fun filter(tone: Tone): ColorMatrixColorFilter? = if (tone.isPlain) null else ColorMatrixColorFilter(tone.matrix())

        /** [k] Pixel je Anteil in [bitmap], [left] und [top] fehlen links und oben, falls [bitmap] nur ein Ausschnitt ist. */
        fun blocks(bitmap: Bitmap, m: Drawn, k: Float, left: Int = 0, top: Int = 0): Blocks {
            val columns = ceil(max(kotlin.math.abs(m.x2 - m.x1) / BLOCK, 1f)).toInt()
            val rows = ceil(max(kotlin.math.abs(m.y2 - m.y1) / BLOCK, 1f)).toInt()
            val l = min(m.x1, m.x2) * k - left
            val t = min(m.y1, m.y2) * k - top
            val w = max(kotlin.math.abs(m.x2 - m.x1) * k, 1f)
            val h = max(kotlin.math.abs(m.y2 - m.y1) * k, 1f)
            val colors = IntArray(columns * rows) { 0xFF808080.toInt() }
            val x0 = l.toInt().coerceIn(0, bitmap.width - 1)
            val x1 = ceil(l + w).toInt().coerceIn(x0 + 1, bitmap.width)
            val line = IntArray(x1 - x0)
            for (row in 0 until rows) {
                val y0 = (t + h * row / rows).toInt().coerceIn(0, bitmap.height - 1)
                val y1 = (t + h * (row + 1) / rows).toInt().coerceIn(y0 + 1, bitmap.height)
                val sums = LongArray(columns * 4)
                for (y in y0 until y1) {
                    bitmap.getPixels(line, 0, line.size, x0, y, line.size, 1)
                    for (i in line.indices) {
                        val c = ((x0 + i - l) * columns / w).toInt().coerceIn(0, columns - 1) * 4
                        val p = line[i]
                        sums[c] += (p shr 16 and 255).toLong()
                        sums[c + 1] += (p shr 8 and 255).toLong()
                        sums[c + 2] += (p and 255).toLong()
                        sums[c + 3]++
                    }
                }
                for (c in 0 until columns) {
                    val n = sums[c * 4 + 3]
                    if (n > 0) colors[row * columns + c] = Color.rgb((sums[c * 4] / n).toInt(), (sums[c * 4 + 1] / n).toInt(), (sums[c * 4 + 2] / n).toInt())
                }
            }
            return Blocks(columns, rows, colors)
        }

        /** Ändert die Farben eines großen Bildes streifenweise, ohne ein zweites davon im Speicher zu halten. */
        fun tint(bitmap: Bitmap, tone: Tone) {
            val paint = Paint().apply { colorFilter = filter(tone) ?: return; blendMode = android.graphics.BlendMode.SRC }
            val canvas = Canvas(bitmap)
            for (y in 0 until bitmap.height step 256) {
                val part = Bitmap.createBitmap(bitmap, 0, y, bitmap.width, min(256, bitmap.height - y))
                canvas.drawBitmap(if (part === bitmap) bitmap.copy(bitmap.config!!, false) else part, 0f, y.toFloat(), paint)
                if (part !== bitmap) part.recycle()
            }
        }
    }
}

