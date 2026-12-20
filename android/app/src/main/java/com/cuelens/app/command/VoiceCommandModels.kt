package com.cuelens.app.command

/**
 * 语音口令可执行的动作。
 *
 * - [MARK_HIGHLIGHT]：录像进行中在当前时间点打一个高光点（与手动点「标高光」写入同一份 bookmarks）。
 * - [LOCK_SLOT]：锁定当前槽位；若当前已锁定同一槽位，再说一次即解锁（与手动点槽位胶囊的开关语义一致）。
 */
enum class VoiceCommandAction(val displayName: String) {
    MARK_HIGHLIGHT("打高光点"),
    LOCK_SLOT("锁定/解锁当前槽位")
}

/** 关键词命中方式，仅用于解释规则置信度，不代表模型概率。 */
enum class VoiceCommandMatchKind(val displayName: String) {
    EXACT("整句完全匹配"),
    CONTAINS("短句包含关键词"),
    HOMOPHONE("单字近音写法")
}

/**
 * 口令识别来源：界面与说明必须如实标注，避免把端侧规则匹配误认为云端或大模型语义理解。
 */
enum class VoiceCommandSource(
    val shortLabel: String,
    val description: String
) {
    EDGE_ASR_SHORT_WINDOW(
        shortLabel = "端侧离线 ASR·短窗关键词",
        description = "内置端侧离线 ASR（Paraformer-zh-small INT8）+ 16kHz 短窗采样 + 能量门控切句 + 文本关键词匹配；" +
            "全程离线、不保存也不上传音频，置信度为规则分而非模型概率"
    )
}

/** 单条口令的规则匹配结果；[confidence] 为 0..1 的规则置信度，不是模型概率。 */
data class VoiceCommandMatch(
    val action: VoiceCommandAction,
    val keyword: String,
    val normalizedKeyword: String,
    val normalizedText: String,
    val kind: VoiceCommandMatchKind,
    val confidence: Float,
    val threshold: Float
) {
    val passedThreshold: Boolean get() = confidence >= threshold
}

/** 匹配 + 置信度阈值 + 防抖/冷却 + 场景校验后的判定结果。 */
enum class VoiceCommandOutcome {
    ACCEPTED,
    NO_MATCH,
    BELOW_THRESHOLD,
    SUPPRESSED_DEBOUNCE,
    SUPPRESSED_COOLDOWN,
    IGNORED_NOT_RECORDING;

    /** 是否属于“不应触发任何动作或反馈”的抑制结果（未录像提示除外）。 */
    val isSuppressed: Boolean
        get() = this == BELOW_THRESHOLD || this == SUPPRESSED_DEBOUNCE || this == SUPPRESSED_COOLDOWN
}

/** 一次口令识别的完整判定，UI 可直接展示 [reason] 解释为何执行 / 抑制。 */
data class VoiceCommandDecision(
    val rawText: String,
    val normalizedText: String,
    val match: VoiceCommandMatch?,
    val outcome: VoiceCommandOutcome,
    val reason: String,
    val source: VoiceCommandSource = VoiceCommandSource.EDGE_ASR_SHORT_WINDOW
) {
    val accepted: Boolean get() = outcome == VoiceCommandOutcome.ACCEPTED
    val action: VoiceCommandAction? get() = if (accepted) match?.action else null
}

/**
 * 语音口令配置（纯 Kotlin，可直接单测）：
 * 关键词可配置；阈值与防抖/冷却为固定默认常量，可随配置注入以便单测与后续调整。
 */
data class VoiceCommandConfig(
    val highlightKeywords: List<String> = DEFAULT_HIGHLIGHT_KEYWORDS,
    val lockSlotKeywords: List<String> = DEFAULT_LOCK_KEYWORDS,
    val confidenceThreshold: Float = DEFAULT_CONFIDENCE_THRESHOLD,
    val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    val globalCooldownMs: Long = DEFAULT_GLOBAL_COOLDOWN_MS
) {
    fun keywordsFor(action: VoiceCommandAction): List<String> = when (action) {
        VoiceCommandAction.MARK_HIGHLIGHT -> highlightKeywords
        VoiceCommandAction.LOCK_SLOT -> lockSlotKeywords
    }

    /** 统一清洗：去重、去标点空格、限制数量与长度，并夹取阈值/时间参数。 */
    fun sanitized(): VoiceCommandConfig = copy(
        highlightKeywords = VoiceCommandKeywords.sanitize(highlightKeywords),
        lockSlotKeywords = VoiceCommandKeywords.sanitize(lockSlotKeywords),
        confidenceThreshold = confidenceThreshold.coerceIn(0.30f, 0.99f),
        debounceMs = debounceMs.coerceIn(0L, 30_000L),
        globalCooldownMs = globalCooldownMs.coerceIn(0L, 30_000L)
    )

    companion object {
        /** 匹配置信度阈值：低于该值的命中视为误触发风险过高而抑制。 */
        const val DEFAULT_CONFIDENCE_THRESHOLD = 0.70f

        /** 同一口令的短时防抖窗口。 */
        const val DEFAULT_DEBOUNCE_MS = 2_500L

        /** 任意两条口令之间的全局冷却，避免一句话连续触发多个动作。 */
        const val DEFAULT_GLOBAL_COOLDOWN_MS = 700L

        const val MAX_KEYWORDS_PER_ACTION = 10
        const val MAX_KEYWORD_LENGTH = 16

        val DEFAULT_HIGHLIGHT_KEYWORDS = listOf("记住这个", "高光", "咔")
        val DEFAULT_LOCK_KEYWORDS = listOf("锁定槽位", "锁定当前槽位", "锁定这个槽位")

        const val DEFAULT_HIGHLIGHT_KEYWORDS_TEXT = "记住这个,高光,咔"
        const val DEFAULT_LOCK_KEYWORDS_TEXT = "锁定槽位,锁定当前槽位,锁定这个槽位"
    }
}

/** 关键词文本解析 / 清洗 / 展示（纯 Kotlin，供设置弹窗与持久化共用）。 */
object VoiceCommandKeywords {
    private val SPLIT_REGEX = Regex("""[,，、;；/|\\\s]+""")

    /** 用户输入（逗号 / 顿号 / 分号 / 空格等分隔）→ 规范关键词列表。 */
    fun parse(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split(SPLIT_REGEX)
            .map { normalizeOne(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(VoiceCommandConfig.MAX_KEYWORDS_PER_ACTION)
    }

    /** 列表清洗：与输入解析同口径，额外按长度截断。 */
    fun sanitize(keywords: List<String>): List<String> = keywords
        .map { normalizeOne(it) }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(VoiceCommandConfig.MAX_KEYWORDS_PER_ACTION)

    /** 规范化为可持久化 / 可展示的逗号分隔文本。 */
    fun format(keywords: List<String>): String = sanitize(keywords).joinToString(",")

    private fun normalizeOne(raw: String): String {
        val norm = VoiceCommandMatcher.normalize(raw)
        return if (norm.length > VoiceCommandConfig.MAX_KEYWORD_LENGTH) {
            norm.substring(0, VoiceCommandConfig.MAX_KEYWORD_LENGTH)
        } else {
            norm
        }
    }
}
