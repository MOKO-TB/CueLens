package com.cuelens.app

import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.NarrativeStyle
import com.cuelens.app.model.ShotType
import com.cuelens.app.styledna.PacePreference
import com.cuelens.app.styledna.StyleDnaEngineInfo
import com.cuelens.app.styledna.StyleDnaObservation
import com.cuelens.app.styledna.StyleDnaOverrides
import com.cuelens.app.styledna.StyleDnaStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StyleDnaEngineTest {

    private fun obs(
        projectId: Long = 1L,
        ts: Long = 1000L,
        source: String = "EXPORT",
        avgSec: Float = 2.2f,
        shot: String = ShotType.CLOSE_UP.name,
        lut: String = ColorLutPreset.CAFE_WARM.name,
        style: String = NarrativeStyle.GUIDE.name,
        stance: String = "",
        voiceRatio: Float = 0.8f,
        demo: Boolean = false
    ) = StyleDnaObservation(
        projectId = projectId,
        timestampMs = ts,
        source = source,
        avgClipDurationSec = avgSec,
        dominantShotType = shot,
        lutName = lut,
        narrativeStyleName = style,
        stanceRoleName = stance,
        voiceRetainRatio = voiceRatio,
        isDemoData = demo
    )

    @Test
    fun `empty store reports immature profile and never fabricates preferences`() {
        val store = StyleDnaStore()
        val profile = store.computeProfile()
        assertEquals(0, profile.sampleCount)
        assertFalse(profile.isMature)
        assertFalse(profile.canApplyToProject)
        assertNull(profile.pace)
        assertNull(profile.preferredLut)
        assertNull(profile.preferredShotType)
        assertTrue(profile.summaryLine.contains("样本积累中（0/2）"))

        val mod = store.computeModulation()
        assertFalse(mod.applied)
        assertNull(mod.targetClipMs)
    }

    @Test
    fun `single observation stays immature and does not auto apply`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(projectId = 1L, avgSec = 2.0f))
        val profile = store.computeProfile()
        assertEquals(1, profile.sampleCount)
        assertFalse(profile.isMature)
        assertTrue(profile.summaryLine.contains("样本积累中（1/2）"))
        assertFalse(store.computeModulation().applied)
    }

    @Test
    fun `two observations mature profile and compute accurate stats`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(projectId = 1L, avgSec = 2.0f, voiceRatio = 0.8f))
        store.recordObservation(obs(projectId = 2L, avgSec = 2.4f, voiceRatio = 0.9f))
        val profile = store.computeProfile()
        assertEquals(2, profile.sampleCount)
        assertEquals(2, profile.distinctProjectCount)
        assertTrue(profile.isMature)
        assertTrue(profile.canApplyToProject)
        assertEquals(2.2f, profile.avgClipDurationSec, 0.01f)
        assertEquals(PacePreference.FAST, profile.pace)
        assertEquals(ShotType.CLOSE_UP, profile.preferredShotType)
        assertEquals(ColorLutPreset.CAFE_WARM, profile.preferredLut)
        assertEquals(NarrativeStyle.GUIDE, profile.preferredNarrativeStyle)
        assertEquals(85, profile.voiceRetainPercent)

        val mod = store.computeModulation()
        assertTrue(mod.applied)
        assertEquals(2_200L, mod.targetClipMs)
        assertEquals(ColorLutPreset.CAFE_WARM, mod.recommendedLut)
        assertEquals(NarrativeStyle.GUIDE, mod.recommendedStyle)
        assertTrue(mod.voiceWeightBonus > 0f)
        assertTrue(mod.explanationBanner.contains("近 2 次本机创作"))
    }

    @Test
    fun `pace preference thresholds match fast balanced and cinematic`() {
        assertEquals(PacePreference.FAST, PacePreference.fromAvgDurationSec(2.1f))
        assertEquals(PacePreference.BALANCED, PacePreference.fromAvgDurationSec(3.5f))
        assertEquals(PacePreference.CINEMATIC, PacePreference.fromAvgDurationSec(5.8f))
    }

    @Test
    fun `demo observations are honestly counted and disclosed in banner`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(projectId = 1L, demo = true))
        store.recordObservation(obs(projectId = 1L, demo = true))
        val profile = store.computeProfile()
        assertEquals(2, profile.demoSampleCount)
        assertTrue(profile.evidenceLines.any { it.contains("演示工程操作 2 次") })
        assertTrue(store.computeModulation().explanationBanner.contains("含演示 2 次"))
    }

    @Test
    fun `mode breaks ties in favor of most recent observation`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(lut = ColorLutPreset.FILM_DAILY.name))
        store.recordObservation(obs(lut = ColorLutPreset.CYBER_NIGHT.name))
        assertEquals(ColorLutPreset.CYBER_NIGHT, store.computeProfile().preferredLut)
    }

    @Test
    fun `disabled flag stops modulation completely`() {
        val store = StyleDnaStore()
        store.recordObservation(obs())
        store.recordObservation(obs())
        store.updateOverrides(StyleDnaOverrides(enabled = false))
        val profile = store.computeProfile()
        assertFalse(profile.canApplyToProject)
        assertTrue(profile.summaryLine.contains("已关闭"))
        assertFalse(store.computeModulation(requireAutoApply = false).applied)
    }

    @Test
    fun `autoApplyEnabled false blocks auto modulation but allows manual apply`() {
        val store = StyleDnaStore()
        store.recordObservation(obs())
        store.recordObservation(obs())
        store.updateOverrides(StyleDnaOverrides(enabled = true, autoApplyEnabled = false))
        assertFalse(store.computeModulation(requireAutoApply = true).applied)
        assertTrue(store.computeModulation(requireAutoApply = false).applied)
    }

    @Test
    fun `manual overrides work even with zero observations`() {
        val store = StyleDnaStore()
        store.updateOverrides(
            StyleDnaOverrides(
                paceOverride = PacePreference.CINEMATIC,
                lutOverride = ColorLutPreset.CLEAN_PORTRAIT.name,
                styleOverride = NarrativeStyle.DIARY.name,
                preferKeepVoice = false
            )
        )
        val profile = store.computeProfile()
        assertTrue(profile.canApplyToProject)
        assertEquals(PacePreference.CINEMATIC, profile.pace)
        assertEquals(ColorLutPreset.CLEAN_PORTRAIT, profile.preferredLut)
        assertEquals(NarrativeStyle.DIARY, profile.preferredNarrativeStyle)
        assertEquals(0, profile.voiceRetainPercent)

        val mod = store.computeModulation()
        assertTrue(mod.applied)
        assertEquals(5_200L, mod.targetClipMs)
        assertTrue(mod.voiceWeightBonus < 0f)
        assertTrue(mod.explanationBanner.contains("手动风格覆盖"))
    }

    @Test
    fun `manual overrides take priority over observed history`() {
        val store = StyleDnaStore()
        repeat(3) { store.recordObservation(obs(avgSec = 2.0f, lut = ColorLutPreset.CAFE_WARM.name)) }
        store.updateOverrides(StyleDnaOverrides(paceOverride = PacePreference.BALANCED, lutOverride = ColorLutPreset.FILM_DAILY.name))
        val profile = store.computeProfile()
        assertEquals(PacePreference.BALANCED, profile.pace)
        assertEquals(ColorLutPreset.FILM_DAILY, profile.preferredLut)
        assertTrue(profile.evidenceLines.any { it.contains("手动覆盖") })
    }

    @Test
    fun `observation buffer caps at max observations`() {
        val store = StyleDnaStore()
        for (i in 1..55) {
            store.recordObservation(obs(projectId = i.toLong(), avgSec = if (i <= 20) 1.5f else 5.0f))
        }
        val snap = store.snapshot()
        assertEquals(StyleDnaEngineInfo.MAX_OBSERVATIONS, snap.observations.size)
        assertEquals(16L, snap.observations.first().projectId)
        assertEquals(55L, snap.observations.last().projectId)
    }

    @Test
    fun `extreme numeric inputs are safely clamped`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(avgSec = -5f, voiceRatio = 2.5f))
        store.recordObservation(obs(avgSec = 100f, voiceRatio = -1f))
        val snap = store.snapshot()
        assertEquals(0.4f, snap.observations[0].avgClipDurationSec, 0.001f)
        assertEquals(1.0f, snap.observations[0].voiceRetainRatio, 0.001f)
        assertEquals(60f, snap.observations[1].avgClipDurationSec, 0.001f)
        assertEquals(0f, snap.observations[1].voiceRetainRatio, 0.001f)
    }

    @Test
    fun `json roundtrip preserves observations and overrides`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(projectId = 7L, ts = 999L, avgSec = 3.2f, stance = "GUIDE", demo = true))
        store.recordObservation(obs(projectId = 8L, ts = 1001L, avgSec = 3.6f, lut = ColorLutPreset.FILM_DAILY.name))
        store.updateOverrides(
            StyleDnaOverrides(
                enabled = true,
                autoApplyEnabled = false,
                paceOverride = PacePreference.FAST,
                lutOverride = ColorLutPreset.CYBER_NIGHT.name,
                styleOverride = NarrativeStyle.HUMOR.name,
                preferKeepVoice = true
            )
        )
        val encoded = store.encodeJson()

        val restored = StyleDnaStore()
        restored.decodeAndRestore(encoded)
        val p = restored.computeProfile()
        assertEquals(2, p.sampleCount)
        assertEquals(1, p.demoSampleCount)
        assertFalse(p.overrides.autoApplyEnabled)
        assertEquals(PacePreference.FAST, p.overrides.paceOverride)
        assertEquals(ColorLutPreset.CYBER_NIGHT.name, p.overrides.lutOverride)
        assertEquals(NarrativeStyle.HUMOR.name, p.overrides.styleOverride)
        assertEquals(true, p.overrides.preferKeepVoice)
    }

    @Test
    fun `corrupt json resets cleanly without throwing`() {
        val store = StyleDnaStore()
        store.recordObservation(obs())
        store.decodeAndRestore("{not-valid-json")
        assertEquals(0, store.snapshot().observations.size)
        assertTrue(store.snapshot().overrides.enabled)
    }

    @Test
    fun `clear removes all observations and resets overrides`() {
        val store = StyleDnaStore()
        store.recordObservation(obs())
        store.recordObservation(obs())
        store.updateOverrides(StyleDnaOverrides(enabled = false, paceOverride = PacePreference.CINEMATIC))
        store.clear()
        val profile = store.computeProfile()
        assertEquals(0, profile.sampleCount)
        assertTrue(profile.overrides.enabled)
        assertNull(profile.overrides.paceOverride)
    }

    @Test
    fun `low voice retain ratio yields negative bonus`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(voiceRatio = 0.1f))
        store.recordObservation(obs(voiceRatio = 0.2f))
        val mod = store.computeModulation()
        assertTrue(mod.applied)
        assertTrue(mod.voiceWeightBonus < 0f)
    }

    @Test
    fun `neutral voice retain ratio yields zero bonus`() {
        val store = StyleDnaStore()
        store.recordObservation(obs(voiceRatio = 0.5f))
        store.recordObservation(obs(voiceRatio = 0.5f))
        val mod = store.computeModulation()
        assertTrue(mod.applied)
        assertEquals(0f, mod.voiceWeightBonus, 0.001f)
    }

    @Test
    fun `honesty engine label clearly states non AI rule based local stats`() {
        assertTrue(StyleDnaEngineInfo.ENGINE_LABEL.contains("非 AI 模型"))
        assertTrue(StyleDnaEngineInfo.ENGINE_LABEL.contains("仅存本机"))
        val profile = StyleDnaStore().computeProfile()
        assertNotNull(profile.engineLabel)
        assertTrue(profile.engineLabel.contains("非 AI 模型"))
    }
}
