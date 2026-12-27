package com.cuelens.app.receipt

import org.json.JSONArray
import org.json.JSONObject

/**
 * 回执 JSON 输出与可验证性（纯 Kotlin / org.json，JVM 与 Android 通用）。
 *
 * JSON 采用「信封 + 内容」结构（schemaVersion 2 起新增信封级 signature 数字签名块）：
 * ```
 * {
 *   "schema": "cuelens.creation-receipt",
 *   "schemaVersion": 2,
 *   "receiptNo": "CLR-20261220-XXXXXXXXXXXX",
 *   "contentHash": "<64 位小写十六进制 SHA-256>",
 *   "hashAlgorithm": "SHA-256",
 *   "generatedAt": "2026-12-20T01:39:36Z",
 *   "verification": { ... 核验规则与 MP4 键名 ... },
 *   "signature": { ... ECDSA P-256 签名 / 公钥 SPKI / 公钥指纹；未签名时 signed=false + 原因 ... },
 *   "content": { ... 全部被哈希字段（含 receiptNo / generatedAt / 素材 SHA-256 / 事实 / 章节 / AI 声明 ...）... }
 * }
 * ```
 * 校验规则：`contentHash == SHA-256(UTF-8(CreationReceiptCanonicalJson.canonical(content)))`，
 * 且外层 `receiptNo` / `generatedAt` 必须与 `content` 中同名字段一致。
 * 签名校验（含旧版 v1 兼容）见 [ReceiptSignatureVerifier]；signature 块不参与 contentHash（避免自签循环）。
 */
object CreationReceiptJson {

