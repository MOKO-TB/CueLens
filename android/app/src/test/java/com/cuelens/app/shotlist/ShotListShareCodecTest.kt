package com.cuelens.app.shotlist

import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShotListShareCodecTest {

    @Test
    fun roundTripsProjectAndSlotsWithSpecialChars() {
        val proj = ProjectEntity(
            id = 1L,
            title = "周末咖啡\t探店",
            templateName = "FOOD_VLOG",
            userIntent = "拍出暖光\n和拉花细节"
        )
        val slots = listOf(
            ShotSlotEntity(id = 1, projectId = 1, orderIndex = 0, title = "门头", shotType = "WIDE", guidance = "慢横摇进门"),
            ShotSlotEntity(id = 2, projectId = 1, orderIndex = 1, title = "桂花拿铁", shotType = "CLOSE_UP", guidance = "侧逆光拉近\\定格")
        )
        val plan = ShotListShareCodec.fromProject(proj, slots)
        val code = ShotListShareCodec.encode(plan)
        assertTrue(code.startsWith(ShotListShareCodec.PREFIX))
        assertTrue("Expected compact code, got len=${code.length}", code.length < 600)

        val decoded = ShotListShareCodec.decode(code).getOrThrow()
        assertEquals(plan.title, decoded.title)
        assertEquals(plan.templateName, decoded.templateName)
        assertEquals(plan.userIntent, decoded.userIntent)
        assertEquals(2, decoded.slots.size)
        assertEquals("CLOSE_UP", decoded.slots[1].shotType)
        assertEquals("侧逆光拉近\\定格", decoded.slots[1].guidance)
    }

    @Test
    fun rejectsMalformedOrWrongPrefixCodes() {
        assertTrue(ShotListShareCodec.decode("").isFailure)
        assertTrue(ShotListShareCodec.decode("HELLO:abc").isFailure)
        assertTrue(ShotListShareCodec.decode("${ShotListShareCodec.PREFIX}!!!invalid!!!").isFailure)
    }

    @Test
    fun rejectsPlanWithoutSlots() {
        val emptyPlan = SharedShotListPlan(
            title = "空清单",
            templateName = "CUSTOM",
            userIntent = "无",
            slots = emptyList()
        )
        val code = ShotListShareCodec.encode(emptyPlan)
        assertTrue(ShotListShareCodec.decode(code).isFailure)
    }
}
