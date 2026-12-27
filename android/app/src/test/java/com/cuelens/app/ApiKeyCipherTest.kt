package com.cuelens.app

import com.cuelens.app.data.AesGcmKeyCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class ApiKeyCipherTest {

    private fun generateKey(): SecretKey {
        val gen = KeyGenerator.getInstance("AES")
        gen.init(256)
        return gen.generateKey()
    }

    @Test
    fun `encrypt and decrypt roundtrip succeeds for ascii and unicode`() {
        val key = generateKey()
        val samples = listOf("sk-test-1234567890abcdef", "glm-测试密钥-xyz!@#", "a")
        samples.forEach { plain ->
            val enc = AesGcmKeyCodec.encrypt(plain, key)
            assertTrue(AesGcmKeyCodec.isEncryptedFormat(enc))
            assertNotEquals(plain, enc)
            assertEquals(plain, AesGcmKeyCodec.decrypt(enc, key))
        }
    }

    @Test
    fun `encrypt produces different ciphertext each time due to random iv`() {
        val key = generateKey()
        val c1 = AesGcmKeyCodec.encrypt("sk-same-key", key)
        val c2 = AesGcmKeyCodec.encrypt("sk-same-key", key)
        assertNotEquals(c1, c2)
        assertEquals("sk-same-key", AesGcmKeyCodec.decrypt(c1, key))
        assertEquals("sk-same-key", AesGcmKeyCodec.decrypt(c2, key))
    }

    @Test
    fun `empty plaintext encrypts to empty string`() {
        val key = generateKey()
        assertEquals("", AesGcmKeyCodec.encrypt("", key))
        assertNull(AesGcmKeyCodec.decrypt("", key))
        assertNull(AesGcmKeyCodec.decrypt(null, key))
    }

    @Test
    fun `decrypt with wrong key returns null`() {
        val keyA = generateKey()
        val keyB = generateKey()
        val enc = AesGcmKeyCodec.encrypt("sk-secret-key", keyA)
        assertNull(AesGcmKeyCodec.decrypt(enc, keyB))
    }

    @Test
    fun `tampered ciphertext fails gcm auth tag verification`() {
        val key = generateKey()
        val enc = AesGcmKeyCodec.encrypt("sk-secret-integrity-check", key)
        val last = enc.last()
        val flipped = if (last == 'A') 'B' else 'A'
        val tampered = enc.dropLast(1) + flipped
        assertNull(AesGcmKeyCodec.decrypt(tampered, key))
    }

    @Test
    fun `plaintext without ENC1 prefix is rejected cleanly`() {
        val key = generateKey()
        assertFalse(AesGcmKeyCodec.isEncryptedFormat("sk-plain-legacy"))
        assertNull(AesGcmKeyCodec.decrypt("sk-plain-legacy", key))
    }

    @Test
    fun `malformed base64 or truncated payload returns null`() {
        val key = generateKey()
        assertNull(AesGcmKeyCodec.decrypt("ENC1:!!!invalid!!!", key))
        assertNull(AesGcmKeyCodec.decrypt("ENC1:AAAA", key))
    }

    @Test
    fun `encodeWithIv wraps provider iv and ciphertext in same ENC1 format and decrypts`() {
        // 模拟 AndroidKeyStore Provider 生成 12 字节 IV 后的封装路径（加密由 Provider 完成，这里只验证编码/解码）。
        val key = generateKey()
        val iv = ByteArray(12) { (it + 1).toByte() }
        val plain = "sk-provider-iv-roundtrip-密钥"
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, iv))
        val cipherBytes = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoded = AesGcmKeyCodec.encodeWithIv(iv, cipherBytes)
        assertTrue(AesGcmKeyCodec.isEncryptedFormat(encoded))
        assertTrue(encoded.startsWith("ENC1:"))
        assertFalse(encoded.contains(plain))
        // 密文 payload 前 12 字节就是 Provider 提供的 IV，其余为密文+Tag。
        val payload = java.util.Base64.getDecoder().decode(encoded.removePrefix("ENC1:"))
        assertEquals(12 + cipherBytes.size, payload.size)
        assertTrue(iv.contentEquals(payload.copyOfRange(0, 12)))
        assertEquals(plain, AesGcmKeyCodec.decrypt(encoded, key))
    }

    @Test
    fun `encodeWithIv rejects non 12 byte iv and keeps empty plaintext convention`() {
        val key = generateKey()
        var threw = false
        try {
            AesGcmKeyCodec.encodeWithIv(ByteArray(8), ByteArray(4))
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("encodeWithIv 必须拒绝非 12 字节 IV", threw)
        assertEquals("", AesGcmKeyCodec.encrypt("", key))
    }
}