    /** 由回执数据模型生成参与摘要哈希的 content 对象（不含 contentHash 本身）。 */
    internal fun CreationReceipt.toContentJson(): JSONObject {
        val finalCutJson = JSONObject()
            .put("durationMs", finalCut.durationMs)
            .put("includedClipCount", finalCut.includedClipCount)
            .put("excludedClipCount", finalCut.excludedClipCount)
            .put("aspectRatioCode", finalCut.aspectRatioCode)
            .put("aspectRatioLabel", finalCut.aspectRatioLabel)
            .put("resolutionLabel", finalCut.resolutionLabel)
            .put("colorLutCode", finalCut.colorLutCode)
            .put("colorLutLabel", finalCut.colorLutLabel)
            .put("subtitleStyleCode", finalCut.subtitleStyleCode)
            .put("subtitleStyleLabel", finalCut.subtitleStyleLabel)
            .put("subtitleCueCount", finalCut.subtitleCueCount)
            .put("subtitleClipCount", finalCut.subtitleClipCount)
            .put("motionCount", finalCut.motionCount)
            .put("sfxCount", finalCut.sfxCount)
            .put("bgmTrackCode", finalCut.bgmTrackCode)
            .put("bgmDisplayName", finalCut.bgmDisplayName)
            .put("sharingScopeCode", finalCut.sharingScopeCode)
            .put("sharingScopeLabel", finalCut.sharingScopeLabel)
            .put("passerbyBlurEnabled", finalCut.passerbyBlurEnabled)
            .put("manualRedactionClipCount", finalCut.manualRedactionClipCount)
            .put("voiceEnhanceDspEnabled", finalCut.voiceEnhanceDspEnabled)
            .put("aiBadgeBurned", finalCut.aiBadgeBurned)
            .put(
                "exportedVideo",
                JSONObject()
                    .put("fileName", finalCut.exportedVideo.digest.fileName)
                    .put("status", finalCut.exportedVideo.digest.status.name)
                    .put("statusLabel", finalCut.exportedVideo.digest.status.label)
                    .put("exported", finalCut.exportedVideo.exported)
                    .put("sizeBytes", finalCut.exportedVideo.digest.sizeBytes)
                    .put("sha256", finalCut.exportedVideo.digest.sha256 ?: JSONObject.NULL)
                    .put("hashDetail", finalCut.exportedVideo.digest.detail)
                    .put("modifiedAtMs", finalCut.exportedVideo.modifiedAtMs ?: JSONObject.NULL)
                    .put("linkedReceiptNo", finalCut.exportedVideo.linkedReceiptNo ?: JSONObject.NULL)
                    .put("linkedToMp4Metadata", finalCut.exportedVideo.linkedReceiptNo != null)
            )

        val sourcesJson = JSONArray()
        sources.forEach { src ->
            sourcesJson.put(
                JSONObject()
                    .put("index", src.index)
                    .put("clipId", src.clipId)
                    .put("timelineOrder", src.timelineOrder)
                    .put("shotTypeLabel", src.shotTypeLabel)
                    .put("fileName", src.fileName)
                    .put("durationMs", src.durationMs)
                    .put("trimStartMs", src.trimStartMs)
                    .put("trimEndMs", src.trimEndMs)
                    .put("timelineDurationMs", src.timelineDurationMs)
                    .put("speedLabel", src.speedLabel)
                    .put("sizeBytes", src.sizeBytes)
                    .put("sha256", src.sha256 ?: JSONObject.NULL)
                    .put("hashStatus", src.hashStatus.name)
                    .put("hashStatusLabel", src.hashStatus.label)
                    .put("hashDetail", src.hashDetail)
                    .put("materialSource", src.materialSource)
                    .put("contributor", src.contributor)
                    .put("demoSource", src.demoSource)
            )
        }

        val aiJson = JSONObject()
            .put(
                "declaration",
                JSONObject()
                    .put("enabled", aiParticipation.declaration.enabled)
                    .put("label", aiParticipation.declaration.label)
                    .put("mp4Embedded", aiParticipation.declaration.mp4Embedded)
            )
            .put("lastPlanEngine", aiParticipation.lastPlanEngine)
            .put("engineLabels", stringArray(aiParticipation.engineLabels))
            .put("adaptationSummary", stringArray(aiParticipation.adaptationSummary))
            .put(
                "cloud",
                JSONObject()
                    .put("hasCloudKey", aiParticipation.cloud.hasCloudKey)
                    .put("cloudModelLabel", aiParticipation.cloud.cloudModelLabel)
                    .put("anyCloudUpload", aiParticipation.cloud.anyCloudUpload)
                    .put("summary", aiParticipation.cloud.summary)
                    .put("dataFlows", JSONArray().also { arr ->
                        aiParticipation.cloud.dataFlows.forEach { flow ->
                            arr.put(
                                JSONObject()
                                    .put("kind", flow.kind)
                                    .put("statusLabel", flow.statusLabel)
                                    .put("leavesDevice", flow.leavesDevice)
                                    .put("evidence", flow.evidence)
                            )
                        }
                    })
            )
            .put("processes", JSONArray().also { arr ->
                aiParticipation.processes.forEach { proc ->
                    arr.put(
                        JSONObject()
                            .put("orderIndex", proc.orderIndex)
                            .put("title", proc.title)
                            .put("engines", stringArray(proc.engines))
                            .put("adaptations", stringArray(proc.adaptations))
                            .put("reasonSource", proc.reasonSource)
                            .put("touchedCloud", proc.touchedCloud)
                    )
                }
            })
            .put("notes", stringArray(aiParticipation.notes))

        val factsJson = JSONObject()
            .put("totalCount", facts.totalCount)
            .put("verifiedCount", facts.verifiedCount)
            .put("unverifiedCount", facts.unverifiedCount)
            .put("summary", facts.summary)
            .put("verified", factArray(facts.verified))
            .put("unverified", factArray(facts.unverified))

        val chaptersJson = JSONObject()
            .put("sourceLabel", chapters.sourceLabel)
            .put("items", JSONArray().also { arr ->
                chapters.items.forEach { ch ->
                    arr.put(
                        JSONObject()
                            .put("index", ch.index)
                            .put("title", ch.title)
                            .put("startMs", ch.startMs)
                            .put("endMs", ch.endMs)
                            .put("durationMs", ch.durationMs)
                            .put("rangeLabel", ch.rangeLabel)
                            .put("sourceLabel", ch.sourceLabel)
                            .put("clipCount", ch.clipCount)
                            .put("reason", ch.reason)
                    )
                }
            })

        val mp4Json = JSONObject()
            .put("embedded", mp4Metadata.embedded)
            .put("receiptNo", mp4Metadata.receiptNo)
            .put("issuedAtMs", mp4Metadata.issuedAtMs ?: JSONObject.NULL)
            .put("keys", stringArray(mp4Metadata.keys))
            .put("entries", JSONArray().also { arr ->
                mp4Metadata.entries.forEach { entry ->
                    arr.put(JSONObject().put("key", entry.key).put("value", entry.value))
                }
            })
            .put("note", mp4Metadata.note)

        return JSONObject()
            .put("receiptNo", receiptNo)
            .put("generatedAt", generatedAtIso)
            .put("generatedAtMs", generatedAtMs)
            .put("timezone", "UTC")
            .put(
                "tool",
                JSONObject()
                    .put("appName", tool.appName)
                    .put("platform", tool.platform)
                    .put("versionName", tool.versionName)
                    .put("versionCode", tool.versionCode)
                    .put("receiptSchema", tool.receiptSchema)
                    .put("hashAlgorithm", CreationReceiptBuilder.HASH_ALGORITHM)
                    .put("canonicalization", CreationReceiptBuilder.CANONICALIZATION)
            )
            .put(
                "project",
                JSONObject()
                    .put("title", project.title)
                    .put("templateCode", project.templateCode)
                    .put("templateLabel", project.templateLabel)
                    .put("intent", project.intent)
                    .put("narrativeStyleCode", project.narrativeStyleCode)
                    .put("narrativeStyleLabel", project.narrativeStyleLabel)
                    .put("isDemoData", project.isDemoData)
                    .put("createdAtMs", project.createdAtMs)
                    .put("updatedAtMs", project.updatedAtMs)
            )
            .put("finalCut", finalCutJson)
            .put("sources", sourcesJson)
            .put("materialSourceLabel", materialSourceLabel)
            .put(
                "bgm",
                JSONObject()
                    .put("trackCode", bgm.trackCode)
                    .put("displayName", bgm.displayName)
                    .put("bpm", bgm.bpm)
                    .put("customImported", bgm.customImported)
                    .put("customName", bgm.customName)
                    .put("sourceLabel", bgm.sourceLabel)
                    .put("licenseNote", bgm.licenseNote)
            )
            .put("aiParticipation", aiJson)
            .put("facts", factsJson)
            .put("chapters", chaptersJson)
            .put("mp4Metadata", mp4Json)
            .put("limitations", stringArray(limitations))
    }

