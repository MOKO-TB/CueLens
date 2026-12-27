package com.cuelens.app.meaning

import org.json.JSONArray
import org.json.JSONObject

/**
 * 任务卡 08 · 「剪完后检查是否改变了本意」纯 Kotlin 数据模型（无 Android 依赖，可 JVM 单测）。
 *
 * 定位与边界：
 * - 只做可解释的规则提示：比较「可追溯的原句」与「当前剪辑文本 / 当前时间线」，命中的是
 *   否定词、转折、范围限定、数值与单位、原声是否被剪掉、字幕是否被改写、画面是否被换成补充素材；
 * - **不宣称识别客观真伪**，复杂反讽、方言、词表外改写可能漏报，界面与报告必须如实说明；
 * - **提示绝不自动改写成片**：引擎是纯只读计算；只有用户在弹窗里明确点击「确认恢复」才会由 ViewModel 改动时间线，
 *   且恢复前先展示预览、恢复后可撤销一次；
 * - 所有提示都可以「保留当前剪法 / 这是授权改写」跳过；人工确认绑定本次原句与剪辑版本指纹，相关内容改动后自动重算；
 * - 价格数值变化交给既有「事实核对」，本检查不重复弹窗（只在报告里计数说明）。
 *
 * 持久化沿用既有 `cuelens_settings` SharedPreferences（键 [MeaningSemantics.KEY]），不改 Room schema、零迁移。
 */
object MeaningSemantics {
    const val VERSION: Int = 1
    const val KEY: String = "meaning_check_v1"
    const val BUNDLE_STATE_KEY: String = "meaningState"
    const val LABEL: String = "剪完后检查是否改变了本意"
    const val SHORT_LABEL: String = "原意检查"
    const val DISPLAY_LIMIT: Int = 3
    const val AUDIO_CONTEXT_BEFORE_MS: Long = 1_500L
    const val AUDIO_CONTEXT_AFTER_MS: Long = 1_000L
    const val TRIM_RESTORE_PADDING_MS: Long = 300L
    const val DISCLAIMER: String =
        "原意检查只做规则提示，不判断客观真伪，也不会自动改写成片；恢复原片段前会先预览，确认后仍可撤销一次；所有提示都可以跳过并保留你的个人表达。"
}

/** 原句记录来源（可追溯）。 */
enum class MeaningOrigin(val label: String) {
    AUTO_ASR("自动听写"),
    USER_DICTATION("口述场记"),
    SUBTITLE_CUE("逐句字幕"),
    FIRST_SEEN_AT_CHECK("首次检查时记录");

    companion object {
        fun fromNameSafe(raw: String?): MeaningOrigin = entries.firstOrNull { it.name == raw } ?: FIRST_SEEN_AT_CHECK
    }
}

/** 转写可信度（非模型概率，仅用于决定是否先建议听原声与是否允许自动恢复）。 */
enum class TranscriptionConfidence(val label: String, val score: Int) {
    HIGH("可信度高", 3),
    MEDIUM("可信度中", 2),
    LOW("可信度低", 1);

    val needsListenFirst: Boolean get() = this == LOW

