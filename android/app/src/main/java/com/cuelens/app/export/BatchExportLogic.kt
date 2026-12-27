package com.cuelens.app.export

import com.cuelens.app.model.ExportAspectRatio

/**
 * 多画幅批量导出的纯逻辑（无 Android 依赖，JVM 可测）：
 * - 画幅选项与默认勾选（沿用 [ExportAspectRatio]，含 16:9 / 9:16 / 1:1）；
 * - 文件名画幅后缀：导出目录与系统相册文件名均带画幅标识；
 * - 顺序任务队列状态机：逐项进度、失败时暂停等待「跳过 / 重试」、已完成文件不受后续失败影响，
 *   支持把跳过 / 失败的画幅重新排队（已成功项保持不动）。
 */
object BatchExportLogic {

    /** 批量导出可选画幅（不含「原画幅」；顺序即界面展示顺序）。 */
    val BATCH_ASPECT_OPTIONS: List<ExportAspectRatio> = listOf(
        ExportAspectRatio.LANDSCAPE_16_9,
        ExportAspectRatio.PORTRAIT_9_16,
        ExportAspectRatio.SQUARE_1_1,
        ExportAspectRatio.SOCIAL_3_4
    )

    /** 默认勾选：16:9 / 9:16 / 1:1。 */
    val DEFAULT_BATCH_SELECTION: List<ExportAspectRatio> = listOf(
        ExportAspectRatio.LANDSCAPE_16_9,
        ExportAspectRatio.PORTRAIT_9_16,
        ExportAspectRatio.SQUARE_1_1
    )

    // ---------------------------------------------------------------------
    // 画幅标签与文件命名
    // ---------------------------------------------------------------------

    /** 文件名中的画幅后缀（ASCII，便于跨平台与相册识别）。 */
    fun aspectFileTag(ratio: ExportAspectRatio): String = when (ratio) {
        ExportAspectRatio.ORIGINAL -> "orig"
        ExportAspectRatio.LANDSCAPE_16_9 -> "16x9"
        ExportAspectRatio.PORTRAIT_9_16 -> "9x16"
        ExportAspectRatio.SQUARE_1_1 -> "1x1"
        ExportAspectRatio.SOCIAL_3_4 -> "3x4"
    }

    /** 规范化勾选：去重、剔除「原画幅」与非法项，并按固定展示顺序排序。 */
    fun normalizeSelection(selected: Collection<ExportAspectRatio>): List<ExportAspectRatio> {
        val set = selected.toSet()
        return BATCH_ASPECT_OPTIONS.filter { it in set }
    }

