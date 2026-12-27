package com.cuelens.app.releasepack

import com.cuelens.app.export.BatchExportLogic
import com.cuelens.app.model.PublishCopyPack
import com.cuelens.app.model.PublishPlatform
import com.cuelens.app.prepublish.PrePublishStatus
import org.json.JSONArray
import org.json.JSONObject

/**
 * 「一句话发布物料包」步骤状态机 + 清单（manifest）编解码 + 文件命名（纯 Kotlin，JVM 可测）。
 *
 * 与批量导出同一口径：顺序执行、失败暂停等待「重试 / 跳过」、已完成产物绝不覆盖；
 * 单步重试只重跑该步骤，其余已完成项保持不变（清单步骤会在其它步骤重试后自动刷新）。
 */

enum class ReleaseStepStatus(val label: String) {
    PENDING("待产出"),
    RUNNING("生成中"),
    SUCCESS("已完成"),
    FAILED("失败"),
    SKIPPED("已跳过")
}

enum class ReleasePhase { INPUT, PREVIEW, RUNNING, PAUSED, FINISHED }

data class ReleaseStepState(
    val kind: ReleaseStepKind,
    val status: ReleaseStepStatus = ReleaseStepStatus.PENDING,
    val progressPercent: Int = 0,
    val outputPath: String = "",
    val detail: String = "",
    val errorMessage: String = "",
    val attempts: Int = 0
) {
    val fileName: String
        get() = outputPath.substringAfterLast('/').substringAfterLast('\\')
}

/** 发布包完整 UI / 执行状态（纯数据，Android 层只负责填充产物路径）。 */
data class ReleasePackState(
    val phase: ReleasePhase = ReleasePhase.INPUT,
    val requestText: String = "",
    val spec: ReleaseRequestSpec? = null,
    val plan: ReleasePackPlan? = null,
    val steps: List<ReleaseStepState> = emptyList(),
    val activeKind: ReleaseStepKind? = null,
    val folderPath: String = "",
    val manifestPath: String = "",
    val zipPath: String = "",
    val makeZip: Boolean = true,
    val useCloudCopy: Boolean = false,
    val copySourceLabel: String = "",
    val copyPack: PublishCopyPack? = null,
    val prePublishHeadline: String = "",
    val prePublishOverall: PrePublishStatus? = null,
    val isPreparing: Boolean = false,
    val message: String? = null
) {
    val isRunning: Boolean get() = phase == ReleasePhase.RUNNING || isPreparing
    val successCount: Int get() = steps.count { it.status == ReleaseStepStatus.SUCCESS }
    val failedCount: Int get() = steps.count { it.status == ReleaseStepStatus.FAILED }
    val skippedCount: Int get() = steps.count { it.status == ReleaseStepStatus.SKIPPED }
    val activeStep: ReleaseStepState? get() = steps.firstOrNull { it.kind == activeKind }
    val overallPercent: Int
        get() {
            if (steps.isEmpty()) return 0
            val sum = steps.sumOf { step ->
                when (step.status) {
                    ReleaseStepStatus.SUCCESS, ReleaseStepStatus.SKIPPED -> 100
                    ReleaseStepStatus.RUNNING, ReleaseStepStatus.FAILED -> step.progressPercent.coerceIn(0, 100)
                    ReleaseStepStatus.PENDING -> 0
                }
            }
            return (sum / steps.size).coerceIn(0, 100)
        }
}

object ReleasePackLogic {

    const val MANIFEST_FILE_NAME = "manifest.json"

    // ---------------------------------------------------------------------
    // 文件 / 文件夹命名（沿用批量导出与分享长图的安全命名思路）
    // ---------------------------------------------------------------------

    fun packFolderName(projectTitle: String, timestampMs: Long): String =
        "release_${BatchExportLogic.safeTitle(projectTitle, 16)}_$timestampMs"

    fun videoFileName(aspectTag: String): String = "final_${aspectTag.ifBlank { "orig" }}.mp4"
    fun coverFileName(aspectTag: String): String = "cover_${aspectTag.ifBlank { "orig" }}.jpg"
    const val REVIEW_FILE_NAME = "share_review.jpg"
    const val COPY_FILE_NAME = "copy_pack.txt"
    const val CHAPTERS_FILE_NAME = "chapters.txt"
    const val RECEIPT_BASE_NAME = "receipt"
    fun zipFileName(folderName: String): String = "$folderName.zip"

    // ---------------------------------------------------------------------
    // 步骤状态机
    // ---------------------------------------------------------------------

