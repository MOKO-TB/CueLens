package com.cuelens.app.data

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import com.cuelens.app.receipt.ReceiptPayloadSigner
import com.cuelens.app.receipt.ReceiptSignature
import com.cuelens.app.receipt.ReceiptSignatureCodec
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * 创作回执数字签名 · Android Keystore 实现（零新增依赖）。
 *
 * - 密钥：ECDSA P-256（secp256r1），别名 `cuelens_receipt_sign_v1`，仅 PURPOSE_SIGN / VERIFY，
 *   私钥永不出 Keystore；硬件支持时优先 StrongBox，其次 TEE，均不可用时回退软件密钥并如实标注来源；
 * - 签名：`SHA256withECDSA` 对回执签名原文（「回执编号 + contentHash」规范文本）签名，DER/Base64；
 * - 公钥：取自 Keystore 本机自签证书的 X.509 SubjectPublicKeyInfo，随回执公开（不含私钥与设备标识）；
 * - 降级：Keystore 不可用 / 密钥损坏 / 签名异常时返回 [ReceiptSignature.unsigned] 并如实标注原因
 *   （仅异常类名，不写入可能含本机路径的异常消息），绝不崩溃、绝不伪造签名；
 * - 密钥损坏时自动删除重建一次（重建后公钥指纹变化，旧回执仍可用其自带公钥离线验签）。
 */
object ReceiptKeystoreSigner {

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    const val KEY_ALIAS = "cuelens_receipt_sign_v1"

    /** 供 [com.cuelens.app.receipt.CreationReceiptBuilder.assemble] 使用的签名执行器。 */
    fun signer(): ReceiptPayloadSigner = ReceiptPayloadSigner { payload -> signPayload(payload) }

    /** 对签名原文签名；任何失败都如实返回未签名及原因。 */
    fun signPayload(payload: String): ReceiptSignature = try {
        signWithRecovery(payload)
    } catch (e: Exception) {
        ReceiptSignature.unsigned("Android Keystore 不可用或签名失败（${e.javaClass.simpleName}），本回执未签名")
    }

    private fun signWithRecovery(payload: String): ReceiptSignature = try {
        signOnce(payload)
    } catch (first: Exception) {
        // 密钥可能已损坏 / 失效：删除后重建一次再试；仍失败则向上抛出由调用方降级
        runCatching { keyStore().deleteEntry(KEY_ALIAS) }
        try {
            signOnce(payload)
        } catch (second: Exception) {
            throw second
        }
    }

    private fun signOnce(payload: String): ReceiptSignature {
        val ks = keyStore()
        val privateKey = ks.getKey(KEY_ALIAS, null) as? PrivateKey ?: generateKeyPair().private
        val publicKey: PublicKey = ks.getCertificate(KEY_ALIAS)?.publicKey
            ?: throw IllegalStateException("Keystore 缺少签名证书")
        val signer = Signature.getInstance(ReceiptSignatureCodec.ALGORITHM)
        signer.initSign(privateKey)
        signer.update(payload.toByteArray(Charsets.UTF_8))
        val der = signer.sign()
        val spki = publicKey.encoded
        return ReceiptSignature(
            signed = true,
            signatureBase64 = Base64.getEncoder().encodeToString(der),
            publicKeySpkiBase64 = Base64.getEncoder().encodeToString(spki),
            publicKeyFingerprint = ReceiptSignatureCodec.fingerprintOfSpki(spki),
            keyOrigin = keyOriginLabel(privateKey),
            signedAtMs = System.currentTimeMillis()
        )
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    /** 生成 P-256 签名密钥：优先 StrongBox（API 28+），不可用时回退普通 Keystore（TEE / 软件）。 */
    private fun generateKeyPair(): java.security.KeyPair {
        if (Build.VERSION.SDK_INT >= 28) {
            val strongBoxAttempt = runCatching { generateKeyPair(strongBox = true) }
            if (strongBoxAttempt.isSuccess) return strongBoxAttempt.getOrThrow()
            // StrongBox 不可用（StrongBoxUnavailableException）或其他生成失败：回退非 StrongBox 再试
        }
        return generateKeyPair(strongBox = false)
    }

    private fun generateKeyPair(strongBox: Boolean): java.security.KeyPair {
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec(ReceiptSignatureCodec.CURVE))
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
        if (strongBox && Build.VERSION.SDK_INT >= 28) {
            builder.setIsStrongBoxBacked(true)
        }
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        generator.initialize(builder.build())
        return generator.generateKeyPair()
    }

    /** 密钥保护级别如实标注（API 31+ 用 securityLevel，旧版本用 isInsideSecureHardware）。 */
    private fun keyOriginLabel(privateKey: PrivateKey): String = runCatching {
        val factory = KeyFactory.getInstance(privateKey.algorithm, ANDROID_KEYSTORE)
        val info = factory.getKeySpec(privateKey, KeyInfo::class.java)
        if (Build.VERSION.SDK_INT >= 31) {
            when (info.securityLevel) {
                KeyProperties.SECURITY_LEVEL_STRONGBOX -> "Android Keystore · StrongBox 硬件"
                KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "Android Keystore · TEE 硬件"
                KeyProperties.SECURITY_LEVEL_SOFTWARE -> "Android Keystore · 软件（无硬件保护）"
                KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "Android Keystore · 安全硬件（级别未知）"
                else -> "Android Keystore · 保护级别未知"
            }
        } else {
            if (info.isInsideSecureHardware) "Android Keystore · 安全硬件" else "Android Keystore · 软件（无硬件保护）"
        }
    }.getOrDefault("Android Keystore")
}
