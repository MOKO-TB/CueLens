package com.cuelens.app

import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.preset.RecipePresetCodec
import com.cuelens.app.refstyle.RefFrameSample
import com.cuelens.app.refstyle.RefShotCut
import com.cuelens.app.refstyle.ReferenceAudioStats
import com.cuelens.app.refstyle.ReferenceColorStats
import com.cuelens.app.refstyle.ReferenceRhythmStats
import com.cuelens.app.refstyle.ReferenceStyleAnalyzer
import com.cuelens.app.refstyle.toRecipePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 参考片风格临摹：纯 Kotlin 分析 / 映射引擎单测（全部合成数据，零 Android 依赖）。
 */
class ReferenceStyleAnalyzerTest {

    // ------------------------------------------------------------------
    // 合成数据工具
    // ------------------------------------------------------------------

    /** 集中在单个 bin 的归一化直方图。 */
    private fun histAt(bin: Int): List<Float> =
        List(ReferenceStyleAnalyzer.HIST_BINS) { if (it == bin) 1f else 0f }

    /** bin2 与 bin12 的混合直方图（frac 为 bin12 占比），用于合成渐变叠化。 */
    private fun mixHist(frac: Float): List<Float> =
        List(ReferenceStyleAnalyzer.HIST_BINS) {
            when (it) {
                2 -> 1f - frac
                12 -> frac
                else -> 0f
            }
        }

    private fun sample(
        timeMs: Long,
        luma: Float = 128f,
        warm: Float = 0f,
        sat: Float = 0.2f,
        motion: Float = 0f,
        centroid: Float = 0.5f,
        hist: List<Float> = histAt(8)
    ) = RefFrameSample(timeMs, luma, warm, sat, hist, motion, centroid)

    private fun rhythm(
        durationMs: Long = 30_000L,
        avgShotMs: Long = 3000L,
        hard: Int = 8,
        dissolve: Int = 2
    ): ReferenceRhythmStats {
        val cuts = hard + dissolve
        return ReferenceRhythmStats(
            durationMs = durationMs,
            shotCount = cuts + 1,
            avgShotMs = avgShotMs,
            cutsPerMinute = cuts * 60_000f / durationMs,
            hardCutCount = hard,
            dissolveCount = dissolve,
            transitionRatio = if (cuts == 0) 0f else dissolve.toFloat() / cuts
        )
    }

    private fun color(luma: Float = 128f, warm: Float = 0f, sat: Float = 0.2f, contrast: Float = 0.1f) =
        ReferenceColorStats(luma, warm, sat, contrast, "合成")

    private fun audio(hasAudio: Boolean = true, bpm: Int = 100, density: Float = 100f, beats: Int = 50) =
        ReferenceAudioStats(hasAudio, bpm, density, beats)

    private fun argb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    // ------------------------------------------------------------------
    // 帧统计
    // ------------------------------------------------------------------

    @Test
    fun frameStats_uniformWarmPixels() {
        val pixels = IntArray(8 * 4) { argb(200, 150, 100) }
        val (s, luma) = ReferenceStyleAnalyzer.frameSampleFromPixels(0L, pixels, 8, 4, null)
        val expectedLuma = 0.299f * 200 + 0.587f * 150 + 0.114f * 100
        assertEquals(expectedLuma, s.meanLuma, 0.5f)
        assertEquals((200 - 100) / 255f, s.warmBias, 0.01f)
        assertEquals(0.5f, s.saturation, 0.01f)
        assertEquals(1f, s.lumaHistogram.sum(), 0.001f)
        assertEquals(0f, s.motionEnergy, 0f)
        assertEquals(8 * 4, luma.size)
    }

    @Test
    fun frameStats_motionEnergyFromPrevLuma() {
        val dark = IntArray(4 * 4) { argb(20, 20, 20) }
        val bright = IntArray(4 * 4) { argb(220, 220, 220) }
        val (_, luma1) = ReferenceStyleAnalyzer.frameSampleFromPixels(0L, dark, 4, 4, null)
        val (s2, _) = ReferenceStyleAnalyzer.frameSampleFromPixels(250L, bright, 4, 4, luma1)
        assertTrue("亮度突变应产生运动能量", s2.motionEnergy > 0.5f)
    }

