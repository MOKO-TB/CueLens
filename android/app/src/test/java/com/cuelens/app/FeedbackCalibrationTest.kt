package com.cuelens.app

import com.cuelens.app.model.FeedbackCalibrationStore
import com.cuelens.app.model.QualityLabel
import com.cuelens.app.model.ShotType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackCalibrationTest {

    @Test
    fun `shot and quality corrections are counted and survive snapshot restore`() {
        val store = FeedbackCalibrationStore()
        store.correctShotType(ShotType.WIDE, ShotType.MEDIUM)
        store.correctShotType(ShotType.WIDE, ShotType.MEDIUM)
        store.correctShotType(ShotType.WIDE, ShotType.CLOSE_UP)
        store.correctQuality(QualityLabel.GOOD, QualityLabel.NEEDS_RETAKE)

        assertEquals(3, store.correctionPenalty(ShotType.WIDE))
        assertEquals(0, store.correctionPenalty(ShotType.MEDIUM))
        assertEquals(1, store.qualityCorrectionCount(QualityLabel.GOOD))

        val restored = FeedbackCalibrationStore()
        restored.restore(store.snapshot())
        assertEquals(3, restored.correctionPenalty(ShotType.WIDE))
        assertEquals(1, restored.qualityCorrectionCount(QualityLabel.GOOD))
    }

    @Test
    fun `hint feedback gives useful priority and suppresses rejected types`() {
        val store = FeedbackCalibrationStore()
        assertEquals(1, store.hintWeight(ShotType.CLOSE_UP))
        store.markHint(ShotType.CLOSE_UP, useful = true)
        store.markHint(ShotType.WIDE, useful = false)
        assertEquals(2, store.hintWeight(ShotType.CLOSE_UP))
        assertEquals(0, store.hintWeight(ShotType.WIDE))
        assertTrue(ShotType.CLOSE_UP.name in store.snapshot().usefulHintTypes)
        assertFalse(ShotType.WIDE.name in store.snapshot().usefulHintTypes)

        store.markHint(ShotType.WIDE, useful = true)
        assertEquals(2, store.hintWeight(ShotType.WIDE))
        store.clear()
        assertEquals(1, store.hintWeight(ShotType.WIDE))
        assertTrue(store.snapshot().shotCorrections.isEmpty())
    }
}