    /** 由计划创建执行状态：第一步置 RUNNING，其余 PENDING。 */
    fun start(
        plan: ReleasePackPlan,
        folderPath: String,
        makeZip: Boolean,
        useCloudCopy: Boolean,
        previous: ReleasePackState = ReleasePackState()
    ): ReleasePackState {
        val steps = plan.steps.mapIndexed { idx, kind ->
            ReleaseStepState(
                kind = kind,
                status = if (idx == 0) ReleaseStepStatus.RUNNING else ReleaseStepStatus.PENDING,
                attempts = if (idx == 0) 1 else 0
            )
        }
        return previous.copy(
            phase = ReleasePhase.RUNNING,
            steps = steps,
            activeKind = steps.firstOrNull()?.kind,
            folderPath = folderPath,
            manifestPath = "",
            zipPath = "",
            makeZip = makeZip,
            useCloudCopy = useCloudCopy,
            copySourceLabel = "",
            copyPack = null,
            isPreparing = false,
            message = null
        )
    }

    fun updateProgress(state: ReleasePackState, kind: ReleaseStepKind, percent: Int): ReleasePackState {
        if (state.phase != ReleasePhase.RUNNING || state.activeKind != kind) return state
        val idx = state.steps.indexOfFirst { it.kind == kind }
        val item = state.steps.getOrNull(idx) ?: return state
        if (item.status != ReleaseStepStatus.RUNNING) return state
        val clamped = percent.coerceIn(0, 100)
        if (clamped == item.progressPercent) return state
        val updated = state.steps.toMutableList()
        updated[idx] = item.copy(progressPercent = clamped)
        return state.copy(steps = updated)
    }

    /** 当前步骤成功：记录产物路径并推进到下一个 PENDING；无剩余时 FINISHED。 */
    fun onSuccess(
        state: ReleasePackState,
        kind: ReleaseStepKind,
        outputPath: String,
        detail: String = ""
    ): ReleasePackState {
        if (state.phase != ReleasePhase.RUNNING || state.activeKind != kind) return state
        val idx = state.steps.indexOfFirst { it.kind == kind }
        val item = state.steps.getOrNull(idx) ?: return state
        val updated = state.steps.toMutableList()
        updated[idx] = item.copy(
            status = ReleaseStepStatus.SUCCESS,
            progressPercent = 100,
            outputPath = outputPath,
            detail = detail,
            errorMessage = ""
        )
        // 其它步骤重试成功后，已生成的清单需要刷新（产物文件本身不覆盖）
        if (kind != ReleaseStepKind.BUNDLE) {
            val bundleIdx = updated.indexOfFirst { it.kind == ReleaseStepKind.BUNDLE }
            if (bundleIdx >= 0 && updated[bundleIdx].status == ReleaseStepStatus.SUCCESS) {
                updated[bundleIdx] = updated[bundleIdx].copy(status = ReleaseStepStatus.PENDING, progressPercent = 0)
            }
        }
        return advance(state, updated)
    }

    /** 当前步骤失败：保留已完成产物，暂停等待「重试 / 跳过」。 */
    fun onError(state: ReleasePackState, kind: ReleaseStepKind, message: String): ReleasePackState {
        if (state.phase != ReleasePhase.RUNNING || state.activeKind != kind) return state
        val idx = state.steps.indexOfFirst { it.kind == kind }
        val item = state.steps.getOrNull(idx) ?: return state
        val updated = state.steps.toMutableList()
        updated[idx] = item.copy(status = ReleaseStepStatus.FAILED, errorMessage = message.ifBlank { "生成失败" })
        return state.copy(steps = updated, phase = ReleasePhase.PAUSED)
    }

    /** 单步重试：仅失败 / 已跳过项可重试；已完成项保持不变。 */
    fun retry(state: ReleasePackState, kind: ReleaseStepKind): ReleasePackState? {
        if (state.phase != ReleasePhase.PAUSED && state.phase != ReleasePhase.FINISHED) return null
        val idx = state.steps.indexOfFirst { it.kind == kind }
        val item = state.steps.getOrNull(idx) ?: return null
        if (item.status != ReleaseStepStatus.FAILED && item.status != ReleaseStepStatus.SKIPPED) return null
        val updated = state.steps.toMutableList()
        updated[idx] = item.copy(
            status = ReleaseStepStatus.RUNNING,
            progressPercent = 0,
            errorMessage = "",
            attempts = item.attempts + 1
        )
        return state.copy(steps = updated, phase = ReleasePhase.RUNNING, activeKind = kind, message = null)
    }

    /** 跳过当前失败步骤并继续后续待产出项。 */
    fun skip(state: ReleasePackState, kind: ReleaseStepKind): ReleasePackState? {
        if (state.phase != ReleasePhase.PAUSED) return null
        val idx = state.steps.indexOfFirst { it.kind == kind }
        val item = state.steps.getOrNull(idx) ?: return null
        if (item.status != ReleaseStepStatus.FAILED) return null
        val updated = state.steps.toMutableList()
        updated[idx] = item.copy(status = ReleaseStepStatus.SKIPPED)
        return advance(state, updated)
    }

