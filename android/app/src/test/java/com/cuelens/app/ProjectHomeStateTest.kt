package com.cuelens.app

import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.model.*
import com.cuelens.app.ui.CueTab
import com.cuelens.app.ui.screens.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ProjectHomeStateTest {
    private val project = ProjectEntity(id = 7, title = "Cafe 日记", templateName = "FOOD_EXPLORE", userIntent = "private")
    private val shots = PostShootGapReport(7, "Cafe", false, 3, 3, 100, emptyList(), "", "")

    private fun hint(export: ExportStatus = ExportStatus.Idle, blocked: Int = 0, missing: Int = 0,
                     pending: Boolean = false, report: PostShootGapReport? = shots) =
        projectHint(project.id, report, export, blocked, missing, pending)

    @Test fun reopenActiveProjectWithoutResetAndGuardCrossProjectWork() {
        assertEquals(HomeProjectAction.RESUME, projectAction(7, 7, busy = true, hasUndoHistory = true))
        assertEquals(HomeProjectAction.BUSY, projectAction(7, 8, busy = true, hasUndoHistory = true))
        assertEquals(HomeProjectAction.CONFIRM_SWITCH, projectAction(7, 8, busy = false, hasUndoHistory = true))
        assertEquals(HomeProjectAction.OPEN, projectAction(7, 8, busy = false, hasUndoHistory = false))
        assertEquals(HomeProjectAction.OPEN, projectAction(null, 8, busy = false, hasUndoHistory = true))
    }

    @Test fun noStaleOrEmptyChecklist() {
        assertNull(hint(report = shots.copy(projectId = 8)))
        assertNull(hint(report = shots.copy(totalSlots = 0)))
        assertNull(hint(report = null))
    }

    @Test fun checklistUsesRealGapsAndCandidates() {
        val gap = SlotGapReportItem(1, 0, "窗边", ShotType.entries.first(), "", 0, 0, emptyList(),
            SlotGapStatus.MISSING, "")
        assertEquals("1 镜待完善 · 查看清单", hint(report = shots.copy(items = listOf(gap), candidateSlots = 2))?.message)
        assertEquals("2 镜待确认 · 查看清单", hint(report = shots.copy(candidateSlots = 2))?.message)
        assertEquals(HomeDestination.CHECKLIST, hint()?.destination)
    }

    @Test fun failedExportBeatsShotAndMediaHintsAndDoesNotLeakPath() {
        val result = hint(ExportStatus.Failed("/private/video.mp4"), 1, 2, true)!!
        assertTrue(result.warning)
        assertFalse(result.message.contains("private"))
        assertEquals(CueTab.EDIT, primaryTab(CueTab.CAMERA, 0, result))
    }

    @Test fun runningAndGalleryFailureStayInStudio() {
        assertEquals("正在导出 100% · 查看进度", hint(ExportStatus.Running(101))?.message)
        val result = hint(ExportStatus.Success("private", false, galleryError = "error"))!!
        assertTrue(result.warning)
        assertEquals(HomeDestination.EDIT, result.destination)
    }

    @Test fun priorityKeepsRecoveryActionable() {
        assertEquals(HomeDestination.ALBUM, hint(blocked = 1, missing = 2)?.destination)
        assertTrue(hint(blocked = 1, pending = true)!!.warning)
        assertEquals(HomeDestination.EDIT, hint(pending = true)?.destination)
        assertFalse(hint(pending = true)!!.warning)
    }

    @Test fun resumeUsesActualSessionAndMaterial() {
        assertEquals(CueTab.CAMERA, primaryTab(null, 0, null))
        assertEquals(CueTab.EDIT, primaryTab(null, 1, null))
        assertEquals(CueTab.CAMERA, primaryTab(CueTab.CAMERA, 5, hint()))
        assertEquals(CueTab.EDIT, primaryTab(CueTab.EDIT, 5, hint()))
    }

    @Test fun searchTrimsAndDoesNotInspectPrivateNotes() {
        assertTrue(projectMatches(project, "  CAFE "))
        assertTrue(projectMatches(project, "探店"))
        assertFalse(projectMatches(project, "private"))
        assertTrue(projectMatches(project, "  "))
        assertEquals(SceneTemplate.CUSTOM, projectTemplate("unknown"))
    }

    @Test fun mediaProbeHandlesEmptyAndMissingFilesAndSkipsProviders() {
        val source = File.createTempFile("home", ".mp4")
        try {
            assertEquals(1, unavailableFiles(listOf(source.path)))
            source.writeText("test")
            assertEquals(0, unavailableFiles(listOf(source.path, "content://test/1")))
            assertEquals(1, unavailableFiles(listOf(source.path + ".missing", source.path + ".missing")))
        } finally {
            source.delete()
        }
    }
}
