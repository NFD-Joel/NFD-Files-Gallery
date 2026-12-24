package com.xaytag.app.data

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import com.xaytag.app.core.FileOps
import com.xaytag.app.core.randomBytes
import java.io.File
import java.io.IOException

/**
 * Versteckter Ordner im privaten Speicher der App. Kein eigenes Passwort: Fingerabdruck, sonst PIN, Muster
 * oder Passwort des Handys. Der Schlüssel hängt bewusst nicht am Fingerabdruck. So geht nichts verloren,
 * wenn man einen Finger neu anlernt oder die PIN ändert.
 */
object Hidden : SecretStore("hidden", "hidden folder") {
    private lateinit var base: File
    override val dir: File get() = base
    private val keyFile get() = File(dir, "key")
    private val keyCopy get() = File(dir, "key.bak")

    fun init(context: Context) {
        base = File(context.filesDir, "hidden")
    }

    private fun loadKey(): ByteArray {
        listOf(keyFile, keyCopy).forEach { f -> runCatching { f.readBytes() }.getOrNull()?.takeIf { it.size == 32 }?.let { return it } }
        // Nie einen neuen Schlüssel anlegen, solange noch Dateien mit dem alten da sind.
        if (!data.listFiles().isNullOrEmpty()) throw IOException("The key of the hidden folder is missing")
        if (!data.isDirectory && !data.mkdirs()) throw IOException("Could not create the hidden folder")
        val key = randomBytes(32)
        FileOps.writeSafely(keyFile, key)
        FileOps.writeSafely(keyCopy, key)
        return key
    }

    fun phoneIsSecure(context: Context): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** [done] mit null: offen, oder der Nutzer hat selbst abgebrochen. */
    fun unlock(activity: Activity, done: (String?) -> Unit) {
        BiometricPrompt.Builder(activity).setTitle("Open hidden folder")
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(
                CancellationSignal(), activity.mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        done(runCatching { open(loadKey()) }.exceptionOrNull()?.let { it.message ?: "Could not open the hidden folder" })
                    }
                    override fun onAuthenticationError(code: Int, text: CharSequence) {
                        val own = code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        done(if (own) null else text.toString())
                    }
                },
            )
    }
}