    private fun advance(state: ReleasePackState, updated: MutableList<ReleaseStepState>): ReleasePackState {
        val nextIdx = updated.indexOfFirst { it.status == ReleaseStepStatus.PENDING }
        return if (nextIdx < 0) {
            state.copy(steps = updated.toList(), phase = ReleasePhase.FINISHED, activeKind = null)
        } else {
            val pending = updated[nextIdx]
            updated[nextIdx] = pending.copy(
                status = ReleaseStepStatus.RUNNING,
                progressPercent = 0,
                errorMessage = "",
                attempts = pending.attempts + 1
            )
            state.copy(steps = updated.toList(), phase = ReleasePhase.RUNNING, activeKind = pending.kind)
        }
    }

    fun summaryText(state: ReleasePackState): String = when (state.phase) {
        ReleasePhase.INPUT, ReleasePhase.PREVIEW -> ""
        ReleasePhase.RUNNING -> "正在生成「${state.activeKind?.displayName.orEmpty()}」（${state.successCount + 1}/${state.steps.size}）"
        ReleasePhase.PAUSED -> "「${state.activeKind?.displayName.orEmpty()}」失败，可单步重试或跳过（已完成产物不受影响）"
        ReleasePhase.FINISHED -> buildString {
            append("发布包已生成：${state.successCount} 项完成")
            if (state.skippedCount > 0) append(" · ${state.skippedCount} 项跳过")
            if (state.failedCount > 0) append(" · ${state.failedCount} 项失败")
        }
    }

    // ---------------------------------------------------------------------
    // 通用平台文案（不套用任何平台模板；仅真实口播 / 字幕与已核对事实）
    // ---------------------------------------------------------------------

    /**
     * 「通用」平台文案：标题 / 正文只引用工程标题、真实口播 / 字幕摘句与已核对事实。
     * 返回的 [PublishCopyPack.platform] 仅作为数据载体（内部复用小红书字段结构），
     * 对外展示与清单一律使用「通用」标签，绝不冒充任何平台模板。
     */
    fun composeGeneralCopy(
        projectTitle: String,
        userIntent: String,
        speechSnippets: List<String>,
        verifiedFactLines: List<String>,
        tone: ReleaseTone
    ): PublishCopyPack {
        val title = projectTitle.trim().ifBlank { "今日随拍记录" }
        val snippetBlock = speechSnippets.joinToString("；") { it.take(36) }
            .ifBlank { userIntent.trim().ifBlank { "用镜头记录的一段真实日常" } }
        val factBlock = if (verifiedFactLines.isNotEmpty()) {
            "\n\n📌 已核对真实信息：\n" + verifiedFactLines.joinToString("\n") { "• $it" }
        } else ""
        val opening = tone.openingLine
        val body = buildString {
            if (opening.isNotEmpty()) append(opening).append("\n\n")
            append("记录一下「$title」的真实片段：\n")
            append(snippetBlock)
            append(factBlock)
            append("\n\n所有细节均按现场实拍留档，欢迎交流你的看法。")
        }
        return PublishCopyPack(
            platform = PublishPlatform.XIAOHONGSHU,
            titles = listOf(
                "$title｜真实随拍记录",
                "一段值得回看的日常：$title",
                "$title（现场原声实录）"
            ),
            body = body,
            hashtags = listOf("#随拍记录", "#生活记录", "#真实日常"),
            verifiedFactsUsed = verifiedFactLines
        )
    }

    /** 文案包落盘文本（含平台 / 语气 / 来源标注与已核对事实口径）。 */
    fun formatCopyFile(
        pack: PublishCopyPack,
        platformLabel: String,
        tone: ReleaseTone,
        copySourceLabel: String
    ): String = buildString {
        appendLine("CueLens 发布文案包")
        appendLine("目标平台：$platformLabel")
        appendLine("文案语气：${tone.displayName}")
        appendLine("文案来源：$copySourceLabel")
        appendLine("事实口径：仅引用「事实核对卡」已勾选确认的条目，未核对项绝不出现")
        appendLine()
        appendLine("【推荐标题】")
        pack.titles.forEachIndexed { idx, t -> appendLine("${idx + 1}. $t") }
        appendLine()
        appendLine("【正文】")
        appendLine(pack.body)
        appendLine()
        appendLine("【标签】")
        appendLine(pack.hashtags.joinToString(" "))
        if (pack.verifiedFactsUsed.isNotEmpty()) {
            appendLine()
            appendLine("【已核对事实】")
            pack.verifiedFactsUsed.forEach { appendLine("• $it") }
        }
        if (pack.chapterTimestamps.isNotEmpty()) {
            appendLine()
            appendLine("【章节时间戳】（来源：${pack.chapterSourceLabel.ifBlank { "自动章节" }}）")
            pack.chapterTimestamps.forEach { appendLine(it) }
        }
    }

