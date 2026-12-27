package com.cuelens.app.receipt

import org.json.JSONObject
import java.util.Base64
import java.util.Locale

/**
 * 创作回执离线验签器 · 纯 Kotlin（JVM 与 Android 行为一致，可 JVM 单测对拍）。
 *
 * 一次完成三层校验并给出逐项结论与失败原因：
 * 1. 内容哈希：content 规范 JSON 的 SHA-256 与 contentHash 比对（沿用 [CreationReceiptJson.verifyReceiptJson]）；
 * 2. 数字签名：`signature.signed=true` 时按签名原文规范重建 payload，用回执内公钥（SPKI）验证 DER 签名；
 * 3. 公钥指纹：SHA-256(公钥 SPKI DER) 与回执声明的 publicKeyFingerprint 比对。
 *
 * 向后兼容：schemaVersion 1 的旧版回执无 signature 字段，仅校验内容哈希并如实标注「旧版回执」；
 * `signed=false` 的回执同样只校验内容哈希并展示未签名原因。全程离线，不联网、不上传任何内容。
 */

/** 签名校验结论。 */
enum class ReceiptSignatureStatus(val label: String) {
    VALID("签名有效"),
    INVALID("签名无效"),
    UNSIGNED("未签名"),
    LEGACY("旧版回执（无签名字段）")
}

/** 完整验签结果（内容哈希 + 签名 + 指纹）。 */
data class ReceiptFullVerificationResult(
    val hashValid: Boolean,
    val signatureStatus: ReceiptSignatureStatus,
    /** 指纹比对结论；无签名 / 旧版回执时为 null（不适用）。 */
    val fingerprintValid: Boolean?,
    val computedHash: String,
    val declaredHash: String,
    val computedFingerprint: String,
    val declaredFingerprint: String,
    val receiptNo: String,
    val schemaVersion: Int,
    val algorithm: String,
    val keyOrigin: String,
    val unsignedReason: String,
    val errors: List<String>,
    val notes: List<String>
) {
    /** 总体结论：内容哈希通过，且（如已签名）签名与指纹均通过。未签名 / 旧版不视为失败，但只证明内容完整性。 */
    val valid: Boolean get() = hashValid && signatureStatus != ReceiptSignatureStatus.INVALID && fingerprintValid != false

    /** 是否达到「内容完整 + 签名有效 + 指纹一致」的最强结论。 */
    val fullyVerified: Boolean get() = hashValid && signatureStatus == ReceiptSignatureStatus.VALID && fingerprintValid == true

    val summaryLabel: String get() = when {
        fullyVerified -> "验签通过：内容哈希、数字签名与公钥指纹全部一致"
        !hashValid -> "校验失败：内容哈希不一致（回执可能被篡改）"
        signatureStatus == ReceiptSignatureStatus.INVALID -> "校验失败：数字签名无效"
        fingerprintValid == false -> "校验失败：公钥指纹不一致"
        signatureStatus == ReceiptSignatureStatus.LEGACY -> "内容哈希通过：旧版回执无数字签名，仅证明内容完整性"
        signatureStatus == ReceiptSignatureStatus.UNSIGNED -> "内容哈希通过：回执未签名，仅证明内容完整性"
        else -> "内容哈希通过"
    }
}

object ReceiptSignatureVerifier {

