package com.cuelens.app

import com.cuelens.app.util.LocalCrashLogger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalCrashLoggerTest {

    @Test
    fun formatCrashEntry_containsMetadataAndSanitizesPaths() {
        val ex = IllegalStateException("failed opening /data/user/0/com.cuelens.app/files/a.mp4")
        val log = LocalCrashLogger.formatCrashEntry("main", ex, timestampMs = 1_700_000_000_000L)
        assertTrue(log.contains("thread=main"))
        assertTrue(log.contains("java.lang.IllegalStateException"))
        assertTrue(log.contains("<app_data>/"))
        assertFalse(log.contains("/data/user/0/"))
    }
}
