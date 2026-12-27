package com.cuelens.app.contextdirector

import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextDirectorEngineTest {

    private fun sampleSlots(completedCount: Int = 0): List<ShotSlotEntity> = listOf(
        ShotSlotEntity(1, 1, 0, "门头入场", ShotType.WIDE.name, "拍门头", isCompleted = completedCount >= 1),
        ShotSlotEntity(2, 1, 1, "店内环境", ShotType.WIDE.name, "环拍空间", isCompleted = completedCount >= 2),
        ShotSlotEntity(3, 1, 2, "菜品特写", ShotType.CLOSE_UP.name, "拉近特写", isCompleted = completedCount >= 3),
        ShotSlotEntity(4, 1, 3, "试吃口述", ShotType.TALKING.name, "说感受", isCompleted = completedCount >= 4),
        ShotSlotEntity(5, 1, 4, "离店收尾", ShotType.TRANSITION.name, "拍收尾", isCompleted = completedCount >= 5)
    )

    private fun snap(
        template: SceneTemplate = SceneTemplate.FOOD_EXPLORE,
        stability: Int = 80,
        exposure: Int = 78,
        cast: Float? = 0.0f,
        luma: Float = 140f,
        motion: Float = 0.1f,
        audio: Float = 0.1f,
        completed: Int = 0,
        total: Int = 5,
        ts: Long = 1000L
    ) = ContextSensorSnapshot(
        template = template,
        stabilityScore = stability,
        exposureScore = exposure,
        colorCastBias = cast,
        lumaMean = luma,
        motionIntensity = motion,
        audioEnergyRms = audio,
        completedSlotCount = completed,
        totalSlotCount = total,
        currentShotType = ShotType.MEDIUM,
        timestampMs = ts
    )

    @Test
    fun `progress advances story phases across templates with hysteresis`() {
        val engine = ContextDirectorEngine(hysteresisFrames = 3, minCooldownMs = 1000L)
        val slots = sampleSlots(completedCount = 3)
        // 前两帧应保持初始阶段（防抖）
        val s1 = engine.evaluate(snap(completed = 3, ts = 1000L), slots)
        val s2 = engine.evaluate(snap(completed = 3, ts = 1400L), slots)
        assertEquals(StoryPhase.ARRIVAL_APPROACH, s1.phase)
        assertEquals(StoryPhase.ARRIVAL_APPROACH, s2.phase)
        // 第三帧触发阶段切换
        val s3 = engine.evaluate(snap(completed = 3, ts = 1800L), slots)
        assertEquals(StoryPhase.INTERACTION_VOICE, s3.phase)
        assertTrue(s3.transitionJustOccurred)
        assertEquals("试吃点评", s3.phaseDisplayLabel)
        assertEquals(4L, s3.recommendedSlotId)
    }

    @Test
    fun `warm indoor shift triggers lock white balance suggestion`() {
        val engine = ContextDirectorEngine()
        val slots = sampleSlots(completedCount = 0)
        engine.evaluate(snap(cast = 0.0f, luma = 165f, ts = 1000L), slots)
        val indoor = engine.evaluate(snap(cast = 0.25f, luma = 110f, ts = 1500L), slots)
        assertEquals(ContextActionType.LOCK_WB_WARM, indoor.actionType)
        assertTrue(indoor.evidenceChips.any { it.contains("暖光室内") })
    }

    @Test
    fun `audio spike recommends marking highlight`() {
        val engine = ContextDirectorEngine()
        val state = engine.evaluate(snap(audio = 0.52f, completed = 1, ts = 2000L), sampleSlots(1))
        assertEquals(ContextActionType.MARK_HIGHLIGHT, state.actionType)
        assertTrue(state.evidenceChips.any { it.contains("声景活跃") })
    }

    @Test
    fun `different scene templates produce tailored phase labels`() {
        assertEquals("到店入场", ContextDirectorEngine.phaseLabelForTemplate(SceneTemplate.FOOD_EXPLORE, StoryPhase.ARRIVAL_APPROACH))
        assertEquals("地标全景", ContextDirectorEngine.phaseLabelForTemplate(SceneTemplate.CITY_TRAVEL, StoryPhase.SPACE_TOUR))
        assertEquals("舞台高光", ContextDirectorEngine.phaseLabelForTemplate(SceneTemplate.CAMPUS_EVENT, StoryPhase.HIGHLIGHT_FOCUS))
        assertEquals("收尾转场", ContextDirectorEngine.phaseLabelForTemplate(SceneTemplate.CUSTOM, StoryPhase.WRAP_OUTRO))
    }

    @Test
    fun `empty slots degrades gracefully without crashing`() {
        val engine = ContextDirectorEngine()
        val state = engine.evaluate(snap(completed = 0, total = 0, ts = 1000L), emptyList())
        assertNull(state.recommendedSlotId)
        assertTrue(state.evidenceChips.any { it.contains("自由随拍") })
        assertTrue(state.confidence in 50..95)
    }

    @Test
    fun `reset clears baseline and hysteresis state`() {
        val engine = ContextDirectorEngine(hysteresisFrames = 2, minCooldownMs = 0L)
        engine.evaluate(snap(completed = 4, ts = 1000L), sampleSlots(4))
        val progressed = engine.evaluate(snap(completed = 4, ts = 1500L), sampleSlots(4))
        assertEquals(StoryPhase.WRAP_OUTRO, progressed.phase)

        engine.reset()
        val afterReset = engine.evaluate(snap(completed = 0, ts = 2000L), sampleSlots(0))
        assertEquals(StoryPhase.ARRIVAL_APPROACH, afterReset.phase)
        assertNotNull(afterReset.engineTag)
    }
}