    @Test
    fun frameStats_centroidShiftsToBrightSide() {
        // 左半亮 / 右半暗 → 质心偏左
        val pixels = IntArray(8 * 2) { i -> if (i % 8 < 4) argb(255, 255, 255) else argb(0, 0, 0) }
        val (s, _) = ReferenceStyleAnalyzer.frameSampleFromPixels(0L, pixels, 8, 2, null)
        assertTrue("质心应偏左 (${s.centroidX})", s.centroidX < 0.4f)
    }

    @Test
    fun histogramDistance_identityDisjointAndMismatch() {
        assertEquals(0f, ReferenceStyleAnalyzer.histogramDistance(histAt(3), histAt(3)), 1e-6f)
        assertEquals(1f, ReferenceStyleAnalyzer.histogramDistance(histAt(2), histAt(12)), 1e-6f)
        assertEquals(0f, ReferenceStyleAnalyzer.histogramDistance(histAt(2), emptyList()), 0f)
        assertEquals(0.15f, ReferenceStyleAnalyzer.histogramDistance(mixHist(0.3f), mixHist(0.45f)), 0.001f)
    }

    // ------------------------------------------------------------------
    // 镜头切分
    // ------------------------------------------------------------------

    @Test
    fun detectCuts_emptyOrSingleSample() {
        assertTrue(ReferenceStyleAnalyzer.detectCuts(emptyList()).isEmpty())
        assertTrue(ReferenceStyleAnalyzer.detectCuts(listOf(sample(0L))).isEmpty())
    }

    @Test
    fun detectCuts_singleHardCut() {
        val samples = (0 until 10).map { i ->
            sample(i * 500L, hist = if (i < 5) histAt(2) else histAt(12))
        }
        val cuts = ReferenceStyleAnalyzer.detectCuts(samples)
        assertEquals(1, cuts.size)
        assertFalse(cuts[0].isDissolve)
        assertEquals(2500L, cuts[0].timeMs)
    }

    @Test
    fun detectCuts_multipleHardCuts() {
        val samples = (0 until 12).map { i ->
            sample(i * 500L, hist = histAt(if (i / 4 % 2 == 0) 2 else 12))
        }
        val cuts = ReferenceStyleAnalyzer.detectCuts(samples)
        assertEquals(2, cuts.size)
        assertTrue(cuts.all { !it.isDissolve })
    }

    @Test
    fun detectCuts_mergesCutsCloserThanMinShot() {
        val samples = listOf(
            sample(0L, hist = histAt(2)),
            sample(100L, hist = histAt(12)),
            sample(200L, hist = histAt(2)),
            sample(3000L, hist = histAt(2))
        )
        val cuts = ReferenceStyleAnalyzer.detectCuts(samples)
        assertEquals("过近切点应合并", 1, cuts.size)
        assertEquals(100L, cuts[0].timeMs)
    }

    @Test
    fun detectCuts_gradualDissolve() {
        // 连续 5 帧每步 0.15 的渐变（累计 0.75 ≥ 0.32）→ 1 个叠化切点
        val samples = (0 until 10).map { i ->
            val frac = when (i) {
                0, 1, 2 -> 0f
                3 -> 0.15f
                4 -> 0.30f
                5 -> 0.45f
                6 -> 0.60f
                7 -> 0.75f
                else -> 0.75f
            }
            sample(i * 500L, hist = mixHist(frac))
        }
        val cuts = ReferenceStyleAnalyzer.detectCuts(samples)
        assertEquals(1, cuts.size)
        assertTrue("渐变应判为叠化", cuts[0].isDissolve)
    }

    @Test
    fun detectCuts_smallNoiseIgnored() {
        val samples = (0 until 10).map { i ->
            sample(i * 500L, hist = mixHist(if (i % 2 == 0) 0.20f else 0.24f))
        }
        assertTrue("低于叠化阈值的抖动不应产生切点", ReferenceStyleAnalyzer.detectCuts(samples).isEmpty())
    }

