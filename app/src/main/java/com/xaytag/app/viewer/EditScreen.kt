package com.xaytag.app.viewer

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xaytag.app.R
import com.xaytag.app.core.CropRect
import com.xaytag.app.core.Drawn
import com.xaytag.app.core.Frame
import com.xaytag.app.core.Label
import com.xaytag.app.core.Mark
import com.xaytag.app.core.PhotoEdit
import com.xaytag.app.core.Shape
import com.xaytag.app.core.Steps
import com.xaytag.app.core.Tone
import com.xaytag.app.core.isHit
import com.xaytag.app.data.Blocks
import com.xaytag.app.data.Edited
import com.xaytag.app.data.ImageEditor
import com.xaytag.app.data.PhotoPainter
import com.xaytag.app.ui.Action
import com.xaytag.app.ui.Actions
import com.xaytag.app.ui.Choice
import com.xaytag.app.ui.ConfirmDialog
import com.xaytag.app.ui.toast
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Tool(val label: String, val icon: Int) {
    CROP("Crop", R.drawable.crop), DRAW("Draw", R.drawable.edit), TEXT("Text", R.drawable.text), HIDE("Hide", R.drawable.pixels), ADJUST("Adjust", R.drawable.adjust),
}

private enum class Pen(val label: String, val icon: Int, val shape: Shape?) {
    PEN("Pen", R.drawable.edit, Shape.PEN), MARKER("Marker", R.drawable.marker, Shape.MARKER), ARROW("Arrow", R.drawable.arrow, Shape.ARROW),
    LINE("Straight line", R.drawable.line, Shape.LINE), BOX("Rectangle", R.drawable.box, Shape.BOX), CIRCLE("Circle", R.drawable.circle, Shape.CIRCLE),
    ERASER("Eraser", R.drawable.eraser, null),
}

private val PAINTS = listOf(
    "White" to 0xFFFFFFFF, "Black" to 0xFF202124, "Red" to 0xFFE5383B, "Orange" to 0xFFF08A24, "Yellow" to 0xFFF6CF3A, "Green" to 0xFF3FA34D, "Blue" to 0xFF3478D4, "Violet" to 0xFF8A5CD1,
).map { it.first to it.second.toInt() }

private fun preview(file: File): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    val f = min(1f, 2048f / max(info.size.width, info.size.height))
    decoder.setTargetSize(max(1, (info.size.width * f).toInt()), max(1, (info.size.height * f).toInt()))
}

