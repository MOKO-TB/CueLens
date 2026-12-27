package com.cuelens.app

import com.cuelens.app.cloud.OverlayTimebase
import com.cuelens.app.data.SubtitleCueEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 任务卡 11（v0.17.1 集成修复）· 导出叠层时间基换算回归。
 *
 * Media3 Transformer 传给叠层的 presentationTimeUs 是合成时间线全局时间（实测日志：第 3 段起帧时间戳从
 * 8.38s 起、第 4 段从 12.55s 起），而逐句字幕、动效卡片、限时脱敏框、路人脱敏、转场与片头/片尾卡片按
 * 片段局部时间定义。本测试锁定「全局 → 片段局部 → 原片时间」的换算与字幕句匹配，防止第 2 段起叠层错位。
 */
class OverlayTimebaseTest {

    @Test
    fun globalPresentationTimeIsConvertedToClipLocalTime() {
        // 第 1 段：全局时间 == 局部时间
        assertEquals(150_000L, OverlayTimebase.clipLocalUs(150_000L, clipGlobalStartMs = 0L))
        // 第 3 段从 8s 开始：全局 8.5s 对应局部 0.5s（修复前被当成 8.5s 导致卡片/字幕全部隐藏）
        assertEquals(500_000L, OverlayTimebase.clipLocalUs(8_500_000L, clipGlobalStartMs = 8_000L))
        // 第 4 段从 12s 开始：全局 12.5s 对应局部 0.5s
        assertEquals(500_000L, OverlayTimebase.clipLocalUs(12_500_000L, clipGlobalStartMs = 12_000L))
        // 起点之前 / 负偏移安全夹取到 0，不产生负时间
        assertEquals(0L, OverlayTimebase.clipLocalUs(7_900_000L, clipGlobalStartMs = 8_000L))
        assertEquals(300_000L, OverlayTimebase.clipLocalUs(300_000L, clipGlobalStartMs = -5L))
    }

    @Test
    fun sourceTimeAddsTrimStartAfterRemovingGlobalOffset() {
        // 第 6 段（重复引用，裁剪 500–2500ms）从全局 20s 开始：全局 21.206s → 局部 1206ms → 原片 1706ms
        assertEquals(1_706L, OverlayTimebase.sourceTimeMs(21_206_000L, clipGlobalStartMs = 20_000L, trimStartMs = 500L))
        // 裁剪片段未裁剪时原片时间 == 局部时间
        assertEquals(500L, OverlayTimebase.sourceTimeMs(12_500_000L, clipGlobalStartMs = 12_000L, trimStartMs = 0L))
    }

    @Test
    fun timedSubtitleCuesMatchOnLaterClips() {
        // 第 4 段（从 12s 开始）逐句字幕 0–2000ms：全局 12.5s 应命中；全局 14.1s 超出范围不命中
        val clip4Cues = listOf(cue(0L, 2_000L, "拉花轮廓清楚"))
        assertEquals(0, OverlayTimebase.activeCueIndex(clip4Cues, trimStartMs = 0L, clipGlobalStartMs = 12_000L, presentationTimeUs = 12_500_000L))
        assertEquals(0, OverlayTimebase.activeCueIndex(clip4Cues, trimStartMs = 0L, clipGlobalStartMs = 12_000L, presentationTimeUs = 13_999_000L))
        assertNull(OverlayTimebase.activeCueIndex(clip4Cues, trimStartMs = 0L, clipGlobalStartMs = 12_000L, presentationTimeUs = 14_100_000L))
        // 修复前口径（直接把全局时间当局部）：12.5s 远超 2000ms → 必然漏字幕
        assertNull(OverlayTimebase.activeCueIndex(clip4Cues, trimStartMs = 0L, clipGlobalStartMs = 0L, presentationTimeUs = 12_500_000L))

        // 第 5 段（从 16s 开始）两句字幕：0–2600 / 2700–4000
        val clip5Cues = listOf(cue(0L, 2_600L, "这杯拿铁18元，奶泡比较细"), cue(2_700L, 4_000L, "窗边光线很舒服"))
        assertEquals(0, OverlayTimebase.activeCueIndex(clip5Cues, 0L, 16_000L, 16_500_000L))
        assertEquals(1, OverlayTimebase.activeCueIndex(clip5Cues, 0L, 16_000L, 18_800_000L))
        // 最后一句包含结束时刻（与原实现一致），句间空档不命中
        assertEquals(1, OverlayTimebase.activeCueIndex(clip5Cues, 0L, 16_000L, 20_000_000L))
        assertNull(OverlayTimebase.activeCueIndex(clip5Cues, 0L, 16_000L, 18_650_000L))
        // 超出片段末尾（全局 20.5s）不命中
        assertNull(OverlayTimebase.activeCueIndex(clip5Cues, 0L, 16_000L, 20_500_000L))
    }

    @Test
    fun timedSubtitleCuesRespectTrimStartOnNonFirstClip() {
        // 裁剪 500ms 的片段从全局 4s 开始：原片 0–1000ms 的字幕只在局部 0–500ms（全局 4.0–4.5s）生效
        val cues = listOf(cue(0L, 1_000L, "裁剪后前半句"))
        assertEquals(0, OverlayTimebase.activeCueIndex(cues, trimStartMs = 500L, clipGlobalStartMs = 4_000L, presentationTimeUs = 4_300_000L))
        assertNull(OverlayTimebase.activeCueIndex(cues, trimStartMs = 500L, clipGlobalStartMs = 4_000L, presentationTimeUs = 4_800_000L))
        assertNull(OverlayTimebase.activeCueIndex(emptyList(), 0L, 0L, 100_000L))
    }

    private fun cue(startMs: Long, endMs: Long, text: String) = SubtitleCueEntity(
        id = 0L, projectId = 1L, clipId = 1L, startMs = startMs, endMs = endMs, textZh = text, textEn = ""
    )
}
