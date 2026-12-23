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

    private fun see(text: String) = assertTrue("'$text' nicht sichtbar", device.wait(Until.hasObject(By.textContains(text)), 10_000))

    private fun openFolder(path: File) {
        context.startActivity(
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_FOLDER, path.path)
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
        tap("Bild 2.jpg")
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
        tap("More")
        tap("Save rotated copy")
        Thread.sleep(2000)
        assertTrue(File(dir, "A_rotated.jpg").exists())
        assertEquals("6", android.media.ExifInterface(File(dir, "A_rotated.jpg")).getAttribute("Orientation"))
        assertEquals(null, android.media.ExifInterface(first).getAttribute("Orientation")?.takeIf { it != "0" && it != "1" })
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
        launchIcon(MainActivity.GALLERY_LAUNCHER)
        see("NFD Gallery")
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
        desc("Add to favorites").click()
        desc("Remove from favorites")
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
        launchIcon(MainActivity.GALLERY_LAUNCHER)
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
        val chat = File(dir, "WhatsApp Images").apply { mkdirs() }
        photo("x.jpg", Color.rgb(20, 140, 60)).renameTo(File(chat, "IMG-20221224-WA0003.jpg"))
        com.xaytag.app.data.rescan(context, listOf(dir))
        Thread.sleep(3000)
        launchIcon(MainActivity.GALLERY_LAUNCHER)
        desc("Neu.jpg")
        see("Dec 20, 2023")
        see("Dec 24, 2022")
        shot("25-years")
        tap("Settings")
        androidx.test.uiautomator.UiScrollable(androidx.test.uiautomator.UiSelector().scrollable(true)).scrollTextIntoView("Show WhatsApp media")
        tap("Show WhatsApp media")
        shot("26-whatsapp")
        device.pressBack()
        desc("DSC_1.jpg")
        assertTrue(device.wait(Until.gone(By.desc("IMG-20221224-WA0003.jpg")), 8000))
        assertFalse(device.hasObject(By.textContains("2022")))
        assertTrue(File(chat, "IMG-20221224-WA0003.jpg").exists())
        com.xaytag.app.data.Prefs(context).showWhatsApp = true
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
}