/** Zuschneiden, Malen, Text, Verpixeln und Farben. Das Foto selbst ändert sich erst beim Speichern. */
@Composable
fun EditScreen(file: File, turns: Int, onClose: () -> Unit, onSaved: (Edited) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded by produceState<Result<Bitmap>?>(null, file) { value = withContext(Dispatchers.IO) { runCatching { preview(file) } } }
    val image = loaded?.getOrNull()
    val painter = remember { PhotoPainter(context) }
    val steps = remember { Steps(PhotoEdit(turns)) }
    var edit by remember { mutableStateOf(steps.now) }
    fun set(next: PhotoEdit, key: Any? = null) {
        steps.set(next, key)
        edit = steps.now
    }
    var tool by remember { mutableStateOf(Tool.CROP) }
    var pen by remember { mutableStateOf(Pen.PEN) }
    var color by remember { mutableIntStateOf(PAINTS[2].second) }
    var width by remember { mutableFloatStateOf(0.3f) }
    var aspect by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var chosen by remember { mutableIntStateOf(-1) }
    var writing by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val label = edit.marks.getOrNull(chosen) as? Label
    val changed = !edit.isPlain
    fun leave() {
        if (saving) return
        if (changed) discard = true else onClose()
    }
    BackHandler { if (label != null) chosen = -1 else leave() }

    fun save(replace: Boolean) {
        menu = false
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { ImageEditor.edit(context, file, edit, replace) } }
            saving = false
            result.onSuccess(onSaved).onFailure { toast(context, it.message ?: "Could not save") }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(::leave) { Icon(painterResource(R.drawable.close), "Close editor") }
            Spacer(Modifier.weight(1f))
            IconButton({ steps.undo(); edit = steps.now; chosen = -1 }, enabled = !saving && remember(edit) { steps.canUndo }) { Icon(painterResource(R.drawable.undo), "Undo") }
            IconButton({ steps.redo(); edit = steps.now; chosen = -1 }, enabled = !saving && remember(edit) { steps.canRedo }) { Icon(painterResource(R.drawable.redo), "Redo") }
            Box(Modifier.padding(horizontal = 8.dp)) {
                Button({ menu = true }, enabled = changed && !saving, shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)) { Text("Save") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Save as copy") }, { save(false) })
                    DropdownMenuItem({ Column { Text("Replace photo"); Text("The original goes to the trash", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }, { save(true) })
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            when {
                loaded == null || saving -> CircularProgressIndicator(color = Color.White)
                image == null -> Text("This picture can't be edited.", color = Color.White)
                else -> {
                    val scene = remember(image) { Scene(image, painter) }
                    if (tool == Tool.CROP) {
                        val sideways = Math.floorMod(edit.turns, 2) != 0
                        val w = if (sideways) scene.h else scene.w
                        val h = if (sideways) scene.w else scene.h
                        CropArea(
                            w / h, edit.crop.beforeTurns(-edit.turns), aspect?.let { (a, b) -> a.toFloat() / b * h / w },
                            { box -> scene.draw(this, edit, edit.marks, Frame(scene.w, scene.h, edit.turns, box.width / w, box.left, box.top)) },
                        ) { set(edit.copy(crop = it.beforeTurns(edit.turns)), "crop") }
                    } else PaintArea(
                        scene, edit, tool, if (tool == Tool.HIDE) Shape.HIDE else pen.shape, color, width, chosen, { chosen = it }, { writing = it }, ::set,
                    )
                }
            }
        }
        if (image != null) Column(Modifier.background(MaterialTheme.colorScheme.background).navigationBarsPadding()) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                when (tool) {
                    Tool.CROP -> Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        IconButton({ aspect = null; set(edit.copy(turns = (edit.turns + 1) % 4)) }) { Icon(painterResource(R.drawable.rotate), "Rotate") }
                        listOf<Pair<String, Pair<Int, Int>?>>("Free" to null, "Square" to (1 to 1), "4:3" to (4 to 3), "3:4" to (3 to 4), "16:9" to (16 to 9), "9:16" to (9 to 16)).forEach { (name, shape) ->
                            Choice(name, aspect == shape) {
                                aspect = shape
                                if (shape != null) {
                                    val tall = if (Math.floorMod(edit.turns, 2) != 0) image.width.toFloat() / image.height else image.height.toFloat() / image.width
                                    set(edit.copy(crop = CropRect.centered(shape.first.toFloat() / shape.second * tall).beforeTurns(edit.turns)))
                                }
                            }
                        }
                        if (!edit.crop.isFull) TextButton({ aspect = null; set(edit.copy(crop = CropRect())) }) { Text("Reset") }
                    }
                    Tool.DRAW -> {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), Arrangement.SpaceBetween) {
                            Pen.entries.forEach { p -> Pick(p.icon, p.label, p == pen) { pen = p } }
                        }
                        if (pen != Pen.ERASER) {
                            Colors(color) { color = it }
                            Setting("Size", width, 0f..1f) { width = it }
                        }
                    }
                    Tool.TEXT -> {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Choice("Add text", false) { writing = -1 }
                            if (label != null) {
                                Choice("Change", false) { writing = chosen }
                                Choice("Background", label.filled) { set(edit.with(chosen, label.copy(filled = !label.filled))) }
                                IconButton({ set(edit.copy(marks = edit.marks - label)); chosen = -1 }) { Icon(painterResource(R.drawable.trash), "Remove text") }
                            }
                        }
                        Colors(label?.color ?: color) {
                            color = it
                            if (label != null) set(edit.with(chosen, label.copy(color = it)))
                        }
                        if (label != null) Setting("Size", label.size, 0.015f..0.3f) { set(edit.with(chosen, label.copy(size = it)), "size$chosen") }
                        else Note(if (edit.marks.any { it is Label }) "Tap a text to move or change it." else "Drag to move, use two fingers to resize and turn.")
                    }
                    Tool.HIDE -> Note("Drag over faces, names or numbers to make them unreadable.")
                    Tool.ADJUST -> {
                        val t = edit.tone
                        Setting("Brightness", t.brightness, -1f..1f) { set(edit.copy(tone = t.copy(brightness = it)), "brightness") }
                        Setting("Contrast", t.contrast, -1f..1f) { set(edit.copy(tone = t.copy(contrast = it)), "contrast") }
                        Setting("Color", t.color, -1f..1f) { set(edit.copy(tone = t.copy(color = it)), "color") }
                        Setting("Warmth", t.warmth, -1f..1f) { set(edit.copy(tone = t.copy(warmth = it)), "warmth") }
                        if (!t.isPlain) TextButton({ set(edit.copy(tone = Tone())) }, Modifier.align(Alignment.CenterHorizontally)) { Text("Reset") }
                    }
                }
            }
            Actions(color = Color.Transparent) { Tool.entries.forEach { t -> Action(t.icon, t.label, t == tool, !saving) { tool = t; chosen = -1 } } }
        }
    }

    writing?.let { at ->
        val old = edit.marks.getOrNull(at) as? Label
        TextDialog(old?.text.orEmpty(), { writing = null }) { text ->
            if (old != null) set(edit.with(at, old.copy(text = text)))
            else if (image != null) {
                // Mitte des sichtbaren Ausschnitts, waagerecht, und nie breiter als das Bild.
                val longest = max(image.width, image.height).toFloat()
                val w = image.width / longest
                val h = image.height / longest
                val seen = (if (Math.floorMod(edit.turns, 2) != 0) edit.crop.height * h else edit.crop.width * w)
                val new = Label(text, (edit.crop.left + edit.crop.right) / 2 * w, (edit.crop.top + edit.crop.bottom) / 2 * h, 0.07f, -90f * Math.floorMod(edit.turns, 4), color, false)
                val wide = painter.half(new).first * 2
                set(edit.copy(marks = edit.marks + if (wide > seen * 0.9f) new.copy(size = new.size * seen * 0.9f / wide) else new))
                chosen = edit.marks.lastIndex
            }
            tool = Tool.TEXT
        }
    }
    if (discard) ConfirmDialog("Discard changes?", "Your changes to this photo aren't saved yet.", "Discard", true, { discard = false }, onClose)
}

