package com.cuelens.app.command

import java.util.Locale

/**
 * 纯 Kotlin 语音口令状态机（不依赖 Android / 时钟，可直接 JVM 单测）。
 *
 * 一次识别文本进入后依次经过：
 * 1) 关键词匹配（[VoiceCommandMatcher]）；
 * 2) 置信度阈值：低于 [VoiceCommandConfig.confidenceThreshold] → BELOW_THRESHOLD（抑制误触发）；
 * 3) 同一口令短时防抖：[VoiceCommandConfig.debounceMs] 内重复出现 → SUPPRESSED_DEBOUNCE；
 * 4) 任意口令全局冷却：[VoiceCommandConfig.globalCooldownMs] 内连续出现 → SUPPRESSED_COOLDOWN；
 * 5) 场景校验：“打高光点”只在录像进行中生效，否则 IGNORED_NOT_RECORDING（仅提示，不消耗防抖/冷却）；
 * 6) 全部通过 → ACCEPTED，记录触发时刻与计数。
 *
 * 被抑制（阈值 / 防抖 / 冷却）时不产生任何打点或锁定副作用；未录像时的“高光”口令只提示不执行。
 * 时间由调用方传入（[onRecognized] 的 nowMs），便于单测覆盖边界；调用方应传入单调时钟（如 elapsedRealtime）。
 */
class VoiceCommandRuntime(initialConfig: VoiceCommandConfig = VoiceCommandConfig()) {

    private var config: VoiceCommandConfig = initialConfig.sanitized()
    private var lastAcceptedAtMs: Long = NEVER
    private val lastAcceptedByAction = mutableMapOf<VoiceCommandAction, Long>()

    var acceptedCount: Int = 0
        private set
    var rejectedCount: Int = 0
        private set

    fun updateConfig(newConfig: VoiceCommandConfig) {
        config = newConfig.sanitized()
    }

    fun currentConfig(): VoiceCommandConfig = config

    fun onRecognized(rawText: String, nowMs: Long, isRecording: Boolean): VoiceCommandDecision {
        val normText = VoiceCommandMatcher.normalize(rawText)
        if (normText.isEmpty()) {
            return reject(rawText, normText, null, VoiceCommandOutcome.NO_MATCH, "识别文本为空")
        }
        val match = VoiceCommandMatcher.match(rawText, config)
            ?: return reject(rawText, normText, null, VoiceCommandOutcome.NO_MATCH, "未命中已配置的口令关键词")

        if (match.confidence < config.confidenceThreshold) {
            return reject(
                rawText = rawText,
                normText = normText,
                match = match,
                outcome = VoiceCommandOutcome.BELOW_THRESHOLD,
                reason = "规则置信度 ${formatScore(match.confidence)} 低于阈值 ${formatScore(config.confidenceThreshold)}" +
                    "（${match.kind.displayName}，命中「${match.keyword}」）"
            )
        }

        val lastSame = lastAcceptedByAction[match.action]
        if (lastSame != null) {
            val sinceSame = nowMs - lastSame
            if (sinceSame in 0 until config.debounceMs) {
                return reject(
                    rawText = rawText,
                    normText = normText,
                    match = match,
                    outcome = VoiceCommandOutcome.SUPPRESSED_DEBOUNCE,
                    reason = "「${match.action.displayName}」${sinceSame}ms 内重复出现，短时防抖 ${config.debounceMs}ms 内忽略"
                )
            }
        }

        if (lastAcceptedAtMs != NEVER) {
            val sinceGlobal = nowMs - lastAcceptedAtMs
            if (sinceGlobal in 0 until config.globalCooldownMs) {
                return reject(
                    rawText = rawText,
                    normText = normText,
                    match = match,
                    outcome = VoiceCommandOutcome.SUPPRESSED_COOLDOWN,
                    reason = "距上一条口令仅 ${sinceGlobal}ms，全局冷却 ${config.globalCooldownMs}ms 内忽略"
                )
            }
        }

        if (match.action == VoiceCommandAction.MARK_HIGHLIGHT && !isRecording) {
            return reject(
                rawText = rawText,
                normText = normText,
                match = match,
                outcome = VoiceCommandOutcome.IGNORED_NOT_RECORDING,
                reason = "命中「${match.keyword}」，但当前未在录像：打高光口令仅在录像进行中生效"
            )
        }

        lastAcceptedAtMs = nowMs
        lastAcceptedByAction[match.action] = nowMs
        acceptedCount++
        return VoiceCommandDecision(
            rawText = rawText.trim(),
            normalizedText = normText,
            match = match,
            outcome = VoiceCommandOutcome.ACCEPTED,
            reason = "命中「${match.keyword}」· ${match.kind.displayName} · 规则置信度 ${formatScore(match.confidence)}"
        )
    }

    private fun reject(
        rawText: String,
        normText: String,
        match: VoiceCommandMatch?,
        outcome: VoiceCommandOutcome,
        reason: String
    ): VoiceCommandDecision {
        rejectedCount++
        return VoiceCommandDecision(
            rawText = rawText.trim(),
            normalizedText = normText,
            match = match,
            outcome = outcome,
            reason = reason
        )
    }

    companion object {
        private const val NEVER = Long.MIN_VALUE

        fun formatScore(value: Float): String = String.format(Locale.US, "%.2f", value)
    }
}
