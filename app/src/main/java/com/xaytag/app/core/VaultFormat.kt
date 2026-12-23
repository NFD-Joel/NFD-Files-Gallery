package com.xaytag.app.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

const val VAULT_DIR = ".NFDVault"

/** Eigene Ordner der App, die in keiner Liste auftauchen. */
val OWN_DIRS = setOf(TRASH_DIR, VAULT_DIR)

/*
 * Aufbau des Tresors
 *
 * Hauptschlüssel: 256 Bit Zufall. Er liegt nur verpackt auf dem Speicher, verschlüsselt mit einem Schlüssel,
 * der per PBKDF2-HMAC-SHA256 aus dem Passwort entsteht (Datei "vault.key").
 *
 * Datei: MAGIC (8) | Salz (32) | Länge der Angaben (4) | Angaben | Inhalt
 *   Aus Hauptschlüssel und Salz entstehen per HKDF zwei Schlüssel, die nur für diese eine Datei gelten.
 *   Der Inhalt liegt in Stücken zu 64 KiB, jedes mit AES-256-GCM. Der Zähler des Stücks und ein Zeichen für das
 *   letzte Stück stecken in der Nonce: Vertauschen, Kürzen oder Ändern fällt beim Lesen auf.
 */
private val KEY_MAGIC = "NFDVKEY1".toByteArray()
private val FILE_MAGIC = "NFDVLT01".toByteArray()
private const val TAG = 16
const val VAULT_CHUNK = 64 * 1024
private val random = SecureRandom()

fun randomBytes(n: Int) = ByteArray(n).also(random::nextBytes)

private fun gcm(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray? = null): Cipher =
    Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
        if (aad != null) updateAAD(aad)
    }

fun hkdf(key: ByteArray, salt: ByteArray, info: String): ByteArray {
    fun mac(k: ByteArray, vararg data: ByteArray) = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(k, "HmacSHA256"))
        data.forEach(::update)
        doFinal()
    }
    return mac(mac(salt, key), info.toByteArray(), byteArrayOf(1))
}

object VaultKey {
    const val ITERATIONS = 600_000

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        // Gleiche Zeichen können auf Tastaturen verschieden zusammengesetzt sein.
        val text = Normalizer.normalize(String(password), Normalizer.Form.NFC).toCharArray()
        val spec = PBEKeySpec(text, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            text.fill(' ')
        }
    }

    /** Verpackt den Hauptschlüssel mit dem Passwort. */
    fun wrap(master: ByteArray, password: CharArray, iterations: Int = ITERATIONS): ByteArray {
        val head = KEY_MAGIC + ByteBuffer.allocate(4).putInt(iterations).array() + randomBytes(16)
        val nonce = randomBytes(12)
        val key = derive(password, head.copyOfRange(12, 28), iterations)
        return head + nonce + gcm(Cipher.ENCRYPT_MODE, key, nonce, head).doFinal(master)
    }

    /** null: falsches Passwort. Eine beschädigte Schlüsseldatei wirft einen Fehler. */
    fun unwrap(data: ByteArray, password: CharArray): ByteArray? {
        if (!looksValid(data)) throw IOException("The vault key file is damaged")
        val iterations = ByteBuffer.wrap(data, 8, 4).int
        val key = derive(password, data.copyOfRange(12, 28), iterations)
        return try {
            gcm(Cipher.DECRYPT_MODE, key, data.copyOfRange(28, 40), data.copyOf(28)).doFinal(data, 40, 48)
        } catch (_: AEADBadTagException) {
            null
        }
    }

    fun looksValid(data: ByteArray) = data.size == 88 && data.copyOf(8).contentEquals(KEY_MAGIC) &&
        ByteBuffer.wrap(data, 8, 4).int in 1..100_000_000
}

data class VaultMeta(val name: String, val path: String, val modified: Long, val added: Long) {
    internal fun encode(): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).run {
            writeByte(1)
            writeUTF(name)
            writeUTF(path)
            writeLong(modified)
            writeLong(added)
        }
        // Auf volle 512 Byte auffüllen, damit die Länge nichts über den Namen verrät.
        return out.toByteArray().let { it.copyOf((it.size + 511) / 512 * 512) }
    }

    companion object {
        internal fun decode(data: ByteArray): VaultMeta = DataInputStream(ByteArrayInputStream(data)).run {
            if (readByte().toInt() != 1) throw IOException("Unknown vault version")
            VaultMeta(readUTF(), readUTF(), readLong(), readLong())
        }
    }
}

