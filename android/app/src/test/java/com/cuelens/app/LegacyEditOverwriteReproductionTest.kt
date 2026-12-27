package com.cuelens.app

import com.cuelens.app.cloud.NarrativePlannerClient
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.FactCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 任务卡 01「先复现再修复」的修复前复现用例。
 *
 * 这些断言描述的是 v0.17.0 基线中可由纯逻辑直接观察到的缺陷：
 * 1. 事实抽取按「类别 + 原文」全局去重，忽略来源片段：两个片段都说到 18 元时只保留第一条，
 *    后续事实更新也就无法按「来源片段」判断是否同一证据；
 * 2. 后台听写只把 voiceNote 作为抽取输入（不传字幕时间轴），只存在于字幕里的事实会在刷新时丢失；
 * 3. 补拍任务只保存在 ViewModel 内存中，原时间线变化后 [GuidedReshoot.position] 直接返回 null，
 *    没有可持久化的恢复记录，也没有重新选位置的数据模型。
 *
 * 修复后前两条应改为通过（见 EditProtectionRegressionTest / FactReconciliationTest），
 * 本文件保留最小复现对照，其中修复前失败的用例在修复后全部通过。
 */
class LegacyEditOverwriteReproductionTest {

    private fun clip(id: Long, voiceNote: String = "") = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/repro_clip_$id.mp4",
        durationMs = 5_000L,
        shotType = "TALKING",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        voiceNote = voiceNote
    )

    @Test
    fun factsFromTwoClipsWithTheSamePriceKeepBothSources() {
        val facts = NarrativePlannerClient.extractFactsFromNotes(
            listOf(clip(1L, "拿铁18元"), clip(2L, "美式18元"))
        )
        assertEquals(2, facts.count { it.category == FactCategory.PRICE && it.extractedValue == "18元" })
        assertEquals(setOf(1L, 2L), facts.filter { it.category == FactCategory.PRICE }.mapNotNull { it.sourceClipId }.toSet())
    }

    @Test
    fun factsOnlyInSubtitleCuesSurviveWhenCuesArePassed() {
        val facts = NarrativePlannerClient.extractFactsFromNotes(
            listOf(clip(3L)),
            listOf(
                com.cuelens.app.data.SubtitleCueEntity(
                    projectId = 1L, clipId = 3L, startMs = 0L, endMs = 1500L, textZh = "这杯拿铁18元"
                )
            )
        )
        assertTrue(facts.any { it.category == FactCategory.PRICE && it.extractedValue == "18元" && it.sourceClipId == 3L })
    }
}
