package com.kenjigames.ivids.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Reads and writes encrypted preferences in AndroidKeyStore-backed SharedPreferences compatible with SettingsBridge. */
class AndroidSecurePreferenceStore(context: Context) : SecurePreferenceStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var cachedKey: SecretKey? = null

    /** Decrypts [key] using the shared AndroidKeyStore AES-GCM key, returning null on failure. */
    override fun getString(key: String): String? = runCatching {
        val stored = prefs.getString(key, null) ?: return null
        if (Build.VERSION.SDK_INT < 23) return stored
        if (stored.startsWith(ENCRYPTED_PREFIX)) decodePreference(stored)
        else stored.also { setString(key, it) }
    }.getOrNull()

    /** Encrypts [value] with a fresh GCM nonce and commits it to SharedPreferences. */
    override fun setString(key: String, value: String): Boolean = runCatching {
        val stored = if (Build.VERSION.SDK_INT >= 23) encodePreference(value) else value
        prefs.edit().putString(key, stored).commit()
    }.getOrDefault(false)

    @RequiresApi(23)
    @Synchronized
    private fun storageKey(): SecretKey {
        cachedKey?.let { return it }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(KEY_ALIAS)) {
            return (store.getKey(KEY_ALIAS, null) as SecretKey).also { cachedKey = it }
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
        )
        return generator.generateKey().also { cachedKey = it }
    }

    @RequiresApi(23)
    private fun encodePreference(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, storageKey())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val data = Base64.encodeToString(cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP)
        return "$ENCRYPTED_PREFIX$iv:$data"
    }

    @RequiresApi(23)
    private fun decodePreference(stored: String): String {
        val parts = stored.substring(ENCRYPTED_PREFIX.length).split(':', limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, storageKey(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        return String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8)
    }

    private companion object {
        const val PREFS_NAME = "ivids_settings"
        const val KEY_ALIAS = "ivids_settings_aes"
        const val ENCRYPTED_PREFIX = "ivids-gcm-v1:"
    }
}