    // ---------------------------------------------------------------------
    // manifest 编解码
    // ---------------------------------------------------------------------

    data class ManifestItem(
        val kind: String,
        val label: String,
        val status: String,
        val fileName: String,
        val sha256: String?,
        val sizeBytes: Long,
        val detail: String
    )

    data class Manifest(
        val projectTitle: String,
        val createdAtMs: Long,
        val requestText: String,
        val platformLabel: String,
        val toneLabel: String,
        val styleLabel: String,
        val aspectLabel: String,
        val targetDurationSec: Int,
        val copySourceLabel: String,
        val draftVersionName: String,
        val items: List<ManifestItem>,
        val note: String = NOTE
    ) {
        companion object {
            const val SCHEMA = "cuelens.release-pack"
            const val SCHEMA_VERSION = 1
            const val NOTE =
                "本发布包由 CueLens 端侧离线生成；不自动上传到任何平台。文案仅引用已核对事实；" +
                    "成片沿用既有隐私同意 / 事实核对 / 脱敏门禁与 AI 辅助声明。各文件 SHA-256 为整文件摘要。"
        }
    }

    fun encodeManifest(manifest: Manifest): String {
        val root = JSONObject()
            .put("schema", Manifest.SCHEMA)
            .put("schemaVersion", Manifest.SCHEMA_VERSION)
            .put("projectTitle", manifest.projectTitle)
            .put("createdAtMs", manifest.createdAtMs)
            .put("requestText", manifest.requestText)
            .put("platform", manifest.platformLabel)
            .put("tone", manifest.toneLabel)
            .put("narrativeStyle", manifest.styleLabel)
            .put("aspectRatio", manifest.aspectLabel)
            .put("targetDurationSec", manifest.targetDurationSec)
            .put("copySource", manifest.copySourceLabel)
            .put("draftVersionName", manifest.draftVersionName)
            .put("note", manifest.note)
        val arr = JSONArray()
        manifest.items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("kind", item.kind)
                    .put("label", item.label)
                    .put("status", item.status)
                    .put("fileName", item.fileName)
                    .put("sha256", item.sha256 ?: JSONObject.NULL)
                    .put("sizeBytes", item.sizeBytes)
                    .put("detail", item.detail)
            )
        }
        root.put("items", arr)
        return root.toString(2)
    }

    fun decodeManifest(raw: String): Manifest? = runCatching {
        val root = JSONObject(raw)
        if (root.optString("schema") != Manifest.SCHEMA) return null
        val arr = root.optJSONArray("items") ?: JSONArray()
        val items = (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            ManifestItem(
                kind = obj.optString("kind"),
                label = obj.optString("label"),
                status = obj.optString("status"),
                fileName = obj.optString("fileName"),
                sha256 = obj.optString("sha256").takeIf { it.isNotBlank() && it != "null" },
                sizeBytes = obj.optLong("sizeBytes"),
                detail = obj.optString("detail")
            )
        }
        Manifest(
            projectTitle = root.optString("projectTitle"),
            createdAtMs = root.optLong("createdAtMs"),
            requestText = root.optString("requestText"),
            platformLabel = root.optString("platform"),
            toneLabel = root.optString("tone"),
            styleLabel = root.optString("narrativeStyle"),
            aspectLabel = root.optString("aspectRatio"),
            targetDurationSec = root.optInt("targetDurationSec"),
            copySourceLabel = root.optString("copySource"),
            draftVersionName = root.optString("draftVersionName"),
            items = items,
            note = root.optString("note", Manifest.NOTE)
        )
    }.getOrNull()

    /** 由当前步骤状态构建清单条目（sha256 / size 由 Android 层按真实文件填充）。 */
    fun manifestItemsFromSteps(
        steps: List<ReleaseStepState>,
        digestOf: (String) -> Pair<String?, Long>
    ): List<ManifestItem> = steps.map { step ->
        val (sha, size) = if (step.status == ReleaseStepStatus.SUCCESS && step.outputPath.isNotBlank()) {
            digestOf(step.outputPath)
        } else {
            null to 0L
        }
        ManifestItem(
            kind = step.kind.name,
            label = step.kind.displayName,
            status = step.status.label,
            fileName = step.fileName,
            sha256 = sha,
            sizeBytes = size,
            detail = step.detail.ifBlank { step.errorMessage }
        )
    }
}
