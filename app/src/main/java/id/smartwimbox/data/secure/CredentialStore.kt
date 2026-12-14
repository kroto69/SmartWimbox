package id.smartwimbox.data.secure

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import id.smartwimbox.util.MainThreadGuard
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Password router dan API key BYOK, dienkripsi AES-GCM dengan kunci di Android Keystore (PRD §12, §25.2).
 * Nilai tidak pernah ditulis ke log. File prefs dikecualikan dari backup (data_extraction_rules).
 */
class CredentialStore(context: Context) {
    private val prefs = context.getSharedPreferences("secure_blobs", Context.MODE_PRIVATE)

    @Volatile private var cachedKey: SecretKey? = null
    @Volatile private var secretsCache: List<String>? = null

    private fun key(): SecretKey {
        cachedKey?.let { return it }
        return loadKey().also { cachedKey = it }
    }

    private fun loadKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    @Synchronized
    fun put(name: String, value: String?) {
        MainThreadGuard.check("CredentialStore.put")
        secretsCache = null
        if (value == null) { prefs.edit().remove(name).apply(); return }
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val enc = c.doFinal(value.toByteArray(Charsets.UTF_8))
        val blob = Base64.encodeToString(c.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(enc, Base64.NO_WRAP)
        prefs.edit().putString(name, blob).apply()
    }

    @Synchronized
    fun get(name: String): String? {
        MainThreadGuard.check("CredentialStore.get")
        val blob = prefs.getString(name, null) ?: return null
        return try {
            val (iv, data) = blob.split(":", limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
            String(c.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    fun routerPassword(routerId: String) = get("router.$routerId.password")
    fun setRouterPassword(routerId: String, pass: String?) = put("router.$routerId.password", pass)
    fun apiKey(): String? = get("llm.apiKey")
    fun setApiKey(k: String?) = put("llm.apiKey", k?.takeIf { it.isNotBlank() })

    /** Semua password tersimpan, untuk SecretFilter (nilai yang cocok disamarkan). */
    /**
     * Di-cache sampai ada put(): SecretFilter memanggil ini untuk SETIAP teks. Dulu tiap panggilan
     * mendekripsi semua entri lewat Keystore (IPC), ratusan kali per daftar log.
     */
    fun allSecrets(): List<String> = secretsCache ?: synchronized(this) {
        secretsCache ?: prefs.all.keys.mapNotNull { get(it) }.filter { it.length >= 4 }.also { secretsCache = it }
    }

    companion object {
        private const val ALIAS = "smartwimbox.creds"
        private const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
