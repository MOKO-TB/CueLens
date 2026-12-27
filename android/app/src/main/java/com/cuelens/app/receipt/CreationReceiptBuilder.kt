package com.cuelens.app.receipt

import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.transparency.AiTransparencyReport
import com.cuelens.app.cloud.RightsReceiptBuilder
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.fact.FactSourceTypes
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.SharingScope
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.transparency.AiTransparencyBuilder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.max
import kotlin.math.min

/**
 * 可验证创作回执 / 成片数据护照 · 纯 Kotlin 构建、哈希、回执编号与 MP4 元数据编解码。
 *
 * 无 Android / Room / 网络依赖，可直接在 JVM 单测中验证：
 * - SHA-256：文本 / 字节 / 本机文件整文件流式计算；
 * - 回执编号：`CLR-<UTC yyyyMMdd>-<12 位大写十六进制>`，由项目 + 时间线 + 导出时刻确定性推导；
 * - 内容摘要哈希（[CreationReceipt.contentHash]）与 JSON 输出 / 核验见 [CreationReceiptJson]；
 * - 数字签名（ECDSA P-256）见 [ReceiptSignatureCodec]，离线验签见 [ReceiptSignatureVerifier]；
 * - 格式化输出见 [CreationReceiptFormatter]；
 * - MP4 metadata 键值（AI 辅助声明 + 回执编号）由 [buildMp4MetadataEntries] 生成，
 *   导出时经 Media3 `InAppMuxer` 写入 MP4 的 `moov/udta/meta`（`mdta`）键值。
 */
object CreationReceiptBuilder {

    const val RECEIPT_SCHEMA = "cuelens.creation-receipt"

    /** v2：信封新增数字签名块（ECDSA P-256）；v1 旧版回执仍可按内容哈希校验（向后兼容）。 */
    const val RECEIPT_SCHEMA_VERSION = 2
    const val RECEIPT_SCHEMA_ID = "$RECEIPT_SCHEMA/$RECEIPT_SCHEMA_VERSION"

    /** 验签 / 核验支持的信封版本（1 = 旧版无签名，2 = 含签名块）。 */
    val SUPPORTED_SCHEMA_VERSIONS: List<Int> = listOf(1, RECEIPT_SCHEMA_VERSION)
    const val HASH_ALGORITHM = "SHA-256"
    const val CANONICALIZATION = "sorted-keys-json/1"
    const val RECEIPT_NO_PREFIX = "CLR"

    /** MP4 `moov/udta/meta` 中写入的 mdta 键名（均为 ASCII 反向域名格式）。 */
    const val MP4_KEY_RECEIPT_NO = "com.cuelens.receipt.no"
    const val MP4_KEY_RECEIPT_SCHEMA = "com.cuelens.receipt.schema"
    const val MP4_KEY_AI_DISCLOSURE = "com.cuelens.ai.disclosure"
    const val MP4_KEY_AI_DISCLOSURE_ENABLED = "com.cuelens.ai.disclosure.enabled"
    const val MP4_KEY_AI_ENGINES = "com.cuelens.ai.engines"

    val MP4_METADATA_KEYS: List<String> = listOf(
        MP4_KEY_RECEIPT_NO,
        MP4_KEY_RECEIPT_SCHEMA,
        MP4_KEY_AI_DISCLOSURE,
        MP4_KEY_AI_DISCLOSURE_ENABLED,
        MP4_KEY_AI_ENGINES
    )

