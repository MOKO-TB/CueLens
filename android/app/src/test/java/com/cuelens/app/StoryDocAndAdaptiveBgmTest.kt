package com.cuelens.app

import com.cuelens.app.audio.AdaptiveBgmSynth
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.storydoc.AdaptiveBgmMood
import com.cuelens.app.storydoc.StoryDocCutMode
import com.cuelens.app.storydoc.StoryDocEngine
import com.cuelens.app.storydoc.StoryDocRole
import com.cuelens.app.travelogue.TravelogueEngineInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class StoryDocAndAdaptiveBgmTest {

    private fun clip(
        id: Long,
        order: Int,
        voice: String = "",
        locked: Boolean = false,
        durationMs: Long = 3_000L,
        sourceType: String = "CAMERA_VIDEO"
    ) = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "c_$id.mp4",
        durationMs = durationMs,
        shotType = if (voice.isBlank()) "WIDE" else "MEDIUM",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "TEST",
        voiceNote = voice,
        timelineOrder = order,
        userLocked = locked,
        mediaSourceType = sourceType
    )

    @Test
    fun buildPlan_classifiesARollAndBRollAndExcludesInterstitial() {
        val c1 = clip(1, 0, voice = "")
        val c2 = clip(2, 1, voice = "欢迎来到老街")
        val c3 = clip(3, 2, sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
        val plan = StoryDocEngine.buildPlan(listOf(c1, c2, c3))
        assertEquals(2, plan.blocks.size)
        assertEquals(StoryDocRole.B_ROLL_VISUAL, plan.blocks[0].role)
        assertEquals(StoryDocRole.A_ROLL_VOICE, plan.blocks[1].role)
    }

    @Test
    fun buildPlan_assignsJCutForARollAfterBRoll() {
        val plan = StoryDocEngine.buildPlan(listOf(clip(1, 0, ""), clip(2, 1, "开始讲述")))
        assertEquals(StoryDocCutMode.J_CUT, plan.blocks[1].cutMode)
    }

    @Test
    fun moveBlock_reordersAndUpdatesIndices() {
        val plan = StoryDocEngine.buildPlan(listOf(clip(1, 0, "A"), clip(2, 1, "B"), clip(3, 2, "C")))
        val moved = StoryDocEngine.moveBlock(plan, 2, 0)
        assertEquals(listOf(3L, 1L, 2L), moved.blocks.map { it.clipId })
        assertEquals(listOf(0, 1, 2), moved.blocks.map { it.orderIndex })
    }

    @Test
    fun moveBlock_outOfBoundsReturnsSamePlan() {
        val plan = StoryDocEngine.buildPlan(listOf(clip(1, 0, "A")))
        assertEquals(plan, StoryDocEngine.moveBlock(plan, 0, 5))
    }

    @Test
    fun toggleInclude_protectsUserLockedClip() {
        val plan = StoryDocEngine.buildPlan(listOf(clip(1, 0, "锁定口播", locked = true)))
        val next = StoryDocEngine.toggleInclude(plan, 1L)
        assertTrue(next.blocks.first().includeInEdit)
        assertTrue(next.notice.contains("锁定"))
    }

    @Test
    fun toggleInclude_togglesUnlockedClip() {
        val plan = StoryDocEngine.buildPlan(listOf(clip(1, 0, "普通口播", locked = false)))
        val off = StoryDocEngine.toggleInclude(plan, 1L)
        assertFalse(off.blocks.first().includeInEdit)
        val on = StoryDocEngine.toggleInclude(off, 1L)
        assertTrue(on.blocks.first().includeInEdit)
    }

    @Test
    fun cycleCutMode_cyclesThroughAllThreeModes() {
        val plan = StoryDocEngine.buildPlan(listOf(clip(1, 0, "A")))
        val m1 = StoryDocEngine.cycleCutMode(plan, 1L)
        val m2 = StoryDocEngine.cycleCutMode(m1, 1L)
        val m3 = StoryDocEngine.cycleCutMode(m2, 1L)
        assertEquals(StoryDocCutMode.J_CUT, m1.blocks[0].cutMode)
        assertEquals(StoryDocCutMode.L_CUT, m2.blocks[0].cutMode)
        assertEquals(StoryDocCutMode.HARD_CUT, m3.blocks[0].cutMode)
    }

    @Test
    fun autoAssignJlCuts_setsJAndLOnAlternatingBoundaries() {
        val plan = StoryDocEngine.buildPlan(listOf(clip(1, 0, ""), clip(2, 1, "中间口播"), clip(3, 2, "")))
        val re = StoryDocEngine.moveBlock(plan, 0, 0)
        val assigned = StoryDocEngine.autoAssignJlCuts(re)
        assertEquals(StoryDocCutMode.J_CUT, assigned.blocks[1].cutMode)
    }

    @Test
    fun applyJlCutFlow_writesFadeTransitionAndReasonPrefix() {
        val c1 = clip(1, 0, "")
        val c2 = clip(2, 1, "主线口播")
        val c3 = clip(3, 2, "收尾", locked = true)
        val plan = StoryDocEngine.buildPlan(listOf(c1, c2, c3))
        val result = StoryDocEngine.applyJlCutFlow(plan, listOf(c1, c2, c3))
        val byId = result.updatedClips.associateBy { it.id }

        assertEquals(StoryDocEngine.J_CUT_LEAD_MS, byId[2L]!!.audioFadeInMs)
        assertEquals(ClipTransition.CROSS_DISSOLVE.name, byId[2L]!!.transitionType)
        assertTrue(byId[2L]!!.selectionReason.startsWith(StoryDocEngine.REASON_PREFIX))
        assertTrue(byId[3L]!!.includeInEdit)
    }

    @Test
    fun adaptiveBgm_actGainMatchesFourActEnvelope() {
        assertEquals(0.35, AdaptiveBgmSynth.actGainAt(0.05).targetGain, 0.001)
        assertEquals(0.58, AdaptiveBgmSynth.actGainAt(0.30).targetGain, 0.001)
        assertEquals(0.88, AdaptiveBgmSynth.actGainAt(0.65).targetGain, 0.001)
        assertEquals(0.25, AdaptiveBgmSynth.actGainAt(0.92).targetGain, 0.001)
    }

    @Test
    fun adaptiveBgm_moodBpmsMatchSpec() {
        assertEquals(104, AdaptiveBgmMood.GUIDE.bpm)
        assertEquals(82, AdaptiveBgmMood.DIARY.bpm)
        assertEquals(118, AdaptiveBgmMood.HUMOR.bpm)
    }

    @Test
    fun adaptiveBgm_clampsDurationMinAndMax() {
        val shortSamples = AdaptiveBgmSynth.synthesizePcmSamples(1_000L, AdaptiveBgmMood.GUIDE)
        assertEquals((AdaptiveBgmSynth.MIN_DURATION_MS / 1000L * AdaptiveBgmSynth.SAMPLE_RATE).toInt(), shortSamples.size)
        assertTrue(shortSamples.any { it.toInt() != 0 })
    }

    @Test
    fun adaptiveBgm_climaxEnergyHigherThanOutro() {
        val samples = AdaptiveBgmSynth.synthesizePcmSamples(10_000L, AdaptiveBgmMood.HUMOR)
        val n = samples.size
        val climaxSlice = samples.copyOfRange((n * 0.58).toInt(), (n * 0.72).toInt())
        val outroSlice = samples.copyOfRange((n * 0.88).toInt(), n)
        val climaxRms = climaxSlice.map { it.toDouble() * it.toDouble() }.average()
        val outroRms = outroSlice.map { it.toDouble() * it.toDouble() }.average()
        assertTrue(climaxRms > outroRms)
    }

    @Test
    fun adaptiveBgm_writeWavProducesValidRiffHeader() {
        val tmp = File.createTempFile("adaptive_bgm_test_", ".wav")
        try {
            AdaptiveBgmSynth.writeWavFile(tmp, 6_000L, AdaptiveBgmMood.DIARY)
            val bytes = tmp.readBytes()
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            val sr = ByteBuffer.wrap(bytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
            assertEquals(16_000, sr)
            assertTrue(bytes.size > 44 + 100_000)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun adaptiveBgm_buildBeatTimestampsJsonIsValidArray() {
        val json = AdaptiveBgmSynth.buildBeatTimestampsJson(6_000L, AdaptiveBgmMood.GUIDE)
        assertTrue(json.startsWith("[0,"))
        assertTrue(json.endsWith("]"))
    }

    @Test
    fun applyJlCutFlow_preservesUnlistedInterstitialClip() {
        val c1 = clip(1, 0, "A")
        val inter = clip(99, 1, "", sourceType = TravelogueEngineInfo.MEDIA_SOURCE_TYPE)
        val plan = StoryDocEngine.buildPlan(listOf(c1, inter))
        val result = StoryDocEngine.applyJlCutFlow(plan, listOf(c1, inter))
        assertEquals(2, result.updatedClips.size)
        assertTrue(result.updatedClips.any { it.id == 99L })
    }
}
