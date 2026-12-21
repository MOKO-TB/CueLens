package com.cuelens.app

import com.cuelens.app.matchcut.MatchCutEngine
import com.cuelens.app.matchcut.MatchCutMode
import com.cuelens.app.matchcut.MatchCutTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchCutEngineTest {

    private fun makeRectLuma(width: Int, height: Int, x0: Int, y0: Int, x1: Int, y1: Int): IntArray {
        val data = IntArray(width * height) { 20 }
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                if (x in 0 until width && y in 0 until height) {
                    data[y * width + x] = 240
                }
            }
        }
        return data
    }

    @Test
    fun extractEdgeMask_flatImageHasNoEdges() {
        val flat = IntArray(20 * 20) { 128 }
        val mask = MatchCutEngine.extractEdgeMask(flat, 20, 20)
        assertTrue(mask.all { it == 0f })
    }

    @Test
    fun extractEdgeMask_tinyImageReturnsZeros() {
        val mask = MatchCutEngine.extractEdgeMask(IntArray(4) { 200 }, 2, 2)
        assertEquals(4, mask.size)
        assertTrue(mask.all { it == 0f })
    }

    @Test
    fun extractEdgeMask_detectsVerticalAndHorizontalEdges() {
        val img = makeRectLuma(24, 24, 6, 6, 18, 18)
        val mask = MatchCutEngine.extractEdgeMask(img, 24, 24)
        assertTrue(mask.any { it > 0.3f })
        // Center of bright rectangle is flat, should have zero edge response
        assertEquals(0f, mask[12 * 24 + 12], 0.001f)
    }

    @Test
    fun buildTemplate_computesCentroidNearSubjectCenter() {
        val img = makeRectLuma(32, 32, 16, 4, 28, 16)
        val tpl = MatchCutEngine.buildTemplate(clipId = 42L, grayLuma = img, width = 32, height = 32)
        assertEquals(42L, tpl.clipId)
        assertTrue(tpl.centroidX > 0.55f)
        assertTrue(tpl.centroidY < 0.45f)
        assertTrue(tpl.coverageRatio > 0f)
    }

    @Test
    fun buildTemplate_emptyEdgesFallbackToCenter() {
        val flat = IntArray(16 * 16) { 64 }
        val tpl = MatchCutEngine.buildTemplate(clipId = 1L, grayLuma = flat, width = 16, height = 16)
        assertEquals(0.5f, tpl.centroidX, 0.001f)
        assertEquals(0.5f, tpl.centroidY, 0.001f)
        assertEquals(0f, tpl.coverageRatio, 0.001f)
    }

    @Test
    fun computeAlignment_exactMatchScores100AndAligned() {
        val img = makeRectLuma(32, 32, 10, 10, 22, 22)
        val tpl = MatchCutEngine.buildTemplate(1L, img, 32, 32)
        val aligned = MatchCutEngine.computeAlignment(tpl, tpl.centroidX, tpl.centroidY, tpl.coverageRatio)
        assertEquals(100, aligned.score)
        assertTrue(aligned.isAligned)
        assertTrue(aligned.guidanceText.contains("已对齐"))
    }

    @Test
    fun computeAlignment_shiftedRightGuidesRight() {
        val tpl = MatchCutTemplate(1L, 10, 10, FloatArray(100), centroidX = 0.72f, centroidY = 0.5f, coverageRatio = 0.1f)
        val aligned = MatchCutEngine.computeAlignment(tpl, 0.4f, 0.5f)
        assertFalse(aligned.isAligned)
        assertTrue(aligned.guidanceText.contains("向右"))
    }

    @Test
    fun computeAlignment_shiftedLeftGuidesLeft() {
        val tpl = MatchCutTemplate(1L, 10, 10, FloatArray(100), centroidX = 0.25f, centroidY = 0.5f, coverageRatio = 0.1f)
        val aligned = MatchCutEngine.computeAlignment(tpl, 0.6f, 0.5f)
        assertFalse(aligned.isAligned)
        assertTrue(aligned.guidanceText.contains("向左"))
    }

    @Test
    fun computeAlignment_shiftedDownGuidesDown() {
        val tpl = MatchCutTemplate(1L, 10, 10, FloatArray(100), centroidX = 0.5f, centroidY = 0.75f, coverageRatio = 0.1f)
        val aligned = MatchCutEngine.computeAlignment(tpl, 0.5f, 0.4f)
        assertFalse(aligned.isAligned)
        assertTrue(aligned.guidanceText.contains("向下"))
    }

    @Test
    fun computeAlignment_shiftedUpGuidesUp() {
        val tpl = MatchCutTemplate(1L, 10, 10, FloatArray(100), centroidX = 0.5f, centroidY = 0.22f, coverageRatio = 0.1f)
        val aligned = MatchCutEngine.computeAlignment(tpl, 0.5f, 0.58f)
        assertFalse(aligned.isAligned)
        assertTrue(aligned.guidanceText.contains("向上"))
    }

    @Test
    fun computeAlignmentFromMasks_identicalMaskIsPerfect() {
        val img = makeRectLuma(32, 32, 8, 8, 24, 24)
        val tpl = MatchCutEngine.buildTemplate(7L, img, 32, 32)
        val aligned = MatchCutEngine.computeAlignmentFromMasks(tpl, tpl.edgeMask)
        assertEquals(100, aligned.score)
        assertTrue(aligned.isAligned)
    }

    @Test
    fun computeAlignmentFromMasks_disjointMaskScoresLow() {
        val imgA = makeRectLuma(32, 32, 2, 2, 10, 10)
        val imgB = makeRectLuma(32, 32, 22, 22, 30, 30)
        val tpl = MatchCutEngine.buildTemplate(1L, imgA, 32, 32)
        val maskB = MatchCutEngine.extractEdgeMask(imgB, 32, 32)
        val aligned = MatchCutEngine.computeAlignmentFromMasks(tpl, maskB)
        assertFalse(aligned.isAligned)
        assertTrue(aligned.score < 35)
    }

    @Test
    fun computeAlignmentFromMasks_mismatchedSizeHandledSafely() {
        val tpl = MatchCutTemplate(1L, 4, 4, FloatArray(16), 0.5f, 0.5f, 0.1f)
        val aligned = MatchCutEngine.computeAlignmentFromMasks(tpl, FloatArray(9))
        assertEquals(0, aligned.score)
        assertFalse(aligned.isAligned)
    }

    @Test
    fun templateEqualsAndModesAreConsistent() {
        val img = makeRectLuma(16, 16, 4, 4, 12, 12)
        val a = MatchCutEngine.buildTemplate(3L, img, 16, 16)
        val b = MatchCutEngine.buildTemplate(3L, img, 16, 16)
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertEquals(3, MatchCutMode.entries.size)
        assertTrue(MatchCutMode.entries.all { it.overlayAlpha in 0.1f..1.0f })
    }
}
