package com.xaytag.app.core

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultTest {
    @get:Rule val tmp = TemporaryFolder()
    private val master = ByteArray(32) { it.toByte() }
    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun data(n: Int) = ByteArray(n) { (it * 31 + it / 251).toByte() }
    private fun store() = File(tmp.root, "v").apply { mkdirs() }

    /** Schlüssel und Salz aus RFC 5869, Beispiel 1. */
    @Test fun hkdfMatchesStandard() {
        // HKDF-SHA256 mit info als Text: gegen eine zweite, unabhängige Rechnung (Python hmac) geprüft
        assertArrayEquals(
            hex("aebdd746c12049df279a298fe4328479b2b34f856a540ac95979bef0705f86c0"), hkdf(ByteArray(22) { 0x0b }, ByteArray(13) { it.toByte() }, "data"),
        )
    }

    @Test fun passwordKey() {
        val wrapped = VaultKey.wrap(master, "Grüße 123".toCharArray(), 1000)
        assertArrayEquals(master, VaultKey.unwrap(wrapped, "Grüße 123".toCharArray()))
        // Umlaut aus zwei Zeichen zusammengesetzt
        assertArrayEquals(master, VaultKey.unwrap(wrapped, "Gru\u0308ße 123".toCharArray()))
        assertNull(VaultKey.unwrap(wrapped, "Grüße 124".toCharArray()))
        assertFalse(wrapped.contentEquals(VaultKey.wrap(master, "Grüße 123".toCharArray(), 1000)))
        assertThrows(IOException::class.java) { VaultKey.unwrap(wrapped.copyOf(80), "x".toCharArray()) }
        // Geänderte Rundenzahl darf nicht durchgehen
        assertNull(VaultKey.unwrap(wrapped.copyOf().also { it[11]++ }, "Grüße 123".toCharArray()))
    }

    @Test fun allSizesRoundTrip() {
        val c = VAULT_CHUNK
        for (n in listOf(0, 1, c - 1, c, c + 1, 2 * c, 3 * c + 77)) {
            val f = File(tmp.root, "f")
            VaultFile.write(master, VaultMeta("ä.txt", "/s/ä.txt", 5, 6), data(n).inputStream(), f)
            VaultReader(master, f).use {
                assertEquals(n.toLong(), it.size)
                assertEquals(VaultMeta("ä.txt", "/s/ä.txt", 5, 6), it.meta)
            }
            assertArrayEquals("$n", data(n), VaultReader(master, f).stream().use { it.readBytes() })
        }
    }

    @Test fun randomAccess() {
        val n = 5 * VAULT_CHUNK + 123
        val f = File(tmp.root, "f")
        VaultFile.write(master, VaultMeta("a", "/a", 0, 0), data(n).inputStream(), f)
        val rnd = java.util.Random(7)
        VaultReader(master, f).use { r ->
            repeat(500) {
                val at = rnd.nextInt(n)
                val buffer = ByteArray(1 + rnd.nextInt(100_000))
                val got = r.read(at.toLong(), buffer, 0, buffer.size)
                assertTrue(got > 0)
                assertArrayEquals(data(n).copyOfRange(at, at + got), buffer.copyOf(got))
            }
            assertEquals(-1, r.read(n.toLong(), ByteArray(5), 0, 5))
        }
    }

    @Test fun everyChangeIsNoticed() {
        val f = File(tmp.root, "f")
        VaultFile.write(master, VaultMeta("geheim.jpg", "/a/geheim.jpg", 0, 0), data(2 * VAULT_CHUNK).inputStream(), f)
        val good = f.readBytes()
        assertFalse(String(good, Charsets.ISO_8859_1).contains("geheim"))
        fun broken(bytes: ByteArray) {
            f.writeBytes(bytes)
            assertThrows(IOException::class.java) { VaultFile.hash(master, f) }
        }
        for (at in listOf(0, 10, 41, 60, 700, good.size / 2, good.size - 1)) broken(good.copyOf().also { it[at] = (it[at] + 1).toByte() })
        broken(good.copyOf(good.size - 1))
        // Genau ein ganzes Stück abgeschnitten
        broken(good.copyOf(good.size - VAULT_CHUNK - 16))
        broken(good + ByteArray(20))
        broken(ByteArray(0))
        // Zwei Stücke vertauscht
        val c = VAULT_CHUNK + 16
        val head = good.size - 2 * c
        broken(good.copyOf(head) + good.copyOfRange(head + c, head + 2 * c) + good.copyOfRange(head, head + c))
        f.writeBytes(good)
        assertThrows(IOException::class.java) { VaultFile.hash(ByteArray(32), f) }
        VaultFile.hash(master, f)
    }

    @Test fun moveInAndOut() {
        val source = File(tmp.root, "Bilder/a.jpg").apply { parentFile!!.mkdirs(); writeBytes(data(200_000)); setLastModified(1_600_000_000_000) }
        val stored = moveIntoVault(master, source, store())
        assertFalse(source.exists())
        assertEquals(1, store().listFiles()!!.size)
        source.writeText("inzwischen etwas anderes")
        val back = moveOutOfVault(master, stored, File(tmp.root, "x"))
        assertEquals("a (1).jpg", back.name)
        assertArrayEquals(data(200_000), back.readBytes())
        assertEquals(1_600_000_000_000, back.lastModified())
        assertTrue(store().listFiles()!!.isEmpty())
        assertEquals("inzwischen etwas anderes", source.readText())
    }

    @Test fun cancelAndDamageNeverLoseFiles() {
        val source = File(tmp.root, "a.bin").apply { writeBytes(data(500_000)) }
        val stop = object : Progress() {
            override fun bytes(count: Long) { cancelled = true }
        }
        assertThrows(CancelledException::class.java) { moveIntoVault(master, source, store(), stop) }
        assertArrayEquals(data(500_000), source.readBytes())
        assertTrue(store().listFiles()!!.isEmpty())

        // Datei ändert sich während des Verschlüsselns
        val busy = object : Progress() {
            var once = true
            override fun bytes(count: Long) { if (once) { once = false; source.appendText("mehr") } }
        }
        assertThrows(IOException::class.java) { moveIntoVault(master, source, store(), busy) }
        assertTrue(source.exists())
        assertTrue(store().listFiles()!!.isEmpty())

        val stored = moveIntoVault(master, source, store())
        stored.writeBytes(stored.readBytes().also { it[it.size - 5]++ })
        assertThrows(IOException::class.java) { moveOutOfVault(master, stored, tmp.root) }
        assertTrue(stored.exists())
        assertFalse(source.exists())
        assertTrue(tmp.root.listFiles()!!.none { it.name.startsWith(PART_PREFIX) })
    }

    @Test fun vaultIsHiddenFromLists() {
        File(tmp.root, "$VAULT_DIR/data").mkdirs()
        File(tmp.root, "$VAULT_DIR/data/a.nfdv").writeBytes(ByteArray(50_000))
        assertTrue(listFolder(tmp.root, true, SortBy.NAME, false)!!.isEmpty())
        search(tmp.root, "nfdv", true) { throw AssertionError("gefunden") }
        val a = analyze(tmp.root)
        assertEquals(50_000L, a.vault)
        assertTrue(a.files.isEmpty())
    }
}
