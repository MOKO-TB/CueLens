package com.cuelens.app.releasepack

import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.PublishPlatform

/**
 * 「一句话发布物料包」自然语言发布需求解析（纯 Kotlin，无 Android / 网络依赖，JVM 可测）。
 *
 * 诚实口径：
 * - 只做确定性关键词 / 数字规则解析，不调用任何模型，也不联网；
 * - 每个字段都标注是否来自用户原话；未识别项给默认值并在 [ReleaseRequestSpec.defaultNotes] 中明示；
 * - 画幅未识别时按已识别平台给推荐画幅（仍标注为默认），平台未识别时默认「通用」。
 */

/** 发布目标平台（含「通用」；[copyPlatform] 为既有发布文案包平台映射，通用为 null）。 */
enum class ReleasePlatform(
    val displayName: String,
    val copyPlatform: PublishPlatform?,
    val recommendedAspect: ExportAspectRatio
) {
    GENERAL("通用", null, ExportAspectRatio.PORTRAIT_9_16),
    XIAOHONGSHU("小红书", PublishPlatform.XIAOHONGSHU, ExportAspectRatio.SOCIAL_3_4),
    BILIBILI("B站", PublishPlatform.BILIBILI, ExportAspectRatio.LANDSCAPE_16_9),
    DOUYIN("抖音", PublishPlatform.DOUYIN, ExportAspectRatio.PORTRAIT_9_16);

    companion object {
        fun fromNameSafe(raw: String?): ReleasePlatform =
            entries.firstOrNull { it.name == raw } ?: GENERAL
    }
}

/** 标题 / 文案语气（只影响措辞风格与封面副标题，绝不编造事实）。 */
enum class ReleaseTone(
    val displayName: String,
    val coverSubtitle: String,
    val openingLine: String
) {
    NATURAL("自然真实", "真实随拍 · 现场原声记录", ""),
    LIVELY("活泼轻快", "轻快随拍 · 现场高能瞬间", "节奏轻快的一支小片，带你看看现场的真实瞬间～"),
    CALM("舒缓治愈", "舒缓记录 · 慢慢看的生活片段", "慢慢拍、慢慢看，把这段安静的日常留给你。"),
    PRO("干货专业", "实测记录 · 关键信息一次看清", "实测记录，关键信息一次看清，细节均以现场实拍为准。");

    companion object {
        fun fromNameSafe(raw: String?): ReleaseTone =
            entries.firstOrNull { it.name == raw } ?: NATURAL
    }
}

/** 单个解析字段摘要（界面逐项展示，默认项明示）。 */
data class ReleaseFieldSummary(
    val label: String,
    val value: String,
    val defaulted: Boolean,
    val note: String = ""
)

/** 一句发布需求的解析结果。 */
data class ReleaseRequestSpec(
    val rawText: String,
    val targetDurationSec: Int,
    val durationDefaulted: Boolean,
    val style: NarrativeStyle,
    val styleDefaulted: Boolean,
    val aspect: ExportAspectRatio,
    val aspectDefaulted: Boolean,
    val platform: ReleasePlatform,
    val platformDefaulted: Boolean,
    val tone: ReleaseTone,
    val toneDefaulted: Boolean
) {
    /** 未识别项的默认值说明（逐条明示，供界面与清单引用）。 */
    val defaultNotes: List<String>
        get() = buildList {
            if (durationDefaulted) add("目标时长未识别，默认 ${targetDurationSec} 秒")
            if (styleDefaulted) add("节奏风格未识别，默认「${style.displayName}」")
            if (aspectDefaulted) {
                add(
                    if (platformDefaulted) "画幅未识别，默认「${aspect.displayName}」"
                    else "画幅未识别，按「${platform.displayName}」推荐默认「${aspect.displayName}」"
                )
            }
            if (platformDefaulted) add("发布平台未识别，默认「通用」（不会自动上传到任何平台）")
            if (toneDefaulted) add("标题 / 文案语气未识别，默认「${tone.displayName}」")
        }

    /** 逐项字段摘要（顺序即界面展示顺序）。 */
    val fields: List<ReleaseFieldSummary>
        get() = listOf(
            ReleaseFieldSummary("目标时长", "${targetDurationSec} 秒", durationDefaulted),
            ReleaseFieldSummary("节奏风格", style.displayName, styleDefaulted),
            ReleaseFieldSummary("画幅", aspect.displayName, aspectDefaulted),
            ReleaseFieldSummary("发布平台", platform.displayName, platformDefaulted),
            ReleaseFieldSummary("文案语气", tone.displayName, toneDefaulted)
        )

    val hasAnyDefault: Boolean
        get() = durationDefaulted || styleDefaulted || aspectDefaulted || platformDefaulted || toneDefaulted
}

object ReleaseRequestParser {

    const val DEFAULT_DURATION_SEC = 30
    const val MIN_DURATION_SEC = 5
    const val MAX_DURATION_SEC = 600

    private val DURATION_SEC_REGEX = Regex("(\\d{1,4})\\s*(?:秒|s(?![a-zA-Z])|S(?![a-zA-Z]))")
    private val DURATION_MIN_REGEX = Regex("(\\d{1,3})\\s*(?:分钟|分(?![钟数]))")
    private val ASPECT_9_16_REGEX = Regex("9\\s*[:：xX×]\\s*16")
    private val ASPECT_16_9_REGEX = Regex("16\\s*[:：xX×]\\s*9")
    private val ASPECT_1_1_REGEX = Regex("1\\s*[:：xX×]\\s*1")
    private val ASPECT_3_4_REGEX = Regex("3\\s*[:：xX×]\\s*4")

