package com.cuelens.app

import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.model.FactCategory
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoProjectFactoryTest {

    @Test
    fun `demo seed is anonymous self contained and clearly marked`() {
        val seed = DemoProjectFactory.buildSeed(42L, now = 1_700_000_000_000L)
        assertTrue(seed.project.isDemoData)
        assertTrue(seed.project.title.contains("演示数据"))
        assertTrue(seed.project.userIntent.contains("演示数据"))
        assertEquals(5, seed.slots.size)
        assertEquals(5, seed.clips.size)
        assertEquals(listOf(0, 1, 2, 3, 4), seed.slots.map { it.orderIndex })
        assertEquals(ShotType.TALKING.name, seed.clips.last().shotType)
        assertTrue(seed.clips.last().voiceNote.contains("18元"))
        assertTrue(seed.clips.all { it.filePath.isBlank() })
        assertTrue(seed.clips.all { it.engineTag == DemoProjectFactory.DEMO_ENGINE_TAG })
        assertTrue(seed.facts.all { it.label.contains("演示数据") })
        assertTrue(seed.facts.any { it.category == FactCategory.PRICE && it.extractedValue == "18元" })
        assertFalse(seed.project.userIntent.contains("D:\\"))
        assertFalse(seed.project.userIntent.contains("学校"))
    }

    @Test
    fun `materialized facts bind to generated clip ids and remain unverified`() {
        val facts = DemoProjectFactory.materializeFacts(42L, listOf(1L, 2L, 3L, 4L, 5L))
        assertEquals(3, facts.size)
        assertEquals(5L, facts.first().sourceClipId)
        assertTrue(facts.all { !it.verified })
        assertTrue(facts.all { it.projectId == 42L })
    }
}