private fun PhotoEdit.with(at: Int, mark: Mark) = copy(marks = marks.mapIndexed { i, m -> if (i == at) mark else m })

/** Vorschau mit allem darauf. Verpixelte Stellen werden nur einmal berechnet. */
private class Scene(val image: Bitmap, val painter: PhotoPainter) {
    val longest = max(image.width, image.height).toFloat()
    val w = image.width / longest
    val h = image.height / longest
    private val blocks = HashMap<Drawn, Blocks>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    fun draw(scope: DrawScope, edit: PhotoEdit, marks: List<Mark>, f: Frame, live: Drawn? = null) = scope.drawIntoCanvas { c ->
        val canvas = c.nativeCanvas
        canvas.save()
        canvas.translate(f.ox, f.oy)
        when (Math.floorMod(f.turns, 4)) {
            1 -> { canvas.translate(h * f.k, 0f); canvas.rotate(90f) }
            2 -> { canvas.translate(w * f.k, h * f.k); canvas.rotate(180f) }
            3 -> { canvas.translate(0f, w * f.k); canvas.rotate(270f) }
        }
        paint.colorFilter = PhotoPainter.filter(edit.tone)
        canvas.drawBitmap(image, null, RectF(0f, 0f, w * f.k, h * f.k), paint)
        painter.draw(canvas, if (live != null) marks + live else marks, f.k, edit.tone) { m -> if (m === live) null else blocks.getOrPut(m) { PhotoPainter.blocks(image, m, longest) } }
        canvas.restore()
    }

