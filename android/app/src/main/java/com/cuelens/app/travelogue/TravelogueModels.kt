package com.cuelens.app.travelogue

import com.cuelens.app.model.CreativeFrameStyle

/**
 * 实景 × 手账定格 / 动态路线过场 · 引擎常量与数据模型（纯 Kotlin，无 Android / Room / 网络依赖）。
 *
 * 诚实口径：
 * - 全部由端侧 Canvas + 既有像素风格化（`PhotoMotionClipRenderer`）+ Media3 `Transformer` 本地渲染；
 * - **非生成式 AI 模型、非扩散模型、不调用任何云端接口**；
 * - 站点标题仅取自章节 / 片段地点提示 / **有效已核对的地点事实**，口述金句仅取自真实 `voiceNote`，绝不编造。
 */
object TravelogueEngineInfo {
    const val DISPLAY_NAME = "手账路线过场"
    const val MEDIA_SOURCE_TYPE = "ROUTE_INTERSTITIAL"
    const val ENGINE_LABEL = "端侧手账路线过场（纯 Kotlin Canvas + Media3，非生成式模型）"
    const val SHORT_NOTE = "纯端侧 Canvas 动态渲染 · 非生成式模型 · 仅引用真实口述与已核对地点"
    const val REASON_PREFIX = "[手账过场]"
    const val CONTRIBUTOR_TAG = "手账过场"
    const val DEFAULT_DURATION_MS = 2_500L
    const val MIN_DURATION_MS = 1_800L
    const val MAX_DURATION_MS = 4_500L
    const val MAX_STOPS = 4
    const val MAX_QUOTE_CHARS = 22
}

/** 3 套手账游记视觉主题（底层风格化复用既有 `PhotoMotionClipRenderer.applyCreativeStyle`）。 */
enum class TravelogueTheme(
    val displayName: String,
    val description: String,
    val frameStyle: CreativeFrameStyle,
    val paperColorHex: Long,
    val inkColorHex: Long,
    val accentHex: Long
) {
    COMIC_TRAVEL(
        displayName = "漫画游记",
        description = "手绘线稿底图 + 墨黑边框 + 高饱和路线标",
        frameStyle = CreativeFrameStyle.COMIC_INK,
        paperColorHex = 0xFFF7F2E8L,
        inkColorHex = 0xFF1F2430L,
        accentHex = 0xFFE5533DL
    ),
    WATERCOLOR_JOURNAL(
        displayName = "水彩手账",
        description = "柔和水彩底图 + 暖米纸带 + 青绿手绘足迹",
        frameStyle = CreativeFrameStyle.WATERCOLOR,
        paperColorHex = 0xFFF8F4ECL,
        inkColorHex = 0xFF283533L,
        accentHex = 0xFF2B8A78L
    ),
    POLAROID_STAMP(
        displayName = "胶片拍立得",
        description = "拍立得相纸定格 + 邮戳金句 + 复古蓝标",
        frameStyle = CreativeFrameStyle.POLAROID_FILM,
        paperColorHex = 0xFFFAF8F3L,
        inkColorHex = 0xFF222836L,
        accentHex = 0xFF2F64D4L
    );

    companion object {
        fun fromNameSafe(raw: String?): TravelogueTheme =
            entries.firstOrNull { it.name == raw } ?: WATERCOLOR_JOURNAL
    }
}

/** 单个路线过场站点（插在对应 [targetClipId] 之前）。 */
data class TravelogueStop(
    val index: Int,
    val chapterTitle: String,
    val placeLabel: String,
    val quoteSnippet: String,
    val sourceClipId: Long,
    val sourceFrameTimeMs: Long,
    val targetClipId: Long,
    val verifiedFactUsed: Boolean,
    val customEditableTitle: String = placeLabel
) {
    val displayTitle: String
        get() = customEditableTitle.trim().ifBlank { placeLabel.ifBlank { chapterTitle.ifBlank { "第 ${index + 1} 站" } } }
}

/** 整套手账路线过场生成计划。 */
data class TraveloguePlan(
    val projectTitle: String,
    val theme: TravelogueTheme,
    val stops: List<TravelogueStop>,
    val interstitialDurationMs: Long = TravelogueEngineInfo.DEFAULT_DURATION_MS,
    val showRouteLine: Boolean = true,
    val includeQuoteStamp: Boolean = true,
    val isDemoData: Boolean = false,
    val summaryNote: String = ""
)

/** 确定性动画进度帧（供 Canvas 渲染与 JVM 单测校验）。 */
data class RouteAnimFrame(
    val progress: Float,
    val trailFraction: Float,
    val pinScale: Float,
    val stampAlpha: Float,
    val badgeSlideY: Float
)

/** 过场插入后的时间线重排计划。 */
data class TravelogueInsertionPlan(
    val obsoleteInterstitialIds: List<Long>,
    /** (isInterstitial, refId)：refId 在 isInterstitial=true 时为站点 index，否则为原片段 clipId。 */
    val orderedSlots: List<Pair<Boolean, Long>>
)
