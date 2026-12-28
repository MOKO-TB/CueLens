package com.cuelens.app

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.ui.screens.*
import org.junit.Assert.*
import org.junit.Test

class R15AlbumFiltersTest {
    @Test fun filtersUseAvailableWidthAndFontScale() {
        assertFalse(stackAlbumFilters(320f, 1f))
        assertTrue(stackAlbumFilters(320f, 1.5f))
        assertTrue(stackAlbumFilters(260f, 1f))
        assertFalse(stackAlbumFilters(540f, 2f))
    }

    private val source = ClipEntity(id = 11, projectId = 3, filePath = "clip.mp4", durationMs = 1500,
        shotType = ShotType.WIDE.name, sharpnessScore = 60, exposureScore = 60, stabilityScore = 60,
        engineTag = "test", includeInEdit = true)

    @Test fun projectIdIsRequiredEvenWhenNoClipsHaveBeenSelected() {
        assertFalse(source.matchesAlbum(AlbumView.PROJECT, null, EditFilter.ALL, AlbumFilter.ALL))
        assertFalse(source.matchesAlbum(AlbumView.PROJECT, 4, EditFilter.ALL, AlbumFilter.ALL))
        assertTrue(source.matchesAlbum(AlbumView.ALL, null, EditFilter.ALL, AlbumFilter.ALL))
    }

    @Test fun filterCombinesScopeWithClipMembership() {
        val excluded = source.copy(includeInEdit = false)
        assertTrue(excluded.matchesAlbum(AlbumView.PROJECT, 3, EditFilter.EXCLUDED, AlbumFilter.WIDE))
        assertFalse(excluded.matchesAlbum(AlbumView.PROJECT, 3, EditFilter.INCLUDED, AlbumFilter.WIDE))
        assertFalse(excluded.matchesAlbum(AlbumView.PROJECT, 4, EditFilter.EXCLUDED, AlbumFilter.ALL))
        assertTrue(source.matchesAlbum(AlbumView.ALL, 4, EditFilter.INCLUDED, AlbumFilter.ALL))
    }

    @Test fun shotCorrectionOverridesModelTag() {
        val corrected = source.copy(userShotType = ShotType.CLOSE_UP.name)
        assertTrue(corrected.matchesAlbum(AlbumView.ALL, null, EditFilter.ALL, AlbumFilter.CLOSE_UP))
        assertFalse(corrected.matchesAlbum(AlbumView.ALL, null, EditFilter.ALL, AlbumFilter.WIDE))
    }

    @Test fun originalQualityAndVoiceFiltersStillApply() {
        fun ClipEntity.accepts(filter: AlbumFilter) = matchesAlbum(AlbumView.PROJECT, 3, EditFilter.ALL, filter)
        assertTrue(source.accepts(AlbumFilter.HIGH_QUALITY))
        assertFalse(source.copy(stabilityScore = 59).accepts(AlbumFilter.HIGH_QUALITY))
        assertFalse(source.copy(sharpnessScore = 59).accepts(AlbumFilter.HIGH_QUALITY))
        assertFalse(source.copy(voiceNote = " ").accepts(AlbumFilter.WITH_VOICE))
        assertTrue(source.copy(voiceNote = "桌面").accepts(AlbumFilter.WITH_VOICE))
    }
}
