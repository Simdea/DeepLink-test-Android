package com.simdea.deeplinktester.ai

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Abstraction for symmetric AEAD encryption used by [ByokKeyStore].
 */
interface ByokCipher {
    fun encrypt(plaintext: String): ByteArray
    fun decrypt(payload: ByteArray): String?
}

/**
 * Abstraction for local-only encrypted blob persistence (never synced or exported).
 */
interface ByokPersistence {
    fun readEncoded(): String?
    fun writeEncoded(value: String)
    fun clear()
}

/**
 * Android Keystore AES-256-GCM cipher for encrypting BYOK API keys strictly on-device.
 */
class AndroidKeystoreByokCipher(
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : ByokCipher {

    override fun encrypt(plaintext: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return ByteBuffer.allocate(1 + iv.size + ciphertext.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(ciphertext)
            .array()
    }

    override fun decrypt(payload: ByteArray): String? {
        return runCatching {
            if (payload.size < 2) return null
            val ivLen = payload[0].toInt() and 0xFF
            if (ivLen <= 0 || payload.size <= 1 + ivLen) return null
            val iv = payload.copyOfRange(1, 1 + ivLen)
            val ciphertext = payload.copyOfRange(1 + ivLen, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            val plainBytes = cipher.doFinal(ciphertext)
            String(plainBytes, StandardCharsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "deeplink_tester_byok_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

/**
 * Pure-JVM AES-GCM cipher suitable for unit testing [ByokKeyStore] without Android Keystore.
 */
internal class JvmAesGcmByokCipher(
    private val secretKey: SecretKey = generateKey(),
    private val secureRandom: SecureRandom = SecureRandom()
) : ByokCipher {

    override fun encrypt(plaintext: String): ByteArray {
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        return ByteBuffer.allocate(1 + iv.size + ciphertext.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(ciphertext)
            .array()
    }

    override fun decrypt(payload: ByteArray): String? = runCatching {
        if (payload.size < 2) return null
        val ivLen = payload[0].toInt() and 0xFF
        if (ivLen <= 0 || payload.size <= 1 + ivLen) return null
        val iv = payload.copyOfRange(1, 1 + ivLen)
        val ciphertext = payload.copyOfRange(1 + ivLen, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
        String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
    }.getOrNull()

    companion object {
        fun generateKey(): SecretKey =
            KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }
}

private class SharedPrefsByokPersistence(
    context: Context,
    prefsName: String = PREFS_NAME
) : ByokPersistence {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun readEncoded(): String? = prefs.getString(KEY_ENCRYPTED_API_KEY, null)

    override fun writeEncoded(value: String) {
        prefs.edit().putString(KEY_ENCRYPTED_API_KEY, value).apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_ENCRYPTED_API_KEY).apply()
    }

    private companion object {
        const val PREFS_NAME = "ai_byok_keystore_prefs"
        const val KEY_ENCRYPTED_API_KEY = "encrypted_api_key_v1"
    }
}

/**
 * Stores user-provided BYOK API keys encrypted with Android Keystore AES-GCM.
 * Keys stored here are strictly device-local and excluded from JSON bundle exports and cloud sync.
 */
class ByokKeyStore(
    private val persistence: ByokPersistence,
    private val cipher: ByokCipher
) {
    constructor(context: Context) : this(
        persistence = SharedPrefsByokPersistence(context),
        cipher = AndroidKeystoreByokCipher()
    )

    fun saveApiKey(rawKey: String) {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return
        }
        val encrypted = cipher.encrypt(trimmed)
        val encoded = Base64.getEncoder().encodeToString(encrypted)
        persistence.writeEncoded(encoded)
    }

    fun getApiKey(): String? {
        val encoded = persistence.readEncoded() ?: return null
        val bytes = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        return cipher.decrypt(bytes)?.takeIf { it.isNotBlank() }
    }

    fun hasApiKey(): Boolean = getApiKey() != null

    fun clearApiKey() {
        persistence.clear()
    }

    fun getMaskedPreview(): String? {
        val key = getApiKey() ?: return null
        return when {
            key.length <= 4 -> "••••"
            key.length <= 8 -> "${key.take(2)}••••${key.takeLast(2)}"
            else -> "${key.take(4)}••••${key.takeLast(4)}"
        }
    }
}
