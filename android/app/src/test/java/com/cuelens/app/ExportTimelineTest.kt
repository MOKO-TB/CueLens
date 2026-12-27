package com.cuelens.app

import com.cuelens.app.cloud.ExportTimeline
import com.cuelens.app.cloud.SubtitleExporter
import com.cuelens.app.cloud.readingTimeline
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.quote.QuotePictureEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P01 回归：导出时间线必须使用「有效源窗口 + 真实媒体时长」的统一口径。
 *
 * 旧 S06 A 组：数据库把两段演示片段记为 4178/4187 ms，但源媒体实际只有 4128/4136 ms；
 * 旧导出器视频按真实素材播到 18.264 s，静音补位却按数据库名义时长补到 18.365 s，尾部多出约 103 ms 静音。
 * 旧 S06 15 秒保护版：相机的数据库时长为 5131 ms，源容器实际 5197 ms；旧导出器因 trimEnd == durationMs
 * 不裁剪而多播 66 ms 尾部。本测试先于导出器修复编写，用于锁定这两类缺陷。
 */
class ExportTimelineTest {

    private fun clip(
        id: Long,
        durationMs: Long,
        order: Int,
        trimStartMs: Long = 0L,
        trimEndMs: Long = 0L,
        speed: Float = 1.0f,
        path: String = "/tmp/clip_$id.mp4"
    ) = ClipEntity(
        id = id, projectId = 1, filePath = path, durationMs = durationMs,
        shotType = "", sharpnessScore = 0, exposureScore = 0, stabilityScore = 0, engineTag = "",
        timelineOrder = order, includeInEdit = true, trimStartMs = trimStartMs,
        trimEndMs = trimEndMs, speed = speed
    )

    // S06 A / D 夹具：主片 10 s + 两段 640x360 演示片段（数据库名义 4178/4187，实际媒体 4128/4136）
    private val main = clip(12, 10_000, 0)
    private val demoA = clip(13, 4_178, 1)
    private val demoB = clip(14, 4_187, 2)
    private val actualDurations = mapOf(12L to 10_000L, 13L to 4_128L, 14L to 4_136L)

    @Test
    fun mixedDemoClipsUseActualMediaDurationInsteadOfStaleMetadata() {
        val slots = ExportTimeline.timeline(listOf(main, demoA, demoB), actualDurations)
        assertEquals(listOf(10_000L, 4_128L, 4_136L), slots.map { it.playDurationMs })
        assertEquals(listOf(0L, 10_000L, 14_128L), slots.map { it.globalStartMs })
        assertEquals(listOf(10_000L, 14_128L, 18_264L), slots.map { it.globalEndMs })
        assertEquals(18_264L, ExportTimeline.totalPlayDurationMs(slots))
        // 有效终点等于真实媒体终点，不需要再对 Media3 设置裁剪
        assertFalse(slots[1].source.needsMediaClip(demoA))
        assertFalse(slots[2].source.needsMediaClip(demoB))
        assertTrue(slots[1].source.endMs == 4_128L)
        assertTrue(slots[2].source.endMs == 4_136L)
    }

    @Test
    fun silentPaddingMatchesVideoPlayDurationForAudioLessDemoClips() {
        // 两段演示片段无音轨：补位长度必须等于各自视频输出时长，而不是数据库名义 4178/4187
        val plan = ExportTimeline.silentPaddingPlan(listOf(main, demoA, demoB), actualDurations) { it.id == main.id }
        assertEquals(4_136L, plan.maxSilentClipMs)
        assertEquals(mapOf(13L to 4_128L, 14L to 4_136L), plan.paddingMsByClipId)
        val slots = ExportTimeline.timeline(listOf(main, demoA, demoB), actualDurations)
        // 音频序列总长（主片 10 s + 两段补位）= 视频时间线总长 18.264 s
        val audioTotal = slots.filter { it.clip.id == main.id }.sumOf { it.playDurationMs } +
            plan.paddingMsByClipId.values.sum()
        assertEquals(18_264L, audioTotal)
        assertEquals(ExportTimeline.totalPlayDurationMs(slots), audioTotal)
    }

