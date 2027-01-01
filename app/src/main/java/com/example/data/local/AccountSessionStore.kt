package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypt the opaque session using a non-exportable Android Keystore key. No logs or backups. */
class AccountSessionStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("managed_account_session", Context.MODE_PRIVATE)
    private val alias = "avatar_ping_account_v1"
    private fun keystore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(create: Boolean): SecretKey {
        val ks = keystore()
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
        }.generateKey()
    }

    @Synchronized fun save(token: String) {
        require(token.matches(Regex("[A-Za-z0-9_-]{43}")))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val stored = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        check(preferences.edit().putString("session", stored).commit())
    }

    @Synchronized fun read(): String? {
        val stored = preferences.getString("session", null) ?: return null
        return try {
            val parts = stored.split(".")
            check(parts.size == 2)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), Charsets.UTF_8)
                .also { check(it.matches(Regex("[A-Za-z0-9_-]{43}"))) }
        } catch (_: Exception) {
            clear()
            null
        }
    }

    @Synchronized fun clear() {
        val removed = preferences.edit().remove("session").commit()
        // Deleting the key also invalidates any surviving encrypted token after a failed disk write.
        runCatching { keystore().deleteEntry(alias) }
        check(removed)
    }

    fun hasStoredSession(): Boolean = preferences.contains("session")
}
