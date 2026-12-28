package com.cuelens.app

import com.cuelens.app.cloud.DemoFallbackPlanner
import com.cuelens.app.cloud.DemoInstallPolicy
import com.cuelens.app.cloud.DemoProjectFactory
import com.cuelens.app.cloud.DemoProjectInstallerCore
import com.cuelens.app.cloud.DemoProjectStore
import com.cuelens.app.cloud.DemoResetTarget
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.PostShootGapReportBuilder
import com.cuelens.app.replace.PictureReplacementEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * R18 · 演示工程安装 / 重置核心：首次、重复、失败清理、低存储（ENOSPC）、同名用户工程、覆盖确认与回退顺序。
 */
class DemoInstallCoreTest {

    private class FakeDemoStore(
        initialProjects: List<ProjectEntity> = emptyList(),
        initialClips: List<ClipEntity> = emptyList(),
        initialSlots: List<ShotSlotEntity> = emptyList()
    ) : DemoProjectStore {
        val projects = initialProjects.toMutableList()
        val slots = initialSlots.groupBy { it.projectId }.mapValues { it.value.toMutableList() }.toMutableMap()
        val clips = initialClips.toMutableList()
        val facts = mutableListOf<FactCheckEntity>()
        val deleteCalls = mutableListOf<Long>()
        var nextId = 100L
        var failOnInsertClipAt: Int? = null
        var failOnInsertProject = false
        private var clipInserts = 0

        override suspend fun allProjects(): List<ProjectEntity> = projects.toList()

        override suspend fun insertProject(project: ProjectEntity): Long {
            if (failOnInsertProject) throw IOException("模拟数据库写入失败")
            val id = nextId++
            projects += project.copy(id = id)
            return id
        }

        override suspend fun insertSlots(slots: List<ShotSlotEntity>) {
            val projectId = slots.firstOrNull()?.projectId ?: return
            val base = projectId * 1000L
            this.slots.getOrPut(projectId) { mutableListOf() } += slots.mapIndexed { index, slot ->
                slot.copy(id = base + index)
            }
        }

        override suspend fun getSlots(projectId: Long): List<ShotSlotEntity> =
            slots[projectId].orEmpty().sortedBy { it.orderIndex }

        override suspend fun insertClip(clip: ClipEntity): Long {
            clipInserts++
            if (failOnInsertClipAt == clipInserts) throw IOException("No space left on device")
            val id = nextId++
            clips += clip.copy(id = id)
            return id
        }

        override suspend fun insertFacts(facts: List<FactCheckEntity>) {
            this.facts += facts
        }

        override suspend fun deleteProject(projectId: Long) {
            deleteCalls += projectId
            projects.removeAll { it.id == projectId }
            slots.remove(projectId)
            clips.removeAll { it.projectId == projectId }
            facts.removeAll { it.projectId == projectId }
        }

        fun clipsOf(projectId: Long): List<ClipEntity> =
            clips.filter { it.projectId == projectId }.sortedBy { it.timelineOrder }

        fun slotsOf(projectId: Long): List<ShotSlotEntity> =
            slots[projectId].orEmpty().sortedBy { it.orderIndex }

        fun factsOf(projectId: Long): List<FactCheckEntity> = facts.filter { it.projectId == projectId }
    }

