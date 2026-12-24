package com.xaytag.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Legt viele Fotos an. Danach misst scripts/device-test.sh Start und Scrollen. Läuft nur, wenn ausdrücklich verlangt. */
@RunWith(AndroidJUnit4::class)
class PerfSeed {
    @Test fun seed() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("seed") == "yes")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = File(Environment.getExternalStorageDirectory(), "Pictures/Tempo").apply { mkdirs() }
        val bitmap = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        val now = System.currentTimeMillis()
        val files = List(500) { i ->
            Canvas(bitmap).drawColor(Color.HSVToColor(floatArrayOf(i * 7f % 360, 0.4f, 0.8f)))
            File(dir, "P$i.jpg").apply {
                outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                setLastModified(now - i * 7_200_000L)
            }
        }
        com.xaytag.app.data.rescan(context, files)
        Thread.sleep(15_000)
    }
}
