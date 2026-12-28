package com.cuelens.app.cloud

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * R18 · 演示工程安装 / 重置的纯 Kotlin 核心（无 Android 依赖，可 JVM 单测）。
 *
 * 规则：
 * - 首次安装：写入一份明确标注「演示数据」的工程（5 段生成素材 + 6 个槽位，其中 1 个故意缺失）；
 * - 重复安装：当前版本演示已存在时复用，不重复渲染、不重复插入；
 * - 重置：优先新建独立演示副本，旧演示与用户工程原样保留；
 * - 覆盖旧示例：仅当目标工程带 isDemoData 演示标识且调用方明确确认时，先新建副本成功后再删除旧演示；
 *   绝不按标题删除或覆盖用户工程；
 * - 失败清理：视频先渲染到临时目录，全部成功后才移入 demo_clips；数据库任一步失败则删除本次半成品工程、
 *   本次新生成的视频文件与临时目录，已有可用素材不受影响。
 */
interface DemoProjectStore {
    suspend fun allProjects(): List<ProjectEntity>
    suspend fun insertProject(project: ProjectEntity): Long
    suspend fun insertSlots(slots: List<ShotSlotEntity>)
    suspend fun getSlots(projectId: Long): List<ShotSlotEntity>
    suspend fun insertClip(clip: ClipEntity): Long
    suspend fun insertFacts(facts: List<FactCheckEntity>)
    suspend fun deleteProject(projectId: Long)
}

data class DemoInstallOutcome(
    val projectId: Long,
    val title: String,
    val reused: Boolean
)

data class DemoResetOutcome(
    val createdProjectId: Long? = null,
    val createdTitle: String = "",
    val replacedDemoProjectId: Long? = null,
    val refusedUserProjectId: Long? = null,
    val needsConfirmProjectId: Long? = null,
    /** 旧演示工程是否仍保留（未覆盖 / 未删除）。 */
    val oldDemoPreserved: Boolean = true
) {
    val created: Boolean get() = createdProjectId != null
}

sealed class DemoResetTarget {
    data object CreateNewCopy : DemoResetTarget()
    data class OverwriteDemo(val projectId: Long, val title: String) : DemoResetTarget()
    data class RefuseUserProject(val projectId: Long, val title: String) : DemoResetTarget()
    data class NeedsConfirm(val projectId: Long, val title: String) : DemoResetTarget()
}

object DemoInstallPolicy {
    const val MIN_VIDEO_BYTES = 4_096L

    fun isUsableDemoVideo(file: File): Boolean =
        file.exists() && file.isFile && file.length() >= MIN_VIDEO_BYTES

    fun findReusableDemo(projects: List<ProjectEntity>): ProjectEntity? =
        projects.firstOrNull { DemoProjectFactory.isCurrentDemoProject(it) }

    /**
     * 解析重置目标：
     * - 未指定覆盖对象 → 新建独立副本；
     * - 指定 id 不存在 → 新建独立副本；
     * - 指定的是用户工程（isDemoData=false）→ 拒绝删除，即使标题与演示工程完全相同；
     * - 指定的是演示工程但未确认 → 需要确认，不做任何删除；
     * - 指定的是演示工程且已确认 → 允许覆盖（仍会先建新副本，成功后才删除）。
     */
    fun resolveResetTarget(
        projects: List<ProjectEntity>,
        overwriteDemoId: Long?,
        confirmOverwrite: Boolean
    ): DemoResetTarget {
        if (overwriteDemoId == null) return DemoResetTarget.CreateNewCopy
        val target = projects.firstOrNull { it.id == overwriteDemoId } ?: return DemoResetTarget.CreateNewCopy
        if (!target.isDemoData) return DemoResetTarget.RefuseUserProject(target.id, target.title)
        if (!confirmOverwrite) return DemoResetTarget.NeedsConfirm(target.id, target.title)
        return DemoResetTarget.OverwriteDemo(target.id, target.title)
    }

    /** 新演示副本标题：避开所有已有工程标题（包括同名用户工程），避免用户误认。 */
    fun nextDemoCopyTitle(projects: List<ProjectEntity>): String {
        val used = projects.map { it.title }.toSet()
        if (DemoProjectFactory.DEMO_TITLE !in used) return DemoProjectFactory.DEMO_TITLE
        var index = 2
        while (true) {
            val candidate = "${DemoProjectFactory.DEMO_TITLE} · 副本 $index"
            if (candidate !in used) return candidate
            index++
        }
    }
}

