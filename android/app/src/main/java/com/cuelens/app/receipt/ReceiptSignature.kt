package com.cuelens.app.receipt

import org.json.JSONObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale

/**
 * 创作回执数字签名 · 纯 Kotlin 模型与编解码（仅依赖 JDK 标准 `java.security` / `org.json`，可 JVM 单测）。
 *
 * 设计口径：
 * - 签名算法固定 ECDSA P-256（`SHA256withECDSA`，曲线 secp256r1），签名值为 ASN.1 DER 编码后 Base64；
 * - 签名原文（payload）为域分隔的确定性文本：`cuelens.receipt.sig.v1\n<receiptNo>\n<contentHash>`（UTF-8）。
 *   contentHash 已覆盖 content 规范 JSON 的全部字段，因此签名传递性覆盖回执全部被哈希内容；
 * - 公钥以 X.509 SubjectPublicKeyInfo（SPKI）DER 的 Base64 写入回执，任何标准 JCA / OpenSSL 均可还原；
 * - 公钥指纹 = SHA-256(SPKI DER) 的 64 位小写十六进制，用于人工比对与跨回执关联同一本机密钥；
 * - 签名块位于 JSON 信封（不参与 contentHash，避免自签循环）；Keystore 不可用时如实记录
 *   `signed=false` 与原因，绝不伪造签名；回执中不含私钥、本机路径、账号或设备标识。
 */

/** 回执数字签名信息（随信封输出；未签名时如实标注原因）。 */
data class ReceiptSignature(
    val signed: Boolean,
    val algorithm: String = ReceiptSignatureCodec.ALGORITHM,
    val curve: String = ReceiptSignatureCodec.CURVE,
    val signatureEncoding: String = ReceiptSignatureCodec.SIGNATURE_ENCODING,
    /** DER 签名值的 Base64；未签名为空。 */
    val signatureBase64: String = "",
    /** 公钥 X.509 SubjectPublicKeyInfo DER 的 Base64；未签名为空。 */
    val publicKeySpkiBase64: String = "",
    /** SHA-256(SPKI DER) 的 64 位小写十六进制；未签名为空。 */
    val publicKeyFingerprint: String = "",
    /** 密钥来源与保护级别（如「Android Keystore · StrongBox 硬件」）；未签名为空。 */
    val keyOrigin: String = "",
    /** 签名时刻（Unix ms，本机时钟，非可信时间戳）；未签名为 0。 */
    val signedAtMs: Long = 0L,
    /** 未签名原因（signed=false 时如实填写）。 */
    val unsignedReason: String = ""
) {
    companion object {
        fun unsigned(reason: String): ReceiptSignature =
            ReceiptSignature(signed = false, unsignedReason = reason.ifBlank { "未提供原因" })
    }
}

/**
 * 签名执行器抽象：Android 层由 Keystore 实现；JVM 单测可直接用标准 [java.security.KeyPair] 对拍。
 * 实现方负责在不可用时返回 [ReceiptSignature.unsigned]（如实原因），不抛异常、不伪造签名。
 */
fun interface ReceiptPayloadSigner {
    fun sign(payload: String): ReceiptSignature
}

/** 签名 / 验签 / 公钥编解码纯函数（JVM 与 Android 行为一致）。 */
object ReceiptSignatureCodec {

    const val ALGORITHM = "SHA256withECDSA"
    const val CURVE = "secp256r1"
    const val SIGNATURE_ENCODING = "DER/Base64"
    const val PUBLIC_KEY_ENCODING = "X.509 SubjectPublicKeyInfo/Base64"
    const val FINGERPRINT_ALGORITHM = "SHA-256"
    const val PAYLOAD_SPEC_VERSION = "cuelens.receipt.sig.v1"

    /** 供 JSON / 展示引用的签名原文规范描述。 */
    const val PAYLOAD_SPEC = "$PAYLOAD_SPEC_VERSION\\n<receiptNo>\\n<contentHash>（UTF-8 字节）"

    /** 构造确定性签名原文（UTF-8 文本）。 */
    fun payloadText(receiptNo: String, contentHash: String): String =
        "$PAYLOAD_SPEC_VERSION\n$receiptNo\n$contentHash"

