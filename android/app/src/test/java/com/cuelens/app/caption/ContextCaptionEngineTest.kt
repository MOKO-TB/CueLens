package com.cuelens.app.caption

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextCaptionEngineTest {

    private fun clip(id: Long, note: String = "", sub: String = "", subEn: String = "") = ClipEntity(
        id = id,
        projectId = 1L,
        filePath = "/tmp/c$id.mp4",
        durationMs = 3000L,
        shotType = "WIDE",
        sharpnessScore = 80,
        exposureScore = 80,
        stabilityScore = 80,
        engineTag = "test",
        voiceNote = note,
        subtitleDraft = sub,
        subtitleEn = subEn
    )

    @Test
    fun prioritizesVerifiedFactsOverGlossaryAndIgnoresUnverifiedFacts() {
        val facts = listOf(
            FactCheckEntity(id = 1, projectId = 1, category = "饮品", label = "招牌", valueText = "桂花拿铁", verified = true, sourceClipId = 2),
            FactCheckEntity(id = 2, projectId = 1, category = "价格", label = "单价", valueText = "999元", verified = false, sourceClipId = 1)
        )
        val clips = listOf(clip(1, note = "街角咖啡馆打卡"), clip(2, note = "特写"))
        val out = ContextCaptionEngine.extractCandidates(facts, clips, maxCount = 3)
        assertTrue(out.isNotEmpty())
        assertEquals("桂花拿铁", out.first().titleZh)
        assertEquals("OSMANTHUS LATTE", out.first().subtitleEn)
        assertEquals("已核对事实", out.first().sourceLabel)
        assertTrue(out.none { it.titleZh.contains("999") })
    }

    @Test
    fun returnsEmptyWhenNoVerifiedFactOrGlossaryMatch() {
        val out = ContextCaptionEngine.extractCandidates(emptyList(), listOf(clip(1, note = "测试画面")))
        assertTrue(out.isEmpty())
    }
}
