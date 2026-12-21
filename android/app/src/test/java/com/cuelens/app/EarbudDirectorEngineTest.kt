package com.cuelens.app

import com.cuelens.app.director.AudioOutputRoute
import com.cuelens.app.director.EarbudBlindAction
import com.cuelens.app.director.EarbudDirectorEngine
import com.cuelens.app.director.ShootingPosture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EarbudDirectorEngineTest {

    @Test
    fun classifyPosture_highMotionIsWalking() {
        assertEquals(ShootingPosture.WALKING, EarbudDirectorEngine.classifyPosture(stabilityScore = 80, motionScore = 60))
    }

    @Test
    fun classifyPosture_lowStabilityIsWalking() {
        assertEquals(ShootingPosture.WALKING, EarbudDirectorEngine.classifyPosture(stabilityScore = 50, motionScore = 20))
    }

    @Test
    fun classifyPosture_calmShotIsSteady() {
        assertEquals(ShootingPosture.STEADY, EarbudDirectorEngine.classifyPosture(stabilityScore = 82, motionScore = 25))
    }

    @Test
    fun decideWhisper_blocksWhenDisabled() {
        val d = EarbudDirectorEngine.decideWhisper(
            message = "补一条特写",
            route = AudioOutputRoute.BLUETOOTH_EARBUD,
            posture = ShootingPosture.STEADY,
            enabled = false,
            nowMs = 10_000L,
            lastSpokenAtMs = 0L,
            lastSpokenText = ""
        )
        assertFalse(d.shouldSpeak)
    }

    @Test
    fun decideWhisper_blocksSpeakerUnderEarbudOnlyGuard() {
        val d = EarbudDirectorEngine.decideWhisper(
            message = "补一条特写",
            route = AudioOutputRoute.SPEAKER,
            posture = ShootingPosture.STEADY,
            enabled = true,
            earbudOnlyGuard = true,
            nowMs = 10_000L,
            lastSpokenAtMs = 0L,
            lastSpokenText = ""
        )
        assertFalse(d.shouldSpeak)
        assertTrue(d.reason.contains("耳机"))
    }

    @Test
    fun decideWhisper_allowsWiredHeadset() {
        val d = EarbudDirectorEngine.decideWhisper(
            message = "很好，下一镜拍全景",
            route = AudioOutputRoute.WIRED_HEADSET,
            posture = ShootingPosture.STEADY,
            enabled = true,
            nowMs = 10_000L,
            lastSpokenAtMs = 0L,
            lastSpokenText = ""
        )
        assertTrue(d.shouldSpeak)
    }

    @Test
    fun decideWhisper_blocksWhenVoiceCueActive() {
        val d = EarbudDirectorEngine.decideWhisper(
            message = "注意水平",
            route = AudioOutputRoute.BLUETOOTH_EARBUD,
            posture = ShootingPosture.STEADY,
            enabled = true,
            voiceCueActive = true,
            nowMs = 10_000L,
            lastSpokenAtMs = 0L,
            lastSpokenText = ""
        )
        assertFalse(d.shouldSpeak)
    }

    @Test
    fun decideWhisper_respectsWalkingCooldown() {
        val d = EarbudDirectorEngine.decideWhisper(
            message = "换一个低角度",
            route = AudioOutputRoute.BLUETOOTH_EARBUD,
            posture = ShootingPosture.WALKING,
            enabled = true,
            nowMs = 18_000L,
            lastSpokenAtMs = 10_000L,
            lastSpokenText = "上一句"
        )
        assertFalse(d.shouldSpeak)
        assertTrue(d.reason.contains("12s"))
    }

    @Test
    fun decideWhisper_allowsSteadyAfter6500ms() {
        val d = EarbudDirectorEngine.decideWhisper(
            message = "拍一条环境空镜",
            route = AudioOutputRoute.BLUETOOTH_EARBUD,
            posture = ShootingPosture.STEADY,
            enabled = true,
            nowMs = 17_000L,
            lastSpokenAtMs = 10_000L,
            lastSpokenText = "上一句"
        )
        assertTrue(d.shouldSpeak)
    }

    @Test
    fun decideWhisper_blocksSameMessageWithin20s() {
        val d = EarbudDirectorEngine.decideWhisper(
            message = "缺特写",
            route = AudioOutputRoute.BLUETOOTH_EARBUD,
            posture = ShootingPosture.STEADY,
            enabled = true,
            nowMs = 25_000L,
            lastSpokenAtMs = 10_000L,
            lastSpokenText = "缺特写"
        )
        assertFalse(d.shouldSpeak)
    }

    @Test
    fun decideWhisper_truncatesLongTextWhileRecording() {
        val longMsg = "这是一段非常非常非常非常非常非常长的一条录像中现场提示文字超过二十二个字"
        val d = EarbudDirectorEngine.decideWhisper(
            message = longMsg,
            route = AudioOutputRoute.BLUETOOTH_EARBUD,
            posture = ShootingPosture.STEADY,
            enabled = true,
            isRecording = true,
            nowMs = 50_000L,
            lastSpokenAtMs = 0L,
            lastSpokenText = ""
        )
        assertTrue(d.shouldSpeak)
        assertEquals(22, d.text.length)
    }

    @Test
    fun mapBlindKey_volumeKeysAdaptToRecordingState() {
        assertEquals(EarbudBlindAction.TOGGLE_RECORDING, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_VOLUME_UP, isRecording = false))
        assertEquals(EarbudBlindAction.MARK_HIGHLIGHT, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_VOLUME_UP, isRecording = true))
        assertEquals(EarbudBlindAction.SPEAK_NEXT_GAP, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_VOLUME_DOWN, isRecording = false))
        assertEquals(EarbudBlindAction.TOGGLE_RECORDING, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_VOLUME_DOWN, isRecording = true))
    }

    @Test
    fun mapBlindKey_mediaButtonsMapCorrectly() {
        assertEquals(EarbudBlindAction.TOGGLE_RECORDING, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_HEADSETHOOK, false))
        assertEquals(EarbudBlindAction.TOGGLE_RECORDING, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_MEDIA_PLAY_PAUSE, true))
        assertEquals(EarbudBlindAction.LOCK_NEXT_SLOT, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_MEDIA_NEXT, false))
        assertEquals(EarbudBlindAction.SPEAK_NEXT_GAP, EarbudDirectorEngine.mapBlindKey(EarbudDirectorEngine.KEYCODE_MEDIA_PREVIOUS, false))
        assertNull(EarbudDirectorEngine.mapBlindKey(999, false))
    }

    @Test
    fun keyHintSummary_reflectsRecordingState() {
        assertTrue(EarbudDirectorEngine.keyHintSummary(true).contains("标高光"))
        assertTrue(EarbudDirectorEngine.keyHintSummary(false).contains("开拍"))
    }
}
