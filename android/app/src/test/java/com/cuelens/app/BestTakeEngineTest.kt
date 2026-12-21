package com.cuelens.app

import com.cuelens.app.besttake.BestTakeEngine
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.EdgeVisualSemanticEngine
import com.cuelens.app.travelogue.TravelogueEngineInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BestTakeEngineTest {

    private fun clip(
        id: Long,
        slotId: Long? = null,
        shotType: String = "MEDIUM",
        capturedAt: Long = 10_000L,
        durationMs: Long = 4_000L,
        sharp: Int = 80,
        stab: Int = 80,
        exp: Int = 80,
        voiceNote: String = "",
        locked: Boolean = false,
        qualityLabel: String? = null,
        embedding: String = "",
        sourceType: String = "CAMERA_VIDEO"
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        slotId = slotId,
        filePath = "clip_$id.mp4",
        durationMs = durationMs,
        shotType = shotType,
        sharpnessScore = sharp,
        exposureScore = exp,
        stabilityScore = stab,
        engineTag = "TEST",
        voiceNote = voiceNote,
        capturedAt = capturedAt,
        userLocked = locked,
        userQualityLabel = qualityLabel,
        visualEmbedding = embedding,
        mediaSourceType = sourceType
    )

    private fun embeddingCsv(seed: Float): String {
        val vals = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM) { idx ->
            if (idx % 2 == 0) seed else 0.1f
        }
        return vals.joinToString(",")
    }

    @Test
    fun analyzeProject_emptyReturnsZeroReport() {
        val report = BestTakeEngine.analyzeProject(emptyList())
        assertEquals(0, report.totalEligibleClips)
        assertEquals(0, report.duplicateClusterCount)
    }

    @Test
    fun analyzeProject_excludesRouteInterstitialClips() {
        val c1 = clip(1, capturedAt = 1_000L, sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
        val c2 = clip(2, capturedAt = 2_000L, sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2))
        assertEquals(0, report.totalEligibleClips)
        assertEquals(0, report.duplicateClusterCount)
    }

    @Test
    fun analyzeProject_clustersSameShotWithin90sWindow() {
        val c1 = clip(1, capturedAt = 10_000L, durationMs = 4_000L, sharp = 70, stab = 70)
        val c2 = clip(2, capturedAt = 40_000L, durationMs = 4_500L, sharp = 92, stab = 88)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2))
        assertEquals(1, report.duplicateClusterCount)
        assertEquals(2L, report.clusters.first().recommendedClipId)
    }

    @Test
    fun analyzeProject_doesNotClusterAcrossLongTimeWithoutSameSlot() {
        val c1 = clip(1, capturedAt = 10_000L)
        val c2 = clip(2, capturedAt = 200_000L)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2))
        assertEquals(0, report.duplicateClusterCount)
    }

    @Test
    fun analyzeProject_clustersAcrossTimeWhenSameSlotId() {
        val c1 = clip(1, slotId = 5L, capturedAt = 10_000L, sharp = 72)
        val c2 = clip(2, slotId = 5L, capturedAt = 500_000L, sharp = 90)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2))
        assertEquals(1, report.duplicateClusterCount)
        assertTrue(report.clusters.first().matchBasis.contains("同槽位"))
    }

    @Test
    fun analyzeProject_uses24DimEmbeddingCosineSimilarity() {
        val vecSameA = embeddingCsv(1.0f)
        val vecSameB = embeddingCsv(0.95f)
        val c1 = clip(1, capturedAt = 1_000L, embedding = vecSameA, sharp = 60)
        val c2 = clip(2, capturedAt = 5_000L, embedding = vecSameB, sharp = 95)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2))
        assertEquals(1, report.duplicateClusterCount)
        assertTrue(report.clusters.first().matchBasis.contains("视觉相似"))
    }

    @Test
    fun analyzeProject_separatesDissimilarEmbeddingsEvenSameShotType() {
        val v1 = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM) { if (it < 12) 1f else 0f }.joinToString(",")
        val v2 = FloatArray(EdgeVisualSemanticEngine.EMBEDDING_DIM) { if (it >= 12) 1f else 0f }.joinToString(",")
        val c1 = clip(1, capturedAt = 1_000L, embedding = v1)
        val c2 = clip(2, capturedAt = 2_000L, embedding = v2)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2))
        assertEquals(0, report.duplicateClusterCount)
    }

    @Test
    fun scoreClip_rewardsVoiceNoteAndGoodLabel() {
        val plain = clip(1, sharp = 70, stab = 70, exp = 70)
        val voiced = clip(2, sharp = 70, stab = 70, exp = 70, voiceNote = "口感不错", qualityLabel = "GOOD")
        assertTrue(BestTakeEngine.scoreClip(voiced).score > BestTakeEngine.scoreClip(plain).score)
    }

    @Test
    fun scoreClip_penalizesNeedsRetakeQualityLabel() {
        val normal = clip(1, sharp = 75, stab = 75, exp = 75)
        val bad = clip(2, sharp = 75, stab = 75, exp = 75, qualityLabel = "NEEDS_RETAKE")
        assertTrue(BestTakeEngine.scoreClip(bad).score < BestTakeEngine.scoreClip(normal).score)
    }

    @Test
    fun computeSlimSelection_protectsUserLockedLoser() {
        val loserLocked = clip(1, capturedAt = 1_000L, sharp = 55, stab = 55, locked = true)
        val winner = clip(2, capturedAt = 2_000L, sharp = 95, stab = 95)
        val loserFree = clip(3, capturedAt = 3_000L, sharp = 60, stab = 60, locked = false)
        val all = listOf(loserLocked, winner, loserFree)
        val report = BestTakeEngine.analyzeProject(all)
        val slim = BestTakeEngine.computeSlimSelection(report, all)

        assertTrue(2L in slim.keepClipIds)
        assertTrue(1L in slim.keepClipIds)
        assertTrue(1L in slim.protectedLockedClipIds)
        assertTrue(3L in slim.excludeClipIds)
        assertFalse(1L in slim.excludeClipIds)
    }

    @Test
    fun computeSlimSelection_respectsCustomKeepOverride() {
        val c1 = clip(1, capturedAt = 1_000L, sharp = 60)
        val c2 = clip(2, capturedAt = 2_000L, sharp = 95)
        val all = listOf(c1, c2)
        val report = BestTakeEngine.analyzeProject(all)
        val slim = BestTakeEngine.computeSlimSelection(report, all, mapOf(report.clusters.first().clusterId to 1L))
        assertTrue(1L in slim.keepClipIds)
        assertTrue(2L in slim.excludeClipIds)
    }

    @Test
    fun applySlimmingToClips_marksPrefixAndLeavesLockedIncluded() {
        val c1 = clip(1, capturedAt = 1_000L, sharp = 50, locked = true)
        val c2 = clip(2, capturedAt = 2_000L, sharp = 95)
        val c3 = clip(3, capturedAt = 3_000L, sharp = 55)
        val all = listOf(c1, c2, c3)
        val report = BestTakeEngine.analyzeProject(all)
        val slim = BestTakeEngine.computeSlimSelection(report, all)
        val updated = BestTakeEngine.applySlimmingToClips(all, slim).associateBy { it.id }

        assertTrue(updated[1L]!!.includeInEdit)
        assertTrue(updated[2L]!!.includeInEdit)
        assertFalse(updated[3L]!!.includeInEdit)
        assertTrue(updated[2L]!!.selectionReason.startsWith(BestTakeEngine.SELECTION_REASON_PREFIX))
        assertTrue(updated[3L]!!.selectionReason.startsWith(BestTakeEngine.SELECTION_REASON_PREFIX))
    }

    @Test
    fun analyzeProject_estimatesSavedDurationExcludingLocked() {
        val c1 = clip(1, capturedAt = 1_000L, durationMs = 5_000L, sharp = 95)
        val c2 = clip(2, capturedAt = 2_000L, durationMs = 5_000L, sharp = 60, locked = true)
        val c3 = clip(3, capturedAt = 3_000L, durationMs = 5_000L, sharp = 55, locked = false)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2, c3))
        assertEquals(5_000L, report.estimatedSavedDurationMs)
        assertEquals(1, report.lockedProtectedCount)
        assertEquals(1, report.redundantClipCount)
    }

    @Test
    fun analyzeProject_ignoresDifferentShotTypeWithoutEmbedding() {
        val c1 = clip(1, shotType = "WIDE", capturedAt = 1_000L)
        val c2 = clip(2, shotType = "CLOSE_UP", capturedAt = 2_000L)
        val report = BestTakeEngine.analyzeProject(listOf(c1, c2))
        assertEquals(0, report.duplicateClusterCount)
    }
}
