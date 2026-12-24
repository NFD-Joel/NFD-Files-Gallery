package com.xaytag.app.data

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.CancellationSignal
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Base64
import android.util.LruCache
import android.view.WindowManager
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.xaytag.app.BuildConfig
import com.xaytag.app.core.FileOps
import com.xaytag.app.core.Kind
import com.xaytag.app.core.Progress
import com.xaytag.app.core.VAULT_DIR
import com.xaytag.app.core.VaultFile
import com.xaytag.app.core.VaultKey
import com.xaytag.app.core.VaultReader
import com.xaytag.app.core.kindOf
import com.xaytag.app.core.moveIntoVault
import com.xaytag.app.core.moveOutOfVault
import com.xaytag.app.core.randomBytes
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class VaultEntry(val store: SecretStore, val file: File, val name: String, val path: String, val modified: Long, val added: Long, val size: Long) {
    val kind: Kind get() = kindOf(name)
}

/** Verschlüsselter Ablageort. Der Hauptschlüssel ist nur im Arbeitsspeicher, solange er offen ist. */
abstract class SecretStore(val id: String, val label: String) {
    protected abstract val dir: File
    protected val data get() = File(dir, "data")

    private var master: ByteArray? = null
    var unlocked by mutableStateOf(false)
        private set
    var entries by mutableStateOf<List<VaultEntry>?>(null)
        private set
    var damaged by mutableStateOf(0)
        private set

    /** Wartet darauf, dass der Ordner offen ist. */
    var pending by mutableStateOf<List<File>>(emptyList())

    protected fun key(): ByteArray = master?.copyOf() ?: throw IOException("This folder is locked")

    protected fun open(key: ByteArray) {
        master = key
        unlocked = true
    }

    fun lock() {
        master?.fill(0)
        master = null
        unlocked = false
        entries = null
        thumbs.evictAll()
    }

    // ---- Inhalt

    fun refresh() {
        val key = runCatching { key() }.getOrNull() ?: return
        if (Operations.running.value == null) data.listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
        var bad = 0
        val list = data.listFiles().orEmpty().filter { it.name.endsWith(".nfdv") }.mapNotNull { f ->
            runCatching {
                VaultReader(key, f).use { VaultEntry(this, f, it.meta.name, it.meta.path, it.meta.modified, it.meta.added, it.size) }
            }.onFailure { bad++ }.getOrNull()
        }.sortedWith(compareByDescending<VaultEntry> { it.modified }.thenBy { it.name })
        key.fill(0)
        if (!unlocked) return
        damaged = bad
        entries = list
    }

    /** Ordner werden Datei für Datei verschoben, leere Ordner danach entfernt. */
    fun filesIn(sources: List<File>): List<File> = sources.flatMap { s -> s.walkTopDown().filter { it.isFile }.toList() }

    fun add(context: Context, sources: List<File>, progress: Progress): String {
        val key = key()
        val files = filesIn(sources)
        var done = 0
        var error: String? = null
        try {
            for (f in files) {
                progress.check()
                runCatching { moveIntoVault(key, f, data.apply { mkdirs() }, progress) }.onSuccess { done++ }.onFailure {
                    if (it is com.xaytag.app.core.CancelledException) throw it
                    error = it.message
                }
            }
        } finally {
            key.fill(0)
            sources.filter { it.isDirectory }.forEach { d -> d.walkBottomUp().filter { it.isDirectory }.forEach { it.delete() } }
            Prefs(context).forget(files.filterNot { it.exists() })
            Thumbs.clear()
            android.media.MediaScannerConnection.scanFile(context, files.map { it.path }.toTypedArray(), null, null)
            refresh()
        }
        return if (error == null) "Moved ${plural(done, "file")} to the $label" else "$done of ${files.size} moved. $error"
    }

    fun restore(context: Context, list: List<VaultEntry>, progress: Progress): String {
        val key = key()
        val fallback = File(Environment.getExternalStorageDirectory(), "Download/Restored")
        val out = ArrayList<File>()
        try {
            list.forEach {
                progress.check()
                out += moveOutOfVault(key, it.file, fallback, progress)
            }
        } finally {
            key.fill(0)
            rescan(context, out)
            refresh()
        }
        return "Restored ${plural(out.size, "file")}"
    }

    fun delete(list: List<VaultEntry>): String {
        list.forEach { FileOps.deleteForever(it.file) }
        refresh()
        return "Deleted ${plural(list.size, "file")}"
    }

