package com.xaytag.app.viewer

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Matrix
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xaytag.app.core.CropRect
import com.xaytag.app.data.Edited
import com.xaytag.app.data.ImageEditor
import com.xaytag.app.ui.toast
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun preview(file: File, turns: Int): ImageBitmap {
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val f = min(1f, 2048f / max(info.size.width, info.size.height))
        decoder.setTargetSize(max(1, (info.size.width * f).toInt()), max(1, (info.size.height * f).toInt()))
    }
    if (Math.floorMod(turns, 4) == 0) return bitmap.asImageBitmap()
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(turns % 4 * 90f) }, true).asImageBitmap()
}

@Composable
fun CropScreen(file: File, turns: Int, onClose: () -> Unit, onSaved: (Edited) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded by produceState<Result<ImageBitmap>?>(null, file, turns) {
        value = withContext(Dispatchers.IO) { runCatching { preview(file, turns) } }
    }
    var rect by remember { mutableStateOf(CropRect()) }
    var aspect by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var saving by remember { mutableStateOf(false) }
    BackHandler { if (!saving) onClose() }

    fun save(replace: Boolean) {
        saving = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { ImageEditor.crop(context, file, rect, turns, replace) } }
            saving = false
            result.onSuccess(onSaved).onFailure { toast(context, it.message ?: "Could not save") }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClose, enabled = !saving) { Text("Cancel", color = Color.White) }
            Text("Crop", Modifier.weight(1f).padding(start = 8.dp), color = Color.White)
            TextButton({ rect = CropRect(); aspect = null }, enabled = !saving && !rect.isFull) { Text("Reset", color = if (rect.isFull) Color.Gray else Color.White) }
        }
        val image = loaded?.getOrNull()
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            when {
                loaded == null || saving -> CircularProgressIndicator(color = Color.White)
                image == null -> Text("This picture can't be edited.", color = Color.White)
                else -> CropArea(image, rect, aspect?.let { (w, h) -> w.toFloat() / h * image.height / image.width }) { rect = it }
            }
        }
        if (image != null) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
                val shapes = listOf<Pair<String, Pair<Int, Int>?>>(
                    "Free" to null, "Square" to (1 to 1), "4:3" to (4 to 3), "3:4" to (3 to 4), "16:9" to (16 to 9), "9:16" to (9 to 16),
                )
                shapes.forEach { (label, shape) ->
                    FilterChip(
                        aspect == shape,
                        {
                            aspect = shape
                            if (shape != null) rect = CropRect.centered(shape.first.toFloat() / shape.second * image.height / image.width)
                        },
                        { Text(label) }, enabled = !saving, colors = FilterChipDefaults.filterChipColors(labelColor = Color.White),
                    )
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(12.dp)) {
                OutlinedButton({ save(true) }, Modifier.weight(1f), enabled = !saving && !rect.isFull) { Text("Replace", color = if (rect.isFull) Color.Gray else Color.White) }
                Button({ save(false) }, Modifier.weight(1f), enabled = !saving && !rect.isFull) { Text("Save copy") }
            }
        }
    }
}

@Composable
private fun CropArea(image: ImageBitmap, rect: CropRect, aspect: Float?, onChange: (CropRect) -> Unit) {
    val current by rememberUpdatedState(rect)
    val ratio by rememberUpdatedState(aspect)
    val change by rememberUpdatedState(onChange)
    fun frame(w: Float, h: Float): Rect {
        val f = min(w / image.width, h / image.height)
        val size = Size(image.width * f, image.height * f)
        return Rect(Offset((w - size.width) / 2, (h - size.height) / 2), size)
    }
    Canvas(
        Modifier.fillMaxSize().padding(24.dp).semantics { contentDescription = "Crop area" }.pointerInput(image) {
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
        drawImage(
            image, dstOffset = IntOffset(box.left.toInt(), box.top.toInt()), dstSize = IntSize(box.width.toInt(), box.height.toInt()),
        )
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