    @Test
    fun missingActualProbeFallsBackToStoredNominalDurations() {
        val slots = ExportTimeline.timeline(listOf(main, demoA, demoB))
        assertEquals(listOf(10_000L, 4_178L, 4_187L), slots.map { it.playDurationMs })
        assertEquals(18_365L, ExportTimeline.totalPlayDurationMs(slots))
        assertFalse(slots[1].source.needsMediaClip(demoA))
    }

    @Test
    fun cameraClipLongerThanNominalIsClippedToStoredTimeline() {
        // S06 15 秒保护版相机片段：数据库 5131 ms，源容器 5197 ms（视频轨 5164.5 ms）
        val camera = clip(30, 5_131, 1, trimStartMs = 0, trimEndMs = 5_131)
        val span = ExportTimeline.sourceSpan(camera, actualSourceDurationMs = 5_197L)
        assertEquals(0L, span.startMs)
        assertEquals(5_131L, span.endMs)
        assertEquals(5_131L, ExportTimeline.playDurationMs(span, 1.0f))
        assertTrue("名义终点小于真实容器时必须设置裁剪，否则会多播 66 ms", span.needsMediaClip(camera))
    }

    @Test
    fun fullClipEqualToActualNeedsNoMediaClipButTrimmedClipDoes() {
        val full = clip(1, 10_000, 0)
        val fullSpan = ExportTimeline.sourceSpan(full, actualSourceDurationMs = 10_000L)
        assertEquals(10_000L, fullSpan.endMs)
        assertFalse(fullSpan.needsMediaClip(full))

        val trimmed = clip(2, 10_000, 1, trimStartMs = 0, trimEndMs = 3_869)
        val trimmedSpan = ExportTimeline.sourceSpan(trimmed, actualSourceDurationMs = 10_000L)
        assertEquals(3_869L, trimmedSpan.endMs)
        assertTrue(trimmedSpan.needsMediaClip(trimmed))

        val offset = clip(3, 20_000, 2, trimStartMs = 8_000, trimEndMs = 14_000)
        val offsetSpan = ExportTimeline.sourceSpan(offset, actualSourceDurationMs = 20_000L)
        assertEquals(8_000L, offsetSpan.startMs)
        assertEquals(14_000L, offsetSpan.endMs)
        assertTrue(offsetSpan.needsMediaClip(offset))
    }

    @Test
    fun protectedFifteenSecondVersionHasNoTailOverrun() {
        val quote = clip(7, 20_000, 0, trimStartMs = 8_000, trimEndMs = 14_000)
        val camera = clip(30, 5_131, 1, trimStartMs = 0, trimEndMs = 5_131)
        val opening = clip(6, 10_000, 2, trimStartMs = 0, trimEndMs = 3_869)
        val actual = mapOf(7L to 20_000L, 30L to 5_197L, 6L to 10_000L)
        val slots = ExportTimeline.timeline(listOf(quote, camera, opening), actual)
        assertEquals(listOf(6_000L, 5_131L, 3_869L), slots.map { it.playDurationMs })
        assertEquals(listOf(0L, 6_000L, 11_131L), slots.map { it.globalStartMs })
        assertEquals(15_000L, ExportTimeline.totalPlayDurationMs(slots))
        assertTrue("相机片段必须裁到 5.131 s，避免旧 +97.3 ms 尾部", slots[1].source.needsMediaClip(camera))
        assertTrue(slots[2].source.needsMediaClip(opening))
        assertTrue(slots[0].source.needsMediaClip(quote))
    }

