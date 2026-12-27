package com.cuelens.app

import com.cuelens.app.model.ExportStatus
import com.cuelens.app.ui.screens.ExportPhase
import com.cuelens.app.ui.screens.resultPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class R15ExportPhaseTest {
    private val local = ExportStatus.Success("video.mp4", aiDisclosed = false)

    @Test fun renderingDoesNotClaimCompletionAtOneHundredPercent() {
        assertEquals(ExportPhase.IDLE, ExportStatus.Idle.resultPhase())
        assertEquals(ExportPhase.RENDERING, ExportStatus.Running(100).resultPhase())
    }

    @Test fun pathOrUriAloneCannotConfirmGallerySave() {
        assertEquals(ExportPhase.LOCAL, local.resultPhase())
        assertEquals(ExportPhase.LOCAL, local.copy(galleryUri = "content://media/1").resultPhase())
        assertEquals(ExportPhase.SAVED, local.copy(savedToGallery = true).resultPhase())
    }

    @Test fun renderingFailureAndGalleryFailureAreDifferent() {
        assertEquals(ExportPhase.FAILED, ExportStatus.Failed("failed").resultPhase())
        assertEquals(ExportPhase.GALLERY_FAILED, local.copy(galleryError = "denied").resultPhase())
    }

    @Test fun retryRemainsPendingUntilGalleryConfirms() {
        val retry = local.copy(galleryError = "denied", galleryRetryInFlight = true)
        assertEquals(ExportPhase.RETRYING, retry.resultPhase())
        assertEquals(ExportPhase.SAVED, retry.copy(savedToGallery = true, galleryRetryInFlight = false).resultPhase())
    }

    @Test fun galleryFailureIsNamedAsAFailureNotAsSavedOrShared() {
        assertEquals("相册写入失败", ExportPhase.GALLERY_FAILED.title)
        assertEquals("正在合成", ExportPhase.RENDERING.title)
        assertEquals("本地成片已生成", ExportPhase.LOCAL.title)
        assertEquals("已保存到相册", ExportPhase.SAVED.title)
        assertEquals("正在保存到相册", ExportPhase.RETRYING.title)
        assertEquals("导出失败", ExportPhase.FAILED.title)
        assertEquals(ExportPhase.entries.size, ExportPhase.entries.map { it.title }.distinct().size)
        assertFalse(ExportPhase.GALLERY_FAILED.title.contains("已保存") || ExportPhase.GALLERY_FAILED.title.contains("已分享"))
    }
}