    // ---- Ansehen, ohne etwas unverschlüsselt zu speichern

    fun reader(entry: VaultEntry): VaultReader = key().let { k -> try { VaultReader(k, entry.file) } finally { k.fill(0) } }

    fun bytes(entry: VaultEntry): ByteArray {
        if (entry.size > 200_000_000) throw IOException("This file is too large to show here")
        return reader(entry).use { it.stream().readBytes() }
    }

    /** PdfRenderer braucht eine Datei zum Springen. Android fragt hier jeden Abschnitt einzeln an. */
    fun descriptor(context: Context, entry: VaultEntry): ParcelFileDescriptor {
        val r = reader(entry)
        val thread = HandlerThread("vault").apply { start() }
        return context.getSystemService(StorageManager::class.java).openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            object : ProxyFileDescriptorCallback() {
                override fun onGetSize() = r.size
                override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                    var n = 0
                    try {
                        while (n < size) {
                            val got = r.read(offset + n, data, n, size - n)
                            if (got < 0) break
                            n += got
                        }
                    } catch (e: IOException) {
                        throw ErrnoException("read", OsConstants.EIO, e)
                    }
                    return n
                }
                override fun onRelease() {
                    r.close()
                    thread.quitSafely()
                }
            },
            Handler(thread.looper),
        )
    }

    private val limit = Semaphore(3)
    private val thumbs = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount / 1024
    }

    suspend fun thumb(entry: VaultEntry): Bitmap? = thumbs.get(entry.file.name) ?: withContext(Dispatchers.IO) {
        limit.withPermit {
            runCatching {
                when (entry.kind) {
                    Kind.IMAGE -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes(entry)))) { d, info, _ ->
                        val f = minOf(1f, 384f / minOf(info.size.width, info.size.height))
                        d.setTargetSize(maxOf(1, (info.size.width * f).toInt()), maxOf(1, (info.size.height * f).toInt()))
                    }
                    Kind.VIDEO -> MediaMetadataRetriever().use { m ->
                        m.setDataSource(VaultMedia(reader(entry)))
                        m.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 384, 384)
                    }
                    else -> null
                }
            }.getOrNull()?.also { if (unlocked) thumbs.put(entry.file.name, it) }
        }
    }


    companion object {
        /** Keine Bildschirmfotos und kein Vorschaubild in der App-Übersicht. In Testversionen aus, für die Prüfbilder. */
        fun protect(activity: Activity, on: Boolean) {
            if (BuildConfig.DEBUG) return
            if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }

        fun byId(id: String?): SecretStore? = listOf(Vault, Hidden).firstOrNull { it.id == id }
    }
}

/** Der Tresor liegt im gemeinsamen Speicher, damit er eine Neuinstallation der App übersteht. */
object Vault : SecretStore("vault", "vault") {
    override val dir get() = File(Environment.getExternalStorageDirectory(), VAULT_DIR)
    private val keyFile get() = File(dir, "vault.key")
    private val keyCopy get() = File(dir, "vault.key.bak")

    fun exists(): Boolean = keyFile.exists() || keyCopy.exists()

    // ---- Einrichten und Öffnen

    fun create(password: CharArray) {
        if (exists()) throw IOException("There is already a vault")
        if (!data.isDirectory && !data.mkdirs()) throw IOException("Could not create the vault")
        File(dir, ".nomedia").createNewFile()
        val new = randomBytes(32)
        saveKey(VaultKey.wrap(new, password), password)
        open(new)
    }

    /** Schreibt den Schlüssel doppelt und prüft ihn, bevor etwas davon abhängt. */
    private fun saveKey(wrapped: ByteArray, password: CharArray) {
        val check = VaultKey.unwrap(wrapped, password) ?: throw IOException("Could not check the new password")
        check.fill(0)
        FileOps.writeSafely(keyFile, wrapped)
        FileOps.writeSafely(keyCopy, wrapped)
        if (!keyFile.readBytes().contentEquals(wrapped)) throw IOException("Could not save the vault key")
    }

    /** false: falsches Passwort. */
    fun unlock(password: CharArray): Boolean {
        val stored = listOf(keyFile, keyCopy).mapNotNull { f -> runCatching { f.readBytes() }.getOrNull()?.takeIf(VaultKey::looksValid) }
        if (stored.isEmpty()) throw IOException("The vault key file is damaged or missing")
        val key = stored.distinctBy { it.toList() }.firstNotNullOfOrNull { VaultKey.unwrap(it, password) } ?: return false
        open(key)
        return true
    }

