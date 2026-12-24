package com.cuelens.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SocialSafeZoneTest {

    @Test
    fun cyclesThroughAllPresetsAndWrapsAround() {
        assertEquals(SocialSafeZone.XIAOHONGSHU, SocialSafeZone.OFF.next())
        assertEquals(SocialSafeZone.DOUYIN, SocialSafeZone.XIAOHONGSHU.next())
        assertEquals(SocialSafeZone.CHANNELS, SocialSafeZone.DOUYIN.next())
        assertEquals(SocialSafeZone.OFF, SocialSafeZone.CHANNELS.next())
    }

    @Test
    fun allActiveZonesHaveValidNormalizedFractions() {
        SocialSafeZone.entries.filter { it != SocialSafeZone.OFF }.forEach { z ->
            assertTrue(z.topReservedFrac in 0.05f..0.25f)
            assertTrue(z.bottomReservedFrac in 0.10f..0.35f)
            assertTrue(z.rightRailWidthFrac in 0.08f..0.25f)
            assertTrue(z.rightRailBottomFrac > z.rightRailTopFrac)
        }
    }
}
