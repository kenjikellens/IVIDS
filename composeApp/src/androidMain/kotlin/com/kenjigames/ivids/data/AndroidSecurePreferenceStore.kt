package com.kenjigames.ivids.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.KeyPairGeneratorSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.RequiresApi
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

/** Reads and writes encrypted preferences in AndroidKeyStore-backed SharedPreferences compatible with SettingsBridge. */
class AndroidSecurePreferenceStore(context: Context) : SecurePreferenceStore {
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var cachedKey: SecretKey? = null

    /** Decrypts [key] using the device AndroidKeyStore key (migrating any legacy plaintext on read). */
    override fun getString(key: String): String? = runCatching {
        val stored = prefs.getString(key, null) ?: return null
        if (stored.startsWith(ENCRYPTED_PREFIX)) decodePreference(stored)
        else stored.also { setString(key, it) }
    }.getOrNull()

    /** Encrypts [value] with a fresh AES-GCM nonce and commits it to SharedPreferences. */
    override fun setString(key: String, value: String): Boolean = runCatching {
        val stored = encodePreference(value)
        prefs.edit().putString(key, stored).commit()
    }.getOrDefault(false)

    /** Returns the cached or AndroidKeyStore-backed AES secret key for API 23+ or RSA-wrapped AES key for API 21-22. */
    @Synchronized
    private fun storageKey(): SecretKey {
        cachedKey?.let { return it }
        return if (Build.VERSION.SDK_INT >= 23) loadApi23Key() else loadLegacyWrappedKey()
    }

    /** Generates or retrieves the hardware-backed AES-GCM key on Android 6.0 and newer. */
    @RequiresApi(23)
    private fun loadApi23Key(): SecretKey {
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

    /** Generates or unwraps an AES-256 key protected by an AndroidKeyStore RSA key pair on API 21-22. */
    @Suppress("DEPRECATION")
    private fun loadLegacyWrappedKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(LEGACY_RSA_ALIAS)) {
            val start = Calendar.getInstance()
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 25) }
            val spec = KeyPairGeneratorSpec.Builder(appContext)
                .setAlias(LEGACY_RSA_ALIAS)
                .setSubject(X500Principal("CN=$LEGACY_RSA_ALIAS"))
                .setSerialNumber(BigInteger.ONE)
                .setStartDate(start.time)
                .setEndDate(end.time)
                .build()
            KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        val entry = store.getEntry(LEGACY_RSA_ALIAS, null) as KeyStore.PrivateKeyEntry
        val wrapped = prefs.getString(LEGACY_WRAPPED_AES_KEY, null)
        if (wrapped != null) {
            val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
                init(Cipher.DECRYPT_MODE, entry.privateKey)
            }
            val keyBytes = rsa.doFinal(Base64.decode(wrapped, Base64.NO_WRAP))
            return SecretKeySpec(keyBytes, "AES").also { cachedKey = it }
        }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
            init(Cipher.ENCRYPT_MODE, entry.certificate.publicKey)
        }
        val encodedKey = Base64.encodeToString(rsa.doFinal(raw), Base64.NO_WRAP)
        prefs.edit().putString(LEGACY_WRAPPED_AES_KEY, encodedKey).commit()
        return SecretKeySpec(raw, "AES").also {
            raw.fill(0)
            cachedKey = it
        }
    }

    /** Encrypts [value] using AES/GCM/NoPadding with a randomly generated IV and version prefix. */
    private fun encodePreference(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, storageKey())
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val data = Base64.encodeToString(cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP)
        return "$ENCRYPTED_PREFIX$iv:$data"
    }

    /** Authenticates and decrypts an `ivids-gcm-v1:` encrypted preference payload into UTF-8 text. */
    private fun decodePreference(stored: String): String {
        val parts = stored.substring(ENCRYPTED_PREFIX.length).split(':', limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, storageKey(), GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP)))
        return String(cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP)), StandardCharsets.UTF_8)
    }

    private companion object {
        const val PREFS_NAME = "ivids_settings"
        const val KEY_ALIAS = "ivids_settings_aes"
        const val LEGACY_RSA_ALIAS = "ivids_settings_rsa"
        const val LEGACY_WRAPPED_AES_KEY = "_ivids_wrapped_aes_v1"
        const val ENCRYPTED_PREFIX = "ivids-gcm-v1:"
    }
}