    private fun <T> withTempDir(block: (File) -> T): T {
        val dir = Files.createTempDirectory("cuelens_r18_install_").toFile()
        try {
            return block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun core(
        store: DemoProjectStore,
        root: File,
        renderCalls: MutableList<Int>? = null,
        failAtScene: Int? = null,
        now: Long = 1_700_000_000_000L
    ): DemoProjectInstallerCore = DemoProjectInstallerCore(
        store = store,
        demoDir = File(root, "demo_clips"),
        stagingRoot = File(root, "demo_clips_staging"),
        renderVideo = { outFile, sceneIndex ->
            renderCalls?.add(sceneIndex)
            if (failAtScene == sceneIndex) throw IOException("No space left on device")
            outFile.parentFile?.mkdirs()
            outFile.writeBytes(ByteArray(5_000) { sceneIndex.toByte() })
        },
        thumbnailFor = { path -> "thumb:${File(path).name}" },
        clock = { now }
    )

    @Test
    fun `old same-title VFR project and its files survive an upgrade and a retry`() = withTempDir { root ->
        val legacy = DemoProjectFactory.buildSeed(7L).project.copy(userIntent = "保留旧演示的编辑")
        val store = FakeDemoStore(listOf(legacy))
        val oldFile = File(root, "demo_clips/demo_1_wide.mp4")
        oldFile.parentFile!!.mkdirs()
        val original = ByteArray(5000) { 42 }
        oldFile.writeBytes(original)
        val failed = runCatching { runBlocking { core(store, root, failAtScene = 3).installOrReuse() } }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals(listOf(legacy), store.projects)
        assertEquals(listOf(oldFile), oldFile.parentFile!!.listFiles()!!.toList())

        val renders = mutableListOf<Int>()
        val installer = core(store, root, renders)
        val fresh = runBlocking { installer.installOrReuse() }
        assertFalse(fresh.reused)
        assertEquals(listOf(0, 1, 2, 3, 4), renders)
        assertTrue(store.projects.contains(legacy))
        assertTrue(original.contentEquals(oldFile.readBytes()))
        assertTrue(store.clipsOf(fresh.projectId).all { File(it.filePath).name.startsWith("demo_cfr30_v1_") })
        assertEquals(fresh.projectId, runBlocking { installer.installOrReuse() }.projectId)
        assertEquals(2, store.projects.size)
        assertTrue(store.deleteCalls.isEmpty())
    }

    @Test
    fun `first install writes marked demo with one recoverable gap and repeat install reuses it`() = withTempDir { root ->
        val store = FakeDemoStore()
        val renderCalls = mutableListOf<Int>()
        val installer = core(store, root, renderCalls)

        val first = runBlocking { installer.installOrReuse() }
        assertFalse(first.reused)
        assertTrue(first.title.startsWith(DemoProjectFactory.DEMO_TITLE))
        assertEquals(1, store.projects.size)
        val project = store.projects.single()
        assertTrue(project.isDemoData)
        assertTrue(project.userIntent.contains("演示数据"))
        assertTrue(project.userIntent.contains(DemoProjectFactory.MAIN_QUOTE))
        assertTrue(project.userIntent.contains("v0.23.0 / 32"))
        assertFalse(project.userIntent.contains("v0.22.1 / 31"))
        assertEquals(listOf(0, 1, 2, 3, 4), renderCalls)

        val demoFiles = File(root, "demo_clips").listFiles().orEmpty().map { it.name }.sorted()
        assertEquals(
            listOf("demo_cfr30_v1_1_wide.mp4", "demo_cfr30_v1_2_transition.mp4", "demo_cfr30_v1_3_medium.mp4", "demo_cfr30_v1_4_close_up.mp4", "demo_cfr30_v1_5_talking.mp4"),
            demoFiles
        )
        val slots = store.slotsOf(first.projectId)
        val clips = store.clipsOf(first.projectId)
        assertEquals(6, slots.size)
        assertEquals(5, clips.size)
        // 5 段素材绑定槽位 0、1、2、3、5；槽位 4「桌边插座特写」故意缺失。
        assertEquals(listOf(0, 1, 2, 3, 5), clips.map { clip -> slots.first { it.id == clip.slotId }.orderIndex })
        assertEquals(3, store.factsOf(first.projectId).size)

        val report = PostShootGapReportBuilder.build(
            projectId = first.projectId,
            projectTitle = project.title,
            slots = slots,
            clips = clips,
            isDemoData = true
        )
        assertTrue(report.isDemoData)
        assertEquals(6, report.totalSlots)
        assertEquals(5, report.coveredSlots)
        assertEquals(1, report.missingItems.size)
        assertTrue(report.missingItems.single().title.contains("插座"))
        assertTrue(report.missingItems.single().guidance.contains("不推断全店"))

        // 口述主片 + 中景候选：可生成通过校验的「只换画面，保留原声」草稿（拒绝相机权限时的恢复路径）。
        val draft = DemoFallbackPlanner.draft(first.projectId, clips)
        assertNotNull(draft)
        assertEquals(clips.last().id, draft!!.mainClipId)
        assertEquals(clips[2].id, draft.supplementClipId)
        assertEquals(0L, draft.targetStartMs)
        assertEquals(4_000L, draft.targetEndMs)
        assertEquals(0L, draft.sourceStartMs)
        assertEquals(4_000L, draft.sourceEndMs)
        val validation = PictureReplacementEngine.validateDraft(
            draft = draft,
            clips = clips,
            fileExists = { File(it).exists() },
            sensitiveRedactionEnabled = false
        )
        assertTrue(validation.valid)
        assertTrue(File(root, "demo_clips_staging").listFiles().isNullOrEmpty())

        // 重复安装：复用同一演示工程，不再渲染、不新增工程。
        val second = runBlocking { installer.installOrReuse() }
        assertTrue(second.reused)
        assertEquals(first.projectId, second.projectId)
        assertEquals(1, store.projects.size)
        assertEquals(5, renderCalls.size)
        assertEquals(0, store.deleteCalls.size)
    }

    @Test
    fun `render failure cleans staging promoted files and leaves no partial project`() = withTempDir { root ->
        val store = FakeDemoStore()
        val installer = core(store, root, failAtScene = 2)
        val error = runCatching { runBlocking { installer.installOrReuse() } }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(store.projects.isEmpty())
        assertTrue(store.clips.isEmpty())
        assertTrue(store.facts.isEmpty())
        assertTrue(File(root, "demo_clips").listFiles().isNullOrEmpty())
        assertTrue(File(root, "demo_clips_staging").listFiles().isNullOrEmpty())
    }

    @Test
    fun `db failure after files promoted rolls back project and deletes files created this attempt`() = withTempDir { root ->
        val store = FakeDemoStore().apply { failOnInsertClipAt = 2 }
        val installer = core(store, root)
        val error = runCatching { runBlocking { installer.installOrReuse() } }.exceptionOrNull()
        assertTrue(error is IOException)
        assertTrue(store.projects.isEmpty())
        assertTrue(store.clips.isEmpty())
        assertTrue(store.facts.isEmpty())
        assertTrue(store.deleteCalls.contains(100L))
        assertTrue(File(root, "demo_clips").listFiles().isNullOrEmpty())
        assertTrue(File(root, "demo_clips_staging").listFiles().isNullOrEmpty())
    }

    @Test
    fun `preExistingValidDemoFilesAreReusedAndKeptWhenALaterRenderFails`() = withTempDir { root ->
        val demoDir = File(root, "demo_clips").apply { mkdirs() }
        val existing1 = File(demoDir, "demo_cfr30_v1_1_wide.mp4").apply { writeBytes(ByteArray(5_000)) }
        val existing2 = File(demoDir, "demo_cfr30_v1_2_transition.mp4").apply { writeBytes(ByteArray(5_000)) }
        val store = FakeDemoStore()
        val renderCalls = mutableListOf<Int>()
        val installer = core(store, root, renderCalls, failAtScene = 2)
        val error = runCatching { runBlocking { installer.installOrReuse() } }.exceptionOrNull()
        assertTrue(error is IOException)
        // 已存在且可用的素材不被重渲染；失败时只清理本次新生成的文件，已有素材保留。
        assertEquals(listOf(2), renderCalls)
        assertTrue(existing1.exists() && existing1.length() == 5_000L)
        assertTrue(existing2.exists() && existing2.length() == 5_000L)
        assertEquals(listOf("demo_cfr30_v1_1_wide.mp4", "demo_cfr30_v1_2_transition.mp4"), demoDir.listFiles().orEmpty().map { it.name }.sorted())
        assertTrue(store.projects.isEmpty())
        assertTrue(File(root, "demo_clips_staging").listFiles().isNullOrEmpty())
    }

    @Test
    fun `reset creates a new independent copy and never deletes a same title user project`() = withTempDir { root ->
        val oldDemo = ProjectEntity(id = 1L, title = DemoProjectFactory.DEMO_TITLE, templateName = "CUSTOM", userIntent = "旧演示", isDemoData = true)
        val user = ProjectEntity(id = 2L, title = DemoProjectFactory.DEMO_TITLE, templateName = "CUSTOM", userIntent = "我的真实项目", isDemoData = false)
        val userClip = ClipEntity(
            id = 50L, projectId = 2L, filePath = "/user/real_clip.mp4", durationMs = 8_000L,
            shotType = "WIDE", sharpnessScore = 80, exposureScore = 80, stabilityScore = 80,
            engineTag = "user-camera", voiceNote = "用户真实口述"
        )
        val userSlot = ShotSlotEntity(id = 60L, projectId = 2L, orderIndex = 0, title = "用户槽位", shotType = "WIDE", guidance = "用户分镜")
        val store = FakeDemoStore(listOf(oldDemo, user), listOf(userClip), listOf(userSlot))
        val installer = core(store, root)
        val userSnapshot = Triple(user, listOf(userClip), listOf(userSlot))

        // 1) 默认重置：新建独立副本，旧演示与同名用户工程都保留。
        val created = runBlocking { installer.reset() }
        assertTrue(created.created)
        assertTrue(created.createdTitle.contains("副本 2"))
        assertNull(created.replacedDemoProjectId)
        assertTrue(created.oldDemoPreserved)
        assertTrue(store.projects.any { it.id == 1L && it.isDemoData })
        assertTrue(store.projects.any { it.id == 2L && !it.isDemoData })
        assertEquals(userSnapshot, Triple(store.projects.first { it.id == 2L }, store.clipsOf(2L), store.slotsOf(2L)))
        assertEquals(3, store.projects.size)
        val newSlots = store.slotsOf(created.createdProjectId!!)
        val newClips = store.clipsOf(created.createdProjectId!!)
        assertEquals(6, newSlots.size)
        assertEquals(5, newClips.size)
        assertTrue(newSlots[4].title.contains("插座"))
        assertEquals(0, store.deleteCalls.size)

        // 2) 指定覆盖同名用户工程（即使 confirm=true）：拒绝删除，仍新建副本。
        val refused = runBlocking { installer.reset(overwriteDemoId = 2L, confirmOverwrite = true) }
        assertTrue(refused.created)
        assertEquals(2L, refused.refusedUserProjectId)
        assertNull(refused.replacedDemoProjectId)
        assertTrue(refused.oldDemoPreserved)
        assertEquals(userSnapshot, Triple(store.projects.first { it.id == 2L }, store.clipsOf(2L), store.slotsOf(2L)))
        assertFalse(store.deleteCalls.contains(2L))

        // 3) 指定覆盖旧演示但未确认：需要确认，不新建也不删除。
        val beforeNeedsConfirm = store.projects.size
        val needsConfirm = runBlocking { installer.reset(overwriteDemoId = 1L, confirmOverwrite = false) }
        assertFalse(needsConfirm.created)
        assertEquals(1L, needsConfirm.needsConfirmProjectId)
        assertEquals(beforeNeedsConfirm, store.projects.size)
        assertTrue(store.projects.any { it.id == 1L })
        assertFalse(store.deleteCalls.contains(1L))

        // 4) 核对演示标识并确认后：先建新副本，再删除旧演示；同名用户工程仍原样保留。
        val overwritten = runBlocking { installer.reset(overwriteDemoId = 1L, confirmOverwrite = true) }
        assertTrue(overwritten.created)
        assertEquals(1L, overwritten.replacedDemoProjectId)
        assertFalse(overwritten.oldDemoPreserved)
        assertFalse(store.projects.any { it.id == 1L })
        assertTrue(store.projects.any { it.id == 2L && !it.isDemoData })
        assertEquals(userSnapshot, Triple(store.projects.first { it.id == 2L }, store.clipsOf(2L), store.slotsOf(2L)))
        assertEquals(listOf(1L), store.deleteCalls)
    }

    @Test
    fun `reset failure during overwrite keeps the old demo intact`() = withTempDir { root ->
        val oldDemo = ProjectEntity(id = 1L, title = DemoProjectFactory.DEMO_TITLE, templateName = "CUSTOM", userIntent = "旧演示", isDemoData = true)
        val store = FakeDemoStore(listOf(oldDemo))
        val installer = core(store, root, failAtScene = 1)
        val error = runCatching { runBlocking { installer.reset(overwriteDemoId = 1L, confirmOverwrite = true) } }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(listOf(1L), store.projects.map { it.id })
        assertTrue(store.deleteCalls.isEmpty())
        assertTrue(store.clips.isEmpty())
        assertTrue(File(root, "demo_clips").listFiles().isNullOrEmpty())
        assertTrue(File(root, "demo_clips_staging").listFiles().isNullOrEmpty())
    }

    @Test
    fun `install does not reuse a legacy demo or a same title user project`() = withTempDir { root ->
        val legacyDemo = ProjectEntity(id = 1L, title = "演示数据 · 街角咖啡小店", templateName = "FOOD_EXPLORE", userIntent = "旧版演示", isDemoData = true)
        val user = ProjectEntity(id = 2L, title = DemoProjectFactory.DEMO_TITLE, templateName = "CUSTOM", userIntent = "用户项目", isDemoData = false)
        val store = FakeDemoStore(listOf(legacyDemo, user))
        val installer = core(store, root)
        assertNull(DemoInstallPolicy.findReusableDemo(store.projects))

        val outcome = runBlocking { installer.installOrReuse() }
        assertFalse(outcome.reused)
        assertTrue(outcome.title.contains("副本 2"))
        assertEquals(3, store.projects.size)
        assertTrue(store.projects.any { it.id == 1L && it.title.contains("街角咖啡") })
        assertTrue(store.projects.any { it.id == 2L && !it.isDemoData })
        assertEquals(0, store.deleteCalls.size)

        val again = runBlocking { installer.installOrReuse() }
        assertTrue(again.reused)
        assertEquals(outcome.projectId, again.projectId)
        assertEquals(3, store.projects.size)
    }

    @Test
    fun `reset target policy refuses user project by marker not by title`() {
        val user = ProjectEntity(id = 7L, title = DemoProjectFactory.DEMO_TITLE, templateName = "CUSTOM", userIntent = "", isDemoData = false)
        val demo = ProjectEntity(id = 8L, title = "演示数据 · 旧示例", templateName = "CUSTOM", userIntent = "", isDemoData = true)
        val projects = listOf(user, demo)

        assertEquals(DemoResetTarget.CreateNewCopy, DemoInstallPolicy.resolveResetTarget(projects, null, true))
        assertEquals(DemoResetTarget.CreateNewCopy, DemoInstallPolicy.resolveResetTarget(projects, 999L, true))
        assertEquals(DemoResetTarget.RefuseUserProject(7L, DemoProjectFactory.DEMO_TITLE), DemoInstallPolicy.resolveResetTarget(projects, 7L, true))
        assertEquals(DemoResetTarget.NeedsConfirm(8L, "演示数据 · 旧示例"), DemoInstallPolicy.resolveResetTarget(projects, 8L, false))
        assertEquals(DemoResetTarget.OverwriteDemo(8L, "演示数据 · 旧示例"), DemoInstallPolicy.resolveResetTarget(projects, 8L, true))
        assertEquals("${DemoProjectFactory.DEMO_TITLE} · 副本 2", DemoInstallPolicy.nextDemoCopyTitle(projects))
        assertEquals(DemoProjectFactory.DEMO_TITLE, DemoInstallPolicy.nextDemoCopyTitle(listOf(demo)))
    }
}
