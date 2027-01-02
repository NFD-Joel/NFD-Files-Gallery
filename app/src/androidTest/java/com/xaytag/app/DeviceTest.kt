package com.xaytag.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.xaytag.app.data.TrashBin
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith

/** Läuft auf einem echten Android im Emulator, mit echtem Speicher und echter Bedienung. */
@RunWith(AndroidJUnit4::class)
class DeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context: Context = inst.targetContext
    private val device = UiDevice.getInstance(inst)
    private val root = Environment.getExternalStorageDirectory()
    private val dir = File(root, "Pictures/NFDTest")
    private val shots = File(root, "Download/shots")

    /** Hält bei einem Fehler fest, was gerade zu sehen war. */
    @get:Rule val onFailure = object : TestWatcher() {
        override fun failed(e: Throwable?, description: Description) {
            device.takeScreenshot(File(shots, "FAIL-${description.methodName}.png"))
        }
    }

    @Before fun setUp() {
        device.executeShellCommand("appops set ${context.packageName} MANAGE_EXTERNAL_STORAGE allow")
        device.executeShellCommand("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        device.pressHome()
        // Der Startbildschirm des Emulators hängt manchmal
        device.wait(Until.findObject(By.pkg("android").text("Wait")), 1500)?.click()
        dir.deleteRecursively()
        dir.mkdirs()
        shots.mkdirs()
        // Eigene Bildschirmfotos aus der Galerie heraushalten.
        File(shots, ".nomedia").createNewFile()
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun photo(name: String, color: Int, width: Int = 1600, height: Int = 1200): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(color)
            drawText(name, 120f, 300f, Paint().apply { textSize = 160f; this.color = Color.WHITE })
            drawCircle(width - 200f, height - 200f, 120f, Paint().apply { this.color = Color.YELLOW })
        }
        return File(dir, name).apply { outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) } }
    }

    private fun mediaUri(file: File): Uri? {
        val files = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        repeat(20) {
            context.contentResolver.query(files, arrayOf("_id"), "_data=?", arrayOf(file.path), null)?.use {
                if (it.moveToFirst()) return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it.getLong(0))
            }
            Thread.sleep(250)
        }
        return null
    }

    private fun shot(name: String) {
        device.waitForIdle()
        Thread.sleep(900)
        device.takeScreenshot(File(shots, "$name.png"))
    }

    private fun tap(text: String) {
        val node = device.wait(Until.findObject(By.text(text)), 8000) ?: device.findObject(By.desc(text))
        assertNotNull("'$text' nicht gefunden", node)
        try {
            node.click()
        } catch (_: StaleObjectException) {
            device.wait(Until.findObject(By.text(text)), 5000).click()
        }
        device.waitForIdle()
    }

    /** Die Liste kann sich zwischen Finden und Drücken neu aufbauen. */
    private fun hold(text: String) {
        repeat(5) {
            try {
                device.wait(Until.findObject(By.text(text)), 5000).longClick()
                if (device.wait(Until.hasObject(By.text("1 selected")), 3000)) return
            } catch (_: StaleObjectException) {
            }
        }
        throw AssertionError("'$text' nicht auswählbar")
    }

    private fun see(text: String, wait: Long = 10_000) = assertTrue("'$text' nicht sichtbar", device.wait(Until.hasObject(By.textContains(text)), wait))

    private fun openFolder(path: File) {
        context.startActivity(
            Intent(context, AppActivity::class.java).putExtra(AppActivity.EXTRA_FOLDER, path.path)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }

    private fun view(uri: Uri, type: String) = context.startActivity(
        Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).setPackage(context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK),
    )

    @Test fun photosUseAndroidsTrash() {
        val file = photo("weg.jpg", Color.RED)
        assertNotNull(mediaUri(file))
        val bin = TrashBin(context)
        bin.put(file)
        assertFalse(file.exists())
        val item = bin.systemItems().single { it.name == "weg.jpg" }
        assertTrue(bin.trashOf(file).list().none { it.original == file })
        bin.restore(item)
        assertTrue(file.exists())
        bin.put(file)
        bin.purge(bin.systemItems().single { it.name == "weg.jpg" })
        assertTrue(bin.systemItems().none { it.name == "weg.jpg" })
        assertFalse(file.exists())
    }

    @Test fun otherFilesUseOwnTrash() {
        val file = File(dir, "notiz.txt").apply { writeText("x") }
        val bin = TrashBin(context)
        bin.put(file)
        val trash = bin.trashOf(file)
        val entry = trash.list().single { it.original.name == "notiz.txt" }
        assertEquals("x", trash.restore(entry).readText())
    }

    @Test fun browseCopyAndTrash() {
        photo("Bild 1.jpg", Color.rgb(20, 90, 160))
        photo("Bild 2.jpg", Color.rgb(160, 60, 40), 1200, 1600)
        photo("Bild 10.jpg", Color.rgb(40, 120, 60))
        File(dir, "Unterordner").mkdir()
        File(dir, "Liste.csv").writeText("a;b\n1;2\n")
        openFolder(dir)
        see("Bild 10.jpg")
        shot("02-folder")
        tap("Show as grid")
        shot("03-grid")
        tap("Show as list")
        hold("Liste.csv")
        see("1 selected")
        shot("04-selected")
        tap("Copy")
        see("1 item to copy")
        tap("Unterordner")
        see("This folder is empty.")
        tap("Paste here")
        see("Copied 1 item")
        assertEquals("a;b\n1;2\n", File(dir, "Unterordner/Liste.csv").readText())
        device.pressBack()
        see("Bild 1.jpg")
        hold("Bild 2.jpg")
        tap("Delete")
        tap("Move to trash")
        see("to the trash")
        assertFalse(File(dir, "Bild 2.jpg").exists())
        device.pressBack()
        see("Internal storage")
        shot("01-home")
        tap("Trash")
        see("Bild 2.jpg")
        shot("05-trash")
        tap("Restore")
        see("Restored")
        assertTrue(File(dir, "Bild 2.jpg").exists())
    }

    @Test fun viewers() {
        val first = photo("A.jpg", Color.rgb(20, 90, 160))
        Thread.sleep(1100)
        photo("B.jpg", Color.rgb(160, 60, 40))
        view(mediaUri(File(dir, "B.jpg"))!!, "image/jpeg")
        see("B.jpg")
        shot("06-image")
        device.swipe(device.displayWidth * 4 / 5, device.displayHeight / 2, device.displayWidth / 5, device.displayHeight / 2, 15)
        see("A.jpg")
        tap("Rotate")
        shot("07-rotated")
        tap("Save")
        see("A.jpg")
        waitFor("Drehung nicht gespeichert") { android.media.ExifInterface(first).getAttribute("Orientation") == "6" }
        tap("Details")
        see("Resolution")
        shot("08-details")

        val pdf = File(dir, "Test.pdf")
        PdfDocument().apply {
            repeat(12) { i ->
                val page = startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
                page.canvas.drawText("Seite ${i + 1}", 80f, 120f, Paint().apply { textSize = 48f })
                finishPage(page)
            }
            pdf.outputStream().use { writeTo(it) }
            close()
        }
        openFolder(dir)
        tap("Test.pdf")
        see("1 / 12")
        shot("09-pdf")
        tap("1 / 12")
        device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000).text = "7"
        tap("Go")
        see("7 / 12")
        device.findObject(By.pkg(context.packageName)).pinchOpen(0.6f)
        shot("10-pdf-zoom")

        val text = File(dir, "Text.txt").apply { writeText("eins\r\nzwei\r\n") }
        openFolder(dir)
        tap("Text.txt")
        tap("Edit")
        device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000).text = "eins\ndrei\n"
        tap("Save")
        see("drei")
        Thread.sleep(500)
        assertEquals("eins\r\ndrei\r\n", text.readText())

        File(dir, "Info.md").writeText(
            "# Titel\nEin **fetter** und *kursiver* Text mit `code` und [Link](https://example.org).\n\n- [x] fertig\n- [ ] offen\n  - tiefer\n\n" +
                "> Zitat\n\n```\nval x = 1\n```\n\n| Teil | Wert |\n|---|---|\n| R1 | 10k |\n",
        )
        openFolder(dir)
        tap("Info.md")
        see("Titel")
        shot("11-markdown")
    }

    /** Wie GCam: das Foto wird geöffnet, während es noch geschrieben wird. */
    @Test fun pendingPhotoFromCamera() {
        val resolver = context.contentResolver
        val uri = resolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "PXL_test.jpg")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Pictures/NFDTest/")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            },
        )!!
        view(uri, "image/jpeg")
        Thread.sleep(2000)
        val source = photo("quelle.jpg", Color.MAGENTA)
        resolver.openOutputStream(uri)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        see("PXL_test.jpg")
        shot("12-camera")
    }

    @Test fun settingsAndDefaults() {
        openFolder(dir)
        see("This folder is empty.")
        device.pressBack()
        tap("Settings")
        see("Set as default")
        shot("13-settings")
        assertNotNull(device.findObject(By.text("MP4 videos")))
        tap("JPEG photos")
        shot("14-default-dialog")
    }

    private fun clip(name: String): File = File(dir, name).apply {
        inst.context.assets.open("clip.mp4").use { input -> outputStream().use { input.copyTo(it) } }
        com.xaytag.app.data.rescan(context, listOf(this))
    }

    private fun launchIcon(cls: String) = context.startActivity(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClassName(context.packageName, cls)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED),
    )

    private fun desc(text: String) = device.wait(Until.findObject(By.desc(text)), 8000) ?: throw AssertionError("'$text' nicht da")

    @Test fun galleryAndIcons() {
        repeat(9) { photo("G$it.jpg", Color.HSVToColor(floatArrayOf(it * 40f, 0.7f, 0.7f)), 800, 600) }
        File(dir, "Screenshots").mkdirs()
        val screen = File(dir, "Screenshots/Shot.jpg").also { photo("tmp.jpg", Color.DKGRAY).renameTo(it) }
        clip("Film.mp4")
        com.xaytag.app.data.rescan(context, listOf(dir))
        Thread.sleep(3000)
        launchIcon(AppActivity.GALLERY_LAUNCHER)
        see("Gallery")
        desc("G3.jpg")
        shot("20-gallery")
        assertFalse(device.hasObject(By.textContains("1970")))
        tap("Screenshots")
        desc(screen.name)
        assertTrue(device.wait(Until.gone(By.desc("G3.jpg")), 5000))
        tap("Videos")
        desc("Film.mp4")
        tap("All")
        desc("G3.jpg").click()
        see("G3.jpg")
        tap("Favorite")
        waitFor("kein Favorit") { com.xaytag.app.data.MediaLibrary.isFavorite(context, File(dir, "G3.jpg")) }
        device.pressBack()
        tap("Favorites")
        desc("G3.jpg")
        assertTrue(device.wait(Until.gone(By.desc("G4.jpg")), 5000))
        shot("21-favorites")
        tap("All")
        tap("Albums")
        see("Screenshots")
        shot("22-albums")
        tap("NFDTest")
        desc("G5.jpg").longClick()
        see("1 selected")
        shot("23-selected")
        tap("Delete")
        tap("Move to trash")
        see("to the trash")
        assertFalse(File(dir, "G5.jpg").exists())
        assertTrue(device.wait(Until.gone(By.desc("G5.jpg")), 8000))
        launchIcon("com.xaytag.app.MainActivity")
        see("Internal storage")
        launchIcon(AppActivity.GALLERY_LAUNCHER)
        see("NFDTest")
    }

    @Test fun video() {
        photo("Z.jpg", Color.BLUE)
        val film = clip("Film.mp4")
        view(ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, ContentUris.parseId(mediaUri(film)!!)), "video/mp4")
        see("Film.mp4")
        desc("Pause")
        see("0:02")
        shot("24-video")
        desc("Pause").click()
        desc("Play")
        tap("Details")
        see("640 × 360")
        tap("Close")
        // Ende abwarten und noch einmal von vorn
        desc("Play").click()
        assertTrue(device.wait(Until.hasObject(By.desc("Play")), 12_000))
        desc("Play").click()
        desc("Pause")
        File(dir, "kaputt.mp4").writeText("kein video")
        openFolder(dir)
        tap("kaputt.mp4")
        see("can't be played")
    }

    /** Alte Fotos mit neuem Änderungsdatum, wie nach dem Kopieren auf ein neues Handy. */
    @Test fun oldPhotosAndWhatsApp() {
        val old = photo("DSC_1.jpg", Color.rgb(90, 40, 120))
        android.media.ExifInterface(old).apply {
            setAttribute("DateTimeOriginal", "2023:12:20 10:00:00")
            saveAttributes()
        }
        photo("Neu.jpg", Color.rgb(30, 110, 90))
        val prefs = com.xaytag.app.data.Prefs(context)
        prefs.whatsApp = com.xaytag.app.core.WhatsApp.ALL
        val chat = File(dir, "WhatsApp/Media/WhatsApp Images").apply { mkdirs() }
        photo("x.jpg", Color.rgb(20, 140, 60)).renameTo(File(chat, "IMG-20221224-WA0003.jpg"))
        val saved = File(dir, "Pictures/WhatsApp").apply { mkdirs() }
        photo("y.jpg", Color.rgb(140, 90, 60)).renameTo(File(saved, "IMG-20221225-WA0004.jpg"))
        com.xaytag.app.data.rescan(context, listOf(dir))
        Thread.sleep(3000)
        launchIcon(AppActivity.GALLERY_LAUNCHER)
        desc("Neu.jpg")
        see("Dec 20, 2023")
        see("Dec 24, 2022")
        shot("25-years")
        fun choose(what: String) {
            tap("Settings")
            androidx.test.uiautomator.UiScrollable(androidx.test.uiautomator.UiSelector().scrollable(true)).scrollTextIntoView("Show WhatsApp media")
            tap("Show WhatsApp media")
            tap(what)
            see(what)
            shot("26-whatsapp")
            device.pressBack()
        }
        choose("Only new downloads")
        // Altes verschwindet, bewusst Gespeichertes bleibt.
        desc("DSC_1.jpg")
        assertTrue(device.wait(Until.gone(By.desc("IMG-20221224-WA0003.jpg")), 8000))
        desc("IMG-20221225-WA0004.jpg")
        // Danach in WhatsApp geladen: erscheint.
        photo("z.jpg", Color.rgb(20, 100, 160)).renameTo(File(chat, "IMG-20221226-WA0005.jpg"))
        com.xaytag.app.data.rescan(context, listOf(dir))
        desc("IMG-20221226-WA0005.jpg")
        shot("27-whatsapp-new")
        choose("Nothing")
        assertTrue(device.wait(Until.gone(By.desc("IMG-20221226-WA0005.jpg")), 8000))
        desc("IMG-20221225-WA0004.jpg")
        assertTrue(File(chat, "IMG-20221224-WA0003.jpg").exists())
        prefs.whatsApp = com.xaytag.app.core.WhatsApp.ALL
    }

    private fun flick(down: Boolean = true) {
        val x = device.displayWidth / 2; val h = device.displayHeight
        if (down) device.swipe(x, h * 35 / 100, x, h * 70 / 100, 12) else device.swipe(x, h * 65 / 100, x, h * 30 / 100, 12)
        Thread.sleep(800)
    }
    private fun twice() {
        val t = android.os.SystemClock.uptimeMillis(); val x = device.displayWidth / 2f; val y = device.displayHeight * 0.4f
        listOf(0L to 0, 40L to 1, 140L to 0, 180L to 1).forEachIndexed { i, (d, a) ->
            while (android.os.SystemClock.uptimeMillis() < t + d) Thread.sleep(2)
            val e = android.view.MotionEvent.obtain(t + if (i < 2) 0 else 140, t + d, a, x, y, 0)
            e.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            inst.uiAutomation.injectInputEvent(e, true)
        }
        Thread.sleep(900)
    }
    /** Wie viel vom Schirm schwarz ist, in Prozent. */
    private fun black(): Int {
        val b = inst.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
        var n = 0; var all = 0
        for (y in b.height / 5 until b.height * 7 / 10 step 20) for (x in 0 until b.width step 20) { all++; if (Color.red(b.getPixel(x, y)) + Color.green(b.getPixel(x, y)) + Color.blue(b.getPixel(x, y)) < 40) n++ }
        return n * 100 / all
    }

    /** Runterwischen schließt, vergrößern geht bei Bild und Video, hochwischen und seitlich wischen schließen nicht. */
    @Test fun viewerGestures() {
        fun open() = device.hasObject(By.desc("Back").pkg(context.packageName))
        photo("A.jpg", Color.rgb(200, 90, 40))
        photo("B.jpg", Color.rgb(40, 90, 200))
        val film = File(dir, "clip.mp4")
        inst.context.assets.list("")!!.first { it.endsWith(".mp4") }.let { asset(it, "clip.mp4") }
        for (name in listOf("A.jpg", "clip.mp4")) {
            openFolder(dir)
            tap(name)
            desc("Back")
            Thread.sleep(if (name == film.name) 3500 else 1200)
            flick(false)
            assertTrue("$name: hochwischen schließt nicht", open())
            val before = black()
            shot("28-zoom-${name.take(1)}-1")
            twice()
            shot("28-zoom-${name.take(1)}-2")
            val after = black()
            assertTrue("$name: vergrößert, schwarz $before -> $after", after < before - 10)
            flick()
            assertTrue("$name: vergrößert schließt Wischen nicht", open())
            twice()
            assertTrue("$name: wieder klein", black() > after + 10)
            val x = device.displayWidth / 2; val h = device.displayHeight
            // Nur ein Stück und langsam: das Bild kehrt zurück.
            device.swipe(x, h * 40 / 100, x, h * 46 / 100, 60)
            Thread.sleep(700)
            assertTrue("$name: kurzes Ziehen schließt nicht", open())
            shot("28-zoom-${name.take(1)}-3")
            flick()
            assertTrue("$name: runterwischen schließt", device.wait(Until.hasObject(By.text("B.jpg")), 5000))
            see("B.jpg")
        }
    }

    private fun asset(name: String, target: String) =
        inst.context.assets.open(name).use { i -> File(dir, target).outputStream().use { i.copyTo(it) } }

    private val music get() = context.getSystemService(android.media.AudioManager::class.java).isMusicActive

    private fun waitFor(what: String, ok: () -> Boolean) {
        repeat(40) { if (ok()) return else Thread.sleep(250) }
        throw AssertionError(what)
    }

    @Test fun audioInBackground() {
        asset("song.mp3", "01 song.mp3")
        asset("voice.ogg", "02 Sprachnachricht.ogg")
        openFolder(dir)
        tap("01 song.mp3")
        see("Testlied")
        see("NFD Band")
        waitFor("spielt nicht") { music }
        shot("30-audio")
        desc("Repeat this file").click()
        desc("Stop repeating")
        device.pressHome()
        device.sleep()
        Thread.sleep(6000)
        assertTrue("Stopp bei ausgeschaltetem Bildschirm", music)
        device.wakeUp()
        device.executeShellCommand("wm dismiss-keyguard")
        device.openNotification()
        see("Testlied")
        shot("31-notification")
        device.pressBack()
        launchIcon("com.xaytag.app.MainActivity")
        desc("Pause audio")
        shot("32-mini")
        tap("Testlied")
        desc("Next").click()
        see("02 Sprachnachricht")
        desc("Pause").click()
        waitFor("pausiert nicht") { !music }
        tap("Stop")
        assertTrue(device.wait(Until.gone(By.textContains("Sprachnachricht").pkg("com.android.systemui")), 5000))
        fun service() = device.executeShellCommand("dumpsys activity services ${context.packageName}/com.xaytag.app.data.PlaybackService")
        runCatching { waitFor("Dienst läuft noch") { !service().contains("ServiceRecord{") } }
            .onFailure { android.util.Log.e("NFD", service()); throw it }
    }

    @Test fun apkInfoAndInstall() {
        device.executeShellCommand("appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow")
        File(context.packageCodePath).copyTo(File(dir, "App.apk"))
        File(dir, "Kaputt.apk").writeText("nein")
        openFolder(dir)
        tap("App.apk")
        see("already installed")
        see("com.xaytag.files")
        shot("33-apk")
        tap("Install again")
        assertTrue("Installer nicht offen", device.wait(Until.hasObject(By.pkg(java.util.regex.Pattern.compile(".*packageinstaller.*"))), 15_000))
        shot("34-installer")
        device.pressBack()
        openFolder(dir)
        tap("Kaputt.apk")
        see("not a complete APK")
    }

    private fun decoded(file: File): Bitmap = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(file)) { d, _, _ ->
        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
    }

    private fun near(a: Int, b: Int) = kotlin.math.abs(Color.red(a) - Color.red(b)) + kotlin.math.abs(Color.green(a) - Color.green(b)) + kotlin.math.abs(Color.blue(a) - Color.blue(b)) < 60

    /** Vier Farben in den Ecken, damit Drehung und Ausschnitt eindeutig sind. */
    private fun corners(name: String, format: Bitmap.CompressFormat): File {
        val b = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)
        val p = Paint()
        Canvas(b).apply {
            p.color = Color.RED; drawRect(0f, 0f, 400f, 200f, p)
            p.color = Color.GREEN; drawRect(400f, 0f, 800f, 200f, p)
            p.color = Color.BLUE; drawRect(0f, 200f, 400f, 400f, p)
            p.color = Color.YELLOW; drawRect(400f, 200f, 800f, 400f, p)
        }
        return File(dir, name).apply { outputStream().use { b.compress(format, 95, it) } }
    }

    @Test fun rotationStays() = kotlinx.coroutines.runBlocking {
        for (file in listOf(corners("R.jpg", Bitmap.CompressFormat.JPEG), corners("R.png", Bitmap.CompressFormat.PNG), corners("R.webp", Bitmap.CompressFormat.WEBP_LOSSY))) {
            com.xaytag.app.data.rescan(context, listOf(file))
            mediaUri(file)
            Thread.sleep(500)
            val library = com.xaytag.app.data.MediaLibrary
            library.setFavorite(context, file, true)
            val time = file.lastModified()
            com.xaytag.app.data.ImageEditor.rotate(context, file, 1)
            val b = decoded(file)
            assertEquals("${file.name} Breite", 400, b.width)
            assertTrue(file.name, near(b.getPixel(100, 100), Color.BLUE) && near(b.getPixel(300, 100), Color.RED))
            assertTrue(file.name, near(b.getPixel(100, 700), Color.YELLOW) && near(b.getPixel(300, 700), Color.GREEN))
            assertTrue("Favorit verloren: ${file.name}", library.isFavorite(context, file))
            assertTrue(file.lastModified() - time in 0..2000)
            // So sieht es die Galerie
            val media = library.load(context).single { it.file == file }
            val thumb = context.contentResolver.loadThumbnail(library.uri(media), android.util.Size(384, 384), null).copy(Bitmap.Config.ARGB_8888, false)
            assertTrue("Vorschau ${file.name}: ${thumb.width}x${thumb.height}", thumb.height > thumb.width)
        }
        // Zugeschnitten aus einem Foto, das selbst schon eine Ausrichtung trägt, und zusätzlich gedreht
        val file = File(dir, "R.jpg")
        val old = android.media.ExifInterface(file).apply { setAttribute("DateTimeOriginal", "2024:05:06 07:08:09"); saveAttributes() }
        assertEquals("6", old.getAttribute("Orientation"))
        val cut = com.xaytag.app.data.ImageEditor.crop(context, file, com.xaytag.app.core.CropRect(0f, 0f, 0.5f, 0.5f), 1, false).file
        assertEquals("R_cropped.jpg", cut.name)
        val c = decoded(cut)
        assertEquals(400 to 200, c.width to c.height)
        // Zweimal gedreht steht unten rechts (Gelb) oben links.
        assertTrue(near(c.getPixel(200, 100), Color.YELLOW))
        assertEquals("2024:05:06 07:08:09", android.media.ExifInterface(cut).getAttribute("DateTimeOriginal"))
        val replaced = com.xaytag.app.data.ImageEditor.crop(context, file, com.xaytag.app.core.CropRect(0f, 0f, 1f, 0.5f), 0, true).file
        assertEquals(file, replaced)
        assertEquals(400, decoded(file).height)
        assertTrue(TrashBin(context).systemItems().any { it.name == "R.jpg" })
    }

    @Test fun cropByHand() {
        val file = corners("Hand.jpg", Bitmap.CompressFormat.JPEG)
        com.xaytag.app.data.rescan(context, listOf(file))
        openFolder(dir)
        tap("Hand.jpg")
        tap("Edit")
        tap("Square")
        val area = desc("Crop area").visibleBounds
        device.drag(area.centerX(), area.centerY(), area.centerX() - 200, area.centerY(), 30)
        shot("40-crop")
        tap("Save")
        tap("Save as copy")
        waitFor("nicht gespeichert") { File(dir, "Hand_edited.jpg").exists() }
        val b = decoded(File(dir, "Hand_edited.jpg"))
        assertTrue("${b.width}x${b.height}", kotlin.math.abs(b.width - b.height) <= 2)
        assertEquals(800, decoded(file).width)
    }

    /** Malen, Text, Verpixeln, Farben: Vorschau bedienen, speichern, Pixel in der Datei prüfen. */
    @Test fun paintOnPhoto() {
        val file = corners("Malen.jpg", Bitmap.CompressFormat.JPEG)
        com.xaytag.app.data.rescan(context, listOf(file))
        openFolder(dir)
        tap("Malen.jpg")
        shot("70-viewer")
        tap("Edit")
        tap("Draw")
        val area = desc("Photo area").visibleBounds
        // 800 x 400 füllt die Breite
        val left = area.left; val w = area.width(); val h = w / 2; val top = area.centerY() - h / 2
        fun x(p: Int) = left + w * p / 100
        fun y(p: Int) = top + h * p / 100
        desc("Black").click()
        device.swipe(x(10), y(25), x(40), y(25), 30)
        desc("Arrow").click()
        desc("White").click()
        device.swipe(x(60), y(75), x(90), y(60), 30)
        desc("Rectangle").click()
        device.swipe(x(60), y(10), x(90), y(40), 30)
        shot("71-draw")
        desc("Undo").click()
        desc("Redo").click()
        desc("Eraser").click()
        device.click(x(90), y(25))
        shot("72-erased")
        desc("Undo").click()
        tap("Hide")
        device.swipe(x(40), y(40), x(60), y(60), 30)
        Thread.sleep(500)
        shot("73-hidden")
        tap("Text")
        tap("Add text")
        device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000).text = "Hallo"
        tap("Done")
        tap("Background")
        val m = desc("Photo area").visibleBounds
        device.drag(m.centerX(), m.centerY(), m.centerX() - w / 4, m.centerY() + h / 4, 40)
        shot("74-text")
        tap("Adjust")
        shot("75-adjust")
        desc("Brightness")
        tap("Save")
        shot("76-save")
        tap("Save as copy")
        waitFor("nicht gespeichert") { File(dir, "Malen_edited.jpg").exists() }
        val b = decoded(File(dir, "Malen_edited.jpg"))
        assertEquals(800 to 400, b.width to b.height)
        assertTrue("Strich ${Integer.toHexString(b.getPixel(200, 100))}", near(b.getPixel(200, 100), 0xFF202124.toInt()))
        assertTrue("daneben", near(b.getPixel(200, 60), Color.RED))
        assertTrue("Kasten", (690..750).any { near(b.getPixel(it, 100), Color.WHITE) })
        // Mitte: aus vier Farben sind Mischfelder geworden, außen bleibt alles
        assertTrue("Text fehlt", (0 until 800 step 4).any { px -> near(b.getPixel(px, 300), 0xFFFFFFFF.toInt()) })
        assertEquals(800, decoded(file).width)
        assertTrue(near(decoded(file).getPixel(200, 100), Color.RED))
        see("Malen")
        shot("77-saved")
    }

    /** Gedreht, zugeschnitten und bemalt zugleich, geprüft an der Datei. */
    @Test fun editKeepsPlaces() = kotlinx.coroutines.runBlocking {
        val file = corners("Alles.jpg", Bitmap.CompressFormat.JPEG)
        android.media.ExifInterface(file).apply { setAttribute("DateTimeOriginal", "2024:05:06 07:08:09"); saveAttributes() }
        com.xaytag.app.data.rescan(context, listOf(file)); mediaUri(file); Thread.sleep(500)
        com.xaytag.app.data.MediaLibrary.setFavorite(context, file, true)
        val dot = com.xaytag.app.core.Drawn(com.xaytag.app.core.Shape.PEN, listOf(0.75f, 0.125f), Color.BLACK, 0.05f)
        val hide = com.xaytag.app.core.Drawn(com.xaytag.app.core.Shape.HIDE, listOf(0.6f, 0.2f, 0.9f, 0.3f), 0, 0f)
        val edit = com.xaytag.app.core.PhotoEdit(1, com.xaytag.app.core.CropRect(0.5f, 0f, 1f, 1f), listOf(dot, hide), com.xaytag.app.core.Tone(color = -1f))
        val out = com.xaytag.app.data.ImageEditor.edit(context, file, edit, true).file
        assertEquals(file, out)
        val b = decoded(out)
        assertEquals(400 to 400, b.width to b.height)
        // (600,100) im Original, im Ausschnitt (200,100), nach rechts gedreht (300,200)
        assertTrue("Punkt", near(b.getPixel(299, 200), Color.BLACK))
        // Oben rechts Grün, jetzt grau
        b.getPixel(390, 10).let { assertTrue("grau ${Integer.toHexString(it)}", kotlin.math.abs(Color.red(it) - Color.green(it)) < 12 && Color.green(it) in 160..205) }
        assertEquals("2024:05:06 07:08:09", android.media.ExifInterface(out).getAttribute("DateTimeOriginal"))
        assertTrue(com.xaytag.app.data.MediaLibrary.isFavorite(context, out))
        assertTrue(TrashBin(context).systemItems().any { it.name == "Alles.jpg" })
    }

    @Test fun albums() {
        val pictures = File(root, "Pictures")
        listOf("Urlaub", "Urlaub 2026", "Leer").forEach { File(pictures, it).deleteRecursively() }
        com.xaytag.app.data.Prefs(context).albums = emptyList()
        repeat(4) { photo("U$it.jpg", Color.HSVToColor(floatArrayOf(it * 70f, 0.5f, 0.8f)), 800, 600) }
        com.xaytag.app.data.rescan(context, listOf(dir))
        mediaUri(File(dir, "U3.jpg")); Thread.sleep(1500)
        com.xaytag.app.data.MediaLibrary.setFavorite(context, File(dir, "U0.jpg"), true)
        try {
            launchIcon(AppActivity.GALLERY_LAUNCHER)
            tap("All")
            desc("U0.jpg").longClick()
            see("1 selected")
            desc("U1.jpg").click()
            see("2 selected")
            shot("80-actions")
            tap("Album")
            see("New album")
            shot("81-sheet")
            tap("New album")
            fields("Urlaub")
            tap("Create")
            waitFor("nicht verschoben") { File(pictures, "Urlaub").list().orEmpty().filter { !it.startsWith(".") }.sorted() == listOf("U0.jpg", "U1.jpg") }
            assertFalse(File(dir, "U0.jpg").exists())
            see("Moved 2 items to Urlaub")
            waitFor("Favorit verloren") { com.xaytag.app.data.MediaLibrary.isFavorite(context, File(pictures, "Urlaub/U0.jpg")) }
            tap("Albums")
            see("Urlaub")
            shot("82-albums")
            tap("Urlaub")
            desc("U1.jpg")
            // Weitere Fotos aus dem Album heraus dazuholen, als Kopie
            desc("Add photos").click()
            see("Add to Urlaub")
            desc("U2.jpg").click()
            shot("83-adding")
            tap("Copy here")
            waitFor("nicht kopiert") { File(pictures, "Urlaub/U2.jpg").exists() && File(dir, "U2.jpg").exists() }
            desc("U2.jpg")
            shot("84-album")
            desc("Rename album").click()
            fields("Urlaub 2026")
            tap("Rename")
            waitFor("nicht umbenannt") { File(pictures, "Urlaub 2026/U1.jpg").exists() }
            see("Urlaub 2026")
            desc("U0.jpg")
            waitFor("Favorit nach Umbenennen verloren") { com.xaytag.app.data.MediaLibrary.isFavorite(context, File(pictures, "Urlaub 2026/U0.jpg")) }
            desc("More").click()
            tap("Delete album")
            see("3 items")
            device.findObjects(By.text("Delete album")).last().click()
            waitFor("nicht gelöscht") { !File(pictures, "Urlaub 2026/U1.jpg").exists() }
            assertTrue(TrashBin(context).systemItems().any { it.name == "U1.jpg" })
            // Leeres Album
            tap("New album")
            fields("Leer")
            tap("Create")
            see("This album is empty.")
            shot("85-empty")
            device.pressBack()
            see("Leer")
        } finally {
            listOf("Urlaub", "Urlaub 2026", "Leer").forEach { File(pictures, it).deleteRecursively() }
        }
    }

    @Test fun darkAndLight() {
        repeat(5) { photo("G$it.jpg", Color.HSVToColor(floatArrayOf(it * 60f, 0.45f, 0.75f)), 800, 600) }
        File(dir, "Notizen.txt").writeText("x"); File(dir, "Plan.pdf").writeText("x"); File(dir, "Ordner").mkdir()
        com.xaytag.app.data.rescan(context, listOf(dir))
        Thread.sleep(2500)
        try {
            for (mode in listOf("yes", "no")) {
                device.executeShellCommand("cmd uimode night $mode")
                Thread.sleep(1200)
                launchIcon(AppActivity.GALLERY_LAUNCHER)
                tap("All")
                shot("90-gallery-$mode")
                openFolder(dir)
                see("G1.jpg")
                shot("91-folder-$mode")
                tap("G1.jpg")
                desc("Rotate")
                shot("92-photo-$mode")
                device.pressBack()
                tap("Home")
                shot("93-home-$mode")
            }
        } finally {
            device.executeShellCommand("cmd uimode night no")
        }
    }

    @Test fun storageAndDuplicates() {
        val a = photo("Original.jpg", Color.rgb(70, 90, 200))
        val b = File(dir, "Zweite Kopie.jpg").also { a.copyTo(it) }
        photo("Anderes.jpg", Color.rgb(200, 90, 70))
        launchIcon("com.xaytag.app.MainActivity")
        repeat(4) { if (!device.hasObject(By.text("Storage"))) device.pressBack(); Thread.sleep(500) }
        if (!device.hasObject(By.text("Storage"))) launchIcon("com.xaytag.app.MainActivity")
        tap("Storage")
        see("Apps and system")
        shot("41-storage")
        tap("Large files")
        shot("42-large")
        tap("Duplicates")
        tap("Find duplicates")
        see("extra copies")
        tap("Select all extra copies")
        // Gleiche Bildschirmfotos aus anderen Tests zählen auch mit.
        see(" file")
        see("Clear")
        shot("43-duplicates")
        tap("Move to trash")
        device.wait(Until.findObject(By.text("Move to trash?")), 5000)
        Thread.sleep(500)
        // Oben der Dialog, unten die Leiste
        device.findObjects(By.text("Move to trash")).minByOrNull { it.visibleBounds.top }!!.click()
        waitFor("nicht gelöscht") { a.exists() != b.exists() }
        see("No duplicates found.")
    }

    /** Füllt die Eingabefelder von oben nach unten. */
    private fun fields(vararg texts: String) {
        waitFor("${texts.size} Felder nicht da") { device.findObjects(By.clazz("android.widget.EditText")).size == texts.size }
        texts.forEachIndexed { i, text ->
            device.findObjects(By.clazz("android.widget.EditText")).sortedBy { it.visibleBounds.top }[i].text = text
            Thread.sleep(300)
        }
    }

    @Test fun vault() {
        val store = File(root, ".NFDVault")
        val began = System.nanoTime()
        com.xaytag.app.core.VaultKey.wrap(ByteArray(32), "abc".toCharArray())
        android.util.Log.e("NFD", "Schlüssel aus Passwort: ${(System.nanoTime() - began) / 1_000_000} ms")
        store.deleteRecursively()
        val picture = photo("Privat.jpg", Color.rgb(120, 40, 140))
        val original = picture.readBytes()
        clip("Privatfilm.mp4")
        asset("song.mp3", "Privatlied.mp3")
        File(dir, "Geheim.txt").writeText("streng geheim")
        PdfDocument().apply {
            repeat(3) { i ->
                val page = startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
                page.canvas.drawText("Seite ${i + 1}", 80f, 120f, Paint().apply { textSize = 48f })
                finishPage(page)
            }
            File(dir, "Geheim.pdf").outputStream().use { writeTo(it) }
            close()
        }
        openFolder(dir)
        hold("Privat.jpg")
        tap("Select all")
        see("5 selected")
        tap("More")
        tap("Move to vault")
        see("Set up vault")
        fields("richtig langes wort", "richtig langes wort")
        shot("50-setup")
        tap("Create vault")
        see("5 files", 60_000)
        shot("51-confirm")
        device.findObjects(By.text("Move to vault")).last().click()
        waitFor("nicht verschoben") { dir.listFiles()!!.isEmpty() }
        see("Privat.jpg")
        shot("52-vault")
        // Auf dem Speicher steht nichts Lesbares
        val raw = store.walk().filter { it.isFile }.toList()
        assertEquals(5, raw.count { it.name.endsWith(".nfdv") })
        raw.forEach { f ->
            val text = String(f.readBytes(), Charsets.ISO_8859_1)
            assertFalse(text.contains("geheim", true) || text.contains("Privat") || text.contains("JFIF"))
        }

        tap("Privat.jpg")
        desc("Rotate")
        shot("53-picture")
        device.pressBack()
        tap("Privatfilm.mp4")
        see("0:02")
        shot("54-video")
        device.pressBack()
        tap("Privatlied.mp3")
        see("0:02")
        device.pressBack()
        tap("Geheim.pdf")
        see("1 / 3")
        shot("55-pdf")
        device.pressBack()
        tap("Geheim.txt")
        see("streng geheim")
        assertTrue(context.cacheDir.walk().none { it.isFile && it.name.endsWith(".pdf") })

        // App verlassen sperrt, auch den Viewer
        device.pressHome()
        Thread.sleep(1500)
        assertFalse(com.xaytag.app.data.Vault.unlocked)
        launchIcon("com.xaytag.app.MainActivity")
        see("Forgot password?")
        shot("56-locked")
        fields("falsches wort")
        tap("Unlock")
        see("Wrong password", 60_000)
        fields("richtig langes wort")
        tap("Unlock")
        see("Privat.jpg", 60_000)

        tap("More")
        tap("Change password")
        fields("richtig langes wort", "ganz anderes wort", "ganz anderes wort")
        tap("Change")
        see("Password changed", 90_000)
        desc("Lock vault").click()
        see("This folder is empty.")
        tap("Home")
        tap("Vault")
        fields("ganz anderes wort")
        tap("Unlock")
        device.wait(Until.findObject(By.text("Privat.jpg")), 60_000).longClick()
        see("1 selected")
        tap("Restore")
        waitFor("nicht zurück") { picture.exists() }
        assertTrue(original.contentEquals(picture.readBytes()))
        see("Restored 1 file")
        store.deleteRecursively()
    }

    /** Alle vier Lagen, in denen eine Handykamera ein Foto ablegt. */
    @Test fun cameraOrientations() {
        // Oben links muss immer Rot sein, wenn die Pixel passend zur Angabe gedreht abgelegt sind.
        for ((orientation, turn) in listOf(1 to 0f, 3 to 180f, 6 to 270f, 8 to 90f)) {
            val upright = decoded(corners("quelle.jpg", Bitmap.CompressFormat.JPEG))
            val stored = Bitmap.createBitmap(upright, 0, 0, 800, 400, android.graphics.Matrix().apply { postRotate(turn) }, false)
            val file = File(dir, "Lage$orientation.jpg").apply { outputStream().use { stored.compress(Bitmap.CompressFormat.JPEG, 95, it) } }
            android.media.ExifInterface(file).apply { setAttribute("Orientation", "$orientation"); saveAttributes() }
            com.xaytag.app.data.rescan(context, listOf(file))
            val b = decoded(file)
            assertEquals("Lage $orientation", 800 to 400, b.width to b.height)
            assertTrue("Lage $orientation", near(b.getPixel(100, 100), Color.RED) && near(b.getPixel(700, 300), Color.YELLOW))
            val id = mediaUri(file)!!
            Thread.sleep(700)
            val t = context.contentResolver.loadThumbnail(id, android.util.Size(384, 384), null).copy(Bitmap.Config.ARGB_8888, false)
            assertTrue("Vorschau $orientation: ${t.width}x${t.height}", t.width > t.height && near(t.getPixel(t.width / 8, t.height / 4), Color.RED))
            view(id, "image/jpeg")
            see("Lage$orientation.jpg")
            Thread.sleep(1200)
            val shot = inst.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false)
            // Bildschirm hochkant, Bild quer: Breite ganz gefüllt, Mitte der Höhe
            val w = shot.width
            val m = shot.height / 2
            assertTrue("Anzeige $orientation", near(shot.getPixel(w / 5, m - w / 8), Color.RED) && near(shot.getPixel(w * 4 / 5, m + w / 8), Color.YELLOW))
            device.pressBack()
        }
    }

    /** Aus der Kamera folgt das Bild dem Handy, und die endgültige Fassung ersetzt die vorläufige. */
    @Test fun cameraFinishesLater() {
        val file = photo("PXL_1.jpg", Color.rgb(200, 30, 30))
        val uri = mediaUri(file)!!
        view(uri, "image/jpeg")
        see("PXL_1.jpg")
        Thread.sleep(1500)
        fun middle() = inst.uiAutomation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false).let { it.getPixel(it.width / 2, it.height / 2) }
        assertTrue(near(middle(), Color.rgb(200, 30, 30)))
        photo("PXL_1.jpg", Color.rgb(30, 160, 60))
        waitFor("nicht neu geladen") { near(middle(), Color.rgb(30, 160, 60)) }
        assertTrue(device.executeShellCommand("dumpsys activity activities").contains("fullSensor", true) ||
            device.executeShellCommand("dumpsys window displays").contains("FULL_SENSOR", true))
    }

    @Test fun dragToSelect() {
        repeat(12) { photo("D${10 + it}.jpg", Color.HSVToColor(floatArrayOf(it * 30f, 0.6f, 0.7f)), 400, 300) }
        com.xaytag.app.data.rescan(context, listOf(dir))
        Thread.sleep(2500)
        openFolder(dir)
        see("D10.jpg")
        fun center(name: String) = device.wait(Until.findObject(By.text(name)), 5000).visibleCenter
        var a = center("D10.jpg")
        var b = center("D14.jpg")
        device.drag(a.x, a.y, b.x, b.y, 40)
        see("5 selected")
        shot("60-drag-list")
        // Auf einem gewählten Eintrag beginnen nimmt weg
        a = center("D13.jpg")
        b = center("D14.jpg")
        device.drag(a.x, a.y, b.x, b.y, 40)
        see("3 selected")
        desc("Clear selection").click()

        launchIcon(AppActivity.GALLERY_LAUNCHER)
        fun tile(name: String) = desc(name).visibleCenter
        desc("D10.jpg")
        val names = (0 until 12).map { "D${10 + it}.jpg" }.sortedWith(compareBy({ tile(it).y }, { tile(it).x }))
        a = tile(names[1])
        b = tile(names[6])
        device.drag(a.x, a.y, b.x, b.y, 40)
        see("6 selected")
        shot("61-drag-gallery")
        desc(names[0]).click()
        see("7 selected")
        desc("Clear selection").click()
        // Kurzes Wischen scrollt weiter und wählt nichts aus
        device.swipe(a.x, a.y + 400, a.x, a.y, 10)
        assertFalse(device.hasObject(By.textContains("selected")))
    }

    @Test fun hiddenFolder() {
        File(context.filesDir, "hidden").deleteRecursively()
        photo("Versteckt.jpg", Color.rgb(30, 90, 140))
        openFolder(dir)
        hold("Versteckt.jpg")
        tap("More")
        tap("Move to hidden folder")
        see("Set up a PIN")
        device.executeShellCommand("locksettings set-pin 4711")
        try {
            openFolder(dir)
            hold("Versteckt.jpg")
            tap("More")
            tap("Move to hidden folder")
            fun pin() {
                waitFor("keine PIN-Abfrage") { device.hasObject(By.clazz("android.widget.EditText").pkg("com.android.systemui")) || device.hasObject(By.text("Use PIN")) }
                device.findObject(By.text("Use PIN"))?.click()
                Thread.sleep(1000)
                shot("62-pin")
                device.executeShellCommand("input text 4711")
                device.pressEnter()
            }
            pin()
            see("1 file")
            shot("63-hidden-confirm")
            device.findObjects(By.text("Move to hidden folder")).last().click()
            waitFor("nicht verschoben") { !File(dir, "Versteckt.jpg").exists() }
            see("Versteckt.jpg")
            shot("64-hidden")
            tap("Versteckt.jpg")
            desc("Rotate")
            device.pressHome()
            Thread.sleep(1500)
            assertFalse(com.xaytag.app.data.Hidden.unlocked)
            launchIcon("com.xaytag.app.MainActivity")
            pin()
            hold("Versteckt.jpg")
            tap("Restore")
            waitFor("nicht zurück") { File(dir, "Versteckt.jpg").exists() }
        } finally {
            device.executeShellCommand("locksettings clear --old 4711")
        }
    }

    private fun launchers() = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName), 0).map { it.activityInfo.name.substringAfterLast('.') }

    private fun scrollTo(text: String) {
        androidx.test.uiautomator.UiScrollable(androidx.test.uiautomator.UiSelector().scrollable(true)).scrollIntoView(androidx.test.uiautomator.UiSelector().text(text))
    }

    /** Wie aus einer anderen App: Teilen, Ordner wählen, speichern. */
    @Test fun savesSharedFiles() {
        fun media(name: String, text: String) = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put("_display_name", name); put("mime_type", "application/pdf"); put("relative_path", "Download/NFDShare") })!!.also { u -> context.contentResolver.openOutputStream(u)!!.use { it.write(text.toByteArray()) } }
        val a = media("Angebot.pdf", "eins"); val b = media("Plan.pdf", "zwei")
        val targets = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType("application/pdf"), 0).map { it.activityInfo.name }
        assertTrue("$targets", "com.xaytag.app.SaveHere" in targets)
        fun send(i: Intent) = context.startActivity(i.setType("application/pdf").setClassName(context.packageName, "com.xaytag.app.SaveHere").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        try {
            com.xaytag.app.data.Prefs(context).saveFolder = null
            send(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, a)); see("Angebot.pdf"); see("Save here"); shot("90-teilen")
            tap("Home"); see("open a folder to save it"); shot("91-teilen-start")
            context.startActivity(Intent(context, AppActivity::class.java).putExtra(AppActivity.EXTRA_FOLDER, dir.path).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); see("NFDTest"); tap("Save here"); see("Saved Angebot.pdf")
            assertEquals("eins", File(dir, "Angebot.pdf").readText())
            // Zwei auf einmal, eine gibt es schon. Der letzte Ordner ist gleich offen.
            send(Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(a, b))); see("2 files"); see("NFDTest"); tap("Save here"); tap("Keep both"); until { dir.list()!!.size == 3 }
            assertEquals(setOf("Angebot.pdf", "Angebot (1).pdf", "Plan.pdf"), dir.list()!!.toSet())
            // Text wird eine Textdatei
            send(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "Hallo")); tap("Save here"); until { File(dir, "Shared text.txt").exists() }; assertEquals("Hallo", File(dir, "Shared text.txt").readText())
        } finally { listOf(a, b).forEach { context.contentResolver.delete(it, null, null) } }
    }

    private fun until(what: () -> Boolean) { repeat(60) { if (what()) return; Thread.sleep(200) }; assertTrue("Zeit abgelaufen", what()) }

    /** Bild aus einem Chat in die Galerie, danach ist wieder die andere App da. */
    @Test fun savesToGallery() {
        val settings = "com.android.settings"
        fun here(name: String) = until { device.currentPackageName == name }
        val u = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply { put("_display_name", "IMG-Chat.jpg"); put("mime_type", "image/jpeg"); put("relative_path", "Download/NFDShare") })!!
        context.contentResolver.openOutputStream(u)!!.use { o -> android.graphics.Bitmap.createBitmap(600, 800, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF557799.toInt()) }.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, o) }
        fun targets(type: String) = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_SEND).setType(type), 0).map { it.activityInfo.name }
        for (t in listOf("image/jpeg", "image/*", "video/mp4")) assertTrue(t, "com.xaytag.app.SaveToGallery" in targets(t))
        assertFalse("com.xaytag.app.SaveToGallery" in targets("application/pdf"))
        fun send(to: String) {
            context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); here(settings)
            context.startActivity(Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, u).setClassName(context.packageName, "com.xaytag.app.$to").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)); here(context.packageName)
        }
        val pictures = android.os.Environment.getExternalStoragePublicDirectory("Pictures"); val album = File(pictures, "NFDChat"); val plain = File(pictures, "IMG-Chat.jpg")
        try {
            send("SaveToGallery"); see("Save to the gallery"); see("IMG-Chat.jpg"); shot("93-in-galerie")
            tap("New album"); device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000).text = "NFDChat"; tap("Create"); here(settings); until { File(album, "IMG-Chat.jpg").exists() }
            // Das letzte Album steht beim nächsten Mal oben
            send("SaveToGallery"); see("NFDChat"); shot("94-album"); tap("NFDChat"); here(settings); until { album.list()!!.size == 2 }
            send("SaveToGallery"); tap("No album"); here(settings); until { plain.exists() }
            // Ordner suchen und dann doch nicht: einmal abbrechen genügt
            com.xaytag.app.data.Prefs(context).saveFolder = dir
            send("SaveHere"); see("Save here"); device.pressBack(); here(settings)
            send("SaveHere"); see("Save here"); tap("Save here"); here(settings); until { File(dir, "IMG-Chat.jpg").exists() }
        } finally { context.contentResolver.delete(u, null, null); album.deleteRecursively(); plain.delete() }
    }

    @Test fun iconColors() {
        val files = com.xaytag.app.ui.AppIcon(context, "com.xaytag.app.MainActivity", "com.xaytag.app.Icon")
        val gallery = com.xaytag.app.ui.AppIcon(context, "com.xaytag.app.GalleryLauncher", "com.xaytag.app.Gallery")
        fun list() = launchers().toSet()
        assertEquals(setOf("MainActivity", "GalleryLauncher"), list())
        try {
            openFolder(dir)
            see("This folder is empty.")
            device.pressBack()
            tap("Settings")
            shot("94-settings")
            scrollTo("Icon of NFD Gallery")
            tap("Icon of NFD Gallery")
            tap("Soft orange")
            waitFor("${list()}") { list() == setOf("MainActivity", "GallerySoftOrange") }
            shot("95-gallery-icon")
            device.pressBack()
            // Das umgefärbte Icon öffnet weiter die Galerie, das andere die Dateien
            launchIcon("com.xaytag.app.GallerySoftOrange")
            see("Favorites")
            launchIcon("com.xaytag.app.MainActivity")
            see("Set as default")
            // Ausblenden und in derselben Farbe zurück
            gallery.choose(null)
            assertEquals(setOf("MainActivity"), list())
            gallery.show()
            assertEquals(setOf("MainActivity", "GallerySoftOrange"), list())
            files.choose(com.xaytag.app.ui.ICON_COLORS[1])
            assertEquals(setOf("IconTeal", "GallerySoftOrange"), list())
            launchIcon("com.xaytag.app.IconTeal")
            openFolder(dir)
            see("This folder is empty.")
        } finally {
            files.choose(com.xaytag.app.ui.ICON_COLORS[0])
            gallery.choose(com.xaytag.app.ui.ICON_COLORS[0])
        }
    }

    @Test fun wordFile() {
        asset("report.docx", "Bericht.docx"); asset("report.doc", "Alt.doc"); File(dir, "Kaputt.docx").writeText("nichts")
        openFolder(dir); tap("Bericht.docx"); see("Page view"); see("Motor test report"); see("Merged across"); shot("95-word")
        tap("Search"); device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000).text = "phase"; see("1 / 1"); device.findObject(By.clazz("android.widget.EditText")).text = "e"; see("1 / "); shot("96-word-search"); tap("Close search")
        tap("Page view"); shot("97-word-page"); tap("Page view")
        // Bild, Formel und zweite Seite
        repeat(3) { device.swipe(500, 1600, 500, 500, 25) }; Thread.sleep(800); see("Last line of the report."); shot("98-word-end")
        device.setOrientationLeft(); Thread.sleep(2500); shot("98-word-turned"); device.setOrientationNatural(); Thread.sleep(1500)
        tap("PDF, print"); Thread.sleep(7000); device.takeScreenshot(File(shots, "99-word-print.png")); device.pressBack(); see("Page view", 15_000)
        tap("Edit with"); Thread.sleep(1000); see("Bericht.docx"); device.pressBack()
        openFolder(dir); tap("Alt.doc"); see("Old Word format"); see("Motor test report"); shot("99-word-old"); device.pressBack()
        tap("Kaputt.docx"); see("not a Word file"); device.pressBack()
        // Dunkel, und aus einer anderen App
        device.executeShellCommand("cmd uimode night yes"); Thread.sleep(1500)
        try {
            val type = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            assertTrue(context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://x/y"), type), 0).any { it.activityInfo.packageName == context.packageName })
            view(com.xaytag.app.data.shareUri(context, File(dir, "Bericht.docx")), type); see("Motor test report"); shot("99-word-dark")
        } finally { device.executeShellCommand("cmd uimode night no"); Thread.sleep(1000) }
    }
}