    private val HUMOR_WORDS = listOf("活泼", "轻快", "搞笑", "吐槽", "高能", "欢脱", "俏皮", "欢快")
    private val DIARY_WORDS = listOf("舒缓", "治愈", "温柔", "沉浸", "慢节奏", "文艺", "安静", "情绪")
    private val GUIDE_WORDS = listOf("攻略", "种草", "干货", "测评", "专业", "利落")

    private val LIVELY_WORDS = listOf("活泼", "轻快", "欢快", "俏皮", "高能", "搞笑")
    private val CALM_WORDS = listOf("舒缓", "治愈", "温柔", "安静", "慢节奏", "文艺")
    private val PRO_WORDS = listOf("专业", "干货", "严谨", "攻略")

    /** 解析一句发布需求；空白输入返回全默认结果（rawText 为空）。 */
    fun parse(raw: String): ReleaseRequestSpec {
        val text = raw.trim()
        val lower = text.lowercase()

        // 平台（先于画幅：画幅默认值依赖平台推荐）
        val platform = when {
            text.contains("小红书") || text.contains("红书") || lower.contains("xhs") -> ReleasePlatform.XIAOHONGSHU
            lower.contains("bilibili") || text.contains("B站") || text.contains("b站") || text.contains("哔哩") -> ReleasePlatform.BILIBILI
            text.contains("抖音") || lower.contains("douyin") -> ReleasePlatform.DOUYIN
            text.contains("通用") -> ReleasePlatform.GENERAL
            else -> ReleasePlatform.GENERAL
        }
        val platformDefaulted = !text.contains("小红书") && !text.contains("红书") && !lower.contains("xhs") &&
            !lower.contains("bilibili") && !text.contains("B站") && !text.contains("b站") && !text.contains("哔哩") &&
            !text.contains("抖音") && !lower.contains("douyin") && !text.contains("通用")

        // 画幅（显式比例 / 竖横方关键词优先；未识别按平台推荐）
        val aspect = when {
            ASPECT_3_4_REGEX.containsMatchIn(text) -> ExportAspectRatio.SOCIAL_3_4
            ASPECT_9_16_REGEX.containsMatchIn(text) || text.contains("竖屏") || text.contains("竖版") -> ExportAspectRatio.PORTRAIT_9_16
            ASPECT_16_9_REGEX.containsMatchIn(text) || text.contains("横屏") || text.contains("横版") -> ExportAspectRatio.LANDSCAPE_16_9
            ASPECT_1_1_REGEX.containsMatchIn(text) || text.contains("方形") || text.contains("方图") -> ExportAspectRatio.SQUARE_1_1
            else -> platform.recommendedAspect
        }
        val aspectDefaulted = !ASPECT_3_4_REGEX.containsMatchIn(text) && !ASPECT_9_16_REGEX.containsMatchIn(text) &&
            !ASPECT_16_9_REGEX.containsMatchIn(text) && !ASPECT_1_1_REGEX.containsMatchIn(text) &&
            !text.contains("竖屏") && !text.contains("竖版") && !text.contains("横屏") && !text.contains("横版") &&
            !text.contains("方形") && !text.contains("方图")

        // 目标时长（秒 / 分钟 / 半分钟；夹取到安全范围）
        val secMatch = DURATION_SEC_REGEX.find(text)
        val minMatch = DURATION_MIN_REGEX.find(text)
        val parsedSec = when {
            secMatch != null -> secMatch.groupValues[1].toIntOrNull() ?: DEFAULT_DURATION_SEC
            minMatch != null -> (minMatch.groupValues[1].toIntOrNull() ?: 1) * 60
            text.contains("半分钟") -> 30
            else -> DEFAULT_DURATION_SEC
        }
        val durationDefaulted = secMatch == null && minMatch == null && !text.contains("半分钟")
        val targetSec = parsedSec.coerceIn(MIN_DURATION_SEC, MAX_DURATION_SEC)

        // 语气
        val tone = when {
            LIVELY_WORDS.any { text.contains(it) } -> ReleaseTone.LIVELY
            CALM_WORDS.any { text.contains(it) } -> ReleaseTone.CALM
            PRO_WORDS.any { text.contains(it) } -> ReleaseTone.PRO
            else -> ReleaseTone.NATURAL
        }
        val toneDefaulted = tone == ReleaseTone.NATURAL &&
            !LIVELY_WORDS.any { text.contains(it) } && !CALM_WORDS.any { text.contains(it) } && !PRO_WORDS.any { text.contains(it) }

        // 节奏风格：显式风格关键词优先；其次由语气推导；最后默认 GUIDE
        val explicitStyle = when {
            HUMOR_WORDS.any { text.contains(it) } -> NarrativeStyle.HUMOR
            DIARY_WORDS.any { text.contains(it) } -> NarrativeStyle.DIARY
            GUIDE_WORDS.any { text.contains(it) } -> NarrativeStyle.GUIDE
            else -> null
        }
        val style = explicitStyle ?: when (tone) {
            ReleaseTone.LIVELY -> NarrativeStyle.HUMOR
            ReleaseTone.CALM -> NarrativeStyle.DIARY
            ReleaseTone.PRO -> NarrativeStyle.GUIDE
            ReleaseTone.NATURAL -> NarrativeStyle.GUIDE
        }
        val styleDefaulted = explicitStyle == null && tone == ReleaseTone.NATURAL

        return ReleaseRequestSpec(
            rawText = text,
            targetDurationSec = targetSec,
            durationDefaulted = durationDefaulted,
            style = style,
            styleDefaulted = styleDefaulted,
            aspect = aspect,
            aspectDefaulted = aspectDefaulted,
            platform = platform,
            platformDefaulted = platformDefaulted,
            tone = tone,
            toneDefaulted = toneDefaulted
        )
    }
}
