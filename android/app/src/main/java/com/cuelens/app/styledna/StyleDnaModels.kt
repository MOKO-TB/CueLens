package com.cuelens.app.styledna

import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType

/**
 * 个人创作风格档案（Style DNA）引擎元信息与诚实口径常量。
 *
 * 边界说明：
 * - 纯 Kotlin 确定性统计（均值 / 众数 / 比例），非 AI / 神经网络模型；
 * - 全部记录与覆盖偏好仅保存于本机应用私有 SharedPreferences（`cuelens_style_dna`），绝不上传云端；
 * - 样本不足时如实提示「样本积累中」，不编造偏好画像、不擅自改动时间线。
 */
object StyleDnaEngineInfo {
    const val DISPLAY_NAME = "个人创作风格档案（Style DNA）"
    const val ENGINE_LABEL = "端侧创作偏好统计（确定性规则，非 AI 模型，仅存本机）"
    const val SHORT_NOTE = "纯本机统计 · 非 AI 模型 · 可随时覆盖或清空"
    const val PREF_NAME = "cuelens_style_dna"
    const val MIN_OBSERVATIONS_FOR_AUTO = 2
    const val MAX_OBSERVATIONS = 40
    const val REASON_PREFIX = "[风格DNA]"
}

/** 节奏偏好分档（按单镜平均时长确定性划分）。 */
enum class PacePreference(
    val displayName: String,
    val hint: String,
    val targetClipMs: Long
) {
    FAST("快节奏", "单镜约 2.2s · 利落卡点", 2_200L),
    BALANCED("均衡", "单镜约 3.4s · 节奏舒展", 3_400L),
    CINEMATIC("慢叙事", "单镜约 5.2s · 沉浸留白", 5_200L);

    companion object {
        fun fromAvgDurationSec(avgSec: Float): PacePreference = when {
            avgSec < 2.6f -> FAST
            avgSec <= 4.4f -> BALANCED
            else -> CINEMATIC
        }

        fun fromNameSafe(raw: String?): PacePreference? =
            entries.firstOrNull { it.name == raw }
    }
}

/** 单次真实创作行为观察（仅保存轻量数值与枚举名，不含画面、口述原文或路径）。 */
data class StyleDnaObservation(
    val projectId: Long,
    val timestampMs: Long,
    /** 来源：EXPORT / VERSION_SWITCH / STANCE_DERIVE / PERSPECTIVE_DERIVE / MANUAL_EDIT */
    val source: String,
    val avgClipDurationSec: Float,
    val dominantShotType: String,
    val lutName: String,
    val narrativeStyleName: String,
    val stanceRoleName: String = "",
    val voiceRetainRatio: Float,
    val isDemoData: Boolean = false
)

/** 用户对 Style DNA 的显式开关与手动覆盖（用户控制权优先于统计值）。 */
data class StyleDnaOverrides(
    val enabled: Boolean = true,
    val autoApplyEnabled: Boolean = true,
    val paceOverride: PacePreference? = null,
    val lutOverride: String? = null,
    val styleOverride: String? = null,
    val preferKeepVoice: Boolean? = null
) {
    fun hasAnyManualOverride(): Boolean =
        paceOverride != null || lutOverride != null || styleOverride != null || preferKeepVoice != null
}

/** Style DNA 持久化快照。 */
data class StyleDnaSnapshot(
    val observations: List<StyleDnaObservation> = emptyList(),
    val overrides: StyleDnaOverrides = StyleDnaOverrides()
)

/** 由本机历史观察 + 用户覆盖聚合出的 5 维创作风格画像。 */
data class StyleDnaProfile(
    val sampleCount: Int = 0,
    val distinctProjectCount: Int = 0,
    val demoSampleCount: Int = 0,
    val isMature: Boolean = false,
    val avgClipDurationSec: Float = 0f,
    val pace: PacePreference? = null,
    val preferredShotType: ShotType? = null,
    val preferredLut: ColorLutPreset? = null,
    val preferredNarrativeStyle: NarrativeStyle? = null,
    val preferredStanceRole: String = "",
    val voiceRetainPercent: Int = 0,
    val summaryLine: String = "样本积累中（0/2），暂不自动生效",
    val evidenceLines: List<String> = emptyList(),
    val overrides: StyleDnaOverrides = StyleDnaOverrides()
) {
    val engineLabel: String get() = StyleDnaEngineInfo.ENGINE_LABEL
    val canApplyToProject: Boolean
        get() = overrides.enabled && (isMature || overrides.hasAnyManualOverride())
}

/** 风格 DNA 对当前项目编排 / 一键应用的确定性调制参数。 */
data class StyleDnaModulation(
    val applied: Boolean = false,
    val targetClipMs: Long? = null,
    val recommendedLut: ColorLutPreset? = null,
    val recommendedStyle: NarrativeStyle? = null,
    val voiceWeightBonus: Float = 0f,
    val explanationBanner: String = ""
)