    // ------------------------------------------------------------------
    // 节奏 / 颜色 / 运动统计
    // ------------------------------------------------------------------

    @Test
    fun rhythm_noCuts() {
        val r = ReferenceStyleAnalyzer.summarizeRhythm(20_000L, emptyList())
        assertEquals(1, r.shotCount)
        assertEquals(20_000L, r.avgShotMs)
        assertEquals(0f, r.cutsPerMinute, 0f)
        assertEquals(0f, r.transitionRatio, 0f)
    }

    @Test
    fun rhythm_withCuts() {
        val cuts = listOf(RefShotCut(5000L, false), RefShotCut(10_000L, true), RefShotCut(15_000L, false))
        val r = ReferenceStyleAnalyzer.summarizeRhythm(20_000L, cuts)
        assertEquals(4, r.shotCount)
        assertEquals(5000L, r.avgShotMs)
        assertEquals(9f, r.cutsPerMinute, 0.01f)
        assertEquals(2, r.hardCutCount)
        assertEquals(1, r.dissolveCount)
        assertEquals(1f / 3f, r.transitionRatio, 0.001f)
    }

    @Test
    fun color_emptySamplesDefaults() {
        val c = ReferenceStyleAnalyzer.summarizeColor(emptyList())
        assertEquals(128f, c.meanLuma, 0f)
        assertEquals("中性 · 中等", c.toneLabel)
    }

    @Test
    fun color_warmBrightLabel() {
        val samples = listOf(sample(0L, luma = 180f, warm = 0.10f), sample(500L, luma = 170f, warm = 0.08f))
        val c = ReferenceStyleAnalyzer.summarizeColor(samples)
        assertEquals("暖调 · 明亮", c.toneLabel)
        assertEquals(0.09f, c.warmBias, 0.001f)
    }

    @Test
    fun color_contrastFromLumaVariance() {
        val flat = ReferenceStyleAnalyzer.summarizeColor(listOf(sample(0L, luma = 120f), sample(500L, luma = 122f)))
        val varied = ReferenceStyleAnalyzer.summarizeColor(listOf(sample(0L, luma = 40f), sample(500L, luma = 220f)))
        assertTrue(varied.contrast > flat.contrast)
        assertTrue(varied.contrast <= 1f)
    }

    @Test
    fun motion_staticIsStable() {
        val samples = (0 until 6).map { sample(it * 500L, motion = 0.01f) }
        val m = ReferenceStyleAnalyzer.summarizeMotion(samples, emptyList())
        assertEquals("平稳固定", m.tendencyLabel)
    }

    @Test
    fun motion_highEnergyIsHandheld() {
        val samples = (0 until 6).map { sample(it * 500L, motion = 0.15f) }
        val m = ReferenceStyleAnalyzer.summarizeMotion(samples, emptyList())
        assertEquals("手持动感", m.tendencyLabel)
    }

    @Test
    fun motion_centroidDriftIsPan() {
        val samples = (0 until 6).map { sample(it * 500L, motion = 0.02f, centroid = 0.4f + it * 0.03f) }
        val m = ReferenceStyleAnalyzer.summarizeMotion(samples, emptyList())
        assertEquals("缓慢右移", m.tendencyLabel)
        assertTrue(m.panBias > 0f)
    }

    @Test
    fun motion_cutAdjacentDeltasExcluded() {
        // 切点处质心跳变不应计入平移倾向
        val samples = listOf(
            sample(0L, centroid = 0.5f),
            sample(500L, centroid = 0.5f),
            sample(1000L, centroid = 0.9f),
            sample(1500L, centroid = 0.9f)
        )
        val cuts = listOf(RefShotCut(1000L, false))
        val m = ReferenceStyleAnalyzer.summarizeMotion(samples, cuts)
        assertEquals(0f, m.panBias, 1e-6f)
    }

    // ------------------------------------------------------------------
    // 特征 → 配方映射
    // ------------------------------------------------------------------

    @Test
    fun lut_darkCoolMapsCyberNight() {
        val (lut, basis) = ReferenceStyleAnalyzer.mapColorLut(color(luma = 60f, warm = -0.08f))
        assertEquals(ColorLutPreset.CYBER_NIGHT.name, lut)
        assertTrue(basis.contains("赛博夜景"))
    }

