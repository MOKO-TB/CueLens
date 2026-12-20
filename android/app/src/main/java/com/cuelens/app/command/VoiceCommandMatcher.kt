package com.cuelens.app.command

import kotlin.math.ceil
import kotlin.math.min

/**
 * 纯 Kotlin 口令关键词匹配器（不依赖 Android / ASR 引擎，可直接 JVM 单测）。
 *
 * 规则（全部为可解释的启发式，置信度为规则分，不是模型概率）：
 * 1) 文本与关键词先归一化：仅保留汉字 / 字母 / 数字并转小写，去掉空格与标点，
 *    使“记住 这个！”与“记住这个”等价。
 * 2) 整句完全等于关键词 → [VoiceCommandMatchKind.EXACT]，置信度 0.97。
 * 3) 多字关键词（≥2 字）出现在短句中 → [VoiceCommandMatchKind.CONTAINS]：
 *    3 字及以上基础分 0.90，每多 2 个多余字 −0.08（最多 −0.30）；2 字关键词基础分 0.84，每多 1 个多余字 −0.10
 *    （如“高光点”0.74 可过阈值，“高光太强”0.64 被阈值 0.70 抑制）——用来压低日常语句误触发。
 * 4) 单字关键词（如“咔”）只接受“整句就是该字”或其近音写法（如“卡”“咔嚓”），
 *    绝不做句内包含匹配，避免“卡住了”误触发。
 * 5) 同时命中多类口令时取置信度最高者；并列时取更长关键词，再并列时锁定口令优先。
 */
object VoiceCommandMatcher {

    const val EXACT_SCORE = 0.97f
    const val CONTAINS_LONG_BASE = 0.90f
    const val CONTAINS_SHORT_BASE = 0.84f
    const val CONTAINS_LONG_PENALTY_STEP = 0.08f
    const val CONTAINS_SHORT_PENALTY_PER_CHAR = 0.10f
    const val CONTAINS_PENALTY_MAX = 0.30f
    const val HOMOPHONE_SCORE = 0.78f

    /** 动作并列时的优先顺序：锁定槽位优先于打高光。 */
    private val ACTION_PRIORITY = listOf(VoiceCommandAction.LOCK_SLOT, VoiceCommandAction.MARK_HIGHLIGHT)

    /**
     * 单字口令的整句近音写法：只对“整句就是这个词”的情况生效。
     * 例：口令“咔”可接受端侧 ASR 可能输出的“卡 / 咔嚓 / 咔擦 / 卡擦 / 咔咔 / 卡卡”。
     */
    private val SINGLE_CHAR_VARIANTS: Map<String, Set<String>> = mapOf(
        "咔" to setOf("卡", "咖", "喀", "咔", "咔嚓", "咔擦", "卡擦", "卡卡", "咔咔", "卡察", "咔察")
    )

    /** 仅保留汉字 / 字母 / 数字并转小写；全角字母数字由 [Char.isLetterOrDigit] 与 lowercaseChar 归一。 */
    fun normalize(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when {
                ch.isLetterOrDigit() -> sb.append(ch.lowercaseChar())
                ch == '〇' -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * 在 [config] 的关键词表里寻找最佳命中；未命中返回 null。
     * 不在此处应用阈值：[VoiceCommandRuntime] 会依据 [VoiceCommandMatch.confidence] 与阈值给出 BELOW_THRESHOLD 判定。
     */
    fun match(rawText: String, config: VoiceCommandConfig = VoiceCommandConfig()): VoiceCommandMatch? {
        val normText = normalize(rawText)
        if (normText.isEmpty()) return null
        var best: VoiceCommandMatch? = null
        for (action in ACTION_PRIORITY) {
            for (rawKeyword in config.keywordsFor(action)) {
                val kw = normalize(rawKeyword)
                if (kw.isEmpty()) continue
                val evaluated = evaluate(normText, kw) ?: continue
                val candidate = VoiceCommandMatch(
                    action = action,
                    keyword = rawKeyword.trim(),
                    normalizedKeyword = kw,
                    normalizedText = normText,
                    kind = evaluated.first,
                    confidence = evaluated.second,
                    threshold = config.confidenceThreshold
                )
                if (best == null || isBetter(candidate, best)) best = candidate
            }
        }
        return best
    }

    private fun evaluate(normText: String, normKeyword: String): Pair<VoiceCommandMatchKind, Float>? {
        if (normText == normKeyword) {
            return VoiceCommandMatchKind.EXACT to EXACT_SCORE
        }
        if (normKeyword.length <= 1) {
            val variants = SINGLE_CHAR_VARIANTS[normKeyword] ?: return null
            return if (normText in variants) {
                VoiceCommandMatchKind.HOMOPHONE to HOMOPHONE_SCORE
            } else {
                null
            }
        }
        if (!normText.contains(normKeyword)) return null
        val extra = normText.length - normKeyword.length
        val (base, penalty) = if (normKeyword.length >= 3) {
            val steps = ceil(extra / 2.0).toFloat()
            CONTAINS_LONG_BASE to min(CONTAINS_PENALTY_MAX, steps * CONTAINS_LONG_PENALTY_STEP)
        } else {
            CONTAINS_SHORT_BASE to min(CONTAINS_PENALTY_MAX, extra * CONTAINS_SHORT_PENALTY_PER_CHAR)
        }
        return VoiceCommandMatchKind.CONTAINS to (base - penalty)
    }

    private fun isBetter(candidate: VoiceCommandMatch, current: VoiceCommandMatch): Boolean {
        if (candidate.confidence != current.confidence) return candidate.confidence > current.confidence
        if (candidate.normalizedKeyword.length != current.normalizedKeyword.length) {
            return candidate.normalizedKeyword.length > current.normalizedKeyword.length
        }
        return ACTION_PRIORITY.indexOf(candidate.action) < ACTION_PRIORITY.indexOf(current.action)
    }
}