    /** Liegt der Punkt auf dem Text? */
    fun hits(m: Label, x: Float, y: Float, extra: Float): Boolean {
        val (hw, hh) = painter.half(m)
        val a = Math.toRadians(-m.angle.toDouble())
        val dx = x - m.x
        val dy = y - m.y
        val u = dx * cos(a) - dy * sin(a)
        val v = dx * sin(a) + dy * cos(a)
        return abs(u) <= hw + extra && abs(v) <= hh + extra
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun PaintArea(
    scene: Scene, edit: PhotoEdit, tool: Tool, shape: Shape?, color: Int, width: Float, chosen: Int,
    onChoose: (Int) -> Unit, onWrite: (Int) -> Unit, onChange: (PhotoEdit, Any?) -> Unit,
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var live by remember { mutableStateOf<Drawn?>(null) }
    val now by rememberUpdatedState(edit)
    val how by rememberUpdatedState(Triple(tool, shape, color to width))
    val picked by rememberUpdatedState(chosen)
    LaunchedEffect(edit.turns, edit.crop) { zoom = 1f; pan = Offset.Zero }
    fun frame() = Frame.fit(scene.w, scene.h, now.turns, now.crop, size.width.toFloat(), size.height.toFloat(), zoom, pan.x, pan.y)

    fun zoomBy(by: Float, at: Offset, move: Offset) {
        val new = (zoom * by).coerceIn(1f, 8f)
        val c = at - Offset(size.width / 2f, size.height / 2f)
        val moved = (pan - c) * (new / zoom) + c + move
        val limit = Offset(size.width * (new - 1) / 2, size.height * (new - 1) / 2)
        zoom = new
        pan = Offset(moved.x.coerceIn(-limit.x, limit.x), moved.y.coerceIn(-limit.y, limit.y))
    }

    Canvas(
        Modifier.fillMaxSize().padding(12.dp).clipToBounds().onSizeChanged { size = it }.semantics { contentDescription = "Photo area" }.pointerInput(scene) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                val (mode, form, look) = how
                val key = Any()
                // Mehrere Änderungen in einem Bild: immer auf der letzten aufbauen.
                var state = now
                fun put(next: PhotoEdit) {
                    state = next
                    onChange(next, key)
                }
                val start = frame().toPhoto(down.position.x, down.position.y)
                val touch = 12.dp.toPx()
                val text = if (mode == Tool.TEXT) state.marks.indices.lastOrNull { i -> (state.marks[i] as? Label)?.let { scene.hits(it, start.first, start.second, touch / frame().k) } == true } ?: -1 else -1
                val was = picked
                var points = listOf(start.first, start.second)
                var dragged = false
                var zoomed = false
                fun mark() = Drawn(form!!, points, look.first, 0.0015f + look.second * look.second * 0.03f + look.second * 0.006f).let { if (form == Shape.MARKER) it.copy(width = it.width * 4) else it }
                fun rub() {
                    val (x, y) = points[points.size - 2] to points[points.size - 1]
                    val left = state.marks.filterNot { it is Drawn && it.shape != Shape.HIDE && it.isHit(x, y, touch / frame().k) }
                    if (left.size != state.marks.size) put(state.copy(marks = left))
                }
                if (text >= 0) onChoose(text)
                val drawing = mode == Tool.DRAW || mode == Tool.HIDE
                if (drawing && form == null) rub()
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.count { it.pressed }
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    if (pressed > 1) {
                        val center = event.calculateCentroid(useCurrent = false)
                        val by = event.calculateZoom()
                        val target = if (mode == Tool.TEXT) (if (text >= 0) text else was) else -1
                        val label = state.marks.getOrNull(target) as? Label
                        if (label != null) {
                            // Zwei Finger verändern den gewählten Text, sonst die Ansicht.
                            put(state.with(target, label.copy(size = (label.size * by).coerceIn(0.01f, 0.6f), angle = label.angle + event.calculateRotation())))
                            if (picked != target) onChoose(target)
                        } else if (center != Offset.Unspecified) zoomBy(by, center, event.calculatePan())
                        zoomed = true
                        live = null
                        event.changes.forEach { it.consume() }
                    } else if (finger != null && !zoomed && finger.pressed) {
                        if ((finger.position - down.position).getDistance() > (if (drawing) 2f else viewConfiguration.touchSlop)) dragged = true
                        if (drawing) {
                            finger.historical.forEach { h -> frame().toPhoto(h.position.x, h.position.y).let { points = points + it.first + it.second } }
                            frame().toPhoto(finger.position.x, finger.position.y).let { points = points + it.first + it.second }
                            if (form == null) rub()
                            else {
                                if (form != Shape.PEN && form != Shape.MARKER) points = listOf(points[0], points[1], points[points.size - 2], points[points.size - 1])
                                live = mark()
                            }
                        } else if (dragged && text >= 0) {
                            val a = frame().toPhoto(finger.previousPosition.x, finger.previousPosition.y)
                            val b = frame().toPhoto(finger.position.x, finger.position.y)
                            (state.marks.getOrNull(text) as? Label)?.let { put(state.with(text, it.copy(x = it.x + b.first - a.first, y = it.y + b.second - a.second))) }
                        } else if (dragged && zoom > 1f) zoomBy(1f, finger.position, finger.position - finger.previousPosition)
                        finger.consume()
                    }
                    if (pressed == 0) break
                }
                if (drawing && form != null && !zoomed) {
                    val wide = points.size > 2 && hypot(points[0] - points[points.size - 2], points[1] - points[points.size - 1]) > 0.008f
                    // Ein Punkt mit dem Stift zählt, eine Form ohne Größe nicht.
                    if (form == Shape.PEN || form == Shape.MARKER && points.size > 2 || wide) put(state.copy(marks = state.marks + mark()))
                }
                live = null
                if (mode == Tool.TEXT && !dragged && !zoomed) {
                    if (text < 0) onChoose(-1) else if (text == was) onWrite(text)
                }
            }
        },
    ) {
        if (size == IntSize.Zero) return@Canvas
        val f = frame()
        val c = edit.crop.beforeTurns(-edit.turns)
        val area = Rect(f.ox + c.left * f.wide * f.k, f.oy + c.top * f.high * f.k, f.ox + c.right * f.wide * f.k, f.oy + c.bottom * f.high * f.k)
        drawContext.canvas.save()
        drawContext.canvas.clipRect(area.left, area.top, area.right, area.bottom)
        scene.draw(this, edit, edit.marks, f, live)
        drawContext.canvas.restore()
        val label = edit.marks.getOrNull(chosen) as? Label
        if (label != null) {
            val (hw, hh) = scene.painter.half(label)
            val a = Math.toRadians(label.angle.toDouble())
            val corners = listOf(-hw to -hh, hw to -hh, hw to hh, -hw to hh).map { (u, v) ->
                f.toScreen(label.x + (u * cos(a) - v * sin(a)).toFloat(), label.y + (u * sin(a) + v * cos(a)).toFloat()).let { Offset(it.first, it.second) }
            }
            for (i in 0..3) drawLine(Color.White, corners[i], corners[(i + 1) % 4], 1.5.dp.toPx())
        }
    }
}

