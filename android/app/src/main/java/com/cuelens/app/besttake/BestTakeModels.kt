package com.cuelens.app.besttake

/**
 * 单条镜头的综合质量评分（纯 Kotlin 规则评分，非 AI 生成）。
 */
data class TakeScoreItem(
    val clipId: Long,
    val score: Int,
    val sharpnessScore: Int,
    val stabilityScore: Int,
    val exposureScore: Int,
    val hasVoiceNote: Boolean,
    val qualityBonus: Int,
    val userLocked: Boolean,
    val isRecommended: Boolean,
    val summary: String
)

/**
 * 一组连拍/重复镜头簇。
 */
data class BurstCluster(
    val clusterId: Int,
    val shotType: String,
    val label: String,
    val matchBasis: String,
    val items: List<TakeScoreItem>,
    val recommendedClipId: Long,
    val estimatedSavedDurationMs: Long
)

/**
 * 整个项目的连拍聚类与最佳一条报告。
 */
data class BestTakeReport(
    val totalEligibleClips: Int,
    val duplicateClusterCount: Int,
    val redundantClipCount: Int,
    val lockedProtectedCount: Int,
    val estimatedSavedDurationMs: Long,
    val clusters: List<BurstCluster>
)

/**
 * 一键瘦身结果（保留每个簇的推荐条 + 全部 userLocked 保护条）。
 */
data class SlimSelectionResult(
    val keepClipIds: Set<Long>,
    val excludeClipIds: Set<Long>,
    val protectedLockedClipIds: Set<Long>
)
