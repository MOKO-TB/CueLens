package com.cuelens.app.besttake

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.travelogue.TravelogueEngineInfo
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 连拍聚类与「最佳一条」瘦身引擎（纯 Kotlin 规则 + 24 维语义向量余弦相似度，零外部依赖）。
 * 排除 ROUTE_INTERSTITIAL 手账过场片段，并严格保护 userLocked 锁定镜头。
 */
object BestTakeEngine {
    const val CLUSTER_WINDOW_MS = 90_000L
    const val EMBEDDING_SIMILARITY_THRESHOLD = 0.84f
    const val MIN_DURATION_RATIO = 0.55f
    const val MAX_DURATION_RATIO = 1.80f
    const val SELECTION_REASON_PREFIX = "[最佳一条]"

    fun analyzeProject(clips: List<ClipEntity>): BestTakeReport {
        val eligible = clips
            .filter { it.mediaSourceType != TravelogueEngineInfo.MEDIA_SOURCE_TYPE }
            .sortedWith(compareBy({ it.capturedAt }, { it.timelineOrder }, { it.id }))

        if (eligible.isEmpty()) {
            return BestTakeReport(
                totalEligibleClips = 0,
                duplicateClusterCount = 0,
                redundantClipCount = 0,
                lockedProtectedCount = 0,
                estimatedSavedDurationMs = 0L,
                clusters = emptyList()
            )
        }

        val embeddingCache = eligible.associate { clip ->
            val vec = if (clip.visualEmbedding.isNotBlank()) {
                EdgeVisualSemanticEngine.decodeEmbeddingCsv(clip.visualEmbedding)
            } else {
                FloatArray(0)
            }
            clip.id to vec
        }

        val visited = BooleanArray(eligible.size)
        val clusters = mutableListOf<BurstCluster>()
        var clusterIdx = 1

        for (i in eligible.indices) {
            if (visited[i]) continue
            val seed = eligible[i]
            val group = mutableListOf(seed)
            visited[i] = true
            var basis = ""

            for (j in i + 1 until eligible.size) {
                if (visited[j]) continue
                val candidate = eligible[j]
                val matchReason = checkClusterMatch(
                    a = seed,
                    b = candidate,
                    vecA = embeddingCache[seed.id].orEmptyArray(),
                    vecB = embeddingCache[candidate.id].orEmptyArray()
                )
                if (matchReason != null) {
                    group += candidate
                    visited[j] = true
                    if (basis.isEmpty()) basis = matchReason
                }
            }

            if (group.size >= 2) {
                val scoredRaw = group.map { scoreClip(it) }
                    .sortedWith(compareByDescending<TakeScoreItem> { it.score }.thenBy { it.clipId })
                val winnerId = scoredRaw.first().clipId
                val scored = scoredRaw.map { it.copy(isRecommended = it.clipId == winnerId) }
                val savedMs = group.filter { it.id != winnerId && !it.userLocked }
                    .sumOf { effectiveDurationMs(it) }
                val shotLabel = group.first().userShotType?.takeIf { it.isNotBlank() } ?: group.first().shotType
                clusters += BurstCluster(
                    clusterId = clusterIdx++,
                    shotType = shotLabel,
                    label = "同镜组 #${clusterIdx - 1} · $shotLabel（${group.size} 条）",
                    matchBasis = basis.ifBlank { "同景别相近时段" },
                    items = scored,
                    recommendedClipId = winnerId,
                    estimatedSavedDurationMs = savedMs
                )
            }
        }

        val redundantCount = clusters.sumOf { cluster ->
            cluster.items.count { !it.isRecommended && !it.userLocked }
        }
        val lockedCount = clusters.sumOf { cluster ->
            cluster.items.count { !it.isRecommended && it.userLocked }
        }
        val totalSavedMs = clusters.sumOf { it.estimatedSavedDurationMs }

        return BestTakeReport(
            totalEligibleClips = eligible.size,
            duplicateClusterCount = clusters.size,
            redundantClipCount = redundantCount,
            lockedProtectedCount = lockedCount,
            estimatedSavedDurationMs = totalSavedMs,
            clusters = clusters
        )
    }

    /**
     * 计算一键瘦身应保留与应隐藏的片段 ID；任何 userLocked 片段都会强制保留。
     */
    fun computeSlimSelection(
        report: BestTakeReport,
        allClips: List<ClipEntity>,
        customKeepByCluster: Map<Int, Long> = emptyMap()
    ): SlimSelectionResult {
        val keep = mutableSetOf<Long>()
        val exclude = mutableSetOf<Long>()
        val protectedLocked = mutableSetOf<Long>()
        val clipById = allClips.associateBy { it.id }

        for (cluster in report.clusters) {
            val winnerId = customKeepByCluster[cluster.clusterId]
                ?.takeIf { chosen -> cluster.items.any { it.clipId == chosen } }
                ?: cluster.recommendedClipId
            for (item in cluster.items) {
                val clip = clipById[item.clipId]
                val isLocked = clip?.userLocked == true || item.userLocked
                when {
                    item.clipId == winnerId -> keep += item.clipId
                    isLocked -> {
                        keep += item.clipId
                        protectedLocked += item.clipId
                    }
                    else -> exclude += item.clipId
                }
            }
        }
        return SlimSelectionResult(
            keepClipIds = keep,
            excludeClipIds = exclude,
            protectedLockedClipIds = protectedLocked
        )
    }