@Composable
private fun CropArea(shape: Float, rect: CropRect, aspect: Float?, picture: DrawScope.(Rect) -> Unit, onChange: (CropRect) -> Unit) {
    val current by rememberUpdatedState(rect)
    val ratio by rememberUpdatedState(aspect)
    val change by rememberUpdatedState(onChange)
    fun frame(w: Float, h: Float): Rect {
        val size = if (w / h > shape) Size(h * shape, h) else Size(w, w / shape)
        return Rect(Offset((w - size.width) / 2, (h - size.height) / 2), size)
    }
    Canvas(
        Modifier.fillMaxSize().padding(24.dp).semantics { contentDescription = "Crop area" }.pointerInput(shape) {
            val reach = 32.dp.toPx()
            var sideX = 0
            var sideY = 0
            detectDragGestures(
                onDragStart = { at ->
                    val box = frame(size.width.toFloat(), size.height.toFloat())
                    val l = box.left + current.left * box.width
                    val r = box.left + current.right * box.width
                    val t = box.top + current.top * box.height
                    val b = box.top + current.bottom * box.height
                    sideX = if (abs(at.x - l) < reach && abs(at.x - l) <= abs(at.x - r)) -1 else if (abs(at.x - r) < reach) 1 else 0
                    sideY = if (abs(at.y - t) < reach && abs(at.y - t) <= abs(at.y - b)) -1 else if (abs(at.y - b) < reach) 1 else 0
                },
            ) { event, drag ->
                event.consume()
                val box = frame(size.width.toFloat(), size.height.toFloat())
                val dx = drag.x / box.width
                val dy = drag.y / box.height
                change(if (sideX == 0 && sideY == 0) current.moved(dx, dy) else current.resized(sideX, sideY, dx, dy, ratio))
            }
        },
    ) {
        val box = frame(size.width, size.height)
        picture(box)
        val l = box.left + rect.left * box.width
        val t = box.top + rect.top * box.height
        val r = box.left + rect.right * box.width
        val b = box.top + rect.bottom * box.height
        val shade = Color(0xAA000000)
        drawRect(shade, box.topLeft, Size(box.width, t - box.top))
        drawRect(shade, Offset(box.left, b), Size(box.width, box.bottom - b))
        drawRect(shade, Offset(box.left, t), Size(l - box.left, b - t))
        drawRect(shade, Offset(r, t), Size(box.right - r, b - t))
        drawRect(Color.White, Offset(l, t), Size(r - l, b - t), style = Stroke(1.5.dp.toPx()))
        for (i in 1..2) {
            val x = l + (r - l) * i / 3
            val y = t + (b - t) * i / 3
            drawLine(Color(0x66FFFFFF), Offset(x, t), Offset(x, b))
            drawLine(Color(0x66FFFFFF), Offset(l, y), Offset(r, y))
        }
        val arm = min(24.dp.toPx(), min(r - l, b - t) / 2)
        for ((x, sx) in listOf(l to 1, r to -1)) for ((y, sy) in listOf(t to 1, b to -1)) {
            drawLine(Color.White, Offset(x, y), Offset(x + arm * sx, y), 4.dp.toPx(), StrokeCap.Round)
            drawLine(Color.White, Offset(x, y), Offset(x, y + arm * sy), 4.dp.toPx(), StrokeCap.Round)
        }
    }
}