    @Test
    fun ordinaryFifteenSecondDraftHonorsCameraTrim() {
        // 普通短版：相机 0–5131 + 开场 0–9869（无换画面，走 LocalTimelineExporter）
        val camera = clip(30, 5_131, 0, trimStartMs = 0, trimEndMs = 5_131)
        val opening = clip(6, 10_000, 1, trimStartMs = 0, trimEndMs = 9_869)
        val slots = ExportTimeline.timeline(listOf(camera, opening), mapOf(30L to 5_197L, 6L to 10_000L))
        assertEquals(listOf(5_131L, 9_869L), slots.map { it.playDurationMs })
        assertEquals(15_000L, ExportTimeline.totalPlayDurationMs(slots))
        assertTrue(slots[0].source.needsMediaClip(camera))
        assertTrue(slots[1].source.needsMediaClip(opening))
    }

    @Test
    fun speedTimelineStaysAlignedWithSubtitleExportExampleFromBaseline() {
        // B 基线 SubtitleReadingTest 的字幕例子：clip#7 源 1000–5500 @1.5x，随后 clip#9 @0.5x
        val fast = clip(7, 6_000, 0, trimStartMs = 1_000, trimEndMs = 5_500, speed = 1.5f)
        val slow = clip(9, 6_000, 1, speed = 0.5f).copy(subtitleDraft = "下一段")
        val clips = listOf(fast, slow)
        val slots = ExportTimeline.timeline(clips, mapOf(7L to 6_000L, 9L to 6_000L))
        assertEquals(listOf(3_000L, 12_000L), slots.map { it.playDurationMs })
        assertEquals(listOf(0L, 3_000L), slots.map { it.globalStartMs })
        assertEquals(listOf(3_000L, 15_000L), slots.map { it.globalEndMs })

        // 与 SRT/ASS 的字幕外挂时间线（QuotePictureEngine.timelineWindows）完全一致
        val windows = QuotePictureEngine.timelineWindows(clips)
        assertEquals(windows.map { it.globalStartMs }, slots.map { it.globalStartMs })
        assertEquals(windows.map { it.globalEndMs }, slots.map { it.globalEndMs })

        val cue = SubtitleCueEntity(projectId = 1, clipId = 7, startMs = 2_500, endMs = 6_500, textZh = "原句", textEn = "Line")
        val srt = SubtitleExporter.generateSrt(clips, listOf(cue))
        assertTrue(srt.contains("00:00:01,000 --> 00:00:03,000"))
        assertTrue(srt.contains("00:00:03,000 --> 00:00:15,000"))
        val ass = SubtitleExporter.generateAss(clips, subtitleCues = listOf(cue))
        assertTrue(ass.contains("0:00:01.00,0:00:03.00"))
        assertTrue(ass.contains("0:00:03.00,0:00:15.00"))

        // 叠加层按源时间换回成片时间：与 SRT 行相同
        val lines = readingTimeline(clips, listOf(cue))
        assertEquals(listOf(1_000L, 3_000L), lines.map { it.startMs })
        assertEquals(listOf(3_000L, 15_000L), lines.map { it.endMs })
        assertEquals(1_000L, slots[0].sourceToGlobalMs(2_500))
        assertEquals(3_000L, slots[0].sourceToGlobalMs(5_500))
        assertEquals(3_500L, slots[1].sourceToGlobalMs(250))
    }

    @Test
    fun fractionalSpeedTruncationAccumulatesIdenticallyWithSubtitleTimeline() {
        // 1.3x 非整数倍速：每个片段 (span/speed).toLong() 向下取整，多段累计必须与字幕时间线一致
        val clips = listOf(
            clip(1, 3_000, 0, trimStartMs = 0, trimEndMs = 3_000, speed = 1.3f),
            clip(2, 4_001, 1, speed = 1.3f),
            clip(3, 2_999, 2, speed = 1.7f)
        )
        val actual = clips.associate { it.id to it.durationMs }
        val slots = ExportTimeline.timeline(clips, actual)
        val windows = QuotePictureEngine.timelineWindows(clips)
        assertEquals(windows.map { it.globalStartMs }, slots.map { it.globalStartMs })
        assertEquals(windows.map { it.globalEndMs }, slots.map { it.globalEndMs })
        assertEquals(listOf(2_307L, 3_077L, 1_764L), slots.map { it.playDurationMs })
        assertEquals(7_148L, ExportTimeline.totalPlayDurationMs(slots))
    }
}
