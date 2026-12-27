package com.cuelens.app.ui

import androidx.lifecycle.viewModelScope
import com.cuelens.app.data.QuoteInsertOutcome
import com.cuelens.app.data.applyQuoteInsert
import com.cuelens.app.history.TimelineStepExtras
import com.cuelens.app.quote.QuoteInsertAnchor
import com.cuelens.app.quote.QuoteInsertDraft
import com.cuelens.app.quote.QuoteRejection
import com.cuelens.app.ui.components.buildTimelineSegmentWindows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 任务卡 04 · 「从原话找画面 → 试放 → 确认插入」的提交状态。
 * 草稿阶段的候选 / 范围 / 插入点全部留在弹窗里，时间线不变；只有 [MainViewModel.applyQuoteInsertDraft] 会写入。
 */
sealed interface QuoteInsertStatus {
    data object Idle : QuoteInsertStatus
    data object Applying : QuoteInsertStatus
    data class Applied(val message: String, val insertedClipId: Long, val incrementMs: Long) : QuoteInsertStatus
    data class Rejected(val message: String) : QuoteInsertStatus
}

/**
 * 确认采用草稿：一次事务内完成校验 + 句尾分割 + 新增裁剪引用；成功后同步右侧预览定位、记录一次撤销步骤
 * （新建片段 / 原话字幕改写 / 07 关联全部纳入同一步），失败不改时间线并保留弹窗。
 */
fun MainViewModel.applyQuoteInsertDraft(draft: QuoteInsertDraft) {
    if (_quoteInsertStatus.value is QuoteInsertStatus.Applying) return
    val projectId = _activeProjectId.value
    if (projectId == null || projectId != draft.projectId) {
        _quoteInsertStatus.value = QuoteInsertStatus.Rejected(QuoteRejection.PROJECT_SWITCHED.message)
        return
    }
    val beforeSnapshots = snapshotClipsForVersion(activeClips.value)
    _quoteInsertStatus.value = QuoteInsertStatus.Applying
    viewModelScope.launch {
        try {
            when (val outcome = repository.applyQuoteInsert(draft)) {
                is QuoteInsertOutcome.Applied -> {
                    pushUndoSnapshots(
                        snapshots = beforeSnapshots,
                        label = "原话后插入画面",
                        afterSnapshots = snapshotClipsForVersion(outcome.after),
                        extras = TimelineStepExtras(
                            createdClips = outcome.createdClips,
                            createdClipCues = outcome.createdClipCues,
                            cueRewrites = listOfNotNull(outcome.cueRewrite),
                            quoteAssociations = listOf(outcome.association)
                        )
                    )
                    bumpShotGoals()
                    val insertedId = outcome.association.insertedClipId
                    if (_activeProjectId.value == projectId) {
                        _selectedPreviewClipId.value = insertedId
                        val insertedWindow = buildTimelineSegmentWindows(outcome.after.filter { it.includeInEdit })
                            .firstOrNull { it.clip.id == insertedId }
                        if (insertedWindow != null) {
                            requestStoryArcLocate(insertedWindow.clip.id, insertedWindow.globalStartMs)
                        }
                    }
                    val seconds = String.format(Locale.US, "%.1f", outcome.incrementMs.coerceAtLeast(0L) / 1000f)
                    val message = when (outcome.plan.anchor) {
                        is QuoteInsertAnchor.SentenceEnd ->
                            "已在原话句尾安全分割并插入补充画面：成片 +${seconds} 秒；原引用、字幕、脱敏与源文件未改动，可撤销一次。"
                        is QuoteInsertAnchor.AfterClip ->
                            "已在本段末尾（最近剪切点）插入补充画面：成片 +${seconds} 秒；原引用、字幕、脱敏与源文件未改动，可撤销一次。"
                        QuoteInsertAnchor.TimelineStart ->
                            "已在片头插入补充画面：成片 +${seconds} 秒；原引用与源文件未改动，可撤销一次。"
                        QuoteInsertAnchor.TimelineEnd ->
                            "已在片尾插入补充画面：成片 +${seconds} 秒；原引用与源文件未改动，可撤销一次。"
                    }
                    _planSummaryNote.value = message
                    _quoteInsertStatus.value = QuoteInsertStatus.Applied(message, insertedId, outcome.incrementMs)
                }
                is QuoteInsertOutcome.Rejected -> {
                    _quoteInsertStatus.value = QuoteInsertStatus.Rejected(outcome.rejection.message)
                }
                is QuoteInsertOutcome.Failed -> {
                    _quoteInsertStatus.value = QuoteInsertStatus.Rejected("暂时无法插入画面，时间线未改动，请重试。")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _quoteInsertStatus.value = QuoteInsertStatus.Rejected("暂时无法插入画面，时间线未改动，请重试。")
        }
    }
}

fun MainViewModel.clearQuoteInsertStatus() {
    if (_quoteInsertStatus.value !is QuoteInsertStatus.Applying) {
        _quoteInsertStatus.value = QuoteInsertStatus.Idle
    }
}

/** 「保留原话」：不改时间线、不改素材，仅记录一条提示。 */
fun MainViewModel.noteQuoteKept() {
    _quoteInsertStatus.value = QuoteInsertStatus.Idle
    _planSummaryNote.value = "已保留原话，未改动时间线与素材"
}