class DemoProjectInstallerCore(
    private val store: DemoProjectStore,
    private val demoDir: File,
    private val stagingRoot: File,
    private val renderVideo: (outFile: File, sceneIndex: Int) -> Unit,
    private val thumbnailFor: (videoPath: String) -> String,
    private val clock: () -> Long = System::currentTimeMillis
) {
    /** 一键体验 / 首次启动：复用当前版本演示，否则新建一份独立副本（旧版演示不覆盖）。 */
    suspend fun installOrReuse(): DemoInstallOutcome {
        val projects = store.allProjects()
        val existing = DemoInstallPolicy.findReusableDemo(projects)
        if (existing != null) return DemoInstallOutcome(existing.id, existing.title, reused = true)
        val title = DemoInstallPolicy.nextDemoCopyTitle(projects)
        val id = createCopy(title)
        return DemoInstallOutcome(id, title, reused = false)
    }

    /**
     * 重置演示：默认新建独立副本；只有目标带演示标识且 confirmOverwrite=true 时才在副本创建成功后删除旧演示。
     * 目标为用户工程时一律拒绝删除，并仍新建一份独立演示副本。
     */
    suspend fun reset(overwriteDemoId: Long? = null, confirmOverwrite: Boolean = false): DemoResetOutcome {
        val projects = store.allProjects()
        val target = DemoInstallPolicy.resolveResetTarget(projects, overwriteDemoId, confirmOverwrite)
        if (target is DemoResetTarget.NeedsConfirm) {
            return DemoResetOutcome(needsConfirmProjectId = target.projectId, oldDemoPreserved = true)
        }
        val refusedUserProjectId = (target as? DemoResetTarget.RefuseUserProject)?.projectId
        val title = DemoInstallPolicy.nextDemoCopyTitle(projects)
        val createdId = createCopy(title)
        var replacedDemoProjectId: Long? = null
        var oldDemoPreserved = true
        if (target is DemoResetTarget.OverwriteDemo) {
            // 删除前再次核对演示标识：防止目标在创建副本期间被替换为用户工程。
            val fresh = store.allProjects().firstOrNull { it.id == target.projectId }
            if (fresh != null && fresh.isDemoData) {
                store.deleteProject(target.projectId)
                replacedDemoProjectId = target.projectId
                oldDemoPreserved = false
            }
        }
        return DemoResetOutcome(
            createdProjectId = createdId,
            createdTitle = title,
            replacedDemoProjectId = replacedDemoProjectId,
            refusedUserProjectId = refusedUserProjectId,
            oldDemoPreserved = oldDemoPreserved
        )
    }

    private suspend fun createCopy(title: String): Long {
        cleanStaleStaging()
        val now = clock()
        val seed = DemoProjectFactory.buildSeed(0L, now)
        val staging = File(stagingRoot, "$STAGING_PREFIX${UUID.randomUUID()}").apply { mkdirs() }
        val promotedFiles = mutableListOf<File>()
        var projectId = 0L
        try {
            if (!demoDir.exists()) demoDir.mkdirs()
            val videoFiles = seed.clips.mapIndexed { index, clip ->
                val finalFile = File(demoDir, demoFileName(index, clip))
                if (DemoInstallPolicy.isUsableDemoVideo(finalFile)) {
                    finalFile
                } else {
                    val tmp = File(staging, finalFile.name)
                    renderVideo(tmp, index)
                    if (!DemoInstallPolicy.isUsableDemoVideo(tmp)) {
                        throw IOException("演示视频生成失败：${finalFile.name}")
                    }
                    try {
                        if (finalFile.exists()) finalFile.delete()
                        if (!tmp.renameTo(finalFile)) {
                            tmp.copyTo(finalFile, overwrite = true)
                            tmp.delete()
                        }
                    } catch (t: Throwable) {
                        runCatching { if (finalFile.exists()) finalFile.delete() }
                        throw t
                    }
                    promotedFiles += finalFile
                    finalFile
                }
            }
            projectId = store.insertProject(
                seed.project.copy(id = 0L, title = title, createdAt = now, updatedAt = now)
            )
            store.insertSlots(seed.slots.map { it.copy(id = 0L, projectId = projectId) })
            val insertedSlots = store.getSlots(projectId)
            val clipIds = mutableListOf<Long>()
            seed.clips.forEachIndexed { index, clip ->
                val slotIndex = seed.clipSlotIndices.getOrElse(index) { index }
                val slotId = insertedSlots.getOrNull(slotIndex)?.id
                val insertedId = store.insertClip(
                    clip.copy(
                        id = 0L,
                        projectId = projectId,
                        slotId = slotId,
                        filePath = videoFiles[index].absolutePath,
                        thumbnailPath = thumbnailFor(videoFiles[index].absolutePath)
                    )
                )
                clipIds += insertedId
            }
            store.insertFacts(DemoProjectFactory.materializeFacts(projectId, clipIds))
            return projectId
        } catch (t: Throwable) {
            if (projectId != 0L) runCatching { store.deleteProject(projectId) }
            promotedFiles.forEach { runCatching { if (it.exists()) it.delete() } }
            throw t
        } finally {
            runCatching { staging.deleteRecursively() }
        }
    }

    private fun cleanStaleStaging() {
        runCatching {
            stagingRoot.listFiles { file -> file.isDirectory && file.name.startsWith(STAGING_PREFIX) }
                ?.forEach { runCatching { it.deleteRecursively() } }
        }
    }

    private fun demoFileName(index: Int, clip: ClipEntity): String =
        "demo_${DemoProjectFactory.MEDIA_REVISION}_${index + 1}_${clip.shotType.lowercase()}.mp4"

    companion object {
        const val STAGING_PREFIX = "demo_install_"
    }
}