private fun nonce(index: Long, last: Boolean) = ByteBuffer.allocate(12).putInt(0).putInt(index.toInt()).putInt(if (last) 1 else 0).array()

object VaultFile {
    /** Verschlüsselt und liefert den SHA-256 des Klartexts, wie er gelesen wurde. */
    fun write(master: ByteArray, meta: VaultMeta, input: InputStream, target: File, progress: Progress = Progress()): ByteArray {
        val salt = randomBytes(32)
        val info = gcm(Cipher.ENCRYPT_MODE, hkdf(master, salt, "meta"), nonce(0, true), FILE_MAGIC + salt).doFinal(meta.encode())
        val key = hkdf(master, salt, "data")
        val digest = MessageDigest.getInstance("SHA-256")
        FileOutputStream(target).use { out ->
            out.write(FILE_MAGIC + salt + ByteBuffer.allocate(4).putInt(info.size).array() + info)
            var current = ByteArray(VAULT_CHUNK)
            var next = ByteArray(VAULT_CHUNK)
            var n = fill(input, current)
            var index = 0L
            while (true) {
                progress.check()
                val following = if (n == VAULT_CHUNK) fill(input, next) else 0
                val last = following == 0
                digest.update(current, 0, n)
                out.write(gcm(Cipher.ENCRYPT_MODE, key, nonce(index++, last)).doFinal(current, 0, n))
                progress.bytes(n.toLong())
                if (last) break
                if (index >= Int.MAX_VALUE) throw IOException("This file is too large")
                current = next.also { next = current }
                n = following
            }
            out.fd.sync()
        }
        return digest.digest()
    }

    private fun fill(input: InputStream, buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size) {
            val r = input.read(buffer, n, buffer.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    /** Liest nur Name und Herkunft. */
    fun meta(master: ByteArray, file: File): VaultMeta = VaultReader(master, file).use { it.meta }

    /** Liest alles zurück. Wirft einen Fehler, wenn auch nur ein Bit nicht stimmt. */
    fun hash(master: ByteArray, file: File, progress: Progress = Progress()): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        VaultReader(master, file).use { r -> r.copyTo(progress) { data, n -> digest.update(data, 0, n) } }
        return digest.digest()
    }

    /** Entschlüsselt in eine neue Datei. */
    fun extract(master: ByteArray, file: File, target: File, progress: Progress = Progress()) {
        VaultReader(master, file).use { r ->
            FileOutputStream(target).use { out ->
                r.copyTo(progress) { data, n -> out.write(data, 0, n) }
                out.fd.sync()
            }
        }
    }
}

/** Liest an beliebiger Stelle, damit Videos und PDFs nie unverschlüsselt auf dem Speicher landen. */
class VaultReader(master: ByteArray, file: File) : Closeable {
    private val source = RandomAccessFile(file, "r")
    private val key: ByteArray
    private val start: Long
    private val chunks: Long
    val meta: VaultMeta
    val size: Long
    private var cached = -1L
    private var plain = ByteArray(0)

    init {
        try {
            val head = ByteArray(44)
            source.readFully(head)
            if (!head.copyOf(8).contentEquals(FILE_MAGIC)) throw IOException("Not a vault file")
            val salt = head.copyOfRange(8, 40)
            val length = ByteBuffer.wrap(head, 40, 4).int
            if (length !in 1..300_000) throw IOException("Damaged vault file")
            val info = ByteArray(length)
            source.readFully(info)
            meta = VaultMeta.decode(gcm(Cipher.DECRYPT_MODE, hkdf(master, salt, "meta"), nonce(0, true), head.copyOf(40)).doFinal(info))
            key = hkdf(master, salt, "data")
            start = 44L + length
            val rest = source.length() - start
            chunks = (rest + VAULT_CHUNK + TAG - 1) / (VAULT_CHUNK + TAG)
            size = rest - chunks * TAG
            if (chunks < 1 || size < 0) throw IOException("Damaged vault file")
        } catch (e: Exception) {
            source.close()
            throw if (e is IOException && e !is java.io.EOFException) e else IOException("Damaged vault file", e)
        }
    }