    private const val IO_BUFFER_SIZE = 64 * 1024
    private const val RECEIPT_NO_REGEX = "^CLR-\\d{8}-[0-9A-F]{12}$"
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    // ---------------------------------------------------------------------
    // SHA-256 与文件摘要
    // ---------------------------------------------------------------------

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance(HASH_ALGORITHM).digest(bytes)
        return toHex(digest)
    }

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    private fun toHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    /** 只取文件名（同时兼容 `/` 与 `\` 分隔符），永不返回本机目录。 */
    fun fileNameOfPath(path: String?): String {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) return "（未记录源文件）"
        return raw.substringAfterLast('/').substringAfterLast('\\').ifBlank { "（未记录源文件）" }
    }

    /**
     * 计算本机文件整文件 SHA-256。文件不存在 / 不可读 / 为空路径时如实返回状态，不填充假哈希。
     * 返回对象只含文件名，不含本机目录。
     */
    fun digestFile(path: String?, fallbackName: String = ""): ReceiptFileDigest {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) {
            return ReceiptFileDigest(
                fileName = fallbackName.ifBlank { "（未记录源文件）" },
                sizeBytes = 0L,
                sha256 = null,
                status = ReceiptDigestStatus.MISSING,
                detail = "未记录本机文件路径"
            )
        }
        val file = File(raw)
        val fileName = file.name.ifBlank { fallbackName.ifBlank { "（未记录源文件）" } }
        return try {
            when {
                !file.exists() -> ReceiptFileDigest(
                    fileName = fileName,
                    sizeBytes = 0L,
                    sha256 = null,
                    status = ReceiptDigestStatus.MISSING,
                    detail = "文件不存在（可能已被移动或删除）"
                )

                !file.isFile -> ReceiptFileDigest(
                    fileName = fileName,
                    sizeBytes = 0L,
                    sha256 = null,
                    status = ReceiptDigestStatus.UNREADABLE,
                    detail = "路径不是普通文件"
                )

                else -> {
                    val size = file.length()
                    val digest = MessageDigest.getInstance(HASH_ALGORITHM)
                    file.inputStream().use { input ->
                        val buffer = ByteArray(IO_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            digest.update(buffer, 0, read)
                        }
                    }
                    ReceiptFileDigest(
                        fileName = fileName,
                        sizeBytes = size,
                        sha256 = toHex(digest.digest()),
                        status = ReceiptDigestStatus.HASHED,
                        detail = "整文件 SHA-256"
                    )
                }
            }
        } catch (e: Exception) {
            ReceiptFileDigest(
                fileName = fileName,
                sizeBytes = 0L,
                sha256 = null,
                status = ReceiptDigestStatus.UNREADABLE,
                detail = "读取失败（${e.javaClass.simpleName}）"
            )
        }
    }

    // ---------------------------------------------------------------------
    // 回执编号 / MP4 元数据 / 持久化编解码
    // ---------------------------------------------------------------------

    fun isValidReceiptNo(receiptNo: String?): Boolean = receiptNo != null && Regex(RECEIPT_NO_REGEX).matches(receiptNo)

    /** UTC `yyyyMMdd`（用于回执编号日期段）。 */
    fun formatUtcDateCompact(ms: Long): String =
        SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /** UTC ISO-8601 `yyyy-MM-dd'T'HH:mm:ss'Z'`。 */
    fun formatIsoUtc(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    /**
     * 生成回执编号：`CLR-<UTC yyyyMMdd>-<12 位大写十六进制>`。
     * 由项目、成片启用片段的时间线参数、颁发时刻与变体标签（画幅 / 导出批注）确定性推导；
     * 同一次导出的 MP4 metadata 与回执文件共享同一编号。
     */
    fun issueReceiptNo(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        issuedAtMs: Long,
        variantLabel: String = ""
    ): String {
        val included = clips.filter { it.includeInEdit }.sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val seed = buildString {
            append("cuelens.receipt.issue.v1\n")
            append(project.id).append('\n')
            append(project.title.trim()).append('\n')
            append(project.createdAt).append('\n')
            append(issuedAtMs).append('\n')
            append(variantLabel.trim()).append('\n')
            included.forEach { clip ->
                append(clip.id).append('|')
                    .append(clip.timelineOrder).append('|')
                    .append(clip.filePath).append('|')
                    .append(clip.trimStartMs).append('|')
                    .append(clip.trimEndMs).append('|')
                    .append(clip.speed).append('|')
                    .append(clip.transitionType).append('|')
                    .append(clip.volumeGain).append('|')
                    .append(clip.includeInEdit).append('\n')
            }
        }
        val hex = sha256Hex(seed)
        return "$RECEIPT_NO_PREFIX-${formatUtcDateCompact(issuedAtMs)}-${hex.take(12).uppercase(Locale.US)}"
    }

    /**
     * 生成写入导出 MP4 metadata 的键值：AI 辅助声明（沿用透明度面板真实引擎标签与云端数据流结论）+ 回执编号。
     * 内容摘要哈希 / 成片 SHA-256 在导出完成后才能计算，不写入 MP4；完整回执按编号与 MP4 对应。
     */
    fun buildMp4MetadataEntries(
        receiptNo: String,
        aiDisclosureEnabled: Boolean,
        report: AiTransparencyReport
    ): List<Mp4MetadataEntry> {
        val engines = report.engineSummary.joinToString(" / ").ifBlank { "无引擎记录" }
        val disclosure = buildString {
            append("AI 辅助声明：")
            append(
                if (aiDisclosureEnabled) {
                    "成片 AI 角标与 AI 辅助声明已开启"
                } else {
                    "成片 AI 角标未开启（仍如实记录本项目存在的 AI 参与）"
                }
            )
            append("；AI 参与引擎：").append(engines)
            append("；").append(report.cloudSummary.trimEnd())
            val cloudSummary = report.cloudSummary.trimEnd()
            val needsSeparator = cloudSummary.isNotEmpty() && cloudSummary.last() !in "。！？）)"
            if (needsSeparator) append("；")
            append("完整内容以同编号创作回执为准")
        }
        return listOf(
            Mp4MetadataEntry(MP4_KEY_RECEIPT_NO, receiptNo),
            Mp4MetadataEntry(MP4_KEY_RECEIPT_SCHEMA, RECEIPT_SCHEMA_ID),
            Mp4MetadataEntry(MP4_KEY_AI_DISCLOSURE, disclosure),
            Mp4MetadataEntry(MP4_KEY_AI_DISCLOSURE_ENABLED, aiDisclosureEnabled.toString()),
            Mp4MetadataEntry(MP4_KEY_AI_ENGINES, engines)
        )
    }

    fun encodeMp4MetadataEntries(entries: List<Mp4MetadataEntry>): String {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(JSONObject().put("key", entry.key).put("value", entry.value))
        }
        return arr.toString()
    }

    fun decodeMp4MetadataEntries(raw: String?): List<Mp4MetadataEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val key = obj.optString("key", "").trim()
                if (key.isEmpty()) return@mapNotNull null
                Mp4MetadataEntry(key, obj.optString("value", ""))
            }
        }.getOrDefault(emptyList())
    }

    /** 导出成功后按成片路径持久化到 SharedPreferences 的 JSON 编码。 */
    fun encodeLinkedExport(info: LinkedExportInfo): String = JSONObject()
        .put("receiptNo", info.receiptNo)
        .put("issuedAtMs", info.issuedAtMs)
        .put("entries", JSONArray().also { arr ->
            info.metadataEntries.forEach { entry ->
                arr.put(JSONObject().put("key", entry.key).put("value", entry.value))
            }
        })
        .toString()

    fun decodeLinkedExport(raw: String?): LinkedExportInfo? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val receiptNo = obj.optString("receiptNo", "").trim()
            if (!isValidReceiptNo(receiptNo)) return null
            val issuedAtMs = obj.optLong("issuedAtMs", 0L)
            val entries = decodeMp4MetadataEntries(obj.optJSONArray("entries")?.toString())
            if (entries.isEmpty()) return null
            LinkedExportInfo(receiptNo = receiptNo, issuedAtMs = issuedAtMs, metadataEntries = entries)
        }.getOrNull()
    }

    // ---------------------------------------------------------------------
    // 回执构建
    // ---------------------------------------------------------------------

    /**
     * 构建完整创作回执（含内容摘要哈希）。所有字段来自真实输入，不编造。
     *
     * [signer] 为可选数字签名执行器：提供时在内容哈希确定后对「回执编号 + contentHash」签名
     * （Android 层为 Keystore 实现，JVM 单测可用标准 KeyPair）；为 null 或签名失败时如实标注未签名及原因。
     */
    fun assemble(request: CreationReceiptRequest, signer: ReceiptPayloadSigner? = null): CreationReceipt {
        val project = request.project
        val included = request.clips
            .filter { it.includeInEdit }
            .sortedWith(compareBy({ it.timelineOrder }, { it.id }))
        val excludedCount = request.clips.count { !it.includeInEdit }
        val includedIds = included.map { it.id }.toSet()
        val activeCues = request.cues.filter { it.clipId in includedIds }
        val activeMotions = request.motions.filter { it.clipId in includedIds }
        val activeSfx = request.sfx.filter { it.clipId in includedIds }

        // 沿用透明度面板与权益回执的真实口径与引擎标签
        val report = AiTransparencyBuilder.build(
            project = project,
            clips = request.clips,
            facts = request.facts,
            motions = request.motions,
            sfx = request.sfx,
            cues = request.cues,
            telemetry = request.telemetry,
            hasValidKey = request.hasValidKey,
            cloudModel = request.cloudModel,
            aiDisclosureEnabled = request.aiDisclosureEnabled
        )
        val rights = RightsReceiptBuilder.buildReceipt(
            project = project,
            clips = request.clips,
            facts = request.facts,
            motions = request.motions,
            sfx = request.sfx,
            cues = request.cues,
            aiDisclosureEnabled = request.aiDisclosureEnabled
        )

        val generatedAtMs = request.generatedAtMs
        val aspect = ExportAspectRatio.fromNameSafe(project.aspectRatio)
        val lut = ColorLutPreset.fromNameSafe(project.colorLut)
        val subtitleStyle = SubtitleStylePreset.fromNameSafe(project.subtitleStyle)
        val scope = SharingScope.fromNameSafe(project.sharingScope)
        val narrative = NarrativeStyle.fromNameSafe(project.narrativeStyle)
        val templateLabel = SceneTemplate.entries.firstOrNull { it.name == project.templateName }?.displayName
            ?: project.templateName.ifBlank { "自定义" }

        // 源素材清单：成片实际使用的片段，按时间线顺序；同一路径只计算一次 SHA-256
        val digestCache = HashMap<String, ReceiptFileDigest>()
        val sources = included.mapIndexed { index, clip ->
            val digest = if (clip.filePath.isBlank()) {
                ReceiptFileDigest(
                    fileName = "（未记录源文件）",
                    sizeBytes = 0L,
                    sha256 = null,
                    status = ReceiptDigestStatus.MISSING,
                    detail = "片段未记录本机文件路径"
                )
            } else {
                digestCache.getOrPut(clip.filePath) {
                    digestFile(clip.filePath, fallbackName = fileNameOfPath(clip.filePath))
                }
            }
            val (trimStart, trimEnd) = safeTrimWindow(clip)
            ReceiptSourceItem(
                index = index + 1,
                clipId = clip.id,
                timelineOrder = clip.timelineOrder,
                shotTypeLabel = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType).label,
                fileName = digest.fileName,
                durationMs = clip.durationMs.coerceAtLeast(0L),
                trimStartMs = trimStart,
                trimEndMs = trimEnd,
                timelineDurationMs = playDurationMs(clip),
                speedLabel = formatSpeedLabel(clip.speed),
                sizeBytes = digest.sizeBytes,
                sha256 = digest.sha256,
                hashStatus = digest.status,
                hashDetail = digest.detail,
                materialSource = AiTransparencyBuilder.materialSource(clip),
                contributor = clip.contributorTag.trim().ifBlank { "主机位" },
                demoSource = clip.engineTag == DemoProjectFactory.DEMO_ENGINE_TAG
            )
        }
        val totalDurationMs = sources.sumOf { it.timelineDurationMs }

        // 成片文件摘要与 MP4 元数据记录
        val exportedPath = request.exportedVideoPath?.trim()?.takeIf { it.isNotEmpty() }
        val exportedDigest = if (exportedPath == null) {
            ReceiptFileDigest(
                fileName = "（尚未导出成片）",
                sizeBytes = 0L,
                sha256 = null,
                status = ReceiptDigestStatus.NOT_EXPORTED,
                detail = "本回执基于当前时间线快照生成"
            )
        } else {
            digestFile(exportedPath)
        }
        val exportedModifiedAtMs: Long? = exportedPath?.let { path ->
            runCatching {
                val f = File(path)
                if (f.isFile) f.lastModified().takeIf { it > 0L } else null
            }.getOrNull()
        }
        val linked = request.linkedExport?.takeIf { info ->
            isValidReceiptNo(info.receiptNo) &&
                info.metadataEntries.any { it.key == MP4_KEY_RECEIPT_NO && it.value == info.receiptNo }
        }
        val receiptNo = linked?.receiptNo ?: issueReceiptNo(
            project = project,
            clips = included,
            issuedAtMs = generatedAtMs,
            variantLabel = if (exportedDigest.isExported) "EXPORTED_VIDEO" else "TIMELINE"
        )
        val mp4Note = when {
            linked != null ->
                "已写入：本次成片导出通过 Media3 InAppMuxer 在 MP4 的 moov/udta/meta（mdta）中写入 AI 辅助声明与回执编号等键值；" +
                    "可用支持 mdta 的 MP4 解析工具核验 $MP4_KEY_RECEIPT_NO 是否等于本回执编号。" +
                    "内容摘要哈希与成片 SHA-256 在导出完成后生成，不写入 MP4。"
            exportedDigest.isExported ->
                "未写入：目标成片没有可核验的 MP4 回执元数据记录（可能由早期版本导出、由其他应用生成或本机写入记录已清除）；本回执编号未写入该 MP4。"
            else ->
                "未写入：尚未导出成片，本回执基于当前时间线即时生成，回执编号未写入任何 MP4。"
        }

        val activeSubtitleClipCount = included.count { clip ->
            activeCues.any { it.clipId == clip.id } || clip.subtitleEn.isNotBlank()
        }
        val manualRedactionClipCount = included.count { clip ->
            runCatching { ManualRedactionCodec.decode(clip.manualRedactRegionsJson).isNotEmpty() }.getOrDefault(false)
        }
        val bgmTrack = BgmTrack.fromNameSafe(project.bgmTrack)
        val customBgm = project.customBgmPath.isNotBlank()
        val customBgmName = project.customBgmName.trim()
        val bgmDisplayName = if (customBgm) {
            customBgmName.ifBlank { "外部导入配乐" }
        } else {
            bgmTrack.displayName
        }
        val bgm = ReceiptBgmInfo(
            trackCode = project.bgmTrack,
            displayName = bgmDisplayName,
            bpm = if (customBgm) project.customBgmBpm else bgmTrack.bpm,
            customImported = customBgm,
            customName = if (customBgm) customBgmName else "",
            sourceLabel = report.bgmSourceLabel,
            licenseNote = rights.bgmLicenseNote
        )

        val projectSummary = ReceiptProjectSummary(
            title = project.title.trim().ifBlank { "未命名作品" },
            templateCode = project.templateName,
            templateLabel = templateLabel,
            intent = project.userIntent.trim(),
            narrativeStyleCode = narrative.name,
            narrativeStyleLabel = narrative.displayName,
            isDemoData = project.isDemoData,
            createdAtMs = project.createdAt,
            updatedAtMs = project.updatedAt
        )
        val finalCut = ReceiptFinalCutSummary(
            durationMs = totalDurationMs,
            includedClipCount = included.size,
            excludedClipCount = excludedCount,
            aspectRatioCode = aspect.name,
            aspectRatioLabel = aspect.displayName,
            resolutionLabel = if (aspect.width > 0 && aspect.height > 0) {
                "${aspect.width}×${aspect.height}"
            } else {
                "按源素材比例"
            },
            colorLutCode = lut.name,
            colorLutLabel = lut.displayName,
            subtitleStyleCode = subtitleStyle.name,
            subtitleStyleLabel = subtitleStyle.displayName,
            subtitleCueCount = activeCues.size,
            subtitleClipCount = activeSubtitleClipCount,
            motionCount = activeMotions.size,
            sfxCount = activeSfx.size,
            bgmTrackCode = project.bgmTrack,
            bgmDisplayName = bgmDisplayName,
            sharingScopeCode = scope.name,
            sharingScopeLabel = scope.displayName,
            passerbyBlurEnabled = project.blurPasserbyFaces,
            manualRedactionClipCount = manualRedactionClipCount,
            voiceEnhanceDspEnabled = request.voiceEnhanceDspEnabled,
            aiBadgeBurned = request.aiDisclosureEnabled,
            exportedVideo = ReceiptExportedVideo(
                digest = exportedDigest,
                modifiedAtMs = exportedModifiedAtMs,
                linkedReceiptNo = linked?.receiptNo
            )
        )

        val engineLabels = report.engineSummary
        val aiProcesses = report.clipItems.filter { it.included }.map { item ->
            ReceiptAiProcessItem(
                orderIndex = item.orderIndex,
                title = item.title,
                engines = item.engines,
                adaptations = item.adaptations,
                reasonSource = item.reasonSource,
                touchedCloud = item.touchedCloud
            )
        }
        val ai = ReceiptAiParticipation(
            declaration = ReceiptAiDeclaration(
                enabled = request.aiDisclosureEnabled,
                label = report.aiDisclosureLabel,
                mp4Embedded = linked != null
            ),
            lastPlanEngine = report.lastPlanEngine,
            engineLabels = engineLabels,
            adaptationSummary = report.aiAdaptationSummary,
            cloud = ReceiptAiCloud(
                hasCloudKey = report.hasCloudKey,
                cloudModelLabel = report.cloudModelLabel,
                anyCloudUpload = report.anyCloudUpload,
                summary = report.cloudSummary,
                dataFlows = report.dataFlowItems.map { flow ->
                    ReceiptDataFlowItem(
                        kind = flow.kind,
                        statusLabel = flow.status.displayName,
                        leavesDevice = flow.status.leavesDevice,
                        evidence = flow.evidence
                    )
                }
            ),
            processes = aiProcesses,
            notes = report.notes
        )

        // 事实：使用 FactConflictEngine 的统一“有效已核对”口径（待裁决 / 无法判断不计为已核对）
        val factItems = request.facts.map { fact ->
            val state = FactConflictState.fromNameSafe(fact.conflictState)
            val effectivelyVerified = FactConflictEngine.isEffectivelyVerified(fact.verified, state)
            val categoryLabel = FactCategory.fromNameSafe(fact.category).label
            val statusLabel = when {
                effectivelyVerified -> "已核对"
                state == FactConflictState.PENDING -> "待裁决（不计为已核对）"
                state == FactConflictState.UNDETERMINED -> "无法判断（不计为已核对）"
                else -> "待核对"
            }
            val sourceType = fact.sourceType.trim().ifBlank { FactSourceTypes.VOICE }
            val sourceTypeLabel = when (sourceType) {
                FactSourceTypes.VOICE -> "口述场记/字幕"
                FactSourceTypes.VISUAL_OCR -> "画面识别（OCR）"
                else -> sourceType
            }
            val note = fact.conflictReason.trim().ifBlank {
                when (state) {
                    FactConflictState.NONE -> ""
                    else -> state.label
                }
            }
            ReceiptFactItem(
                id = fact.id,
                category = categoryLabel,
                label = fact.label.trim().ifBlank { categoryLabel },
                value = fact.valueText.trim(),
                sourceType = sourceType,
                sourceTypeLabel = sourceTypeLabel,
                conflictState = state.name,
                conflictStateLabel = state.label,
                statusLabel = statusLabel,
                note = note
            )
        }
        val verifiedFacts = factItems.filter { it.statusLabel == "已核对" }
        val unverifiedFacts = factItems.filter { it.statusLabel != "已核对" }
        val factsSummary = if (factItems.isEmpty()) {
            "事实核对：共 0 条（本项目暂无事实项）"
        } else {
            "事实核对：已核对 ${verifiedFacts.size} / 共 ${factItems.size} 条（未核对 ${unverifiedFacts.size} 条）"
        }
        val factsSection = ReceiptFactsSection(
            totalCount = factItems.size,
            verifiedCount = verifiedFacts.size,
            unverifiedCount = unverifiedFacts.size,
            summary = factsSummary,
            verified = verifiedFacts,
            unverified = unverifiedFacts
        )

        // 章节：优先采用调用方传入的当前规范化章节；否则从 project.chaptersJson 解码
        val decodedChapters = if (request.chapters.isEmpty()) ChapterCodec.decode(project.chaptersJson) else null
        val resolvedChapters = (if (request.chapters.isNotEmpty()) request.chapters else decodedChapters?.chapters.orEmpty())
            .sortedBy { it.startMs }
        val chapterEngineLabel = when {
            request.chapterEngineLabel.isNotBlank() -> request.chapterEngineLabel
            request.chapters.isNotEmpty() -> ""
            else -> decodedChapters?.engineLabel.orEmpty()
        }
        val chapterSourceLabel = if (resolvedChapters.isEmpty()) {
            "尚未生成章节"
        } else {
            ChapterCodec.sourceSummary(resolvedChapters, chapterEngineLabel)
        }
        val chaptersSection = ReceiptChaptersSection(
            sourceLabel = chapterSourceLabel,
            items = resolvedChapters.mapIndexed { index, chapter ->
                ReceiptChapterItem(
                    index = index + 1,
                    title = chapter.title.trim().ifBlank { "未命名章节" },
                    startMs = chapter.startMs,
                    endMs = chapter.endMs,
                    durationMs = chapter.durationMs,
                    rangeLabel = "${ChapterCodec.formatTimestamp(chapter.startMs)}–${ChapterCodec.formatTimestamp(chapter.endMs)}",
                    sourceLabel = chapter.source.label,
                    clipCount = chapter.clipIds.size,
                    reason = chapter.reason.trim()
                )
            }
        )

        val mp4Metadata = ReceiptMp4Metadata(
            embedded = linked != null,
            receiptNo = receiptNo,
            entries = linked?.metadataEntries.orEmpty(),
            issuedAtMs = linked?.issuedAtMs,
            keys = MP4_METADATA_KEYS,
            note = mp4Note
        )

        val limitations = buildList {
            if (project.isDemoData) {
                add("本项目为演示数据（程序生成素材），回执不代表真实拍摄成片。")
            }
            when {
                linked != null -> add(
                    "MP4 元数据：导出时通过 Media3 InAppMuxer 写入 moov/udta/meta（mdta）键值（回执编号 $receiptNo 与 AI 辅助声明）；" +
                        "内容摘要哈希与成片 SHA-256 在导出完成后生成，不写入 MP4，MP4 内声明冻结于导出时刻。"
                )
                exportedDigest.isExported -> add(
                    "目标成片没有可核验的 MP4 回执元数据记录，本回执编号未写入该 MP4；如需编号与 MP4 绑定，请从导出页重新导出后再生成回执。"
                )
                else -> add("尚未导出成片：本回执基于当前时间线快照生成，回执编号未写入任何 MP4。")
            }
            if (signer != null) {
                add(
                    "数字签名：本次生成启用本机密钥签名（ECDSA P-256 / SHA256withECDSA；Android 上密钥由 Android Keystore 生成与管理，硬件支持时优先 StrongBox/TEE 硬件密钥），" +
                        "签名对象为「回执编号 + contentHash」；实际是否签名以 JSON signature.signed 为准，密钥不可用时如实标注未签名及原因。" +
                        "签名不含可信时间戳，公钥为本机自签（无第三方 CA 背书），仅证明持有该本机密钥者认可此内容摘要；如需第三方存证，请自行保存 JSON / 可打印 HTML 与对应成片。"
                )
            } else {
                add(
                    "本回执未附加数字签名（本次生成未提供签名密钥）：contentHash 可校验回执内容完整性，但不能证明生成者身份或生成时间；不含可信时间戳。" +
                        "如需第三方存证，请自行保存 JSON / 可打印 HTML 与对应成片。"
                )
            }
            add("源素材 SHA-256 针对本机源文件整文件计算（非裁剪子段）；文件缺失或不可读时如实标注，不填充哈希。回执仅保留文件名，不含本机目录。")
            add("成片 SHA-256 针对目标成片文件整文件计算；尚未导出、文件缺失或不可读时如实标注。")
            add("PDF 未直接生成：本回执提供可打印 HTML（浏览器打开后「打印 → 另存为 PDF」）与 TXT / Markdown，不新增 PDF 依赖。")
            add("AI 参与环节、引擎标签与数据流沿用「AI 决策说明」透明度面板的真实字段，未记录的操作不补写；回执不包含 API Key、账号或设备标识。")
        }

        val base = CreationReceipt(
            receiptNo = receiptNo,
            contentHash = "",
            generatedAtMs = generatedAtMs,
            generatedAtIso = formatIsoUtc(generatedAtMs),
            tool = request.tool,
            project = projectSummary,
            finalCut = finalCut,
            sources = sources,
            materialSourceLabel = materialSourceSummary(sources),
            bgm = bgm,
            aiParticipation = ai,
            facts = factsSection,
            chapters = chaptersSection,
            mp4Metadata = mp4Metadata,
            limitations = limitations
        )
        val contentHash = CreationReceiptJson.computeContentHash(CreationReceiptJson.contentJsonOf(base))
        val hashed = base.copy(contentHash = contentHash)
        // 签名在内容哈希确定后执行：签名原文覆盖「回执编号 + contentHash」，传递性覆盖全部被哈希内容；
        // 签名块位于信封（不参与 contentHash），失败 / 未提供签名器时如实标注未签名及原因。
        val signature = if (signer == null) {
            ReceiptSignature.unsigned("本次生成未提供签名密钥，未执行数字签名")
        } else {
            runCatching { signer.sign(ReceiptSignatureCodec.payloadText(receiptNo, contentHash)) }
                .getOrElse { e -> ReceiptSignature.unsigned("签名失败（${e.javaClass.simpleName}），本回执未签名") }
        }
        return hashed.copy(signature = signature)
    }

    // ---------------------------------------------------------------------
    // 时间线口径（与导出器 / 时间线窗口保持一致）
    // ---------------------------------------------------------------------

    /** 与 `buildTimelineSegmentWindows` 相同口径的安全裁剪窗口。 */
    fun safeTrimWindow(clip: ClipEntity): Pair<Long, Long> {
        val safeDur = clip.durationMs.coerceAtLeast(500L)
        val endMs = if (clip.trimEndMs > 0L) clip.trimEndMs else safeDur
        val safeStart = clip.trimStartMs.coerceIn(0L, (safeDur - 500L).coerceAtLeast(0L))
        val safeEnd = endMs.coerceIn((safeStart + 500L).coerceAtMost(safeDur), safeDur)
        return safeStart to safeEnd
    }

    /** 单段在成片时间线上的播放时长（毫秒）。 */
    fun playDurationMs(clip: ClipEntity): Long {
        val (start, end) = safeTrimWindow(clip)
        val srcDur = (end - start).coerceAtLeast(500L)
        val speed = clip.speed.coerceIn(0.5f, 2.0f)
        return (srcDur / speed).toLong().coerceAtLeast(300L)
    }

    fun formatSpeedLabel(speed: Float): String =
        String.format(Locale.US, "%.2fx", clampSpeed(speed))

    private fun clampSpeed(speed: Float): Float = max(0.5f, min(2.0f, speed))

    private fun materialSourceSummary(sources: List<ReceiptSourceItem>): String {
        if (sources.isEmpty()) return "本项目暂无启用素材"
        val groups = sources.groupBy { it.materialSource }
        val order = listOf("现场实拍", "相册导入", "照片运镜", "AI 风格化定格", "局域网接力", "演示素材")
        val parts = order.filter { groups.containsKey(it) }.map { "$it ${groups[it]!!.size} 段" } +
            groups.keys.filter { it !in order }.map { "$it ${groups[it]!!.size} 段" }
        return parts.joinToString(" · ") + "（成片使用 ${sources.size} 段）"
    }
}
