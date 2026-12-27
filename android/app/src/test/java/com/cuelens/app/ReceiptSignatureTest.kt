package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import com.cuelens.app.receipt.CreationReceiptBuilder
import com.cuelens.app.receipt.CreationReceiptCanonicalJson
import com.cuelens.app.receipt.CreationReceiptFormatter
import com.cuelens.app.receipt.CreationReceiptJson
import com.cuelens.app.receipt.CreationReceiptRequest
import com.cuelens.app.receipt.ReceiptPayloadSigner
import com.cuelens.app.receipt.ReceiptSignature
import com.cuelens.app.receipt.ReceiptSignatureCodec
import com.cuelens.app.receipt.ReceiptSignatureStatus
import com.cuelens.app.receipt.ReceiptSignatureVerifier
import com.cuelens.app.receipt.ReceiptToolVersion
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Base64

/**
 * 创作回执数字签名与离线验签 · 纯 JVM 单测。
 *
 * 用标准 JCA EC P-256 KeyPair 与 Android Keystore 签名链路对拍：
 * 签名 / 验签 / 公钥指纹 / 规范序列化全部走与生产一致的纯函数，
 * 并用独立 JCA 调用交叉验证，覆盖篡改检测、降级标注与旧版（schemaVersion 1）兼容。
 */
class ReceiptSignatureTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val generatedAt = Instant.parse("2026-12-20T01:39:36Z").toEpochMilli()

    private fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun signerFor(keyPair: KeyPair, origin: String = "JVM 测试密钥（标准 KeyPair）"): ReceiptPayloadSigner =
        ReceiptPayloadSigner { payload ->
            ReceiptSignatureCodec.sign(payload, keyPair.private, keyPair.public, origin, signedAtMs = generatedAt)
        }

    private fun project() = ProjectEntity(
        id = 7L,
        title = "周末探店",
        templateName = "FOOD_EXPLORE",
        userIntent = "记录一家特色小店的探店体验",
        createdAt = generatedAt - 86_400_000L,
        updatedAt = generatedAt,
        lastPlanEngine = "端侧高光曲线+节拍卡点（离线规则）",
        narrativeStyle = "GUIDE",
        bgmTrack = "CAFE_LOFI",
        colorLut = "FILM_DAILY",
        blurPasserbyFaces = true,
        aspectRatio = "PORTRAIT_9_16",
        sharingScope = "PUBLIC",
        subtitleStyle = "CINEMA_YELLOW",
        isDemoData = false
    )

    private fun clip(id: Long, order: Int, path: String) = ClipEntity(
        id = id,
        projectId = 7L,
        filePath = path,
        durationMs = 4_000L,
        shotType = ShotType.WIDE.name,
        sharpnessScore = 82,
        exposureScore = 76,
        stabilityScore = 80,
        engineTag = FrameMetrics.ENGINE_INT8_V2,
        voiceNote = "",
        capturedAt = generatedAt - id * 10_000L,
        timelineOrder = order,
        includeInEdit = true,
        selectionReason = "[端侧曲线] 保留高光片段",
        trimStartMs = 0L,
        trimEndMs = 2_000L,
        speed = 1f,
        transitionType = "NONE",
        mediaSourceType = "CAMERA_VIDEO",
        contributorTag = "主机位"
    )

    private fun baseRequest(clips: List<ClipEntity>) = CreationReceiptRequest(
        project = project(),
        clips = clips,
        hasValidKey = false,
        aiDisclosureEnabled = true,
        tool = ReceiptToolVersion(versionName = "0.15.0-receipt-sign", versionCode = 20),
        generatedAtMs = generatedAt
    )

    private fun write(name: String, content: String): File =
        tmp.newFile(name).apply { writeText(content, Charsets.UTF_8) }

    private fun signedReceipt(keyPair: KeyPair = newKeyPair()): com.cuelens.app.receipt.CreationReceipt {
        val src = write("src_${System.nanoTime()}.mp4", "source-bytes")
        return CreationReceiptBuilder.assemble(
            baseRequest(listOf(clip(1L, 0, src.absolutePath))),
            signer = signerFor(keyPair)
        )
    }

    // ---------------------------------------------------------------------
    // 签名原文 / 公钥指纹 / 编解码
    // ---------------------------------------------------------------------

    @Test
    fun `payload spec is deterministic and domain separated`() {
        val payload = ReceiptSignatureCodec.payloadText("CLR-20261220-ABCDEF123456", "ab12")
        assertEquals("cuelens.receipt.sig.v1\nCLR-20261220-ABCDEF123456\nab12", payload)
        assertEquals(payload, ReceiptSignatureCodec.payloadText("CLR-20261220-ABCDEF123456", "ab12"))
        assertNotEquals(payload, ReceiptSignatureCodec.payloadText("CLR-20261220-ABCDEF123456", "ab13"))
    }

    @Test
    fun `fingerprint equals sha256 of spki der and codec round trips`() {
        val keyPair = newKeyPair()
        val spki = keyPair.public.encoded
        val fingerprint = ReceiptSignatureCodec.fingerprintOfSpki(spki)
        assertEquals(CreationReceiptBuilder.sha256Hex(spki), fingerprint)
        assertEquals(64, fingerprint.length)
        assertEquals(fingerprint.lowercase(), fingerprint)

        val spkiB64 = ReceiptSignatureCodec.spkiBase64Of(keyPair.public)
        val restored = ReceiptSignatureCodec.publicKeyFromSpkiBase64(spkiB64)
        assertEquals(keyPair.public, restored)

        val signature = ReceiptSignatureCodec.sign("payload", keyPair.private, keyPair.public, "测试来源", generatedAt)
        val parsed = ReceiptSignatureCodec.fromJson(ReceiptSignatureCodec.toJson(signature))
        assertEquals(signature.signed, parsed.signed)
        assertEquals(signature.signatureBase64, parsed.signatureBase64)
        assertEquals(signature.publicKeySpkiBase64, parsed.publicKeySpkiBase64)
        assertEquals(signature.publicKeyFingerprint, parsed.publicKeyFingerprint)
        assertEquals(signature.keyOrigin, parsed.keyOrigin)
        assertEquals(signature.signedAtMs, parsed.signedAtMs)
    }

    @Test
    fun `standard jvm keypair signs receipt and independent jca cross check passes`() {
        val keyPair = newKeyPair()
        val receipt = signedReceipt(keyPair)
        assertTrue(receipt.signature.signed)
        assertEquals(ReceiptSignatureCodec.ALGORITHM, receipt.signature.algorithm)
        assertEquals(ReceiptSignatureCodec.CURVE, receipt.signature.curve)
        assertEquals(CreationReceiptBuilder.sha256Hex(keyPair.public.encoded), receipt.signature.publicKeyFingerprint)

        // 独立 JCA 对拍：不走本工程 verify 函数，直接用标准 Signature 验证
        val payload = "cuelens.receipt.sig.v1\n${receipt.receiptNo}\n${receipt.contentHash}"
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(keyPair.public)
        verifier.update(payload.toByteArray(Charsets.UTF_8))
        assertTrue(verifier.verify(Base64.getDecoder().decode(receipt.signature.signatureBase64)))

        // 工程内验签器：哈希 + 签名 + 指纹全部通过
        val json = CreationReceiptJson.formatJson(receipt)
        assertTrue(CreationReceiptJson.verifyReceiptJson(json).valid)
        val result = ReceiptSignatureVerifier.verify(json)
        assertTrue(result.hashValid)
        assertEquals(ReceiptSignatureStatus.VALID, result.signatureStatus)
        assertEquals(true, result.fingerprintValid)
        assertTrue(result.fullyVerified)
        assertTrue(result.valid)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `signature block lives in envelope and does not change content hash`() {
        val src = write("stable.mp4", "stable-bytes")
        val request = baseRequest(listOf(clip(1L, 0, src.absolutePath)))
        val first = CreationReceiptBuilder.assemble(request, signer = signerFor(newKeyPair()))
        val second = CreationReceiptBuilder.assemble(request, signer = signerFor(newKeyPair()))
        // 签名策略文案一致时，不同密钥不影响内容哈希；签名值与指纹不同
        assertEquals(first.contentHash, second.contentHash)
        assertEquals(CreationReceiptJson.canonicalContentJson(first), CreationReceiptJson.canonicalContentJson(second))
        assertNotEquals(first.signature.signatureBase64, second.signature.signatureBase64)
        assertNotEquals(first.signature.publicKeyFingerprint, second.signature.publicKeyFingerprint)
        assertTrue(ReceiptSignatureVerifier.verify(CreationReceiptJson.formatJson(first)).fullyVerified)
        assertTrue(ReceiptSignatureVerifier.verify(CreationReceiptJson.formatJson(second)).fullyVerified)

        val envelope = JSONObject(CreationReceiptJson.formatJson(first))
        assertEquals(2, envelope.getInt("schemaVersion"))
        assertTrue(envelope.has("signature"))
        assertFalse(envelope.getJSONObject("content").has("signature"))
        // contentHash 仍只覆盖 content
        assertEquals(
            first.contentHash,
            CreationReceiptJson.computeContentHash(envelope.getJSONObject("content"))
        )
    }

    // ---------------------------------------------------------------------
    // 篡改检测
    // ---------------------------------------------------------------------

    @Test
    fun `tampered content fails hash while signature over declared hash is reported honestly`() {
        val receipt = signedReceipt()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        root.getJSONObject("content").getJSONObject("project").put("title", "被篡改的标题")
        val result = ReceiptSignatureVerifier.verify(root.toString())
        assertFalse(result.hashValid)
        assertFalse(result.valid)
        // 签名针对声明的 contentHash 仍可通过，但总体结论必须失败并给出提示
        assertEquals(ReceiptSignatureStatus.VALID, result.signatureStatus)
        assertTrue(result.errors.any { it.contains("contentHash") })
        assertTrue(result.notes.any { it.contains("内容哈希校验未通过") })
    }

    @Test
    fun `tampered signature value fails signature but hash stays valid`() {
        val receipt = signedReceipt()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        val sig = root.getJSONObject("signature")
        val original = sig.getString("signature")
        val replacement = (if (original[0] == 'A') 'B' else 'A') + original.substring(1)
        sig.put("signature", replacement)
        val result = ReceiptSignatureVerifier.verify(root.toString())
        assertTrue(result.hashValid)
        assertEquals(ReceiptSignatureStatus.INVALID, result.signatureStatus)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("数字签名验证失败") })
    }

    @Test
    fun `tampered fingerprint is detected`() {
        val receipt = signedReceipt()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        root.getJSONObject("signature").put("publicKeyFingerprint", "0".repeat(64))
        val result = ReceiptSignatureVerifier.verify(root.toString())
        assertTrue(result.hashValid)
        assertEquals(false, result.fingerprintValid)
        assertFalse(result.valid)
        assertTrue(result.errors.any { it.contains("公钥指纹不一致") })
        assertEquals(CreationReceiptBuilder.sha256Hex(Base64.getDecoder().decode(receipt.signature.publicKeySpkiBase64)), result.computedFingerprint)
    }

    @Test
    fun `substituted public key fails signature even with matching fingerprint`() {
        val receipt = signedReceipt()
        val other = newKeyPair()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        val sig = root.getJSONObject("signature")
        sig.put("publicKeySpki", ReceiptSignatureCodec.spkiBase64Of(other.public))
        sig.put("publicKeyFingerprint", ReceiptSignatureCodec.fingerprintOfSpki(other.public.encoded))
        val result = ReceiptSignatureVerifier.verify(root.toString())
        assertTrue(result.hashValid)
        assertEquals(true, result.fingerprintValid)
        assertEquals(ReceiptSignatureStatus.INVALID, result.signatureStatus)
        assertFalse(result.valid)
    }

    @Test
    fun `tampered outer content hash breaks both hash and signature`() {
        val receipt = signedReceipt()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        root.put("contentHash", "f".repeat(64))
        val result = ReceiptSignatureVerifier.verify(root.toString())
        assertFalse(result.hashValid)
        assertEquals(ReceiptSignatureStatus.INVALID, result.signatureStatus)
        assertFalse(result.valid)
    }

    @Test
    fun `incomplete or unsupported signature fields are rejected`() {
        val receipt = signedReceipt()
        val emptySig = JSONObject(CreationReceiptJson.formatJson(receipt))
        emptySig.getJSONObject("signature").put("signature", "").put("publicKeySpki", "")
        val emptyResult = ReceiptSignatureVerifier.verify(emptySig.toString())
        assertEquals(ReceiptSignatureStatus.INVALID, emptyResult.signatureStatus)
        assertTrue(emptyResult.errors.any { it.contains("签名字段不完整") })

        val badAlgo = JSONObject(CreationReceiptJson.formatJson(receipt))
        badAlgo.getJSONObject("signature").put("algorithm", "SHA256withRSA")
        val algoResult = ReceiptSignatureVerifier.verify(badAlgo.toString())
        assertEquals(ReceiptSignatureStatus.INVALID, algoResult.signatureStatus)
        assertTrue(algoResult.errors.any { it.contains("签名算法不受支持") })

        val badBase64 = JSONObject(CreationReceiptJson.formatJson(receipt))
        badBase64.getJSONObject("signature").put("publicKeySpki", "!!!not-base64!!!")
        val b64Result = ReceiptSignatureVerifier.verify(badBase64.toString())
        assertEquals(false, b64Result.fingerprintValid)
        assertFalse(b64Result.valid)
    }

    // ---------------------------------------------------------------------
    // 降级与旧版兼容
    // ---------------------------------------------------------------------

    @Test
    fun `keystore unavailable degradation is recorded honestly and hash still verifies`() {
        val src = write("degrade.mp4", "degrade-bytes")
        val reason = "Android Keystore 不可用或签名失败（ProviderException），本回执未签名"
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(listOf(clip(1L, 0, src.absolutePath))),
            signer = ReceiptPayloadSigner { ReceiptSignature.unsigned(reason) }
        )
        assertFalse(receipt.signature.signed)
        assertEquals(reason, receipt.signature.unsignedReason)
        assertTrue(receipt.signature.signatureBase64.isEmpty())

        val json = CreationReceiptJson.formatJson(receipt)
        val envelope = JSONObject(json)
        assertFalse(envelope.getJSONObject("signature").getBoolean("signed"))
        assertEquals(reason, envelope.getJSONObject("signature").getString("unsignedReason"))

        val result = ReceiptSignatureVerifier.verify(json)
        assertTrue(result.hashValid)
        assertEquals(ReceiptSignatureStatus.UNSIGNED, result.signatureStatus)
        assertNull(result.fingerprintValid)
        assertTrue(result.valid)
        assertFalse(result.fullyVerified)
        assertEquals(reason, result.unsignedReason)

        // 三种易读格式如实展示未签名与原因
        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        val md = CreationReceiptFormatter.formatMarkdown(receipt)
        val html = CreationReceiptFormatter.formatPrintableHtml(receipt)
        listOf(txt, md, html).forEach { text ->
            assertTrue(text.contains("未签名"))
            assertTrue(text.contains("ProviderException"))
        }
    }

    @Test
    fun `throwing signer is caught and marked unsigned without crash`() {
        val src = write("throw.mp4", "throw-bytes")
        val receipt = CreationReceiptBuilder.assemble(
            baseRequest(listOf(clip(1L, 0, src.absolutePath))),
            signer = ReceiptPayloadSigner { throw IllegalStateException("keystore down") }
        )
        assertFalse(receipt.signature.signed)
        assertTrue(receipt.signature.unsignedReason.contains("签名失败"))
        assertTrue(receipt.signature.unsignedReason.contains("IllegalStateException"))
        val result = ReceiptSignatureVerifier.verify(CreationReceiptJson.formatJson(receipt))
        assertTrue(result.hashValid)
        assertEquals(ReceiptSignatureStatus.UNSIGNED, result.signatureStatus)
    }

    @Test
    fun `no signer marks unsigned and limitation text is honest`() {
        val src = write("nosigner.mp4", "no-signer-bytes")
        val receipt = CreationReceiptBuilder.assemble(baseRequest(listOf(clip(1L, 0, src.absolutePath))))
        assertFalse(receipt.signature.signed)
        assertTrue(receipt.limitations.any { it.contains("未附加数字签名") })
        assertFalse(receipt.limitations.any { it.contains("不含数字签名或可信时间戳") })
        val result = ReceiptSignatureVerifier.verify(CreationReceiptJson.formatJson(receipt))
        assertTrue(result.hashValid)
        assertEquals(ReceiptSignatureStatus.UNSIGNED, result.signatureStatus)
    }

    @Test
    fun `legacy v1 receipt without signature block remains hash verifiable`() {
        val receipt = signedReceipt()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        root.remove("signature")
        root.put("schemaVersion", 1)
        val legacyJson = root.toString()

        // 旧版内容哈希校验仍然通过
        assertTrue(CreationReceiptJson.verifyReceiptJson(legacyJson).valid)
        val result = ReceiptSignatureVerifier.verify(legacyJson)
        assertTrue(result.hashValid)
        assertEquals(ReceiptSignatureStatus.LEGACY, result.signatureStatus)
        assertNull(result.fingerprintValid)
        assertTrue(result.valid)
        assertFalse(result.fullyVerified)
        assertTrue(result.notes.any { it.contains("旧版回执") })

        // 旧版回执被篡改同样能检出
        val tampered = JSONObject(legacyJson)
        tampered.getJSONObject("content").getJSONObject("project").put("title", "篡改")
        assertFalse(ReceiptSignatureVerifier.verify(tampered.toString()).hashValid)
    }

    @Test
    fun `v2 receipt missing signature block is treated as unsigned`() {
        val receipt = signedReceipt()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        root.remove("signature")
        val result = ReceiptSignatureVerifier.verify(root.toString())
        assertTrue(result.hashValid)
        assertEquals(ReceiptSignatureStatus.UNSIGNED, result.signatureStatus)
        assertTrue(result.notes.any { it.contains("缺少 signature 字段") })
    }

    @Test
    fun `unsupported schema version and malformed json are rejected safely`() {
        val receipt = signedReceipt()
        val root = JSONObject(CreationReceiptJson.formatJson(receipt))
        root.put("schemaVersion", 99)
        val result = ReceiptSignatureVerifier.verify(root.toString())
        assertFalse(result.hashValid)
        assertFalse(result.valid)

        val malformed = ReceiptSignatureVerifier.verify("{not-json")
        assertFalse(malformed.hashValid)
        assertFalse(malformed.valid)
        assertTrue(malformed.errors.isNotEmpty())
    }

    // ---------------------------------------------------------------------
    // 展示与验证说明
    // ---------------------------------------------------------------------

    @Test
    fun `all formats show signature details and verification steps`() {
        val receipt = signedReceipt()
        val txt = CreationReceiptFormatter.formatPlainText(receipt)
        val md = CreationReceiptFormatter.formatMarkdown(receipt)
        val html = CreationReceiptFormatter.formatPrintableHtml(receipt)

        listOf(txt, md, html).forEach { text ->
            assertTrue(text.contains("数字签名"))
            assertTrue(text.contains("已签名"))
            assertTrue(text.contains("SHA256withECDSA"))
            assertTrue(text.contains(receipt.signature.publicKeyFingerprint))
            assertTrue(text.contains(receipt.signature.signatureBase64))
            assertTrue(text.contains(receipt.signature.publicKeySpkiBase64))
            assertTrue(text.contains("cuelens.receipt.sig.v1"))
            assertTrue(text.contains("ReceiptSignatureVerifier") || text.contains("verify_receipt.py"))
        }
        assertTrue(txt.contains("八、核验方式与已知限制"))
        assertTrue(md.contains("## 8. 核验方式与已知限制"))
        assertTrue(md.contains("### 数字签名与离线验签"))
        assertTrue(html.contains("数字签名与离线验签"))
        assertTrue(html.contains("数字签名已附加：ECDSA P-256"))
        // 公钥为公开验证信息，私钥永不出现
        assertFalse(txt.contains("PRIVATE"))
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))
    }

    @Test
    fun `canonical content json is stable across signature attachment`() {
        val receipt = signedReceipt()
        val canonical = CreationReceiptJson.canonicalContentJson(receipt)
        val unsigned = receipt.copy(signature = ReceiptSignature.unsigned("测试"))
        assertEquals(canonical, CreationReceiptJson.canonicalContentJson(unsigned))
        val reparsed = JSONObject(CreationReceiptCanonicalJson.pretty(JSONObject(CreationReceiptJson.formatJson(receipt)).getJSONObject("content")))
        assertEquals(canonical, CreationReceiptCanonicalJson.canonical(reparsed))
    }
}
