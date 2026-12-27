package com.cuelens.app.refcoach

import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.CompositionObservation
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceShotAnalyzerTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun `extracts edge mask and off-center centroid from bright subject block`() {
        val w = 48
        val h = 48
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 28..40 && y in 28..40) rgb(250, 210, 140) else rgb(30, 26, 24)
        }
        val bp = ReferenceShotAnalyzer.analyzeRgbPixels(pixels, w, h, ReferenceSourceKind.GALLERY_PHOTO)
        assertTrue(bp.centroidX > 0.58f)
        assertTrue(bp.centroidY > 0.58f)
        assertEquals("右下三分点", bp.thirdsAnchorLabel)
        assertTrue(bp.edgeMask.any { it > 0.2f })
        assertTrue(bp.colorProfile.paletteArgb.isNotEmpty())
    }

    @Test
    fun `maps warm midtone image to cafe warm lut`() {
        val lut = ReferenceShotAnalyzer.mapColorProfileToLut(
            meanLuma = 130f,
            contrastSpread = 35f,
            warmthBias = 0.22f,
            saturationIndex = 0.45f
        )
        assertEquals(ColorLutPreset.CAFE_WARM, lut)
    }

    @Test
    fun `maps dark cool image to cyber night lut`() {
        val lut = ReferenceShotAnalyzer.mapColorProfileToLut(
            meanLuma = 62f,
            contrastSpread = 40f,
            warmthBias = -0.18f,
            saturationIndex = 0.5f
        )
        assertEquals(ColorLutPreset.CYBER_NIGHT, lut)
    }

    @Test
    fun `maps bright low-saturation image to clean portrait lut`() {
        val lut = ReferenceShotAnalyzer.mapColorProfileToLut(
            meanLuma = 178f,
            contrastSpread = 28f,
            warmthBias = 0.02f,
            saturationIndex = 0.20f
        )
        assertEquals(ColorLutPreset.CLEAN_PORTRAIT, lut)
    }

    @Test
    fun `live alignment reports high score when centroid and shot match`() {
        val w = 32
        val h = 32
        val pixels = IntArray(w * h) { rgb(180, 140, 100) }
        val bp = ReferenceShotAnalyzer.analyzeRgbPixels(pixels, w, h, ReferenceSourceKind.GALLERY_PHOTO)
        val live = FrameMetrics(
            sharpnessScore = 82,
            exposureScore = 80,
            stabilityScore = 85,
            inferredShotType = bp.estimatedShotType,
            inferenceTimeMs = 4.2f,
            composition = CompositionObservation(
                subjectCenterX = bp.centroidX,
                subjectCenterY = bp.centroidY
            )
        )
        val res = ReferenceShotAnalyzer.evaluateLiveAlignment(bp, live)
        assertTrue(res.isAligned)
        assertTrue(res.matchScore >= 95)
        assertTrue(res.shotTypeMatched)
    }

    @Test
    fun `tiny image input degrades safely without throwing`() {
        val bp = ReferenceShotAnalyzer.analyzeRgbPixels(IntArray(4), 2, 2, ReferenceSourceKind.HAND_SKETCH)
        assertEquals(0.5f, bp.centroidX, 0.001f)
        assertEquals(0.5f, bp.centroidY, 0.001f)
        assertEquals(ColorLutPreset.ORIGINAL, bp.colorProfile.matchedLut)
        val farMetrics = FrameMetrics(
            sharpnessScore = 70,
            exposureScore = 70,
            stabilityScore = 70,
            inferredShotType = ShotType.CLOSE_UP,
            inferenceTimeMs = 3f,
            composition = CompositionObservation(subjectCenterX = 0.05f, subjectCenterY = 0.05f)
        )
        val res = ReferenceShotAnalyzer.evaluateLiveAlignment(bp, farMetrics)
        assertFalse(res.isAligned)
        assertTrue(res.guidanceText.isNotBlank())
    }
}
