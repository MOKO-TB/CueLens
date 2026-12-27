package com.cuelens.app.ui.screens

import android.content.Context
import com.cuelens.app.compare.CreatorDecisionLogic
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ExportReceiptStore
import com.cuelens.app.data.FactCheckEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.data.TimelineVersionEntity
import com.cuelens.app.history.HistorySummaryItem
import com.cuelens.app.journey.CreatorJourneyExtras
import com.cuelens.app.journey.CreatorJourneyInput
import com.cuelens.app.meaning.MeaningCheckReport
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.receipt.LinkedExportInfo
import com.cuelens.app.replace.ResolvedPictureReplacement
import java.io.File

/**
 * R17 · Android 层只读适配：把界面已有的真实数据映射为纯 Kotlin [CreatorJourneyInput]。
 * 只做文件存在性 / 大小 / 修改时间与导出回执索引的只读查询，不修改任何数据、不联网。
 */
internal object CreatorJourneyInputs {

    fun build(
        context: Context,
        project: ProjectEntity?,
        clips: List<ClipEntity>,
        cues: List<SubtitleCueEntity> = emptyList(),
        facts: List<FactCheckEntity> = emptyList(),
        telemetry: List<TelemetryRecordEntity> = emptyList(),
        slots: List<ShotSlotEntity> = emptyList(),
        gapReport: PostShootGapReport? = null,
        versions: List<TimelineVersionEntity> = emptyList(),
        pictureReplacements: List<ResolvedPictureReplacement> = emptyList(),
        meaningReport: MeaningCheckReport? = null,
        historySummaries: List<HistorySummaryItem> = emptyList(),
        undoCount: Int = 0,
        redoCount: Int = 0,
        canUndo: Boolean = false,
        canRedo: Boolean = false,
        canRollbackVersionSwitch: Boolean = false,
        extras: CreatorJourneyExtras = CreatorJourneyExtras(),
        exportedOutputPath: String? = null,
        linkedExport: LinkedExportInfo? = null,
        decisionReport: CreatorDecisionLogic.CreatorDecisionReport? = null,
        nowMs: Long = System.currentTimeMillis()
    ): CreatorJourneyInput {
        if (project == null) {
            return CreatorJourneyInput(project = null, generatedAtMs = nowMs)
        }
        val mediaCache = HashMap<String, Boolean>()
        fun exists(path: String): Boolean {
            val key = path.trim()
            if (key.isEmpty()) return false
            return mediaCache.getOrPut(key) {
                runCatching { File(key).isFile }.getOrDefault(false)
            }
        }
        val outPath = exportedOutputPath?.trim().orEmpty().ifEmpty { project.lastExportPath?.trim().orEmpty() }
        val outFile = outPath.takeIf { it.isNotEmpty() }?.let { File(it) }
        val outExists = outFile?.let { runCatching { it.isFile }.getOrDefault(false) }
        val outSize = if (outExists == true && outFile != null) runCatching { outFile.length() }.getOrNull() else null
        val outModified = if (outExists == true && outFile != null) {
            runCatching { outFile.lastModified() }.getOrNull()?.takeIf { it > 0L }
        } else null
        val linked = linkedExport ?: runCatching { ExportReceiptStore.find(context, outPath) }.getOrNull()
        return CreatorJourneyInput(
            project = project,
            clips = clips,
            cues = cues,
            facts = facts,
            telemetry = telemetry,
            slots = slots,
            gapReport = gapReport,
            versions = versions,
            pictureReplacements = pictureReplacements,
            meaningReport = meaningReport,
            historySummaries = historySummaries,
            undoCount = undoCount,
            redoCount = redoCount,
            canUndo = canUndo,
            canRedo = canRedo,
            canRollbackVersionSwitch = canRollbackVersionSwitch,
            extras = extras,
            exportedOutputPath = outPath.takeIf { it.isNotEmpty() },
            exportFileExists = outExists,
            exportFileSizeBytes = outSize,
            exportFileModifiedAtMs = outModified,
            linkedReceiptNo = linked?.receiptNo,
            linkedReceiptIssuedAtMs = linked?.issuedAtMs,
            decisionReport = decisionReport,
            mediaExists = { path -> exists(path) },
            generatedAtMs = if (nowMs > 0L) nowMs else System.currentTimeMillis()
        )
    }
}
