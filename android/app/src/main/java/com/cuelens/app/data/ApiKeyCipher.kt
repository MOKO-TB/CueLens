package com.cuelens.app.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 纯 Kotlin AES-256-GCM 编解码器（仅依赖 JDK 标准 `javax.crypto` 与 `java.util.Base64`，零新增依赖，JVM 可直接单测）。
 *
 * 密文格式：`ENC1:<Base64(12-byte IV || ciphertext+128-bit GCM tag)>`。
 */
object AesGcmKeyCodec {
    const val PREFIX = "ENC1:"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH_BYTES = 12
    private const val TAG_LENGTH_BITS = 128

    fun isEncryptedFormat(value: String?): Boolean =
        value != null && value.startsWith(PREFIX)

    fun encrypt(plainText: String, key: SecretKey, random: SecureRandom = SecureRandom()): String {
        if (plainText.isEmpty()) return ""
        val iv = ByteArray(IV_LENGTH_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + cipherBytes.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
        return PREFIX + Base64.getEncoder().encodeToString(combined)
    }

    /**
     * 解密 `ENC1:` 密文；格式非法、认证标签不匹配或密钥错误时返回 null，不抛异常。
     */
    fun decrypt(encoded: String?, key: SecretKey): String? {
        if (encoded.isNullOrEmpty()) return null
        if (!encoded.startsWith(PREFIX)) return null
        return runCatching {
            val payload = Base64.getDecoder().decode(encoded.removePrefix(PREFIX))
            if (payload.size <= IV_LENGTH_BYTES) return null
            val iv = payload.copyOfRange(0, IV_LENGTH_BYTES)
            val cipherBytes = payload.copyOfRange(IV_LENGTH_BYTES, payload.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_LENGTH_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.getOrNull()
    }
}

/**
 * 基于系统 Android Keystore 的 API Key 加解密入口（零新增依赖）。
 * 设备 Keystore 不可用或发生异常时返回 null，由调用方如实回退并标注状态，绝不崩溃。
 */
object AndroidKeystoreApiKeyCipher {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "cuelens_vlm_api_key_v1"

    private fun getOrCreateKey(): SecretKey? = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        keyGenerator.generateKey()
    }.getOrNull()

    fun encrypt(plainText: String): String? {
        if (plainText.isEmpty()) return ""
        val key = getOrCreateKey() ?: return null
        return runCatching { AesGcmKeyCodec.encrypt(plainText, key) }.getOrNull()
    }

    fun decrypt(encoded: String?): String? {
        if (encoded.isNullOrEmpty()) return null
        val key = getOrCreateKey() ?: return null
        return AesGcmKeyCodec.decrypt(encoded, key)
    }
}