    @Test
    fun lut_warmMapsCafeWarm() {
        val (lut, _) = ReferenceStyleAnalyzer.mapColorLut(color(luma = 140f, warm = 0.10f))
        assertEquals(ColorLutPreset.CAFE_WARM.name, lut)
    }

    @Test
    fun lut_brightLowSatMapsCleanPortrait() {
        val (lut, _) = ReferenceStyleAnalyzer.mapColorLut(color(luma = 170f, warm = 0f, sat = 0.10f))
        assertEquals(ColorLutPreset.CLEAN_PORTRAIT.name, lut)
    }

    @Test
    fun lut_highContrastMapsFilmDaily() {
        val (lut, _) = ReferenceStyleAnalyzer.mapColorLut(color(luma = 120f, warm = 0f, sat = 0.25f, contrast = 0.30f))
        assertEquals(ColorLutPreset.FILM_DAILY.name, lut)
    }

    @Test
    fun lut_neutralMapsOriginal() {
        val (lut, _) = ReferenceStyleAnalyzer.mapColorLut(color(luma = 120f, warm = 0f, sat = 0.25f, contrast = 0.05f))
        assertEquals(ColorLutPreset.ORIGINAL.name, lut)
    }

    @Test
    fun lut_allOutputsAreValidEnumNames() {
        val grid = listOf(
            color(40f, -0.2f, 0.4f, 0.3f), color(200f, 0.2f, 0.5f, 0.1f),
            color(160f, 0f, 0.05f, 0.05f), color(120f, 0.03f, 0.3f, 0.25f),
            color(100f, 0f, 0.2f, 0.1f)
        )
        grid.forEach { c ->
            val (lut, basis) = ReferenceStyleAnalyzer.mapColorLut(c)
            assertNotNull(ColorLutPreset.valueOf(lut))
            assertTrue(basis.isNotBlank())
        }
    }

    @Test
    fun transition_noCutsKeepsHardCut() {
        val (t, _) = ReferenceStyleAnalyzer.mapTransition(rhythm(hard = 0, dissolve = 0))
        assertEquals(ClipTransition.NONE.name, t)
    }

    @Test
    fun transition_highDissolveRatioMapsCrossDissolve() {
        val (t, _) = ReferenceStyleAnalyzer.mapTransition(rhythm(hard = 4, dissolve = 4))
        assertEquals(ClipTransition.CROSS_DISSOLVE.name, t)
    }

    @Test
    fun transition_longShotsMapFadeBlack() {
        val (t, _) = ReferenceStyleAnalyzer.mapTransition(rhythm(avgShotMs = 8000L, hard = 3, dissolve = 0))
        assertEquals(ClipTransition.FADE_BLACK.name, t)
    }

    @Test
    fun transition_fastHardCutsKeepNone() {
        val (t, _) = ReferenceStyleAnalyzer.mapTransition(rhythm(avgShotMs = 1500L, hard = 10, dissolve = 1))
        assertEquals(ClipTransition.NONE.name, t)
    }

    @Test
    fun bgm_bpmNearestTrack() {
        assertEquals(BgmTrack.CAMPUS_UPBEAT.name, ReferenceStyleAnalyzer.mapBgmTrack(audio(bpm = 118), rhythm()).first)
        assertEquals(BgmTrack.CAFE_LOFI.name, ReferenceStyleAnalyzer.mapBgmTrack(audio(bpm = 97), rhythm()).first)
        assertEquals(BgmTrack.CITY_CHILL.name, ReferenceStyleAnalyzer.mapBgmTrack(audio(bpm = 78), rhythm()).first)
    }

    @Test
    fun bgm_noAudioFallsBackToRhythm() {
        val noAudio = audio(hasAudio = false, bpm = 0)
        assertEquals(BgmTrack.CAMPUS_UPBEAT.name, ReferenceStyleAnalyzer.mapBgmTrack(noAudio, rhythm(avgShotMs = 2000L)).first)
        assertEquals(BgmTrack.CAFE_LOFI.name, ReferenceStyleAnalyzer.mapBgmTrack(noAudio, rhythm(avgShotMs = 4000L)).first)
        assertEquals(BgmTrack.CITY_CHILL.name, ReferenceStyleAnalyzer.mapBgmTrack(noAudio, rhythm(avgShotMs = 8000L)).first)
    }

