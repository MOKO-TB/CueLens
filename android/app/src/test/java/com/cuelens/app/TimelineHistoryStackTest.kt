package com.cuelens.app

import com.cuelens.app.history.TimelineHistoryStack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineHistoryStackTest {

    @Test
    fun emptyStack_cannotUndoOrRedo() {
        val s = TimelineHistoryStack<String>(maxEntries = 5)
        assertFalse(s.canUndo)
        assertFalse(s.canRedo)
        assertNull(s.undo())
        assertNull(s.redo())
    }

    @Test
    fun recordUndoRedo_roundTripsCorrectly() {
        val s = TimelineHistoryStack<String>(maxEntries = 5)
        s.record("第一步", "v0", "v1")
        s.record("第二步", "v1", "v2")
        assertEquals(2, s.undoCount)
        assertEquals(0, s.redoCount)

        val u1 = s.undo()
        assertEquals("v1", u1?.before)
        assertEquals(1, s.redoCount)

        val r1 = s.redo()
        assertEquals("v2", r1?.after)
        assertEquals(0, s.redoCount)
    }

    @Test
    fun recordAfterUndo_truncatesRedoBranch() {
        val s = TimelineHistoryStack<String>()
        s.record("A", "0", "1")
        s.record("B", "1", "2")
        s.undo()
        s.record("C", "1", "3")
        assertFalse(s.canRedo)
        assertEquals(2, s.size)
        assertEquals("C", s.summaries().first().label)
    }

    @Test
    fun maxEntries_evictsOldestEntry() {
        val s = TimelineHistoryStack<Int>(maxEntries = 3)
        s.record("1", 0, 1)
        s.record("2", 1, 2)
        s.record("3", 2, 3)
        s.record("4", 3, 4)
        assertEquals(3, s.size)
        assertEquals(listOf("4", "3", "2"), s.summaries().map { it.label })
    }

    @Test
    fun jumpTo_movesToArbitraryIndexAndStart() {
        val s = TimelineHistoryStack<String>()
        s.record("A", "v0", "v1")
        s.record("B", "v1", "v2")
        s.record("C", "v2", "v3")

        assertEquals("v1", s.jumpTo(0))
        assertEquals(2, s.redoCount)
        assertEquals("v0", s.jumpTo(-1))
        assertEquals(3, s.redoCount)
        assertFalse(s.canUndo)
        assertEquals("v3", s.jumpTo(2))
        assertFalse(s.canRedo)
    }

    @Test
    fun clear_resetsEverything() {
        val s = TimelineHistoryStack<String>()
        s.record("A", "0", "1")
        s.clear()
        assertEquals(0, s.size)
        assertFalse(s.canUndo)
        assertFalse(s.canRedo)
    }
}