    /** 公钥指纹：SHA-256(SPKI DER) 的 64 位小写十六进制。 */
    fun fingerprintOfSpki(spkiDer: ByteArray): String {
        val digest = MessageDigest.getInstance(FINGERPRINT_ALGORITHM).digest(spkiDer)
        val out = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            out.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0x0F])
        }
        return out.toString()
    }

    /** 公钥 → SPKI DER Base64（标准 X.509 编码，跨平台可还原）。 */
    fun spkiBase64Of(publicKey: PublicKey): String =
        Base64.getEncoder().encodeToString(publicKey.encoded)

    /** SPKI DER Base64 → EC 公钥；格式非法时抛异常（由调用方捕获并如实报告）。 */
    fun publicKeyFromSpkiBase64(spkiBase64: String): PublicKey {
        val der = Base64.getDecoder().decode(spkiBase64.trim())
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
    }

    /**
     * 用私钥对签名原文签名，返回完整签名信息（含公钥与指纹）。
     * [publicKey] 为对应公钥（Keystore 场景取自本机自签证书）。
     */
    fun sign(
        payload: String,
        privateKey: PrivateKey,
        publicKey: PublicKey,
        keyOrigin: String,
        signedAtMs: Long
    ): ReceiptSignature {
        val signer = Signature.getInstance(ALGORITHM)
        signer.initSign(privateKey)
        signer.update(payload.toByteArray(Charsets.UTF_8))
        val der = signer.sign()
        val spki = publicKey.encoded
        return ReceiptSignature(
            signed = true,
            signatureBase64 = Base64.getEncoder().encodeToString(der),
            publicKeySpkiBase64 = Base64.getEncoder().encodeToString(spki),
            publicKeyFingerprint = fingerprintOfSpki(spki),
            keyOrigin = keyOrigin,
            signedAtMs = signedAtMs
        )
    }

    /** 验证 DER/Base64 签名；任何格式 / 算法 / 密钥错误都返回 false，不抛异常。 */
    fun verify(payload: String, signatureBase64: String, publicKeySpkiBase64: String): Boolean =
        runCatching {
            val publicKey = publicKeyFromSpkiBase64(publicKeySpkiBase64)
            val der = Base64.getDecoder().decode(signatureBase64.trim())
            val verifier = Signature.getInstance(ALGORITHM)
            verifier.initVerify(publicKey)
            verifier.update(payload.toByteArray(Charsets.UTF_8))
            verifier.verify(der)
        }.getOrDefault(false)

    /** 签名块 JSON（位于信封，不参与 contentHash）。 */
    fun toJson(signature: ReceiptSignature): JSONObject = JSONObject()
        .put("signed", signature.signed)
        .put("algorithm", signature.algorithm)
        .put("curve", signature.curve)
        .put("payloadSpec", PAYLOAD_SPEC)
        .put("signatureEncoding", signature.signatureEncoding)
        .put("signature", signature.signatureBase64)
        .put("publicKeyEncoding", PUBLIC_KEY_ENCODING)
        .put("publicKeySpki", signature.publicKeySpkiBase64)
        .put("fingerprintAlgorithm", FINGERPRINT_ALGORITHM)
        .put("publicKeyFingerprint", signature.publicKeyFingerprint)
        .put("keyOrigin", signature.keyOrigin)
        .put("signedAtMs", signature.signedAtMs)
        .put("unsignedReason", signature.unsignedReason)

    /** 从信封 signature 对象解析；字段缺失按空值 / 未签名处理。 */
    fun fromJson(obj: JSONObject): ReceiptSignature = ReceiptSignature(
        signed = obj.optBoolean("signed", false),
        algorithm = obj.optString("algorithm", ALGORITHM),
        curve = obj.optString("curve", CURVE),
        signatureEncoding = obj.optString("signatureEncoding", SIGNATURE_ENCODING),
        signatureBase64 = obj.optString("signature", ""),
        publicKeySpkiBase64 = obj.optString("publicKeySpki", ""),
        publicKeyFingerprint = obj.optString("publicKeyFingerprint", "").lowercase(Locale.US),
        keyOrigin = obj.optString("keyOrigin", ""),
        signedAtMs = obj.optLong("signedAtMs", 0L),
        unsignedReason = obj.optString("unsignedReason", "")
    )
}
