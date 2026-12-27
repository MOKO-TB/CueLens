package com.cuelens.app

import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoProjectFactoryTest {

    @Test
    fun `demo seed is anonymous self contained and clearly marked`() {
        val seed = DemoProjectFactory.buildSeed(42L, now = 1_700_000_000_000L)
        assertTrue(seed.project.isDemoData)
        assertTrue(seed.project.title.startsWith("演示数据"))
        assertTrue(seed.project.userIntent.contains("演示数据"))
        assertTrue(seed.project.userIntent.contains(DemoProjectFactory.MAIN_QUOTE))
        assertTrue(seed.project.userIntent.contains("v0.23.0 / 32"))
        assertFalse(seed.project.userIntent.contains("v0.22.1 / 31"))
        assertTrue(seed.project.userIntent.contains("非比赛冻结版"))
        assertEquals(6, seed.slots.size)
        assertEquals(5, seed.clips.size)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), seed.slots.map { it.orderIndex })
        // 槽位 4「桌边插座特写」故意缺失；第 5 段口述对应槽位 5。
        assertEquals(listOf(0, 1, 2, 3, 5), seed.clipSlotIndices)
        assertTrue(seed.slots[4].title.contains("插座"))
        assertTrue(seed.slots[4].guidance.contains("不推断全店"))
        assertEquals(ShotType.TALKING.name, seed.clips.last().shotType)
        assertEquals(5, seed.clipSlotIndices.last())
        assertTrue(seed.clips.last().voiceNote.contains(DemoProjectFactory.MAIN_QUOTE))
        assertTrue(seed.clips.all { it.filePath.isBlank() })
        assertTrue(seed.clips.all { it.engineTag == DemoProjectFactory.DEMO_ENGINE_TAG })
        assertTrue(seed.clips.all { it.contributorTag == "演示数据" })
        assertTrue(seed.clips.all { it.visualTags.contains("演示数据") })
        // 口述限定范围只描述「我坐的这桌」，不推断全店。
        val scopeFact = seed.facts.firstOrNull { it.extractedValue.contains("仅我坐的这桌") }
        assertNotNull(scopeFact)
        assertTrue(scopeFact!!.extractedValue.contains("不推断全店"))
        assertFalse(scopeFact.extractedValue.contains("全店没有插座"))
        assertTrue(seed.facts.all { it.label.contains("演示数据") })
        // 可试用的画面候选：窗边自习桌中景，可被原话检索命中。
        val candidate = seed.clips.firstOrNull { DemoProjectFactory.isDemoPictureCandidate(it) }
        assertNotNull(candidate)
        assertEquals(ShotType.MEDIUM.name, candidate!!.shotType)
        assertTrue(candidate.visualTags.contains("窗边") && candidate.visualTags.contains("自习桌"))
        assertEquals(1, seed.clips.count { DemoProjectFactory.isDemoQuoteClip(it) })
        assertFalse(seed.project.userIntent.contains("D:\\"))
        assertFalse(seed.project.userIntent.contains("学校"))
        assertFalse(seed.project.title.contains("街角咖啡"))
    }

    @Test
    fun `materialized facts bind to generated clip ids and remain unverified`() {
        val facts = DemoProjectFactory.materializeFacts(42L, listOf(1L, 2L, 3L, 4L, 5L))
        assertEquals(3, facts.size)
        assertEquals(1L, facts.first().sourceClipId)
        assertEquals(5L, facts[1].sourceClipId)
        assertEquals(5L, facts[2].sourceClipId)
        assertTrue(facts.any { it.category == FactCategory.OTHER.name && it.valueText == DemoProjectFactory.SCOPED_FACT_VALUE })
        assertTrue(facts.all { !it.verified })
        assertTrue(facts.all { it.projectId == 42L })
        assertTrue(facts.all { it.label.contains("演示数据") })
    }

    @Test
    fun `current demo marker is never satisfied by a same title user project`() {
        val seed = DemoProjectFactory.buildSeed(7L, now = 1_700_000_000_000L)
        assertTrue(DemoProjectFactory.isCurrentDemoProject(seed.project))
        assertTrue(DemoProjectFactory.isCurrentDemoProject(seed.project.copy(title = "${seed.project.title} · 副本 2")))
        assertFalse(DemoProjectFactory.isCurrentDemoProject(seed.project.copy(isDemoData = false)))
        assertFalse(DemoProjectFactory.isCurrentDemoProject(seed.project.copy(title = DemoProjectFactory.TIME_CAPSULE_DEMO_TITLE)))
        assertFalse(DemoProjectFactory.isCurrentDemoProject(seed.project.copy(title = "演示数据 · 街角咖啡小店")))
    }
}
