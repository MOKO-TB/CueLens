package com.cuelens.app.autotag

import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceAutoTagEngineTest {

    @Test
    fun parsesCloseUpLockAndFoodTopic() {
        val res = VoiceAutoTagEngine.parse("这是招牌桂花拿铁特写，一定要留")
        assertEquals(ShotType.CLOSE_UP, res.detectedShotType)
        assertTrue(res.lockSuggested)
        assertFalse(res.excludeSuggested)
        assertEquals("高潮", res.roleHint)
        assertTrue(res.tags.contains("美食"))
        assertTrue(res.tags.contains("必选"))
        assertTrue(res.formattedNote.contains("[打标·"))
    }

    @Test
    fun parsesWideOpeningAndNoDuplicates() {
        val res = VoiceAutoTagEngine.parse("门口全景很稳，放开场 [打标·旧标签]")
        assertEquals(ShotType.WIDE, res.detectedShotType)
        assertTrue(res.lockSuggested)
        assertEquals("开场", res.roleHint)
        assertFalse(res.formattedNote.contains("旧标签"))
    }

    @Test
    fun excludeOverridesLock() {
        val res = VoiceAutoTagEngine.parse("这段拍糊了不要了，虽然本来想保留")
        assertTrue(res.excludeSuggested)
        assertFalse(res.lockSuggested)
        assertTrue(res.tags.contains("待剔除"))
    }

    @Test
    fun blankOrPlainUtteranceStaysClean() {
        val blank = VoiceAutoTagEngine.parse("   ")
        assertFalse(blank.hasAnyTag)
        val plain = VoiceAutoTagEngine.parse("今天风还挺大的")
        assertNull(plain.detectedShotType)
        assertFalse(plain.hasAnyTag)
        assertEquals("今天风还挺大的", plain.formattedNote)
    }
}