    @Test
    fun subtitle_mappingBranches() {
        val fast = rhythm(avgShotMs = 1500L)
        val slow = rhythm(avgShotMs = 5000L)
        assertEquals(SubtitleStylePreset.CINEMA_YELLOW.name, ReferenceStyleAnalyzer.mapSubtitleStyle(color(luma = 60f), slow).first)
        assertEquals(SubtitleStylePreset.VARIETY_STROKE.name, ReferenceStyleAnalyzer.mapSubtitleStyle(color(luma = 120f, sat = 0.4f), fast).first)
        assertEquals(SubtitleStylePreset.MINIMAL_WHITE.name, ReferenceStyleAnalyzer.mapSubtitleStyle(color(luma = 170f, sat = 0.1f), slow).first)
        assertEquals(SubtitleStylePreset.CLASSIC_DARK.name, ReferenceStyleAnalyzer.mapSubtitleStyle(color(luma = 120f, sat = 0.25f), slow).first)
    }

    @Test
    fun shotMs_snapsToHalfBeat() {
        // BPM 120 → 半拍 250ms；平均 2400ms → 10 个半拍 = 2500ms
        val snapped = ReferenceStyleAnalyzer.suggestShotMs(rhythm(avgShotMs = 2400L), audio(bpm = 120))
        assertEquals(2500L, snapped)
    }

    @Test
    fun shotMs_noAudioRoundsAndClamps() {
        val noAudio = audio(hasAudio = false, bpm = 0)
        assertEquals(3200L, ReferenceStyleAnalyzer.suggestShotMs(rhythm(avgShotMs = 3240L), noAudio))
        assertEquals(800L, ReferenceStyleAnalyzer.suggestShotMs(rhythm(avgShotMs = 300L), noAudio))
        assertEquals(15_000L, ReferenceStyleAnalyzer.suggestShotMs(rhythm(avgShotMs = 60_000L), noAudio))
    }

    // ------------------------------------------------------------------
    // 报告组装 / 云端标签 / 预设导出
    // ------------------------------------------------------------------

    @Test
    fun buildReport_endToEndSynthetic() {
        // 两段暖调明亮镜头 + 100 BPM 音轨
        val samples = (0 until 12).map { i ->
            sample(
                i * 500L,
                luma = 175f,
                warm = 0.10f,
                sat = 0.35f,
                motion = 0.02f,
                hist = if (i < 6) histAt(10) else histAt(12)
            )
        }
        val report = ReferenceStyleAnalyzer.buildReport(6000L, samples, audio(bpm = 100))
        assertEquals(1, report.rhythm.hardCutCount)
        assertEquals(ColorLutPreset.CAFE_WARM.name, report.recipe.colorLut)
        assertEquals(BgmTrack.CAFE_LOFI.name, report.recipe.bgmTrack)
        assertEquals(ReferenceStyleAnalyzer.ENGINE_EDGE, report.engineLabel)
        assertEquals(ReferenceStyleAnalyzer.TAG_SOURCE_EDGE, report.recipe.tagSource)
        assertTrue(report.basisLines.size >= 6)
        assertNull(report.cloudFallbackNote)
        // 配方全部为合法枚举名
        assertNotNull(ColorLutPreset.valueOf(report.recipe.colorLut))
        assertNotNull(ClipTransition.valueOf(report.recipe.transition))
        assertNotNull(BgmTrack.valueOf(report.recipe.bgmTrack))
        assertNotNull(SubtitleStylePreset.valueOf(report.recipe.subtitleStyle))
        assertTrue(report.recipe.suggestedShotMs in 600L..15_000L)
    }