    /** 清理文件名 / 相册标题中的保留字符（保留中文、字母、数字与常见符号）。 */
    fun safeTitle(raw: String, maxChars: Int = 24): String {
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), "_")
            .ifEmpty { "CueLens" }
        return cleaned.take(maxChars).trim().ifEmpty { "CueLens" }
    }

    private fun sanitizeTag(rawTag: String): String =
        rawTag.trim().trim('_', '-').filter { it.isLetterOrDigit() }

    /**
     * 导出目录（应用外部 Movies/CueLens）中的 MP4 文件名。
     * 无画幅标签时与单画幅导出一致：`cuelens_<ts>.mp4`；批量导出为 `cuelens_<ts>_<tag>.mp4`。
     */
    fun buildExportFileName(timestampMs: Long, aspectTag: String = ""): String {
        val tag = sanitizeTag(aspectTag)
        return if (tag.isEmpty()) "cuelens_${timestampMs}.mp4" else "cuelens_${timestampMs}_${tag}.mp4"
    }

    /**
     * 写入系统相册（Movies/CueLens）的 MP4 文件名：`<标题>[_<tag>]_<ts>.mp4`。
     * 无画幅标签时与单画幅导出一致：`<safeTitle>_<ts>.mp4`。
     */
    fun buildGalleryVideoFileName(
        projectTitle: String,
        timestampMs: Long,
        aspectTag: String = ""
    ): String {
        val title = safeTitle(projectTitle, 24)
        val tag = sanitizeTag(aspectTag)
        return if (tag.isEmpty()) "${title}_${timestampMs}.mp4" else "${title}_${tag}_${timestampMs}.mp4"
    }

    // ---------------------------------------------------------------------
    // 顺序任务队列状态机
    // ---------------------------------------------------------------------

    enum class BatchItemStatus { PENDING, RUNNING, SUCCESS, FAILED, SKIPPED }

    enum class BatchPhase { IDLE, RUNNING, AWAITING_DECISION, FINISHED }

    data class BatchExportItem(
        val ratio: ExportAspectRatio,
        val status: BatchItemStatus = BatchItemStatus.PENDING,
        val progressPercent: Int = 0,
        val outputPath: String = "",
        val galleryUri: String? = null,
        val savedToGallery: Boolean = false,
        /** S01：本地成片成功但写入系统相册失败时的原因（本地文件仍可播放 / 分享）。 */
        val galleryError: String = "",
        val errorMessage: String = "",
        val attempts: Int = 0
    ) {
        val fileTag: String get() = BatchExportLogic.aspectFileTag(ratio)
    }

    data class BatchExportState(
        val items: List<BatchExportItem> = emptyList(),
        val phase: BatchPhase = BatchPhase.IDLE,
        val activeIndex: Int = -1,
        val projectTitle: String = "",
        val burnSubtitlesAndBadge: Boolean = true
    ) {
        val isRunning: Boolean get() = phase == BatchPhase.RUNNING
        val isAwaitingDecision: Boolean get() = phase == BatchPhase.AWAITING_DECISION
        val isActive: Boolean get() = isRunning || isAwaitingDecision
        val isFinished: Boolean get() = phase == BatchPhase.FINISHED
        val activeItem: BatchExportItem? get() = items.getOrNull(activeIndex)
        val failedIndex: Int get() = if (phase == BatchPhase.AWAITING_DECISION) activeIndex else -1

        val successCount: Int get() = items.count { it.status == BatchItemStatus.SUCCESS }
        val failedCount: Int get() = items.count { it.status == BatchItemStatus.FAILED }
        val skippedCount: Int get() = items.count { it.status == BatchItemStatus.SKIPPED }
        val pendingCount: Int get() = items.count { it.status == BatchItemStatus.PENDING }
        val hasUnfinished: Boolean
            get() = items.any { it.status == BatchItemStatus.SKIPPED || it.status == BatchItemStatus.FAILED }

        /** 整体进度：成功 / 跳过项记 100，进行中与失败待决策项取当前画幅进度，待导出项 0。 */
        val overallPercent: Int
            get() {
                if (items.isEmpty()) return 0
                val sum = items.sumOf { item ->
                    when (item.status) {
                        BatchItemStatus.SUCCESS, BatchItemStatus.SKIPPED -> 100
                        BatchItemStatus.RUNNING, BatchItemStatus.FAILED -> item.progressPercent.coerceIn(0, 100)
                        BatchItemStatus.PENDING -> 0
                    }
                }
                return (sum / items.size).coerceIn(0, 100)
            }

        /** 当前处理到第几个画幅（1 起；空闲时为 0）。 */
        val activeStepNumber: Int
            get() {
                if (phase == BatchPhase.IDLE || items.isEmpty()) return 0
                if (activeIndex !in items.indices) return items.size
                val doneBefore = items.take(activeIndex).count {
                    it.status == BatchItemStatus.SUCCESS ||
                        it.status == BatchItemStatus.SKIPPED ||
                        it.status == BatchItemStatus.FAILED
                }
                return (doneBefore + 1).coerceIn(1, items.size)
            }
    }

    /**
     * 按勾选画幅创建批次并立即把第一个画幅置为 RUNNING（attempts = 1）。
     * 勾选为空（或仅含「原画幅」）时返回 null。
     */
    fun start(
        selected: Collection<ExportAspectRatio>,
        projectTitle: String,
        burnSubtitlesAndBadge: Boolean = true
    ): BatchExportState? {
        val ratios = normalizeSelection(selected)
        if (ratios.isEmpty()) return null
        val items = ratios.mapIndexed { idx, ratio ->
            BatchExportItem(
                ratio = ratio,
                status = if (idx == 0) BatchItemStatus.RUNNING else BatchItemStatus.PENDING,
                attempts = if (idx == 0) 1 else 0
            )
        }
        return BatchExportState(
            items = items,
            phase = BatchPhase.RUNNING,
            activeIndex = 0,
            projectTitle = projectTitle,
            burnSubtitlesAndBadge = burnSubtitlesAndBadge
        )
    }

    /** 更新当前进行中画幅的进度（非当前项或非运行态时忽略）。 */
    fun updateProgress(state: BatchExportState, index: Int, percent: Int): BatchExportState {
        if (state.phase != BatchPhase.RUNNING || index != state.activeIndex) return state
        val item = state.items.getOrNull(index) ?: return state
        if (item.status != BatchItemStatus.RUNNING) return state
        val clamped = percent.coerceIn(0, 100)
        if (clamped == item.progressPercent) return state
        val updated = state.items.toMutableList()
        updated[index] = item.copy(progressPercent = clamped)
        return state.copy(items = updated)
    }

    /**
     * 当前画幅导出成功：记 100% 与输出信息，并自动推进到下一个待导出画幅；
     * 没有剩余时进入 FINISHED（已完成项的输出路径保持不变）。
     */
    fun onItemSuccess(
        state: BatchExportState,
        index: Int,
        outputPath: String,
        galleryUri: String? = null,
        savedToGallery: Boolean = false,
        galleryError: String = ""
    ): BatchExportState {
        if (state.phase != BatchPhase.RUNNING || index != state.activeIndex) return state
        val item = state.items.getOrNull(index) ?: return state
        val updated = state.items.toMutableList()
        updated[index] = item.copy(
            status = BatchItemStatus.SUCCESS,
            progressPercent = 100,
            outputPath = outputPath,
            galleryUri = galleryUri,
            savedToGallery = savedToGallery,
            galleryError = if (savedToGallery) "" else galleryError,
            errorMessage = ""
        )
        return advanceToNext(state, updated)
    }

    /** 当前画幅导出失败：保留已完成画幅，暂停在失败项等待用户选择「重试」或「跳过」。 */
    fun onItemError(state: BatchExportState, index: Int, message: String): BatchExportState {
        if (state.phase != BatchPhase.RUNNING || index != state.activeIndex) return state
        val item = state.items.getOrNull(index) ?: return state
        val updated = state.items.toMutableList()
        updated[index] = item.copy(
            status = BatchItemStatus.FAILED,
            errorMessage = message.ifBlank { "导出失败" }
        )
        return state.copy(items = updated, phase = BatchPhase.AWAITING_DECISION)
    }

    /** 跳过当前失败画幅并继续后续画幅；若已无待导出项则结束。 */
    fun skipFailed(state: BatchExportState): BatchExportState {
        if (state.phase != BatchPhase.AWAITING_DECISION) return state
        val idx = state.activeIndex
        val item = state.items.getOrNull(idx) ?: return state
        val updated = state.items.toMutableList()
        updated[idx] = item.copy(status = BatchItemStatus.SKIPPED)
        return advanceToNext(state, updated)
    }

    /** 重试当前失败画幅：进度清零、尝试次数 +1，其余画幅状态不变。 */
    fun retryFailed(state: BatchExportState): BatchExportState {
        if (state.phase != BatchPhase.AWAITING_DECISION) return state
        val idx = state.activeIndex
        val item = state.items.getOrNull(idx) ?: return state
        val updated = state.items.toMutableList()
        updated[idx] = item.copy(
            status = BatchItemStatus.RUNNING,
            progressPercent = 0,
            errorMessage = "",
            attempts = item.attempts + 1
        )
        return state.copy(items = updated, phase = BatchPhase.RUNNING)
    }

    /**
     * 批次结束（或失败待决策后放弃继续）时，把被跳过 / 失败的画幅重新排队并开始下一轮；
     * 已成功的画幅与其输出文件保持不动。无可重试项或仍在进行中时返回 null。
     */
    fun requeueUnfinished(state: BatchExportState): BatchExportState? {
        if (state.isActive || !state.hasUnfinished) return null
        val updated = state.items.map { item ->
            if (item.status == BatchItemStatus.SKIPPED || item.status == BatchItemStatus.FAILED) {
                item.copy(status = BatchItemStatus.PENDING, progressPercent = 0, errorMessage = "")
            } else {
                item
            }
        }.toMutableList()
        return advanceToNext(state, updated)
    }

    /** 把下一个 PENDING 项置为 RUNNING（attempts +1）；没有待导出项时进入 FINISHED。 */
    private fun advanceToNext(state: BatchExportState, updatedItems: MutableList<BatchExportItem>): BatchExportState {
        val next = updatedItems.indexOfFirst { it.status == BatchItemStatus.PENDING }
        return if (next < 0) {
            state.copy(items = updatedItems.toList(), phase = BatchPhase.FINISHED, activeIndex = -1)
        } else {
            val pending = updatedItems[next]
            updatedItems[next] = pending.copy(
                status = BatchItemStatus.RUNNING,
                progressPercent = 0,
                errorMessage = "",
                attempts = pending.attempts + 1
            )
            state.copy(items = updatedItems.toList(), phase = BatchPhase.RUNNING, activeIndex = next)
        }
    }

    /** 批次状态的一句话摘要（界面与测试共用）。 */
    fun summaryText(state: BatchExportState): String {
        if (state.items.isEmpty()) return ""
        return when (state.phase) {
            BatchPhase.IDLE -> ""
            BatchPhase.RUNNING -> "正在导出第 ${state.activeStepNumber} / ${state.items.size} 个画幅"
            BatchPhase.AWAITING_DECISION -> "第 ${state.activeStepNumber} / ${state.items.size} 个画幅导出失败"
            BatchPhase.FINISHED -> buildString {
                append("已导出 ${state.successCount} 个画幅")
                val galleryFailed = state.items.count { it.status == BatchItemStatus.SUCCESS && !it.savedToGallery && it.galleryError.isNotBlank() }
                if (galleryFailed > 0) append(" · 其中 $galleryFailed 个本地可用但相册保存失败")
                if (state.skippedCount > 0) append(" · 跳过 ${state.skippedCount} 个")
                if (state.failedCount > 0) append(" · 失败 ${state.failedCount} 个")
            }
        }
    }
}