    private fun factArray(items: List<ReceiptFactItem>): JSONArray = JSONArray().also { arr ->
        items.forEach { fact ->
            arr.put(
                JSONObject()
                    .put("id", fact.id)
                    .put("category", fact.category)
                    .put("label", fact.label)
                    .put("value", fact.value)
                    .put("sourceType", fact.sourceType)
                    .put("sourceTypeLabel", fact.sourceTypeLabel)
                    .put("conflictState", fact.conflictState)
                    .put("conflictStateLabel", fact.conflictStateLabel)
                    .put("statusLabel", fact.statusLabel)
                    .put("note", fact.note)
            )
        }
    }

    private fun stringArray(items: List<String>): JSONArray = JSONArray().also { arr -> items.forEach { arr.put(it) } }

    /** 生成参与摘要哈希的 content 对象（不含 contentHash 本身）。 */
    fun contentJsonOf(receipt: CreationReceipt): JSONObject = receipt.toContentJson()

    /** 参与摘要哈希的 content 规范 JSON 字符串。 */
    fun canonicalContentJson(receipt: CreationReceipt): String =
        CreationReceiptCanonicalJson.canonical(receipt.toContentJson())

    /** 计算 content 对象的摘要哈希：SHA-256(UTF-8(规范 JSON))。 */
    fun computeContentHash(content: JSONObject): String =
        CreationReceiptBuilder.sha256Hex(CreationReceiptCanonicalJson.canonical(content))

    /** 可验证性说明（放入 JSON 信封 verification 字段，不参与哈希）。 */
    fun verificationInfoJson(): JSONObject = JSONObject()
        .put("algorithm", CreationReceiptBuilder.HASH_ALGORITHM)
        .put("canonicalization", CreationReceiptBuilder.CANONICALIZATION)
        .put("scope", "content")
        .put(
            "rule",
            "对 content 对象按键名 UTF-16 码元升序、无多余空白序列化（UTF-8）后计算 SHA-256，应等于 contentHash；" +
                "外层 receiptNo / generatedAt 必须与 content 内同名字段一致；若 MP4 含 com.cuelens.receipt.no，应等于本回执编号。"
        )
        .put("mp4MetadataKeys", stringArray(CreationReceiptBuilder.MP4_METADATA_KEYS))
        .put("mp4MetadataScope", "MP4 metadata 只写入回执编号与 AI 辅助声明等导出时已确定的键值；contentHash 与成片 SHA-256 在导出后生成，不写入 MP4。")
        .put("signatureAlgorithm", ReceiptSignatureCodec.ALGORITHM)
        .put("signatureCurve", ReceiptSignatureCodec.CURVE)
        .put("signaturePayloadSpec", ReceiptSignatureCodec.PAYLOAD_SPEC)
        .put(
            "signatureRule",
            "signature.signed=true 时：按 payloadSpec 以外层 receiptNo 与 contentHash 构造 UTF-8 签名原文，" +
                "用 signature.publicKeySpki（X.509 SubjectPublicKeyInfo，Base64 解码）还原 EC P-256 公钥，" +
                "以 SHA256withECDSA 验证 signature.signature（ASN.1 DER，Base64）；" +
                "SHA-256(公钥 SPKI DER) 应等于 signature.publicKeyFingerprint（64 位小写十六进制）。"
        )
        .put(
            "legacyCompatibility",
            "schemaVersion 1 的旧版回执无 signature 字段，仍可按 contentHash 规则校验内容完整性；" +
                "signed=false 的回执如实标注未签名原因，同样只校验内容哈希。"
        )

