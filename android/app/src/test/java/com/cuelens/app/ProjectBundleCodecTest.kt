package com.cuelens.app

import com.cuelens.app.bundle.BundleManifest
import com.cuelens.app.bundle.ProjectBundleCodec
import com.cuelens.app.bundle.ProjectBundleSnapshot
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.MotionOverlayEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SfxEventEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TimelineVersionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectBundleCodecTest {

    private fun sampleSnapshot() = ProjectBundleSnapshot(
        project = ProjectEntity(
            id = 10L,
            title = "周末老街漫步",
            templateName = "STREET",
            userIntent = "记录晨光",
            customBgmPath = "/data/user/0/com.cuelens.app/files/bgm/a.wav"
        ),
        slots = listOf(
            ShotSlotEntity(id = 20L, projectId = 10L, orderIndex = 0, title = "开场全景", shotType = "WIDE", guidance = "稳住拍3秒", isCompleted = true)
        ),
        clips = listOf(
            ClipEntity(
                id = 30L,
                projectId = 10L,
                slotId = 20L,
                filePath = "/data/user/0/com.cuelens.app/files/clips/clip_30.mp4",
                durationMs = 4_200L,
                shotType = "WIDE",
                sharpnessScore = 88,
                exposureScore = 82,
                stabilityScore = 90,
                engineTag = "CV_V1",
                voiceNote = "阳光正好",
                thumbnailPath = "/data/user/0/com.cuelens.app/files/thumbs/t_30.jpg",
                userLocked = true
            )
        ),
        factChecks = listOf(
            FactCheckEntity(id = 40L, projectId = 10L, category = "PLACE", label = "地点", valueText = "南门老街", verified = true, sourceClipId = 30L, conflictVisualClipId = 30L)
        ),
        motionOverlays = listOf(
            MotionOverlayEntity(id = 50L, projectId = 10L, clipId = 30L, motionType = "TITLE", title = "晨光")
        ),
        sfxEvents = listOf(
            SfxEventEntity(id = 60L, projectId = 10L, clipId = 30L, sfxType = "WHOOSH")
        ),
        subtitleCues = listOf(
            SubtitleCueEntity(id = 70L, projectId = 10L, clipId = 30L, startMs = 0L, endMs = 1500L, textZh = "阳光正好")
        ),
        timelineVersions = listOf(
            TimelineVersionEntity(id = 80L, projectId = 10L, name = "主时间线", totalDurationMs = 4_200L)
        )
    )

    @Test
    fun isSafeZipEntryPath_allowsNormalPaths() {
        assertTrue(ProjectBundleCodec.isSafeZipEntryPath("manifest.json"))
        assertTrue(ProjectBundleCodec.isSafeZipEntryPath("data.json"))
        assertTrue(ProjectBundleCodec.isSafeZipEntryPath("media/clip_1.mp4"))
    }

    @Test
    fun isSafeZipEntryPath_blocksZipSlipTraversal() {
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath("../evil.txt"))
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath("media/../../secret.db"))
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath("..\\windows\\system32\\cmd.exe"))
    }

    @Test
    fun isSafeZipEntryPath_blocksAbsoluteAndDrivePaths() {
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath("/etc/passwd"))
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath("\\temp\\a.mp4"))
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath("C:/evil.mp4"))
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath(""))
        assertFalse(ProjectBundleCodec.isSafeZipEntryPath("a\u0000b.mp4"))
    }

    @Test
    fun toRelativeMediaName_stripsDirectoryStructure() {
        assertEquals("clip_30.mp4", ProjectBundleCodec.toRelativeMediaName("/data/user/0/app/files/clips/clip_30.mp4"))
        assertEquals("a.wav", ProjectBundleCodec.toRelativeMediaName("media\\bgm\\a.wav"))
        assertEquals("", ProjectBundleCodec.toRelativeMediaName(""))
    }

    @Test
    fun sha256Hex_isDeterministic64Chars() {
        val h1 = ProjectBundleCodec.sha256Hex("hello".toByteArray())
        val h2 = ProjectBundleCodec.sha256Hex("hello".toByteArray())
        val h3 = ProjectBundleCodec.sha256Hex("world".toByteArray())
        assertEquals(64, h1.length)
        assertEquals(h1, h2)
        assertTrue(h1 != h3)
    }

    @Test
    fun snapshot_roundTripsAll8Tables() {
        val src = sampleSnapshot()
        val encoded = ProjectBundleCodec.encodeSnapshot(src)
        val decoded = ProjectBundleCodec.decodeSnapshot(encoded)

        assertEquals(src.project.title, decoded.project.title)
        assertEquals("a.wav", decoded.project.customBgmPath)
        assertEquals(1, decoded.slots.size)
        assertEquals(1, decoded.clips.size)
        assertEquals("clip_30.mp4", decoded.clips[0].filePath)
        assertEquals("t_30.jpg", decoded.clips[0].thumbnailPath)
        assertTrue(decoded.clips[0].userLocked)
        assertEquals(1, decoded.factChecks.size)
        assertEquals(1, decoded.motionOverlays.size)
        assertEquals(1, decoded.sfxEvents.size)
        assertEquals(1, decoded.subtitleCues.size)
        assertEquals(1, decoded.timelineVersions.size)
    }

    @Test
    fun snapshot_doesNotLeakAbsolutePathsInEncodedJson() {
        val encoded = ProjectBundleCodec.encodeSnapshot(sampleSnapshot())
        assertFalse(encoded.contains("/data/user/0/"))
    }

    @Test
    fun manifest_roundTripsCountsAndSha() {
        val snap = sampleSnapshot()
        val manifest = BundleManifest(
            exportedAtMs = 123_456L,
            projectTitle = snap.project.title,
            dataSha256 = "abc123",
            counts = ProjectBundleCodec.buildCounts(snap),
            includedMediaCount = 2
        )
        val decoded = ProjectBundleCodec.decodeManifest(ProjectBundleCodec.encodeManifest(manifest))
        assertEquals(manifest.projectTitle, decoded.projectTitle)
        assertEquals("abc123", decoded.dataSha256)
        assertEquals(1, decoded.counts.clips)
        assertEquals(1, decoded.counts.subtitleCues)
        assertEquals(2, decoded.includedMediaCount)
    }

    @Test
    fun remapIdsForImport_remapsAllForeignKeys() {
        val src = sampleSnapshot()
        val remapped = ProjectBundleCodec.remapIdsForImport(
            snapshot = src,
            newProjectId = 999L,
            slotIdMap = mapOf(20L to 200L),
            clipIdMap = mapOf(30L to 300L)
        )
        assertEquals(999L, remapped.project.id)
        assertNull(remapped.project.lastExportPath)
        assertEquals(200L, remapped.slots[0].id)
        assertEquals(999L, remapped.slots[0].projectId)
        assertEquals(300L, remapped.clips[0].id)
        assertEquals(200L, remapped.clips[0].slotId)
        assertEquals(300L, remapped.factChecks[0].sourceClipId)
        assertEquals(300L, remapped.factChecks[0].conflictVisualClipId)
        assertEquals(300L, remapped.motionOverlays[0].clipId)
        assertEquals(300L, remapped.sfxEvents[0].clipId)
        assertEquals(300L, remapped.subtitleCues[0].clipId)
        assertEquals(999L, remapped.timelineVersions[0].projectId)
    }

    @Test
    fun remapIdsForImport_dropsOrphanClipChildrenSafely() {
        val src = sampleSnapshot()
        val remapped = ProjectBundleCodec.remapIdsForImport(
            snapshot = src,
            newProjectId = 500L,
            slotIdMap = emptyMap(),
            clipIdMap = emptyMap()
        )
        assertNull(remapped.clips[0].slotId)
        assertTrue(remapped.motionOverlays.isEmpty())
        assertTrue(remapped.sfxEvents.isEmpty())
        assertTrue(remapped.subtitleCues.isEmpty())
    }

    @Test
    fun decodeSnapshot_handlesEmptyChildArrays() {
        val snap = sampleSnapshot().copy(
            slots = emptyList(),
            clips = emptyList(),
            factChecks = emptyList(),
            motionOverlays = emptyList(),
            sfxEvents = emptyList(),
            subtitleCues = emptyList(),
            timelineVersions = emptyList()
        )
        val decoded = ProjectBundleCodec.decodeSnapshot(ProjectBundleCodec.encodeSnapshot(snap))
        assertTrue(decoded.slots.isEmpty())
        assertTrue(decoded.clips.isEmpty())
    }

    @Test
    fun buildCounts_matchesAllChildListSizes() {
        val counts = ProjectBundleCodec.buildCounts(sampleSnapshot())
        assertEquals(1, counts.slots)
        assertEquals(1, counts.clips)
        assertEquals(1, counts.factChecks)
        assertEquals(1, counts.motionOverlays)
        assertEquals(1, counts.sfxEvents)
        assertEquals(1, counts.subtitleCues)
        assertEquals(1, counts.timelineVersions)
    }

    @Test
    fun encodeClip_preservesNullableFields() {
        val snap = sampleSnapshot()
        val withLabels = snap.copy(
            clips = listOf(snap.clips[0].copy(userShotType = "CLOSE_UP", userQualityLabel = "GOOD"))
        )
        val decoded = ProjectBundleCodec.decodeSnapshot(ProjectBundleCodec.encodeSnapshot(withLabels))
        assertEquals("CLOSE_UP", decoded.clips[0].userShotType)
        assertEquals("GOOD", decoded.clips[0].userQualityLabel)
    }

    @Test
    fun encodeClip_nullOptionalLabelsDecodeAsNull() {
        val decoded = ProjectBundleCodec.decodeSnapshot(ProjectBundleCodec.encodeSnapshot(sampleSnapshot()))
        assertNull(decoded.clips[0].userShotType)
        assertNull(decoded.clips[0].userQualityLabel)
    }

    @Test
    fun snapshot_roundTripsAndRemapsRecipePresets() {
        val preset = com.cuelens.app.preset.RecipePreset(
            id = "user_preset_1",
            name = "夜景胶片",
            colorLut = "WARM_FILM",
            ambienceType = "CITY_AMBIENCE",
            progressBarEnabled = true
        )
        val snap = sampleSnapshot().copy(recipePresets = listOf(preset))
        val decoded = ProjectBundleCodec.decodeSnapshot(ProjectBundleCodec.encodeSnapshot(snap))
        assertEquals(1, decoded.recipePresets.size)
        assertEquals("夜景胶片", decoded.recipePresets[0].name)
        assertEquals("CITY_AMBIENCE", decoded.recipePresets[0].ambienceType)

        val remapped = ProjectBundleCodec.remapIdsForImport(decoded, 777L, emptyMap(), emptyMap())
        assertEquals(1, remapped.recipePresets.size)
        assertEquals("user_preset_1", remapped.recipePresets[0].id)
    }
}
