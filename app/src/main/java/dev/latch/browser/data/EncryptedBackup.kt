package dev.latch.browser.data

import android.content.Context
import android.net.Uri
import dev.latch.browser.browser.Browser
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.AEADBadTagException
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Portable Latch backup. The complete payload, including the password vault, is authenticated and encrypted. */
object EncryptedBackup {
    private val magic = "LATCHBK1".toByteArray(Charsets.US_ASCII)
    private const val ITERATIONS = 310_000
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    fun create(password: CharArray, tabs: JSONObject): ByteArray {
        require(password.size >= 8) { "Use a password with at least 8 characters." }
        HistoryStore.flush()
        val payload = JSONObject()
            .put("version", 1)
            .put("createdAt", System.currentTimeMillis())
            .put("preferences", Prefs.exportPreferences())
            .put("tabs", tabs)
            .put("history", HistoryStore.exportAll())
            .put("vault", Vault.exportPortable())
            .toString().toByteArray(Charsets.UTF_8)

        try {
            val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
            val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
            cipher.updateAAD(magic)
            return ByteArrayOutputStream().apply {
                write(magic); write(salt); write(iv); write(cipher.doFinal(payload))
            }.toByteArray()
        } finally { password.fill('\u0000') }
    }

    fun read(input: InputStream, password: CharArray): JSONObject {
        val bytes = input.use { it.readBytes() }
        val headerSize = magic.size + SALT_BYTES + IV_BYTES
        require(bytes.size > headerSize && bytes.copyOfRange(0, magic.size).contentEquals(magic)) { "This is not a Latch backup file." }
        val salt = bytes.copyOfRange(magic.size, magic.size + SALT_BYTES)
        val iv = bytes.copyOfRange(magic.size + SALT_BYTES, headerSize)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, salt), GCMParameterSpec(128, iv))
            cipher.updateAAD(magic)
            val plain = try { cipher.doFinal(bytes, headerSize, bytes.size - headerSize) }
            catch (_: AEADBadTagException) { throw IllegalArgumentException("That password is incorrect or the backup file is damaged.") }
            val data = JSONObject(String(plain, Charsets.UTF_8))
            require(data.optInt("version") == 1 && data.optJSONObject("preferences") != null) { "This backup version isn't supported." }
            return data
        } finally { password.fill('\u0000') }
    }

    fun write(context: Context, uri: Uri, bytes: ByteArray) {
        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes); it.flush() }
            ?: error("Couldn't create the backup file.")
    }

    fun open(context: Context, uri: Uri): InputStream = context.contentResolver.openInputStream(uri)
        ?: error("Couldn't open the selected backup.")

    /** Call on the UI thread after the encrypted file has been fully checked. */
    fun restorePreferences(data: JSONObject) {
        Prefs.importPreferences(data.getJSONObject("preferences"))
    }

    fun restoreVault(data: JSONObject) {
        Vault.importPortable(data.optJSONObject("vault") ?: JSONObject())
    }

    fun restoreTabs(data: JSONObject) {
        Browser.restoreBackupTabs(data.optJSONObject("tabs") ?: JSONObject())
    }

    fun restoreHistory(data: JSONObject) {
        HistoryStore.importAll(data.optJSONArray("history") ?: org.json.JSONArray())
    }

    private fun key(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(bytes, "AES").also { bytes.fill(0) }
    }
}