    /** 对回执 JSON 全文执行「内容哈希 + 签名 + 指纹」离线校验。 */
    fun verify(raw: String): ReceiptFullVerificationResult {
        val hashResult = CreationReceiptJson.verifyReceiptJson(raw)
        val root = runCatching { JSONObject(raw) }.getOrNull()
        if (root == null) {
            return ReceiptFullVerificationResult(
                hashValid = false,
                signatureStatus = ReceiptSignatureStatus.INVALID,
                fingerprintValid = null,
                computedHash = "",
                declaredHash = "",
                computedFingerprint = "",
                declaredFingerprint = "",
                receiptNo = "",
                schemaVersion = 0,
                algorithm = "",
                keyOrigin = "",
                unsignedReason = "",
                errors = hashResult.errors,
                notes = emptyList()
            )
        }
        val errors = hashResult.errors.toMutableList()
        val notes = mutableListOf<String>()
        val schemaVersion = root.optInt("schemaVersion", 0)
        val receiptNo = root.optString("receiptNo", "")
        val declaredHash = root.optString("contentHash", "")
        val signatureObj = root.optJSONObject("signature")

        if (signatureObj == null) {
            val legacy = schemaVersion == 1
            if (legacy) {
                notes += "旧版回执（schemaVersion 1）：无数字签名字段，仅校验内容哈希；如需签名证明，请用新版 CueLens 重新生成回执。"
            } else {
                notes += "回执缺少 signature 字段：按未签名处理，仅校验内容哈希。"
            }
            return ReceiptFullVerificationResult(
                hashValid = hashResult.valid,
                signatureStatus = if (legacy) ReceiptSignatureStatus.LEGACY else ReceiptSignatureStatus.UNSIGNED,
                fingerprintValid = null,
                computedHash = hashResult.computedHash,
                declaredHash = declaredHash,
                computedFingerprint = "",
                declaredFingerprint = "",
                receiptNo = receiptNo,
                schemaVersion = schemaVersion,
                algorithm = "",
                keyOrigin = "",
                unsignedReason = if (legacy) "旧版回执不含数字签名" else "回执缺少 signature 字段",
                errors = errors,
                notes = notes
            )
        }

        val signature = ReceiptSignatureCodec.fromJson(signatureObj)
        if (!signature.signed) {
            notes += "回执明确标注未签名：仅校验内容哈希；原因见 unsignedReason。"
            return ReceiptFullVerificationResult(
                hashValid = hashResult.valid,
                signatureStatus = ReceiptSignatureStatus.UNSIGNED,
                fingerprintValid = null,
                computedHash = hashResult.computedHash,
                declaredHash = declaredHash,
                computedFingerprint = "",
                declaredFingerprint = signature.publicKeyFingerprint,
                receiptNo = receiptNo,
                schemaVersion = schemaVersion,
                algorithm = signature.algorithm,
                keyOrigin = signature.keyOrigin,
                unsignedReason = signature.unsignedReason.ifBlank { "回执未提供未签名原因" },
                errors = errors,
                notes = notes
            )
        }

        // 已签名：逐项校验算法、公钥指纹与签名值
        if (signature.algorithm != ReceiptSignatureCodec.ALGORITHM) {
            errors += "签名算法不受支持：${signature.algorithm}（应为 ${ReceiptSignatureCodec.ALGORITHM}）"
        }
        if (signature.curve != ReceiptSignatureCodec.CURVE) {
            errors += "签名曲线不受支持：${signature.curve}（应为 ${ReceiptSignatureCodec.CURVE}）"
        }
        if (signature.signatureBase64.isBlank() || signature.publicKeySpkiBase64.isBlank()) {
            errors += "签名字段不完整：缺少签名值或公钥"
        }

        var computedFingerprint = ""
        var fingerprintValid: Boolean? = null
        if (signature.publicKeySpkiBase64.isNotBlank()) {
            val spkiDer = runCatching { Base64.getDecoder().decode(signature.publicKeySpkiBase64.trim()) }.getOrNull()
            if (spkiDer == null) {
                errors += "公钥不是合法的 Base64（X.509 SubjectPublicKeyInfo）"
                fingerprintValid = false
            } else {
                computedFingerprint = ReceiptSignatureCodec.fingerprintOfSpki(spkiDer)
                fingerprintValid = computedFingerprint == signature.publicKeyFingerprint.lowercase(Locale.US)
                if (fingerprintValid == false) {
                    errors += "公钥指纹不一致：SHA-256(公钥 SPKI) 与回执声明的 publicKeyFingerprint 不匹配"
                }
            }
        }

        val payload = ReceiptSignatureCodec.payloadText(receiptNo, declaredHash)
        val signatureValid = signature.signatureBase64.isNotBlank() &&
            signature.publicKeySpkiBase64.isNotBlank() &&
            ReceiptSignatureCodec.verify(payload, signature.signatureBase64, signature.publicKeySpkiBase64)
        if (!signatureValid) {
            errors += "数字签名验证失败：签名值与「回执编号 + contentHash」签名原文不匹配（内容或签名可能被篡改）"
        }
        if (!hashResult.valid) {
            notes += "提示：内容哈希校验未通过；即使签名对声明的 contentHash 有效，也不能证明当前 content 未被篡改。"
        }
        notes += "签名证明持有该本机密钥者认可此内容摘要；公钥为本机自签（无第三方 CA 背书），签名时间取自本机时钟，非可信时间戳。"

        val status = if (signatureValid && errors.none { it.startsWith("签名算法") || it.startsWith("签名曲线") || it.startsWith("签名字段") }) {
            ReceiptSignatureStatus.VALID
        } else {
            ReceiptSignatureStatus.INVALID
        }
        return ReceiptFullVerificationResult(
            hashValid = hashResult.valid,
            signatureStatus = status,
            fingerprintValid = fingerprintValid,
            computedHash = hashResult.computedHash,
            declaredHash = declaredHash,
            computedFingerprint = computedFingerprint,
            declaredFingerprint = signature.publicKeyFingerprint,
            receiptNo = receiptNo,
            schemaVersion = schemaVersion,
            algorithm = signature.algorithm,
            keyOrigin = signature.keyOrigin,
            unsignedReason = "",
            errors = errors,
            notes = notes
        )
    }
}