    /**
     * 将瘦身结果应用到素材列表，写入可溯源的 `[最佳一条]` 选片原因前缀。
     */
    fun applySlimmingToClips(
        clips: List<ClipEntity>,
        result: SlimSelectionResult
    ): List<ClipEntity> {
        return clips.map { clip ->
            when {
                clip.id in result.excludeClipIds && !clip.userLocked -> clip.copy(
                    includeInEdit = false,
                    selectionReason = "$SELECTION_REASON_PREFIX 同镜重复，已瘦身隐藏"
                )
                clip.id in result.keepClipIds -> clip.copy(
                    includeInEdit = true,
                    selectionReason = if (clip.userLocked && clip.id in result.protectedLockedClipIds) {
                        "$SELECTION_REASON_PREFIX 已锁定保护，保留"
                    } else {
                        "$SELECTION_REASON_PREFIX 同镜综合分最高推荐"
                    }
                )
                else -> clip
            }
        }
    }

    fun scoreClip(clip: ClipEntity): TakeScoreItem {
        val hasVoice = clip.voiceNote.isNotBlank()
        val qualityBonus = when (clip.userQualityLabel?.uppercase()) {
            QualityLabel.GOOD.name -> 8
            QualityLabel.NEEDS_RETAKE.name -> -15
            else -> 0
        }
        val base = clip.sharpnessScore * 0.35f +
            clip.stabilityScore * 0.35f +
            clip.exposureScore * 0.20f +
            (if (hasVoice) 12f else 0f) +
            qualityBonus.toFloat()
        val score = base.roundToInt().coerceIn(0, 100)
        val parts = buildList {
            add("清晰${clip.sharpnessScore}")
            add("稳${clip.stabilityScore}")
            if (hasVoice) add("有口述")
            if (qualityBonus > 0) add("标好")
            if (qualityBonus < 0) add("标差")
            if (clip.userLocked) add("已锁定")
        }
        return TakeScoreItem(
            clipId = clip.id,
            score = score,
            sharpnessScore = clip.sharpnessScore,
            stabilityScore = clip.stabilityScore,
            exposureScore = clip.exposureScore,
            hasVoiceNote = hasVoice,
            qualityBonus = qualityBonus,
            userLocked = clip.userLocked,
            isRecommended = false,
            summary = parts.joinToString(" · ")
        )
    }

    private fun checkClusterMatch(
        a: ClipEntity,
        b: ClipEntity,
        vecA: FloatArray,
        vecB: FloatArray
    ): String? {
        val sameSlot = a.slotId != null && a.slotId == b.slotId
        val withinWindow = abs(a.capturedAt - b.capturedAt) <= CLUSTER_WINDOW_MS
        if (!sameSlot && !withinWindow) return null

        val hasVecPair = vecA.size == EdgeVisualSemanticEngine.EMBEDDING_DIM &&
            vecB.size == EdgeVisualSemanticEngine.EMBEDDING_DIM
        if (hasVecPair) {
            val sim = EdgeVisualSemanticEngine.cosineSimilarity(vecA, vecB)
            if (sim >= EMBEDDING_SIMILARITY_THRESHOLD) {
                val pct = (sim * 100f).roundToInt()
                return if (sameSlot) "同槽位 + 视觉相似$pct%" else "90s内 + 视觉相似$pct%"
            }
            return null
        }

        // 回退规则：同景别且时长相近（ratio in 0.55..1.80）
        val shotA = a.userShotType?.takeIf { it.isNotBlank() } ?: a.shotType
        val shotB = b.userShotType?.takeIf { it.isNotBlank() } ?: b.shotType
        if (shotA != shotB) return null
        val dA = effectiveDurationMs(a).coerceAtLeast(500L).toFloat()
        val dB = effectiveDurationMs(b).coerceAtLeast(500L).toFloat()
        val ratio = dA / dB
        if (ratio in MIN_DURATION_RATIO..MAX_DURATION_RATIO) {
            return if (sameSlot) "同槽位 + 同景别相近时长" else "90s内 + 同景别相近时长"
        }
        return null
    }

    private fun effectiveDurationMs(clip: ClipEntity): Long {
        val start = clip.trimStartMs.coerceAtLeast(0L)
        val end = if (clip.trimEndMs > start) clip.trimEndMs else clip.durationMs
        return (end - start).coerceAtLeast(0L)
    }

    private fun FloatArray?.orEmptyArray(): FloatArray = this ?: FloatArray(0)
}
