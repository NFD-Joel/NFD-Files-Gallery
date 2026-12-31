package com.xaytag.app.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String, text: String = path): File =
        File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun dir(path: String) = File(tmp.root, path).apply { mkdirs() }
    private fun leftovers() = tmp.root.walk().filter { it.name.startsWith(PART_PREFIX) }.toList()

    @Test fun copyKeepsBothAndDate() {
        val a = file("a/x.txt", "neu").apply { setLastModified(1_600_000_000_000) }
        file("b/x.txt", "alt")
        val new = FileOps.copy(listOf(a), dir("b"), Conflict.KEEP_BOTH).single()
        assertEquals("x (1).txt", new.name)
        assertEquals("neu", new.readText())
        assertEquals(1_600_000_000_000, new.lastModified())
        assertEquals("alt", File(tmp.root, "b/x.txt").readText())
        assertTrue(leftovers().isEmpty())
    }

    @Test fun copySkipAndReplace() {
        val a = file("a/x.txt", "neu")
        val old = file("b/x.txt", "alt")
        assertTrue(FileOps.copy(listOf(a), dir("b"), Conflict.SKIP).isEmpty())
        assertEquals("alt", old.readText())
        FileOps.copy(listOf(a), dir("b"), Conflict.REPLACE)
        assertEquals("neu", old.readText())
    }

    @Test fun replacingAFileWithItselfKeepsIt() {
        val a = file("a/x.txt", "inhalt")
        FileOps.copy(listOf(a), dir("a"), Conflict.REPLACE)
        assertEquals("inhalt", a.readText())
        FileOps.move(listOf(a), dir("a"), Conflict.REPLACE)
        assertEquals("inhalt", a.readText())
    }

    @Test fun folderIntoItselfIsRefused() {
        file("a/x.txt")
        assertThrows(IOException::class.java) { FileOps.copy(listOf(dir("a")), dir("a/b"), Conflict.KEEP_BOTH) }
        assertThrows(IOException::class.java) { FileOps.move(listOf(dir("a")), dir("a"), Conflict.KEEP_BOTH) }
        assertTrue(File(tmp.root, "a/x.txt").exists())
        // Gleicher Namensanfang ist kein Unterordner.
        FileOps.move(listOf(dir("a")), dir("ab"), Conflict.KEEP_BOTH)
        assertTrue(File(tmp.root, "ab/a/x.txt").exists())
    }

    @Test fun moveMergeSkipKeepsSkippedOriginals() {
        file("a/f/1.txt", "neu")
        file("a/f/2.txt", "zwei")
        file("b/f/1.txt", "alt")
        FileOps.move(listOf(dir("a/f")), dir("b"), Conflict.REPLACE)
        assertEquals("neu", File(tmp.root, "b/f/1.txt").readText())
        assertEquals("zwei", File(tmp.root, "b/f/2.txt").readText())
        assertFalse(File(tmp.root, "a/f").exists())
        file("c/f/1.txt", "drei")
        assertTrue(FileOps.move(listOf(dir("c/f")), dir("b"), Conflict.SKIP).isEmpty())
        assertEquals("drei", File(tmp.root, "c/f/1.txt").readText())
    }

    @Test fun cancelLeavesNoPartialFile() {
        val big = File(tmp.root, "big.bin").apply { writeBytes(ByteArray(5_000_000)) }
        val progress = object : Progress() {
            override fun bytes(count: Long) { cancelled = true }
        }
        assertThrows(CancelledException::class.java) { FileOps.copy(listOf(big), dir("b"), Conflict.KEEP_BOTH, progress) }
        assertTrue(dir("b").listFiles()!!.isEmpty())
        assertTrue(big.exists())
    }

    @Test fun rename() {
        val a = file("a.txt")
        file("b.txt")
        assertThrows(IOException::class.java) { FileOps.rename(a, "b.txt") }
        assertThrows(IOException::class.java) { FileOps.rename(a, "../c.txt") }
        assertEquals("A.txt", FileOps.rename(a, "A.txt").name)
    }

    @Test fun trashRoundTrip() {
        var time = 1_000_000_000_000
        val trash = Trash(tmp.root) { time }
        val a = file("d/größe ä.txt", "1")
        trash.put(a)
        assertFalse(a.exists())
        file("d/größe ä.txt", "2")
        val back = trash.restore(trash.list().single())
        assertEquals("größe ä (1).txt", back.name)
        assertEquals("1", back.readText())
        assertTrue(trash.list().isEmpty())

        trash.put(back)
        time += 29 * 86_400_000L
        trash.purgeOld(30)
        assertEquals(1, trash.list().size)
        time += 2 * 86_400_000L
        trash.purgeOld(30)
        assertTrue(trash.list().isEmpty())
        assertThrows(IOException::class.java) { trash.put(tmp.root) }
        assertThrows(IOException::class.java) { trash.put(File(tmp.root, TRASH_DIR)) }
    }

    @Test fun trashRestoresIntoDeletedFolder() {
        val trash = Trash(tmp.root)
        val a = file("weg/a.txt")
        trash.put(a)
        File(tmp.root, "weg").delete()
        assertTrue(trash.restore(trash.list().single()).exists())
    }

    @Test fun trashWithoutInfoIsNeverPurged() {
        val trash = Trash(tmp.root)
        trash.put(file("a.txt"))
        File(tmp.root, TRASH_DIR).walk().first { it.name == "info" }.delete()
        trash.purgeOld(0)
        assertEquals(1, trash.list().size)
    }

    @Test fun zipRoundTrip() {
        file("s/ü/1.txt", "eins")
        dir("s/leer")
        val zip = Zip.pack(listOf(dir("s")), File(tmp.root, "p.zip"))
        val out = Zip.unpack(zip, tmp.root)
        assertEquals("p", out.name)
        assertEquals("eins", File(out, "s/ü/1.txt").readText())
        assertTrue(File(out, "s/leer").isDirectory)
        assertEquals("p (1)", Zip.unpack(zip, tmp.root).name)
        assertTrue(leftovers().isEmpty())
    }

    @Test fun zipCannotEscape() {
        for (evil in listOf("../evil.txt", "a/../../evil.txt", "..\\evil.txt")) {
            val zip = File(tmp.root, "e.zip")
            ZipOutputStream(FileOutputStream(zip)).use {
                it.putNextEntry(ZipEntry("ok.txt")); it.write(1); it.closeEntry()
                it.putNextEntry(ZipEntry(evil)); it.write(1); it.closeEntry()
            }
            assertThrows(IOException::class.java) { Zip.unpack(zip, dir("ziel")) }
            assertTrue(dir("ziel").listFiles()!!.isEmpty())
            assertFalse(File(tmp.root, "evil.txt").exists())
        }
    }

    @Test fun naturalOrder() {
        assertEquals(listOf("a1", "a2", "A10", "b"), listOf("b", "A10", "a2", "a1").sortedWith(NaturalOrder))
        assertTrue(NaturalOrder.compare("a", "A") != 0)
    }

    @Test fun listingAndSearch() {
        file("r/b.txt"); file("r/.versteckt"); file("r/z/bild.JPG"); dir("r/$TRASH_DIR")
        assertEquals(listOf("z", "b.txt"), listFolder(dir("r"), false, SortBy.NAME, false)!!.map { it.name })
        assertEquals(listOf("z", ".versteckt", "b.txt"), listFolder(dir("r"), true, SortBy.NAME, false)!!.map { it.name })
        val hits = mutableListOf<Item>()
        search(dir("r"), "BILD", false) { hits += it; true }
        assertEquals(Kind.IMAGE, hits.single().kind)
        assertNull(listFolder(File(tmp.root, "gibtsnicht"), false, SortBy.NAME, false))
    }

    @Test fun textKeepsEncoding() {
        fun roundTrip(bytes: ByteArray) = readText(bytes.inputStream())!!.let { assertArrayEquals(bytes, it.encode(it.text)); it.text }
        assertEquals("ä\nb", roundTrip("ä\r\nb".toByteArray()))
        assertEquals("a\r\nb\nc", roundTrip("a\r\nb\nc".toByteArray()))
        assertEquals("ä", roundTrip("ä".toByteArray(Charsets.ISO_8859_1)))
        assertEquals("ä", roundTrip(byteArrayOf(-1, -2) + "ä".toByteArray(Charsets.UTF_16LE)))
        assertEquals("", roundTrip(ByteArray(0)))
        assertNull(readText(byteArrayOf(1, 0, 2).inputStream()))
        assertTrue(readText(("x".repeat(MAX_TEXT - 1) + "ä").toByteArray().inputStream())!!.truncated)
    }

    private fun sample(n: String) = listOf("src/androidTest/assets/$n", "app/src/androidTest/assets/$n").map { java.io.File(it) }.first { it.exists() }
    /** Kleine Word-Datei nur aus einem Text. */
    private fun docx(body: String, vararg more: Pair<String, String>): java.io.InputStream {
        val o = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(o).use { z -> (listOf("word/document.xml" to "<w:document xmlns:w=\"w\" xmlns:r=\"r\"><w:body>$body</w:body></w:document>") + more).forEach { (n, t) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return o.toByteArray().inputStream()
    }
    private fun plain(w: WordFile) = w.body.replace(Regex("</p>|</h[1-6]>|<br>"), "\n").replace(Regex("<[^>]*>"), "").replace("&#160;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")

    @Test fun word() {
        val w = sample("report.docx").inputStream().use(::readWord); val t = plain(w)
        System.getenv("WORD_OUT")?.let { d -> java.io.File(d, "r.html").writeText(w.page(true)); java.io.File(d, "p.html").writeText(w.page(false)); w.pictures.forEach { (k, v) -> java.io.File(d, k).writeBytes(v.bytes) } }
        listOf("Motor test report", "This report shows bold, italic, underlined and red text with a marked word", "äöüß, ñ and <tags> & signs", "• Insulation", "1. Switch off", "3. Measure", "Merged across", "More at example.org", "Kept inserted part", "Last line of the report.", "Muster Workshop", "Internal use only").forEach { assertTrue("$it fehlt in\n$t", it in t) }
        assertFalse("deleted secret" in t); assertNull(w.note); assertEquals(595, w.width); assertEquals(842, w.height)
        assertTrue("<h1" in w.body && "<h2" in w.body && "<sub" !in w.body && "vertical-align:sub" in w.css); assertTrue("<a href=\"https://example.org/motor\">" in w.body)
        assertTrue("colspan=\"3\"" in w.body && "rowspan=\"2\"" in w.body); assertTrue("<mfrac><mrow><msup>" in w.body && "<msqrt>" in w.body)
        assertEquals("image/png", w.pictures.values.single().mime); assertTrue("<img src=\"https://word.invalid/p0\"" in w.body); assertEquals(1, Regex("class=\"pb\"").findAll(w.body).count())
        assertTrue("device-width" in w.page(true) && "width=793" in w.page(false) && "default-src 'none'" in w.page(true))
        // Jede geöffnete Zelle, jeder Absatz geht auch wieder zu
        listOf("p", "div", "table", "tr", "td", "span", "a", "h1", "h2").forEach { x -> assertEquals(x, Regex("<$x[ >]").findAll(w.body).count(), Regex("</$x>").findAll(w.body).count()) }
    }

    @Test fun oldWord() {
        val w = sample("report.doc").inputStream().use(::readWord); val t = plain(w)
        listOf("Motor test report", "bold, italic, underlined and red text", "äöüß, ñ and <tags> & signs", "Insulation", "Merged across", "4.2 A", "More at example.org", "Last line of the report.").forEach { assertTrue("$it fehlt in\n$t", it in t) }
        assertFalse("HYPERLINK" in t); assertTrue(w.note!!.contains("only the text"))
    }

    @Test fun wordDetails() {
        val num = "word/_rels/document.xml.rels" to "<Relationships><Relationship Id=\"a\" Type=\"x/numbering\" Target=\"numbering.xml\"/><Relationship Id=\"b\" Type=\"x/hyperlink\" Target=\"javascript:alert(1)\"/><Relationship Id=\"c\" Type=\"x/footnotes\" Target=\"footnotes.xml\"/></Relationships>"
        val lists = "word/numbering.xml" to "<w:numbering><w:abstractNum w:abstractNumId=\"0\"><w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"upperRoman\"/><w:lvlText w:val=\"%1.\"/></w:lvl><w:lvl w:ilvl=\"1\"><w:numFmt w:val=\"lowerLetter\"/><w:lvlText w:val=\"%1%2)\"/></w:lvl></w:abstractNum><w:num w:numId=\"1\"><w:abstractNumId w:val=\"0\"/></w:num><w:num w:numId=\"2\"><w:abstractNumId w:val=\"0\"/><w:lvlOverride w:ilvl=\"0\"><w:startOverride w:val=\"4\"/></w:lvlOverride></w:num></w:numbering>"
        val notes = "word/footnotes.xml" to "<w:footnotes><w:footnote w:type=\"separator\" w:id=\"0\"/><w:footnote w:id=\"1\"><w:p><w:r><w:t>small note</w:t></w:r></w:p></w:footnote></w:footnotes>"
        fun li(n: Int, l: Int, t: String) = "<w:p><w:pPr><w:numPr><w:ilvl w:val=\"$l\"/><w:numId w:val=\"$n\"/></w:numPr></w:pPr><w:r><w:t>$t</w:t></w:r></w:p>"
        val w = readWord(docx(li(1, 0, "A") + li(1, 1, "B") + li(1, 1, "C") + li(1, 0, "D") + li(1, 1, "E") + li(2, 0, "F") + "<w:p><w:hyperlink r:id=\"b\"><w:r><w:t>bad</w:t></w:r></w:hyperlink><w:r><w:footnoteReference w:id=\"1\"/></w:r></w:p>", num, lists, notes))
        assertEquals("I. A|Ia) B|Ib) C|II. D|IIa) E|IV. F|bad1", plain(w).split("\n").take(7).joinToString("|").trim()); assertFalse("javascript" in w.body); assertTrue("small note" in w.body)
        // Farben und Schriften aus der Datei kommen nie ungeprüft in die Seite
        val evil = readWord(docx("<w:p><w:r><w:rPr><w:color w:val=\"red;}\"/><w:rFonts w:ascii=\"x';}body{display:none\"/></w:rPr><w:t>&lt;script&gt;hi</w:t></w:r></w:p>")); assertTrue("&lt;script&gt;hi" in evil.body); assertFalse("red;" in evil.css || "';}" in evil.css || "{display" in evil.css)
        // Unvollständige Formate, leere Tabellen, fehlende Bilder
        val odd = readWord(docx("<w:tbl><w:tr/></w:tbl><w:tbl/><w:p><w:r><w:drawing><wp:inline><a:blip r:embed=\"zz\"/></wp:inline></w:drawing></w:r></w:p><w:sectPr><w:pgSz w:w=\"x\"/></w:sectPr>")); assertTrue(odd.note!!.startsWith("One item")); assertEquals(595, odd.width)
    }

    @Test fun wordRefuses() {
        fun why(b: ByteArray) = runCatching { readWord(b.inputStream()) }.exceptionOrNull()?.message.orEmpty()
        assertTrue("RTF" in why("{\\rtf1 x}".toByteArray())); assertTrue("not a Word file" in why("hallo".toByteArray())); assertTrue("not a Word file" in why(ByteArray(0)))
        assertTrue(runCatching { readWord(docx("<w:p/>", "x.txt" to "")) }.isSuccess); assertTrue(runCatching { readXml("<!DOCTYPE a [<!ENTITY b \"c\">]><a>&b;</a>".toByteArray()) }.isFailure)
        val old = sample("report.doc").readBytes()
        // Kaputte alte Dateien: ein Fehler in Worten, nie ein Absturz und nie eine Endlosschleife
        val r = java.util.Random(7); repeat(400) { val b = old.copyOf(); repeat(1 + r.nextInt(12)) { b[if (r.nextBoolean()) r.nextInt(3000) else r.nextInt(b.size)] = r.nextInt(256).toByte() }; runCatching { readWord(b.inputStream()) }.exceptionOrNull()?.let { assertTrue("$it", it is WordError) } }
        repeat(20) { val b = old.copyOf(old.size * it / 20); runCatching { readWord(b.inputStream()) }.exceptionOrNull()?.let { e -> assertTrue("$e", e is WordError) } }
    }

    @Test fun markdown() {
        val blocks = parseMarkdown("# T\nabc\ndef\n\n- [x] a\n  - b\n1. c\n> q\n```\nx # y\n```\n---\n|a|b|\n|-|-|\n|1|2|")
        assertEquals(
            listOf(
                Block.Heading(1, "T"), Block.Paragraph("abc\ndef"), Block.ListItem(0, "☑", "a"), Block.ListItem(1, "•", "b"),
                Block.ListItem(0, "1.", "c"), Block.Quote("q"), Block.Code("x # y"), Block.Rule,
                Block.Table(listOf(listOf("a", "b"), listOf("1", "2"))),
            ),
            blocks,
        )
        assertEquals(
            listOf(Span("a "), Span("b", bold = true), Span(" snake_case_x "), Span("c", code = true), Span("l", link = "https://x.y")),
            parseInline("a **b** snake_case_x `c`[l](https://x.y)"),
        )
    }

    @Test fun orientation() {
        assertEquals(6, rotatedOrientation(1, 1))
        assertEquals(1, rotatedOrientation(8, 1))
        assertEquals(3, rotatedOrientation(0, 2))
        assertEquals(7, rotatedOrientation(2, 1))
    }

    @Test fun sizes() {
        assertEquals("999 B", formatSize(999))
        assertEquals("1.0 kB", formatSize(1000))
        assertEquals("1.0 MB", formatSize(999_990))
    }

    @Test fun timelineAlbumsAndFilters() {
        val zone = java.time.ZoneId.of("America/Asuncion")
        fun at(t: String) = java.time.LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
        fun m(id: Long, path: String, t: String, video: Boolean = false, fav: Boolean = false) =
            Media(id, File(path), at(t), 0, video, favorite = fav)
        val list = listOf(
            m(1, "/s/DCIM/Camera/a.jpg", "2026-12-22T23:30:00", fav = true),
            m(2, "/s/Pictures/Screenshots/b.png", "2026-12-22T00:10:00"),
            m(3, "/s/DCIM/Camera/c.mp4", "2026-12-21T23:59:00", video = true),
        )
        assertEquals(
            listOf("2026-12-22", "1", "2", "2026-12-21", "3"),
            timeline(list, zone).map { if (it is Cell.Day) it.date.toString() else (it as Cell.Photo).media.id.toString() },
        )
        assertEquals(listOf("Camera" to 2, "Screenshots" to 1), albums(list).map { it.dir.name to it.items.size })
        assertEquals(listOf(1L), list.filtered(MediaFilter.FAVORITES).map { it.id })
        assertEquals(listOf(2L), list.filtered(MediaFilter.SCREENSHOTS).map { it.id })
        assertEquals(listOf(3L), list.filtered(MediaFilter.VIDEOS).map { it.id })
        assertEquals("0:08", formatDuration(8_900))
        assertEquals("1:01:05", formatDuration(3_665_000))
    }

    @Test fun datesFromNames() {
        val zone = java.time.ZoneId.of("America/Asuncion")
        fun ms(t: String) = java.time.LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()
        val copied = ms("2026-12-10T09:00:00")
        fun day(name: String) = timeFromName(name, copied, zone)?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime().toString() }
        assertEquals("2023-12-24T15:30:12", day("IMG_20231224_153012.jpg"))
        assertEquals("2023-12-24T15:30:12", day("IMG20231224153012.jpg"))
        assertEquals("2023-12-24T15:30:12", day("Screenshot_2023-12-24-15-30-12-123_com.app.png"))
        assertEquals("2023-12-24T15:30:12", day("WhatsApp Image 2023-12-24 at 15.30.12.jpeg"))
        assertEquals("2023-12-24T12:00:07", day("IMG-20231224-WA0007.jpg"))
        assertEquals("2024-07-01T08:00", day("PXL_20240701_120000123.jpg"))
        assertEquals("2026-12-10T09:00", day("VID-20261210-WA0001.mp4"))
        assertEquals("2023-12-24", day("FB_IMG_1703430000000.jpg")!!.take(10))
        for (n in listOf("DSC_0001.jpg", "20991224_000000.jpg", "IMG_20231399.jpg", "12345678901234567.jpg", "20230231.jpg")) assertNull(n, day(n))
        assertEquals(ms("2023-12-24T15:30:12"), timeFromExif("2023:12:24 15:30:12", zone))
        assertNull(timeFromExif("0000:00:00 00:00:00", zone))
        assertNull(timeFromVideo("19040101T000000.000Z"))
        assertEquals(1703431812000, timeFromVideo("20231224T153012.000Z"))
    }

    @Test fun whatsAppFolders() {
        fun wa(p: String) = Media(1, File(p), 0, 0, false).isWhatsApp()
        val base = "/storage/emulated/0"
        assertTrue(wa("$base/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/a.jpg"))
        assertTrue(wa("$base/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/a.png"))
        assertTrue(wa("$base/Android/media/com.whatsapp.w4b/WhatsApp Business/Media/a.mp4"))
        assertTrue(wa("$base/WhatsApp/Media/WhatsApp Video/a.mp4"))
        assertFalse(wa("$base/DCIM/Camera/WhatsApp.jpg"))
        // Bewusst gespeichert, also kein Chat-Speicher.
        listOf("Pictures/WhatsApp", "Movies/WhatsApp", "DCIM/WhatsApp Images", "Download").forEach { assertFalse(it, wa("$base/$it/a.jpg")) }
    }

    @Test fun whatsAppDownloads() {
        val chat = "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media"
        fun m(p: String, added: Long) = Media(1, File(p), 0, 0, false, added = added)
        val new = m("$chat/WhatsApp Images/a.jpg", 200)
        assertTrue(new.shownFor(WhatsApp.NEW, 100))
        assertFalse(new.shownFor(WhatsApp.NEW, 300))
        assertFalse(new.shownFor(WhatsApp.NONE, 100))
        assertTrue(m("$chat/WhatsApp Images/a.jpg", 0).shownFor(WhatsApp.ALL, 100))
        listOf("WhatsApp Images/Sent", ".Statuses", "WhatsApp Profile Photos", "WhatsApp Stickers").forEach { assertFalse(it, m("$chat/$it/a.jpg", 200).shownFor(WhatsApp.NEW, 100)) }
        assertTrue(m("/storage/emulated/0/Pictures/WhatsApp/a.jpg", 0).shownFor(WhatsApp.NONE, 100))
    }

    @Test fun apkStates() {
        assertEquals(ApkState.NEW, apkState(5, setOf("a"), null, emptySet()))
        assertEquals(ApkState.UPDATE, apkState(5, setOf("a"), 4, setOf("a")))
        assertEquals(ApkState.UPDATE, apkState(5, setOf("a", "b"), 4, setOf("a")))
        assertEquals(ApkState.SAME, apkState(4, setOf("a"), 4, setOf("a")))
        assertEquals(ApkState.OLDER, apkState(3, setOf("a"), 4, setOf("a")))
        assertEquals(ApkState.OTHER_KEY, apkState(9, setOf("x"), 4, setOf("a")))
    }

    @Test fun cropMath() {
        val full = CropRect()
        assertTrue(full.isFull)
        assertEquals(CropRect(0.2f, 0.1f, 1f, 1f), full.resized(-1, -1, 0.2f, 0.1f))
        assertEquals(CropRect(0f, 0f, 1f, 1f), full.resized(1, 1, 5f, 5f))
        assertEquals(0.05f, full.resized(-1, 0, 5f, 0f).width, 1e-5f)
        assertEquals(CropRect(0f, 0f, 0.5f, 0.5f), CropRect(0.2f, 0.3f, 0.7f, 0.8f).moved(-9f, -9f))
        val wide = CropRect.centered(0.5f)
        assertEquals(CropRect(0.25f, 0f, 0.75f, 1f), wide)
        for ((sx, sy) in listOf(-1 to -1, 1 to -1, -1 to 1, 1 to 1)) for (d in listOf(-0.3f, 0.1f, 2f)) {
            val r = wide.resized(sx, sy, d, d, 0.5f)
            assertEquals(0.5f, r.width / r.height, 1e-3f)
            assertTrue("$r", r.left >= -1e-6 && r.top >= -1e-6 && r.right <= 1.00001f && r.bottom <= 1.00001f)
        }
        // Oben rechts im einmal nach rechts gedrehten Bild lag vorher oben links.
        assertEquals(CropRect(0f, 0f, 0.5f, 0.25f), CropRect(0.75f, 0f, 1f, 0.5f).beforeTurns(1))
        val r = CropRect(0.125f, 0.25f, 0.5f, 0.75f)
        assertEquals(r, r.beforeTurns(4))
        assertEquals(CropRect(0.5f, 0.25f, 0.875f, 0.75f), r.beforeTurns(2))
        assertEquals(r.beforeTurns(3), r.beforeTurns(-1))
    }

    private fun jpeg(little: Boolean, orientation: Int?): ByteArray {
        fun s(v: Int) = if (little) byteArrayOf(v.toByte(), (v shr 8).toByte()) else byteArrayOf((v shr 8).toByte(), v.toByte())
        fun l(v: Int) = if (little) s(v) + byteArrayOf(0, 0) else byteArrayOf(0, 0) + s(v)
        var ifd = l(8) + s(if (orientation == null) 1 else 2) + s(0x0100) + s(3) + l(1) + s(100) + s(0)
        if (orientation != null) ifd += s(0x0112) + s(3) + l(1) + s(orientation) + s(0)
        val tiff = (if (little) "II" else "MM").toByteArray() + s(42) + ifd + l(0)
        val body = "Exif".toByteArray() + byteArrayOf(0, 0) + tiff
        fun seg(m: Int, b: ByteArray) = byteArrayOf(-1, m.toByte(), ((b.size + 2) shr 8).toByte(), (b.size + 2).toByte()) + b
        return byteArrayOf(-1, 0xD8.toByte()) + seg(0xE0, ByteArray(14)) + seg(0xE1, body) + seg(0xDA, ByteArray(10)) + ByteArray(500) { it.toByte() }
    }

    @Test fun jpegOrientationChangesOnlyTwoBytes() {
        for (little in listOf(true, false)) {
            val before = jpeg(little, 1)
            val f = File(tmp.root, "o.jpg").apply { writeBytes(before) }
            assertEquals(1, patchJpegOrientation(f) { rotatedOrientation(it, 1) })
            val after = f.readBytes()
            assertEquals(before.size, after.size)
            assertEquals(1, before.indices.count { before[it] != after[it] })
            assertEquals(6, patchJpegOrientation(f) { rotatedOrientation(it, 3) })
            assertArrayEquals(before, f.readBytes())
            f.writeBytes(jpeg(little, null))
            assertNull(patchJpegOrientation(f) { 6 })
            assertArrayEquals(jpeg(little, null), f.readBytes())
        }
        for (bad in listOf(ByteArray(0), byteArrayOf(-1, 0xD8.toByte()), jpeg(true, 1).copyOf(30), ByteArray(300) { 7 })) {
            val f = File(tmp.root, "b.jpg").apply { writeBytes(bad) }
            assertNull(patchJpegOrientation(f) { 6 })
            assertArrayEquals(bad, f.readBytes())
        }
    }

    @Test fun duplicatesNeedSameContent() {
        val data = ByteArray(200_000) { (it * 31).toByte() }
        fun put(path: String, bytes: ByteArray, time: Long) = file(path).apply { writeBytes(bytes); setLastModified(time) }
        val copy = put("Download/kopie.jpg", data, 1_600_000_000_000)
        val original = put("DCIM/Camera/a.jpg", data, 1_700_000_000_000)
        // Gleicher Anfang und gleiche Größe, aber ein anderes Byte am Ende
        put("Download/fast.jpg", data.copyOf().also { it[199_999]++ }, 1_600_000_000_000)
        put("Download/klein1.txt", ByteArray(10), 0); put("Download/klein2.txt", ByteArray(10), 0)
        put("$TRASH_DIR/x/content/a.jpg", data, 0)
        val a = analyze(tmp.root)
        assertEquals(200_000L, a.trash)
        assertEquals(5, a.files.size)
        assertEquals(600_000L, a.usage.first { it.kind == Kind.IMAGE }.size)
        val group = findDuplicates(a.files).single()
        assertEquals(listOf(original, copy), group.files.map { it.file })
        assertEquals(200_000L, group.wasted)

        assertEquals(listOf(copy), safeToDelete(listOf(group), setOf(copy)))
        assertTrue(safeToDelete(listOf(group), setOf(copy, original)).isEmpty())
        original.appendText("x")
        assertTrue(safeToDelete(listOf(group), setOf(copy)).isEmpty())
        original.delete()
        assertTrue(safeToDelete(listOf(group), setOf(copy)).isEmpty())
    }

    @Test fun photoFrameFitsAndReturns() {
        for (turns in 0..3) {
            // Ein Punkt oben links im gedrehten Ausschnitt muss oben links auf dem Bildschirm liegen.
            val seen = CropRect(0.1f, 0.2f, 0.6f, 0.9f)
            val f = Frame.fit(1f, 0.5f, turns, seen.beforeTurns(turns), 400f, 800f)
            for ((x, y) in listOf(0.1f to 0.1f, 0.9f to 0.4f, 0.5f to 0.25f)) {
                val (px, py) = f.toScreen(x, y)
                val (bx, by) = f.toPhoto(px, py)
                assertEquals(x, bx, 0.001f)
                assertEquals(y, by, 0.001f)
            }
            val left = f.ox + seen.left * f.wide * f.k
            val right = f.ox + seen.right * f.wide * f.k
            val top = f.oy + seen.top * f.high * f.k
            val bottom = f.oy + seen.bottom * f.high * f.k
            assertEquals(400f, left + right, 0.1f)
            assertEquals(800f, top + bottom, 0.1f)
            assertTrue(left > -0.1f && top > -0.1f && (left < 0.1f || top < 0.1f))
        }
        // Einmal nach rechts gedreht liegt die linke untere Ecke oben links.
        val f = Frame.fit(1f, 0.5f, 1, CropRect(), 500f, 1000f)
        val (x, y) = f.toScreen(0f, 0.5f)
        assertEquals(0f, x, 0.01f)
        assertEquals(0f, y, 0.01f)
    }

    @Test fun editStepsMergeWhileDragging() {
        val s = Steps(PhotoEdit())
        assertTrue(s.now.isPlain)
        s.set(PhotoEdit(1))
        assertTrue(s.now.onlyTurned)
        repeat(5) { s.set(s.now.copy(tone = Tone(brightness = it / 10f + 0.1f)), "b") }
        s.set(s.now.copy(marks = listOf(Drawn(Shape.PEN, listOf(0f, 0f), 1, 0.1f))))
        s.undo()
        assertEquals(0.5f, s.now.tone.brightness, 0.001f)
        s.undo()
        assertEquals(PhotoEdit(1), s.now)
        s.redo()
        assertEquals(0.5f, s.now.tone.brightness, 0.001f)
        s.set(s.now.copy(turns = 2), "b")
        assertFalse(s.canRedo)
        s.undo(); s.undo(); s.undo()
        assertFalse(s.canUndo)
        assertTrue(PhotoEdit(4).isPlain)
    }

    @Test fun toneMatrix() {
        fun apply(t: Tone, r: Float, g: Float, b: Float) = t.matrix().let { m -> List(3) { i -> m[i * 5] * r + m[i * 5 + 1] * g + m[i * 5 + 2] * b + m[i * 5 + 4] } }
        apply(Tone(), 10f, 100f, 200f).zip(listOf(10f, 100f, 200f)).forEach { (a, b) -> assertEquals(b, a, 0.01f) }
        val grey = apply(Tone(color = -1f), 10f, 100f, 200f)
        assertEquals(grey[0], grey[1], 0.01f)
        assertEquals(grey[1], grey[2], 0.01f)
        assertTrue(apply(Tone(brightness = 0.5f), 10f, 10f, 10f)[0] > 40)
        assertTrue(apply(Tone(warmth = 1f), 100f, 100f, 100f).let { it[0] > it[1] && it[1] > it[2] })
    }

    @Test fun eraserHits() {
        fun d(s: Shape) = Drawn(s, listOf(0.2f, 0.2f, 0.6f, 0.6f), 0, 0.01f)
        assertTrue(d(Shape.LINE).isHit(0.4f, 0.41f, 0.01f))
        assertFalse(d(Shape.BOX).isHit(0.4f, 0.4f, 0.01f))
        assertTrue(d(Shape.BOX).isHit(0.6f, 0.3f, 0.01f))
        assertFalse(d(Shape.CIRCLE).isHit(0.2f, 0.2f, 0.01f))
        assertTrue(d(Shape.CIRCLE).isHit(0.4f, 0.2f, 0.01f))
        assertTrue(Drawn(Shape.PEN, listOf(0.5f, 0.5f), 0, 0.01f).isHit(0.505f, 0.5f, 0.01f))
    }

    @Test fun receivesFromOtherApps() {
        val dir = java.nio.file.Files.createTempDirectory("in").toFile()
        fun put(t: String, c: Conflict) = FileOps.receive("a.pdf", { t.byteInputStream() }, dir, c)?.name
        assertEquals("a.pdf", put("1", Conflict.KEEP_BOTH)); assertEquals("a (1).pdf", put("2", Conflict.KEEP_BOTH)); assertEquals(null, put("3", Conflict.SKIP)); assertEquals("a.pdf", put("4", Conflict.REPLACE))
        assertEquals("4", File(dir, "a.pdf").readText())
        // Bricht die andere App ab, bleibt kein halber Rest liegen
        assertTrue(runCatching { FileOps.receive("b.pdf", { object : java.io.InputStream() { var n = 0; override fun read(): Int = if (n++ < 9) 1 else throw java.io.IOException("weg") } }, dir, Conflict.REPLACE) }.isFailure)
        assertEquals(setOf("a.pdf", "a (1).pdf"), dir.list()!!.toSet()); dir.deleteRecursively()
        for ((n, e) in listOf("Plan.pdf" to "Plan.pdf", "../../x/böse.pdf" to "böse.pdf", ".." to "Shared file.pdf", null to "Shared file.pdf", "1234" to "1234.pdf", ".nomedia" to "nomedia.pdf", "a:b?.pdf" to "a_b_.pdf", "Rechnung Nr. 12" to "Rechnung Nr. 12.pdf")) assertEquals(e, incomingName(n, "pdf"))
        assertEquals("Datei", incomingName("Datei", null)); val long = incomingName("ä".repeat(300) + ".pdf", "pdf"); assertTrue(long.endsWith("ä.pdf") && isValidName(long))
    }
}