@Composable
private fun Pick(icon: Int, name: String, on: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(if (on) colors.primaryContainer else Color.Transparent).clickable(onClick = onClick).semantics { selected = on }, Alignment.Center) {
        Icon(painterResource(icon), name, tint = if (on) colors.onPrimaryContainer else colors.onSurface)
    }
}

@Composable
private fun Colors(now: Int, onPick: (Int) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), Arrangement.SpaceBetween) {
    PAINTS.forEach { (name, value) ->
        val on = value == now
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).clickable { onPick(value) }.semantics { contentDescription = name; selected = on }, Alignment.Center) {
            Box(
                Modifier.size(30.dp).then(if (on) Modifier.border(2.5.dp, Color.White, RoundedCornerShape(11.dp)).padding(4.5.dp) else Modifier)
                    .background(Color(value), RoundedCornerShape(if (on) 7.dp else 10.dp)).border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(if (on) 7.dp else 10.dp)),
            )
        }
    }
}

@Composable
private fun Setting(name: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.width(92.dp), style = MaterialTheme.typography.bodyMedium)
    Slider(value, onChange, Modifier.weight(1f).height(40.dp).semantics { contentDescription = name }, valueRange = range)
}

@Composable
private fun Note(text: String) = Text(text, Modifier.fillMaxWidth().padding(20.dp, 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)

@Composable
private fun TextDialog(old: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(old, androidx.compose.ui.text.TextRange(old.length))) }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(if (old.isEmpty()) "Add text" else "Change text") },
        text = {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus), maxLines = 5)
            LaunchedEffect(Unit) { focus.requestFocus() }
        },
        confirmButton = { TextButton({ onDismiss(); onDone(text.text.trim()) }, enabled = text.text.isNotBlank()) { Text("Done") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