    /** 完整 JSON 信封对象。 */
    fun toEnvelopeJson(receipt: CreationReceipt): JSONObject = JSONObject()
        .put("schema", CreationReceiptBuilder.RECEIPT_SCHEMA)
        .put("schemaVersion", CreationReceiptBuilder.RECEIPT_SCHEMA_VERSION)
        .put("receiptNo", receipt.receiptNo)
        .put("contentHash", receipt.contentHash)
        .put("hashAlgorithm", CreationReceiptBuilder.HASH_ALGORITHM)
        .put("generatedAt", receipt.generatedAtIso)
        .put("verification", verificationInfoJson())
        .put("signature", ReceiptSignatureCodec.toJson(receipt.signature))
        .put("content", receipt.toContentJson())

    /** 便于阅读的格式化 JSON（字段保持插入顺序，2 空格缩进，末尾换行）。 */
    fun formatJson(receipt: CreationReceipt): String =
        CreationReceiptCanonicalJson.pretty(toEnvelopeJson(receipt)) + "\n"

    /**
     * 核验一份 JSON 回执的内容哈希：重新解析 content、规范化并计算 SHA-256，与 contentHash 及外层字段比对。
     * 可检测对回执任何被哈希字段（项目、素材哈希、事实、章节、AI 声明、回执编号等）的改动。
     * 兼容 schemaVersion 1（旧版无签名）与 2（含签名块）；签名 / 指纹校验见 [ReceiptSignatureVerifier.verify]。
     */
    fun verifyReceiptJson(raw: String): ReceiptVerificationResult {
        val root = runCatching { JSONObject(raw) }.getOrNull()
            ?: return ReceiptVerificationResult(
                valid = false,
                computedHash = "",
                declaredHash = "",
                errors = listOf("JSON 解析失败：不是合法的 JSON 对象")
            )
        val errors = mutableListOf<String>()
        if (root.optString("schema") != CreationReceiptBuilder.RECEIPT_SCHEMA) {
            errors += "schema 不匹配：${root.optString("schema")}"
        }
        if (root.optInt("schemaVersion", -1) !in CreationReceiptBuilder.SUPPORTED_SCHEMA_VERSIONS) {
            errors += "schemaVersion 不受支持：${root.opt("schemaVersion")}"
        }
        if (root.optString("hashAlgorithm") != CreationReceiptBuilder.HASH_ALGORITHM) {
            errors += "hashAlgorithm 不是 ${CreationReceiptBuilder.HASH_ALGORITHM}"
        }
        val declaredHash = root.optString("contentHash", "")
        val content = root.optJSONObject("content")
        if (content == null) {
            errors += "缺少 content 对象"
            return ReceiptVerificationResult(false, "", declaredHash, errors)
        }
        val computedHash = computeContentHash(content)
        if (declaredHash != computedHash) {
            errors += "contentHash 与 content 规范 JSON 的 SHA-256 不一致"
        }
        val topReceiptNo = root.optString("receiptNo", "")
        val contentReceiptNo = content.optString("receiptNo", "")
        if (topReceiptNo.isBlank() || topReceiptNo != contentReceiptNo) {
            errors += "外层 receiptNo 与 content.receiptNo 不一致"
        }
        val topGeneratedAt = root.optString("generatedAt", "")
        val contentGeneratedAt = content.optString("generatedAt", "")
        if (topGeneratedAt.isBlank() || topGeneratedAt != contentGeneratedAt) {
            errors += "外层 generatedAt 与 content.generatedAt 不一致"
        }
        return ReceiptVerificationResult(
            valid = errors.isEmpty(),
            computedHash = computedHash,
            declaredHash = declaredHash,
            errors = errors
        )
    }
}