    private fun load(index: Long) {
        if (index == cached) return
        val at = start + index * (VAULT_CHUNK + TAG)
        val data = ByteArray(minOf((VAULT_CHUNK + TAG).toLong(), source.length() - at).toInt())
        source.seek(at)
        source.readFully(data)
        plain = try {
            gcm(Cipher.DECRYPT_MODE, key, nonce(index, index == chunks - 1)).doFinal(data)
        } catch (e: AEADBadTagException) {
            cached = -1
            throw IOException("Damaged vault file", e)
        }
        cached = index
    }

    /** Wie InputStream.read: -1 am Ende. */
    @Synchronized
    fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= size) return -1
        load(position / VAULT_CHUNK)
        val from = (position % VAULT_CHUNK).toInt()
        val n = minOf(length, plain.size - from)
        System.arraycopy(plain, from, buffer, offset, n)
        return n
    }

    internal fun copyTo(progress: Progress, each: (ByteArray, Int) -> Unit) {
        for (i in 0 until chunks) {
            progress.check()
            synchronized(this) { load(i) }
            each(plain, plain.size)
            progress.bytes(plain.size.toLong())
        }
    }

    fun stream(): InputStream = object : InputStream() {
        private var at = 0L
        private val one = ByteArray(1)
        override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            this@VaultReader.read(at, b, off, len).also { if (it > 0) at += it }
        override fun available(): Int = (size - at).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        override fun close() = this@VaultReader.close()
    }

    @Synchronized
    override fun close() {
        plain.fill(0)
        cached = -1
        source.close()
    }
}

/**
 * Verschiebt eine Datei in den Tresor. Das Original wird erst gelöscht, wenn die verschlüsselte Fassung
 * vom Speicher zurückgelesen wurde und genau übereinstimmt.
 */
fun moveIntoVault(master: ByteArray, source: File, dataDir: File, progress: Progress = Progress()): File {
    val size = source.length()
    val modified = source.lastModified()
    if (size + 10_000_000 > dataDir.usableSpace) throw IOException("Not enough space for ${source.name}")
    val id = java.util.UUID.randomUUID().toString()
    val part = File(dataDir, "$id.part")
    try {
        progress.item(source.name)
        val meta = VaultMeta(source.name, source.path, modified, System.currentTimeMillis())
        val before = source.inputStream().use { VaultFile.write(master, meta, it, part, progress) }
        if (!VaultFile.hash(master, part).contentEquals(before) || VaultReader(master, part).use { it.size } != size) {
            throw IOException("Checking ${source.name} failed. The original was not touched.")
        }
        if (source.length() != size || source.lastModified() != modified) throw IOException("${source.name} changed meanwhile. It was not touched.")
        val target = File(dataDir, "$id.nfdv")
        if (!part.renameTo(target)) throw IOException("Could not store ${source.name}")
        if (!source.delete()) {
            target.delete()
            throw IOException("Could not remove the original of ${source.name}, so it stays where it is")
        }
        return target
    } finally {
        part.delete()
    }
}

/** Holt eine Datei zurück an ihren alten Platz. Die Fassung im Tresor verschwindet erst danach. */
fun moveOutOfVault(master: ByteArray, stored: File, fallback: File, progress: Progress = Progress()): File {
    val meta = VaultFile.meta(master, stored)
    progress.item(meta.name)
    val wanted = File(meta.path).parentFile
    val dir = if (wanted != null && (wanted.isDirectory || wanted.mkdirs())) wanted else fallback.apply { mkdirs() }
    if (stored.length() > dir.usableSpace) throw IOException("Not enough space for ${meta.name}")
    val part = freeFile(dir, "$PART_PREFIX${meta.name}")
    try {
        VaultFile.extract(master, stored, part, progress)
        part.setLastModified(meta.modified)
        val target = freeFile(dir, meta.name)
        if (!part.renameTo(target)) throw IOException("Could not restore ${meta.name}")
        stored.delete()
        return target
    } finally {
        part.delete()
    }
}
