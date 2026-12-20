package com.cuelens.app.travelogue

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.fact.FactConflictEngine
import com.cuelens.app.fact.FactConflictState
import com.cuelens.app.model.FactCategory
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 实景 × 手账定格 / 动态路线过场 · 纯 Kotlin 规划器。
 *
 * 原则：
 * - 过滤掉已有的 `ROUTE_INTERSTITIAL` 片段，只基于主素材规划；
 * - 防幻觉：仅引用 `FactConflictEngine.isEffectivelyVerified` 为 true 的地点/店名事实（`PLACE`）；
 * - 金句仅取真实 `voiceNote`（截取前 22 字），无口述留空，绝不编造。
 */
object TraveloguePlanner {

    /** 预渲染帧进度表（8 张独立位图，规避 Media3 BitmapOverlay 纹理复用陷阱）。 */
    val KEYFRAME_PROGRESSES: List<Float> = listOf(0f, 0.14f, 0.28f, 0.42f, 0.56f, 0.70f, 0.85f, 1.0f)

    fun buildPlan(
        project: ProjectEntity,
        clips: List<ClipEntity>,
        facts: List<FactCheckEntity>,
        theme: TravelogueTheme = TravelogueTheme.WATERCOLOR_JOURNAL,
        showRouteLine: Boolean = true,
        includeQuoteStamp: Boolean = true,
        interstitialDurationMs: Long = TravelogueEngineInfo.DEFAULT_DURATION_MS
    ): TraveloguePlan {
        val baseClips = clips
            .filter { it.includeInEdit && it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }, { it.id }))

        if (baseClips.isEmpty()) {
            return TraveloguePlan(
                projectTitle = project.title,
                theme = theme,
                stops = emptyList(),
                interstitialDurationMs = interstitialDurationMs.coerceIn(
                    TravelogueEngineInfo.MIN_DURATION_MS,
                    TravelogueEngineInfo.MAX_DURATION_MS
                ),
                showRouteLine = showRouteLine,
                includeQuoteStamp = includeQuoteStamp,
                isDemoData = project.isDemoData,
                summaryNote = "当前时间线没有可用主素材，无法生成手账路线过场"
            )
        }

        val clipById = baseClips.associateBy { it.id }
        val verifiedPlaceFacts = facts.filter { fact ->
            val cat = FactCategory.fromNameSafe(fact.category)
            val state = FactConflictState.fromNameSafe(fact.conflictState)
            cat == FactCategory.PLACE && FactConflictEngine.isEffectivelyVerified(fact.verified, state)
        }
        val factByClip = verifiedPlaceFacts
            .filter { it.sourceClipId != null }
            .groupBy { it.sourceClipId!! }

        val chapters = ChapterCodec.decode(project.chaptersJson).chapters
            .filter { ch -> ch.clipIds.any { it in clipById } }
            .take(TravelogueEngineInfo.MAX_STOPS)

        val stops = if (chapters.isNotEmpty()) {
            chapters.mapIndexed { idx, ch ->
                val targetClip = ch.clipIds.firstNotNullOfOrNull { clipById[it] } ?: baseClips.first()
                val verifiedFact = factByClip[targetClip.id]?.firstOrNull()
                    ?: if (idx == 0) verifiedPlaceFacts.firstOrNull { it.sourceClipId == null } else null
                val placeLabel = verifiedFact?.valueText?.trim()?.takeIf { it.isNotBlank() }
                    ?: targetClip.locationHint.trim().takeIf { it.isNotBlank() }
                    ?: ch.title.trim().takeIf { it.isNotBlank() }
                    ?: "第 ${idx + 1} 站"
                val quote = ch.clipIds
                    .mapNotNull { clipById[it]?.voiceNote?.trim()?.takeIf { s -> s.isNotBlank() } }
                    .firstOrNull()
                    ?.let(::cleanQuote)
                    .orEmpty()
                TravelogueStop(
                    index = idx,
                    chapterTitle = ch.title.trim().ifBlank { "第 ${idx + 1} 章" },
                    placeLabel = placeLabel.take(18),
                    quoteSnippet = quote,
                    sourceClipId = targetClip.id,
                    sourceFrameTimeMs = pickRepresentativeFrameMs(targetClip),
                    targetClipId = targetClip.id,
                    verifiedFactUsed = verifiedFact != null
                )
            }
        } else {
            val stopCount = min(TravelogueEngineInfo.MAX_STOPS, max(1, ceil(baseClips.size / 2.0).toInt()))
            val indices = (0 until stopCount).map { k ->
                if (stopCount == 1) 0 else ((k * (baseClips.size - 1)) / (stopCount - 1))
            }.distinct()
            indices.mapIndexed { idx, clipIdx ->
                val targetClip = baseClips[clipIdx]
                val verifiedFact = factByClip[targetClip.id]?.firstOrNull()
                    ?: if (idx == 0) verifiedPlaceFacts.firstOrNull { it.sourceClipId == null } else null
                val placeLabel = verifiedFact?.valueText?.trim()?.takeIf { it.isNotBlank() }
                    ?: targetClip.locationHint.trim().takeIf { it.isNotBlank() }
                    ?: project.title.trim().takeIf { it.isNotBlank() && idx == 0 }
                    ?: "第 ${idx + 1} 站"
                val quote = targetClip.voiceNote.trim().takeIf { it.isNotBlank() }
                    ?.let(::cleanQuote)
                    .orEmpty()
                TravelogueStop(
                    index = idx,
                    chapterTitle = if (idx == 0) "启程" else "第 ${idx + 1} 站",
                    placeLabel = placeLabel.take(18),
                    quoteSnippet = quote,
                    sourceClipId = targetClip.id,
                    sourceFrameTimeMs = pickRepresentativeFrameMs(targetClip),
                    targetClipId = targetClip.id,
                    verifiedFactUsed = verifiedFact != null
                )
            }
        }

        val verifiedCount = stops.count { it.verifiedFactUsed }
        val modeNote = if (chapters.isNotEmpty()) "按 ${chapters.size} 个章节节点规划" else "尚未生成章节，按片段分布规划 ${stops.size} 站"
        val demoNote = if (project.isDemoData) " · 演示数据已显式标注" else ""
        val summary = "$modeNote · 引用已核对地点 $verifiedCount 处（未核对/待裁决事实不写入）$demoNote"

        return TraveloguePlan(
            projectTitle = project.title,
            theme = theme,
            stops = stops,
            interstitialDurationMs = interstitialDurationMs.coerceIn(
                TravelogueEngineInfo.MIN_DURATION_MS,
                TravelogueEngineInfo.MAX_DURATION_MS
            ),
            showRouteLine = showRouteLine,
            includeQuoteStamp = includeQuoteStamp,
            isDemoData = project.isDemoData,
            summaryNote = summary
        )
    }

    /** 确定性动画进度帧（单调平滑）：路线 0.08..0.66，图钉 0.55..0.82，金句邮戳 0.38..0.74。 */
    fun computeAnimFrame(rawProgress: Float): RouteAnimFrame {
        val p = rawProgress.coerceIn(0f, 1f)
        val trail = easeOutCubic(normalizeRange(p, 0.08f, 0.66f))
        val pinRaw = normalizeRange(p, 0.55f, 0.82f)
        val pinScale = if (pinRaw <= 0f) 0f else easeOutBack(pinRaw).coerceIn(0f, 1.18f)
        val stampAlpha = easeOutCubic(normalizeRange(p, 0.38f, 0.74f))
        val badgeSlideY = (1f - easeOutCubic(normalizeRange(p, 0.0f, 0.35f))) * 0.14f
        return RouteAnimFrame(
            progress = p,
            trailFraction = trail,
            pinScale = pinScale,
            stampAlpha = stampAlpha,
            badgeSlideY = badgeSlideY
        )
    }

    /** 计算插入新过场并移除旧过场后的全局顺序。 */
    fun computeInsertionOrders(
        existingClips: List<ClipEntity>,
        stops: List<TravelogueStop>
    ): TravelogueInsertionPlan {
        val obsolete = existingClips
            .filter { it.mediaSourceType == TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .map { it.id }

        val mainClips = existingClips
            .filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedWith(compareBy({ it.timelineOrder }, { it.capturedAt }, { it.id }))

        val stopsByTarget = stops.groupBy { it.targetClipId }
        val slots = mutableListOf<Pair<Boolean, Long>>()
        val insertedStopIndices = mutableSetOf<Int>()

        mainClips.forEach { clip ->
            stopsByTarget[clip.id]?.forEach { stop ->
                if (insertedStopIndices.add(stop.index)) {
                    slots.add(true to stop.index.toLong())
                }
            }
            slots.add(false to clip.id)
        }
        // 目标片段不在列表中的站点安全兜底附在最末尾
        stops.filter { it.index !in insertedStopIndices }.forEach { stop ->
            slots.add(true to stop.index.toLong())
        }

        return TravelogueInsertionPlan(
            obsoleteInterstitialIds = obsolete,
            orderedSlots = slots
        )
    }

    private fun pickRepresentativeFrameMs(clip: ClipEntity): Long {
        val start = clip.trimStartMs.coerceAtLeast(0L)
        val end = if (clip.trimEndMs > start) clip.trimEndMs else clip.durationMs.coerceAtLeast(start + 100L)
        return (start + (end - start) * 35L / 100L).coerceIn(0L, clip.durationMs.coerceAtLeast(0L))
    }

    private fun cleanQuote(raw: String): String {
        val normalized = raw
            .replace('\n', ' ')
            .replace('\r', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
        return if (normalized.length > TravelogueEngineInfo.MAX_QUOTE_CHARS) {
            normalized.take(TravelogueEngineInfo.MAX_QUOTE_CHARS - 1) + "…"
        } else {
            normalized
        }
    }

    private fun normalizeRange(value: Float, start: Float, end: Float): Float {
        if (end <= start) return 1f
        return ((value - start) / (end - start)).coerceIn(0f, 1f)
    }

    private fun easeOutCubic(t: Float): Float {
        val inv = 1f - t.coerceIn(0f, 1f)
        return 1f - inv * inv * inv
    }

    private fun easeOutBack(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        val c1 = 1.70158f
        val c3 = c1 + 1f
        val xm = x - 1f
        return 1f + c3 * xm * xm * xm + c1 * xm * xm
    }
}