    fun changePassword(old: CharArray, new: CharArray): Boolean {
        val key = VaultKey.unwrap(keyFile.readBytes(), old) ?: return false
        saveKey(VaultKey.wrap(key, new), new)
        key.fill(0)
        return true
    }

    /** Ohne Passwort lässt sich nichts mehr öffnen. Löscht deshalb alles. */
    fun destroy(context: Context) {
        lock()
        forgetFingerprint(context)
        FileOps.deleteForever(dir)
    }

    // ---- Fingerabdruck: ein zweiter Umschlag um denselben Schlüssel, den nur der Sicherheitschip öffnet

    private const val ALIAS = "vault"
    private fun prefs(context: Context) = context.getSharedPreferences("vault", Context.MODE_PRIVATE)

    fun canUseFingerprint(context: Context): Boolean =
        context.getSystemService(BiometricManager::class.java)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    fun hasFingerprint(context: Context): Boolean = prefs(context).contains("key")

    fun forgetFingerprint(context: Context) {
        prefs(context).edit { clear() }
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    fun addFingerprint(activity: Activity, done: (String) -> Unit) {
        runCatching {
            forgetFingerprint(activity)
            val secret = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256)
                        .setUserAuthenticationRequired(true).setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                        .setInvalidatedByBiometricEnrollment(true).build(),
                )
            }.generateKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret) }
            ask(activity, "Turn on fingerprint", cipher, { done(it ?: "Fingerprint not turned on") }) { c ->
                val key = key()
                val sealed = c.doFinal(key)
                key.fill(0)
                prefs(activity).edit {
                    putString("iv", Base64.encodeToString(c.iv, Base64.NO_WRAP))
                    putString("key", Base64.encodeToString(sealed, Base64.NO_WRAP))
                }
                done("Fingerprint turned on")
            }
        }.onFailure { done("Fingerprint could not be turned on") }
    }

    /** [done] mit null: offen, oder der Nutzer hat selbst abgebrochen. */
    fun unlockWithFingerprint(activity: Activity, done: (String?) -> Unit) {
        try {
            val p = prefs(activity)
            fun value(name: String) = Base64.decode(p.getString(name, ""), Base64.NO_WRAP)
            val secret = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.getKey(ALIAS, null) as? SecretKey
                ?: throw IOException("missing")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, value("iv"))) }
            ask(activity, "Unlock vault", cipher, done) { c ->
                open(c.doFinal(value("key")))
                done(null)
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            forgetFingerprint(activity)
            done("Your fingerprints changed. Use your password, then turn fingerprint on again.")
        } catch (_: Exception) {
            forgetFingerprint(activity)
            done("Fingerprint doesn't work any more. Use your password.")
        }
    }

    private fun ask(activity: Activity, title: String, cipher: Cipher, failed: (String?) -> Unit, ok: (Cipher) -> Unit) {
        BiometricPrompt.Builder(activity).setTitle(title)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton("Use password", activity.mainExecutor) { _, _ -> failed(null) }.build()
            .authenticate(
                BiometricPrompt.CryptoObject(cipher), CancellationSignal(), activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        runCatching { ok(result.cryptoObject!!.cipher!!) }.onFailure { failed("Fingerprint didn't work. Use your password.") }
                    }
                    override fun onAuthenticationError(code: Int, text: CharSequence) {
                        val own = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        failed(if (own) null else text.toString())
                    }
                },
            )
    }
}

private class VaultMedia(private val reader: VaultReader) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int) = reader.read(position, buffer, offset, size)
    override fun getSize() = reader.size
    override fun close() = reader.close()
}

/** Entschlüsselt für den Videoplayer immer nur das Stück, das er gerade braucht. */
@OptIn(UnstableApi::class)
class VaultDataSource(private val entry: VaultEntry) : BaseDataSource(false) {
    private var reader: VaultReader? = null
    private var uri: Uri? = null
    private var at = 0L
    private var left = 0L

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        val r = entry.store.reader(entry)
        reader = r
        uri = spec.uri
        at = spec.position
        if (at > r.size) throw androidx.media3.datasource.DataSourceException(androidx.media3.common.PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = if (spec.length == C.LENGTH_UNSET.toLong()) r.size - at else minOf(spec.length, r.size - at)
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = reader!!.read(at, buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        at += n
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        val open = reader != null
        reader?.close()
        reader = null
        uri = null
        if (open) transferEnded()
    }
}