    @Test
    fun buildReport_noAudioStillProducesValidRecipe() {
        val samples = (0 until 6).map { sample(it * 500L, luma = 60f, warm = -0.1f, hist = histAt(3)) }
        val report = ReferenceStyleAnalyzer.buildReport(3000L, samples, audio(hasAudio = false, bpm = 0))
        assertEquals(ColorLutPreset.CYBER_NIGHT.name, report.recipe.colorLut)
        assertNotNull(BgmTrack.valueOf(report.recipe.bgmTrack))
        assertTrue(report.basisLines.any { it.contains("无音轨") })
    }

    @Test
    fun cloudTags_mergeAndLabelSource() {
        val samples = (0 until 4).map { sample(it * 500L) }
        val base = ReferenceStyleAnalyzer.buildReport(2000L, samples, audio())
        val merged = ReferenceStyleAnalyzer.applyCloudTags(base, listOf("暖调胶片", "夜景霓虹", "暖调胶片"), "glm-4v-flash")
        assertTrue(merged.recipe.styleTags.contains("暖调胶片"))
        assertEquals("云端 VLM (glm-4v-flash)", merged.recipe.tagSource)
        assertTrue(merged.engineLabel.contains("云端 VLM"))
        assertTrue(merged.basisLines.any { it.contains("云端 VLM 关键帧风格标签") })
        assertEquals("去重后标签不重复", merged.recipe.styleTags.size, merged.recipe.styleTags.distinct().size)
        // 空标签不改变报告
        assertEquals(base, ReferenceStyleAnalyzer.applyCloudTags(base, emptyList(), "m"))
    }

    @Test
    fun cloudFallback_keepsEdgeResultAndNotesReason() {
        val samples = (0 until 4).map { sample(it * 500L) }
        val base = ReferenceStyleAnalyzer.buildReport(2000L, samples, audio())
        val fallback = ReferenceStyleAnalyzer.noteCloudFallback(base, "网络异常")
        assertEquals(base.recipe, fallback.recipe)
        assertEquals(base.engineLabel, fallback.engineLabel)
        assertTrue(fallback.cloudFallbackNote!!.contains("网络异常"))
        assertTrue(fallback.cloudFallbackNote!!.contains("回退端侧"))
    }

    @Test
    fun parseCloudTags_validFencedAndInvalid() {
        val tags = ReferenceStyleAnalyzer.parseCloudTags("""{"styleTags": ["暖调胶片", "清新日系", " "]}""")
        assertEquals(listOf("暖调胶片", "清新日系"), tags)
        val fenced = ReferenceStyleAnalyzer.parseCloudTags("```json\n{\"styleTags\": [\"夜景霓虹\"]}\n```")
        assertEquals(listOf("夜景霓虹"), fenced)
        assertTrue(ReferenceStyleAnalyzer.parseCloudTags("not-json").isEmpty())
        assertTrue(ReferenceStyleAnalyzer.parseCloudTags("{\"other\": 1}").isEmpty())
        // 上限 6 个、每个 ≤10 字
        val many = ReferenceStyleAnalyzer.parseCloudTags(
            """{"styleTags": ["一","二","三","四","五","六","七","这是一个超过十个字符的很长标签"]}"""
        )
        assertEquals(6, many.size)
        assertTrue(many.all { it.length <= 10 })
    }

    @Test
    fun toRecipePreset_mapsFieldsAndRoundTrips() {
        val samples = (0 until 6).map { sample(it * 500L, luma = 175f, warm = 0.1f) }
        val report = ReferenceStyleAnalyzer.buildReport(3000L, samples, audio(bpm = 100))
        val preset = report.recipe.toRecipePreset(id = "user_ref_1", name = "临摹配方")
        assertEquals(report.recipe.colorLut, preset.colorLut)
        assertEquals(report.recipe.subtitleStyle, preset.subtitleStyle)
        assertEquals(report.recipe.bgmTrack, preset.bgmTrack)
        assertEquals("ORIGINAL", preset.aspectRatio)
        assertEquals("OFF", preset.ambienceType)
        val decoded = RecipePresetCodec.decodeList(RecipePresetCodec.encodeList(listOf(preset)))
        assertEquals(1, decoded.size)
        assertEquals(preset, decoded[0])
    }
}