    companion object {
        fun fromNameSafe(raw: String?): TranscriptionConfidence =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

/** 原句记录类型。 */
enum class MeaningSourceKind(val label: String) {
    TIMED_CUE("逐句字幕"),
    CLIP_LEVEL("片段级口述 / 字幕稿"),
    GROUP("跨句 / 合并句");

    companion object {
        fun fromNameSafe(raw: String?): MeaningSourceKind = entries.firstOrNull { it.name == raw } ?: CLIP_LEVEL
    }
}

/**
 * 可追溯的原句记录（按项目 + 句子键持久化）。
 *
 * 三类文本分开保存：
 * - [rawText]：首次记录到的转写原文（ASR / 字幕后首次检查快照 / 口述场记），用于追溯；
 * - [correctedText]：用户听原声后修正过的转写（改错别字、听写纠错，不算改意）；
 * - [confirmedText]：用户确认的原句，优先级最高；
 * 当前剪辑文本（成片句）不写进本记录，每次检查时从当前时间线与字幕实时读取，避免陈旧拷贝。
 */
data class MeaningSourceRecord(
    val projectId: Long,
    val utteranceKey: String,
    val clipId: Long,
    val kind: MeaningSourceKind,
    val sourceStartMs: Long? = null,
    val sourceEndMs: Long? = null,
    val rawText: String = "",
    val correctedText: String = "",
    val confirmedText: String = "",
    val confirmedAtMs: Long = 0L,
    val origin: MeaningOrigin = MeaningOrigin.FIRST_SEEN_AT_CHECK,
    val confidence: TranscriptionConfidence = TranscriptionConfidence.MEDIUM,
    /** 是否存在逐字时间戳（离线默认只有句级 / 片段级，不依赖逐字时间戳才能工作）。 */
    val hasWordTimestamps: Boolean = false,
    val note: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    /** 比较用参考原句：用户确认原句 > 用户修正转写 > 原始转写。 */
    val referenceText: String get() = confirmedText.ifBlank { correctedText.ifBlank { rawText } }

    val referenceLabel: String
        get() = when {
            confirmedText.isNotBlank() -> "用户确认原句"
            correctedText.isNotBlank() -> "用户修正转写"
            else -> origin.label
        }

    val isUserConfirmed: Boolean get() = confirmedText.isNotBlank()

    /** 低可信转写：确认 / 修正后即视为已核对，可信度提升为高。 */
    val effectiveConfidence: TranscriptionConfidence
        get() = if (isUserConfirmed || correctedText.isNotBlank()) TranscriptionConfidence.HIGH else confidence

    fun withConfirmation(text: String, nowMs: Long): MeaningSourceRecord {
        val clean = text.trim()
        val rawClean = rawText.trim()
        return copy(
            correctedText = if (clean != rawClean) clean else "",
            confirmedText = clean,
            confirmedAtMs = nowMs,
            confidence = TranscriptionConfidence.HIGH,
            updatedAtMs = nowMs
        )
    }

    fun toJson(): JSONObject = JSONObject()
        .put("projectId", projectId)
        .put("utteranceKey", utteranceKey)
        .put("clipId", clipId)
        .put("kind", kind.name)
        .put("sourceStartMs", sourceStartMs ?: JSONObject.NULL)
        .put("sourceEndMs", sourceEndMs ?: JSONObject.NULL)
        .put("rawText", rawText)
        .put("correctedText", correctedText)
        .put("confirmedText", confirmedText)
        .put("confirmedAtMs", confirmedAtMs)
        .put("origin", origin.name)
        .put("confidence", confidence.name)
        .put("hasWordTimestamps", hasWordTimestamps)
        .put("note", note)
        .put("createdAtMs", createdAtMs)
        .put("updatedAtMs", updatedAtMs)
        .put("referenceLabel", referenceLabel)

    companion object {
        fun fromJson(o: JSONObject?): MeaningSourceRecord? {
            if (o == null) return null
            val key = o.optString("utteranceKey", "")
            val projectId = o.optLong("projectId", -1L)
            val clipId = o.optLong("clipId", -1L)
            if (key.isBlank() || projectId <= 0L || clipId <= 0L) return null
            return MeaningSourceRecord(
                projectId = projectId,
                utteranceKey = key,
                clipId = clipId,
                kind = MeaningSourceKind.fromNameSafe(o.optString("kind", null)),
                sourceStartMs = o.optNullableLong("sourceStartMs"),
                sourceEndMs = o.optNullableLong("sourceEndMs"),
                rawText = o.optString("rawText", ""),
                correctedText = o.optString("correctedText", ""),
                confirmedText = o.optString("confirmedText", ""),
                confirmedAtMs = o.optLong("confirmedAtMs", 0L),
                origin = MeaningOrigin.fromNameSafe(o.optString("origin", null)),
                confidence = TranscriptionConfidence.fromNameSafe(o.optString("confidence", null)),
                hasWordTimestamps = o.optBoolean("hasWordTimestamps", false),
                note = o.optString("note", ""),
                createdAtMs = o.optLong("createdAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L)
            )
        }
    }
}

/** 人工确认 / 跳过 / 授权改写的类型（绑定本次原句与剪辑版本指纹）。 */
enum class MeaningDecisionKind(val label: String) {
    KEEP_CURRENT("保留当前剪法"),
    AUTHORIZED_REWRITE("明确授权改写"),
    ACKNOWLEDGED_PICTURE("已核对新画面");

    companion object {
        fun fromNameSafe(raw: String?): MeaningDecisionKind? = entries.firstOrNull { it.name == raw }
    }
}

/**
 * 人工确认记录：只对「本次原句 + 本次剪辑版本指纹」生效。
 * 相关内容（原句、成片句、裁剪 / 入剪、换画面）变化后指纹不匹配，旧确认自动失效并重新计算提示。
 */
data class MeaningDecision(
    val decisionId: String,
    val projectId: Long,
    val utteranceKey: String,
    val kind: MeaningDecisionKind,
    val boundSourceText: String,
    val boundEditFingerprint: String,
    val createdAtMs: Long = 0L,
    val note: String = ""
) {
    fun toJson(): JSONObject = JSONObject()
        .put("decisionId", decisionId)
        .put("projectId", projectId)
        .put("utteranceKey", utteranceKey)
        .put("kind", kind.name)
        .put("boundSourceText", boundSourceText)
        .put("boundEditFingerprint", boundEditFingerprint)
        .put("createdAtMs", createdAtMs)
        .put("note", note)

    companion object {
        fun fromJson(o: JSONObject?): MeaningDecision? {
            if (o == null) return null
            val id = o.optString("decisionId", "")
            val projectId = o.optLong("projectId", -1L)
            val kind = MeaningDecisionKind.fromNameSafe(o.optString("kind", null)) ?: return null
            if (id.isBlank() || projectId <= 0L) return null
            return MeaningDecision(
                decisionId = id,
                projectId = projectId,
                utteranceKey = o.optString("utteranceKey", ""),
                kind = kind,
                boundSourceText = o.optString("boundSourceText", ""),
                boundEditFingerprint = o.optString("boundEditFingerprint", ""),
                createdAtMs = o.optLong("createdAtMs", 0L),
                note = o.optString("note", "")
            )
        }
    }
}

/** 工程包 / 任务 11 迁移用的整项目原意检查状态（纯 JSON，可随工程包往返）。 */
data class MeaningProjectState(
    val projectId: Long,
    val sources: List<MeaningSourceRecord> = emptyList(),
    val decisions: List<MeaningDecision> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject()
        .put("v", MeaningSemantics.VERSION)
        .put("projectId", projectId)
        .put("sources", JSONArray().also { arr -> sources.forEach { arr.put(it.toJson()) } })
        .put("decisions", JSONArray().also { arr -> decisions.forEach { arr.put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject?, fallbackProjectId: Long = 0L): MeaningProjectState? {
            if (o == null) return null
            val projectId = o.optLong("projectId", fallbackProjectId).takeIf { it > 0L } ?: fallbackProjectId
            if (projectId <= 0L) return null
            val sources = mutableListOf<MeaningSourceRecord>()
            o.optJSONArray("sources")?.let { arr ->
                for (i in 0 until arr.length()) {
                    MeaningSourceRecord.fromJson(arr.optJSONObject(i))?.let { sources += it.copy(projectId = projectId) }
                }
            }
            val decisions = mutableListOf<MeaningDecision>()
            o.optJSONArray("decisions")?.let { arr ->
                for (i in 0 until arr.length()) {
                    MeaningDecision.fromJson(arr.optJSONObject(i))?.let { decisions += it.copy(projectId = projectId) }
                }
            }
            return MeaningProjectState(projectId, sources, decisions)
        }
    }
}

// ---------------------------------------------------------------------
// 纯输入模型（与 Room 实体解耦，由 ViewModel 映射）
// ---------------------------------------------------------------------

data class MeaningClipInput(
    val clipId: Long,
    val timelineOrder: Int = 0,
    val filePath: String = "",
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    /** 0 表示到片段结尾（与 ClipEntity.trimEndMs 口径一致）。 */
    val trimEndMs: Long = 0L,
    val speed: Float = 1f,
    val includeInEdit: Boolean = true,
    val voiceNote: String = "",
    val subtitleDraft: String = "",
    /** 可选：自动听写引擎标签；用于推断转写可信度（离线 ASR 默认中，模型 / 引擎未标明时按默认口径）。 */
    val asrEngineLabel: String = ""
) {
    /** 片段在成片中的有效原片窗口 [effectiveStartMs, effectiveEndMs)。 */
    val effectiveStartMs: Long get() = trimStartMs.coerceIn(0L, durationMs.coerceAtLeast(0L))

    val effectiveEndMs: Long
        get() {
            val safeDur = durationMs.coerceAtLeast(0L)
            val rawEnd = if (trimEndMs > 0L) trimEndMs else safeDur
            return rawEnd.coerceIn(effectiveStartMs, safeDur)
        }
}

data class MeaningCueInput(
    val cueId: Long,
    val clipId: Long,
    val startMs: Long,
    val endMs: Long,
    val textZh: String
)

/** 来自任务卡 07 的换画面映射（主片源媒体目标区间 [targetStartMs, targetEndMs)）。 */
data class MeaningPictureInput(
    val associationId: String,
    val mainClipId: Long,
    val supplementClipId: Long,
    val targetStartMs: Long,
    val targetEndMs: Long,
    val valid: Boolean = true,
    val supplementLabel: String = ""
)

data class MeaningFactInput(
    val factId: Long = 0L,
    val clipId: Long? = null,
    val category: String = "",
    val label: String = "",
    val valueText: String = "",
    val verified: Boolean = false
)

data class MeaningInput(
    val projectId: Long,
    val projectTitle: String = "",
    val clips: List<MeaningClipInput> = emptyList(),
    val cues: List<MeaningCueInput> = emptyList(),
    val pictureChanges: List<MeaningPictureInput> = emptyList(),
    /** 已持久化的原句记录；缺失的句子会在结果 [MeaningCheckReport.newSourceRecords] 里给出基线快照。 */
    val storedSources: List<MeaningSourceRecord> = emptyList(),
    val decisions: List<MeaningDecision> = emptyList(),
    val facts: List<MeaningFactInput> = emptyList(),
    /** 外部显式提供的转写可信度（优先于默认推断）。 */
    val transcriptionConfidenceByClip: Map<Long, TranscriptionConfidence> = emptyMap(),
    val nowMs: Long = 0L
)

// ---------------------------------------------------------------------
// 输出模型
// ---------------------------------------------------------------------

enum class MeaningRisk(val label: String, val rank: Int) {
    HIGH("高风险", 0),
    MEDIUM("中风险", 1),
    LOW("低风险", 2),
    INFO("仅提示", 3);

    companion object {
        fun fromNameSafe(raw: String?): MeaningRisk = entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

/** 可解释规则类别（稳定枚举名，便于测试与 11 的材料统计）。 */
enum class MeaningIssueKind(val label: String) {
    NEGATION_DROPPED("否定词被去掉 / 可能说反"),
    NEGATION_ADDED("新增否定词 / 可能说反"),
    CONTRAST_CUT("转折后的内容被剪掉"),
    CONTRAST_DROPPED("转折词被去掉"),
    CONTRAST_ADDED("新增转折"),
    SCOPE_EXPANDED("范围被扩大"),
    SCOPE_NARROWED("范围被缩小"),
    SCOPE_RESTRICT_DROPPED("范围限定被去掉"),
    OBSERVATION_TO_EXISTENCE("从「没看到」变成「没有」"),
    NUMBER_CHANGED("数值变化"),
    UNIT_CHANGED("单位变化"),
    SPEECH_CUT("原声被剪掉"),
    SPEECH_PARTIALLY_CUT("原声被部分剪掉"),
    SUBTITLE_REMOVED("字幕与原句被改写 / 删除"),
    TEXT_CHANGED("字句有出入"),
    PICTURE_CHANGED("画面换成了补充素材（仅提示核对）"),
    LOW_CONFIDENCE_TRANSCRIPT("转写可信度低（先听原声）");

    companion object {
        fun fromNameSafe(raw: String?): MeaningIssueKind? = entries.firstOrNull { it.name == raw }
    }
}

enum class SpeechPresence(val label: String) {
    PRESENT("原声在成片中"),
    PARTIALLY_CUT("原声被部分剪掉"),
    CUT_AWAY("原声被剪掉"),
    CLIP_REMOVED("所在片段未入剪"),
    SOURCE_CLIP_MISSING("原片段已不存在"),
    UNKNOWN_NO_TIMESTAMP("无逐句时间戳，无法确认原声是否完整");

    val isCut: Boolean
        get() = this == CUT_AWAY || this == CLIP_REMOVED || this == SOURCE_CLIP_MISSING

    companion object {
        fun fromNameSafe(raw: String?): SpeechPresence = entries.firstOrNull { it.name == raw } ?: PRESENT
    }
}

enum class MeaningSide(val label: String) {
    ORIGINAL("原句"),
    EDITED("成片句")
}

/** 变化词高亮（字符下标基于清洗后的展示文本，左闭右开）。 */
data class MeaningHighlight(
    val side: MeaningSide,
    val start: Int,
    val end: Int,
    val label: String,
    /** 否定 / 转折 / 范围 / 数值 / 原声被剪等关键变化为 true；普通字句增删为 false。 */
    val critical: Boolean = true
)

/** 原声前后文：句子文本 + 可播放的原片音频区间（含前后文）。 */
data class MeaningAudioContext(
    val clipId: Long,
    val filePath: String,
    val audioStartMs: Long,
    val audioEndMs: Long,
    val beforeText: String,
    val currentText: String,
    val afterText: String,
    val hasTimestamps: Boolean,
    val note: String
) {
    val hasPlayableFile: Boolean get() = filePath.isNotBlank()
    val canPlayAudio: Boolean get() = hasPlayableFile && audioEndMs > audioStartMs
}

data class MeaningPictureHint(
    val associationId: String,
    val supplementClipId: Long,
    val targetStartMs: Long,
    val targetEndMs: Long,
    val label: String
)

enum class MeaningRestoreAction(val label: String) {
    RESTORE_TRIM("恢复原声覆盖范围"),
    REINCLUDE_CLIP("重新加入成片"),
    RESTORE_CUE_TEXT("恢复原句字幕"),
    RESTORE_CLIP_SUBTITLE("恢复原句字幕稿"),
    REINSERT_CUE("恢复被删除的原句字幕");

    companion object {
        fun fromNameSafe(raw: String?): MeaningRestoreAction? = entries.firstOrNull { it.name == raw }
    }
}

/**
 * 恢复计划：只有可靠定位（有有效句级时间码且映射唯一 / 片段级字幕稿可唯一定位）时才给出；
 * 界面必须先显示 [previewNote] 让用户预览，用户确认后 ViewModel 才改时间线，并记录一次可撤销步骤。
 */
data class MeaningRestoreSpec(
    val action: MeaningRestoreAction,
    val clipId: Long,
    val cueId: Long? = null,
    val cueStartMs: Long? = null,
    val cueEndMs: Long? = null,
    val newTrimStartMs: Long? = null,
    val newTrimEndMs: Long? = null,
    val restoreText: String = "",
    val previewNote: String = "",
    val reliable: Boolean = true,
    val reliabilityNote: String = ""
)

/** 一条原意提示（按风险排序展示；[editedText] 为空表示成片中没有对应字幕文本）。 */
data class MeaningFinding(
    val findingId: String,
    val projectId: Long,
    val utteranceKey: String,
    val clipId: Long?,
    val clipOrderIndex: Int,
    val sourceKind: MeaningSourceKind,
    val sourceStartMs: Long?,
    val sourceEndMs: Long?,
    val originalText: String,
    val originalLabel: String,
    val rawTranscript: String,
    val editedText: String,
    val risk: MeaningRisk,
    val kinds: List<MeaningIssueKind>,
    val headline: String,
    val explanation: String,
    val highlightsOriginal: List<MeaningHighlight> = emptyList(),
    val highlightsEdited: List<MeaningHighlight> = emptyList(),
    val speech: SpeechPresence = SpeechPresence.PRESENT,
    val speechNote: String = "",
    val lowConfidence: Boolean = false,
    val lowConfidenceNote: String = "",
    val reliableLocation: Boolean = false,
    val locationNote: String = "",
    val timelineGlobalStartMs: Long? = null,
    val timelineGlobalEndMs: Long? = null,
    val audioContext: MeaningAudioContext? = null,
    val pictureHint: MeaningPictureHint? = null,
    val restore: MeaningRestoreSpec? = null,
    /** 绑定「本次原句 + 本次剪辑版本」的指纹；人工确认 / 跳过只在指纹一致时生效。 */
    val editFingerprint: String = "",
    val skipped: Boolean = false,
    val decisionKind: MeaningDecisionKind? = null
) {
    val canJumpToFilm: Boolean get() = timelineGlobalStartMs != null && clipId != null
    val canAutoRestore: Boolean get() = restore?.reliable == true && !skipped
}

/** 一次「原意检查」的完整只读报告（由 [MeaningCheckEngine.evaluate] 生成）。 */
data class MeaningCheckReport(
    val projectId: Long,
    val projectTitle: String,
    val generatedAtMs: Long,
    val evaluatedUtteranceCount: Int,
    /** 当前仍需用户核对的提示（已「保留当前剪法 / 授权改写 / 已核对新画面」的不在此列）。 */
    val findings: List<MeaningFinding>,
    /** 已人工跳过 / 授权改写的条目（只在汇总中计数，避免重复打扰）。 */
    val skippedFindings: List<MeaningFinding>,
    /** 缺失基线的原句快照，调用方负责写回 [MeaningStore]；引擎本身不写任何存储。 */
    val newSourceRecords: List<MeaningSourceRecord>,
    val staleDecisionCount: Int,
    val delegatedPriceChanges: Int,
    val lowConfidenceSourceCount: Int,
    val caveats: List<String> = emptyList()
) {
    val highRiskCount: Int get() = findings.count { it.risk == MeaningRisk.HIGH }
    val mediumRiskCount: Int get() = findings.count { it.risk == MeaningRisk.MEDIUM }
    val lowRiskCount: Int get() = findings.count { it.risk == MeaningRisk.LOW }
    val infoCount: Int get() = findings.count { it.risk == MeaningRisk.INFO }
    val activeCount: Int get() = findings.size
    val skippedCount: Int get() = skippedFindings.size
    val hasRisk: Boolean get() = highRiskCount + mediumRiskCount > 0
    val hasAnyFinding: Boolean get() = findings.isNotEmpty()

    /** 按风险展示少量：高风险 → 中风险 → 低风险 → 仅提示，再按时间线顺序。 */
    fun topFindings(limit: Int = MeaningSemantics.DISPLAY_LIMIT): List<MeaningFinding> =
        findings.sortedWith(
            compareBy<MeaningFinding> { it.risk.rank }
                .thenBy { it.clipOrderIndex }
                .thenBy { it.sourceStartMs ?: Long.MAX_VALUE }
                .thenBy { it.findingId }
        ).take(limit.coerceAtLeast(0))

    fun sortedFindings(): List<MeaningFinding> = findings.sortedWith(
        compareBy<MeaningFinding> { it.risk.rank }
            .thenBy { it.clipOrderIndex }
            .thenBy { it.sourceStartMs ?: Long.MAX_VALUE }
            .thenBy { it.findingId }
    )

    val headline: String
        get() = when {
            evaluatedUtteranceCount == 0 -> "暂无可核对的口述 / 字幕文本"
            findings.isEmpty() && skippedCount > 0 -> "共核对 $evaluatedUtteranceCount 句：$skippedCount 条已由你跳过 / 授权改写，暂无新的疑似改意"
            findings.isEmpty() -> "共核对 $evaluatedUtteranceCount 句，未发现否定 / 转折 / 范围 / 数值单位方面的疑似改意"
            highRiskCount > 0 -> "共核对 $evaluatedUtteranceCount 句：$highRiskCount 条高风险、${mediumRiskCount} 条中风险疑似改变了本意，请先听原声核对"
            mediumRiskCount > 0 -> "共核对 $evaluatedUtteranceCount 句：${mediumRiskCount} 条中风险疑似改意，建议核对"
            else -> "共核对 $evaluatedUtteranceCount 句：${lowRiskCount + infoCount} 条仅作低风险 / 提示"
        }

    fun findingById(id: String): MeaningFinding? = findings.firstOrNull { it.findingId == id }

    companion object {
        val EMPTY: MeaningCheckReport = MeaningCheckReport(
            projectId = 0L,
            projectTitle = "",
            generatedAtMs = 0L,
            evaluatedUtteranceCount = 0,
            findings = emptyList(),
            skippedFindings = emptyList(),
            newSourceRecords = emptyList(),
            staleDecisionCount = 0,
            delegatedPriceChanges = 0,
            lowConfidenceSourceCount = 0,
            caveats = emptyList()
        )
    }
}

// ---------------------------------------------------------------------
// JSON 小工具
// ---------------------------------------------------------------------

internal fun JSONObject.optNullableLong(name: String): Long? =
    if (!has(name) || isNull(name)) null else optLong(name, 0L)

internal fun JSONObject.optNullableString(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name, "")

internal fun JSONObject.optNullableDouble(name: String): Double? =
    if (!has(name) || isNull(name)) null else optDouble(name, 0.0)

/** 确定性 64 位 FNV-1a 指纹（纯 Kotlin，不依赖平台哈希种子；用于绑定「本次原句 + 本次剪辑版本」）。 */
internal object MeaningFingerprint {
    fun of(vararg parts: String): String {
        var hash = -0x340d631b7bdddcdbL // 14695981039346656037
        for (part in parts) {
            for (ch in part) {
                hash = hash xor ch.code.toLong()
                hash *= 0x100000001b3L
            }
            hash = hash xor 0x1fL
            hash *= 0x100000001b3L
        }
        return java.lang.Long.toHexString(hash).padStart(16, '0')
    }
}
