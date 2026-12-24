package com.cuelens.app.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class StorageHealthEngineTest {

    @Test
    fun scansOrphansAndProtectsActiveReferencesAndRawClips() {
        val root = createTempDirectory("cuelens_storage_test").toFile()
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val thumbsDir = File(filesDir, "thumbs").apply { mkdirs() }
            val voiceDir = File(filesDir, "voiceover").apply { mkdirs() }
            val clipsDir = File(filesDir, "clips").apply { mkdirs() }

            val activeThumb = File(thumbsDir, "keep.jpg").apply { writeBytes(ByteArray(1024)) }
            val orphanThumb = File(thumbsDir, "orphan.jpg").apply { writeBytes(ByteArray(2048)) }
            val orphanVoice = File(voiceDir, "old.wav").apply { writeBytes(ByteArray(4096)) }
            val rawClip = File(clipsDir, "raw.mp4").apply { writeBytes(ByteArray(8192)) }
            val oldCache = File(cacheDir, "tmp.bin").apply {
                writeBytes(ByteArray(512))
                setLastModified(System.currentTimeMillis() - 48L * 3600_000L)
            }
            val freshCache = File(cacheDir, "fresh.bin").apply {
                writeBytes(ByteArray(512))
                setLastModified(System.currentTimeMillis())
            }

            val report = StorageHealthEngine.scanOrphans(
                filesDir = filesDir,
                cacheDir = cacheDir,
                referencedPaths = setOf(activeThumb.absolutePath)
            )
            val orphanNames = report.orphans.map { it.name }.toSet()
            assertTrue(orphanNames.contains("orphan.jpg"))
            assertTrue(orphanNames.contains("old.wav"))
            assertTrue(orphanNames.contains("tmp.bin"))
            assertFalse(orphanNames.contains("keep.jpg"))
            assertFalse(orphanNames.contains("fresh.bin"))
            assertFalse(orphanNames.contains("raw.mp4"))
            assertEquals(2048L + 4096L + 512L, report.totalReclaimableBytes)

            val cleaned = StorageHealthEngine.cleanOrphans(filesDir, cacheDir, report.orphans)
            assertEquals(3, cleaned.deletedCount)
            assertTrue(activeThumb.exists())
            assertTrue(rawClip.exists())
            assertTrue(freshCache.exists())
            assertFalse(orphanThumb.exists())
            assertFalse(orphanVoice.exists())
            assertFalse(oldCache.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun partitionExpiredSplits30DayRetentionProperly() {
        val now = 1_700_000_000_000L
        val keep = RecycledClipItem(
            id = "k1",
            originalProjectId = 1L,
            projectTitle = "P",
            displayLabel = "A",
            originalFilePath = "/a.mp4",
            recycledFilePath = "/r/a.mp4",
            durationMs = 2000L,
            deletedAtMs = now - 5 * 86_400_000L,
            expiresAtMs = now + 25 * 86_400_000L,
            serializedClipJson = "{}"
        )
        val expired = keep.copy(
            id = "e1",
            deletedAtMs = now - 31 * 86_400_000L,
            expiresAtMs = now - 86_400_000L
        )
        val (keptList, expiredList) = StorageHealthEngine.partitionExpired(listOf(keep, expired), now)
        assertEquals(1, keptList.size)
        assertEquals("k1", keptList.first().id)
        assertEquals(1, expiredList.size)
        assertEquals("e1", expiredList.first().id)
        assertEquals(25, keep.daysRemaining(now))
        assertEquals(0, expired.daysRemaining(now))
    }

    @Test
    fun cleanOrphansRefusesPathsOutsideWhitelist() {
        val root = createTempDirectory("cuelens_guard_test").toFile()
        try {
            val filesDir = File(root, "files").apply { mkdirs() }
            val cacheDir = File(root, "cache").apply { mkdirs() }
            val outsideFile = File(root, "secret.txt").apply { writeText("keep") }
            val fakeItem = OrphanFileItem(
                path = outsideFile.absolutePath,
                name = outsideFile.name,
                sizeBytes = outsideFile.length(),
                category = OrphanCategory.OLD_CACHE,
                ageDays = 10
            )
            val result = StorageHealthEngine.cleanOrphans(filesDir, cacheDir, listOf(fakeItem))
            assertEquals(0, result.deletedCount)
            assertTrue(outsideFile.exists())
        } finally {
            root.deleteRecursively()
        }
    }
}
