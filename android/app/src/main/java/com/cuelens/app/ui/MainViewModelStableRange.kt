package com.cuelens.app.ui

import androidx.lifecycle.viewModelScope
import com.cuelens.app.camera.StableRangeEvidence
import com.cuelens.app.camera.StableRangeFrameAnalyzer
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.camera.StableRangeSemantics
import com.cuelens.app.camera.StableRangeTimeMath
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.saveStableRangeApplied
import com.cuelens.app.data.saveStableRangeEvidence
import com.cuelens.app.data.saveStableRangeManualLock
import com.cuelens.app.data.stableRangeRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * 任务卡 05 · 稳定区间 → 可用片段的 ViewModel 入口。
 */
fun MainViewModel.stableRangeRecordFor(clip: ClipEntity): StableRangeRecord? =
    repository.stableRangeRecord(clip.filePath)

/**
 * 历史素材按需分析（可取消）：在调用方协程作用域内运行，取消协程即取消逐帧采样且不写入任何元数据；
 * 失败时抛出 [com.cuelens.app.camera.StableRangeAnalysisException]，界面继续允许整段试看 / 手动调整。
 * 成功后只写入一次轻量证据。
 */
suspend fun MainViewModel.analyzeStableRangeOnDemand(clip: ClipEntity): StableRangeEvidence {
    val evidence = StableRangeFrameAnalyzer.analyzeOnDemand(clip.filePath, clip.durationMs)
    runCatching { repository.saveStableRangeEvidence(clip.filePath, evidence) }
    return evidence
}

/**
 * 用户确认后应用区间：只更新片段裁剪字段（trimStartMs / trimEndMs）与轻量元数据，**绝不修改源媒体文件**。
 * - [startMs] = 0 且 [endMs] 覆盖整段时视为「恢复整段」，清除已应用记录；
 * - 当前工程片段会记录一次撤销步骤（可撤销一次回到应用前）；其他工程片段只更新裁剪记录并提示；
 * - [lockManual] 为 true 时同时保存手动锁定区间（后续推荐优先采用，不自动扩展）。
 */
fun MainViewModel.applyStableRangeToClip(
    clipId: Long,
    startMs: Long,
    endMs: Long,
    lockManual: Boolean = false
) {
    viewModelScope.launch {
        val clip = repository.getClip(clipId) ?: return@launch
        val duration = clip.durationMs
        if (duration < StableRangeSemantics.MIN_RANGE_MS) {
            _planSummaryNote.value = "片段过短（不足 0.5 秒），无法应用区间"
            return@launch
        }
        val s = startMs.coerceIn(0L, duration - StableRangeSemantics.MIN_RANGE_MS)
        val e = endMs.coerceIn(s + StableRangeSemantics.MIN_RANGE_MS, duration)
        val isWhole = s <= 0L && e >= duration
        val inCurrentProject = clip.projectId == _activeProjectId.value
        val before = if (inCurrentProject) snapshotClipsForVersion(activeClips.value) else emptyList()
        try {
            repository.updateClipTrim(clipId, s, e)
            val now = System.currentTimeMillis()
            repository.saveStableRangeApplied(
                filePath = clip.filePath,
                durationMs = duration,
                range = if (isWhole) null else (s to e),
                nowMs = now,
                lockedByUser = lockManual && !isWhole,
                source = if (isWhole) "WHOLE" else if (lockManual) "MANUAL_LOCK" else "RECOMMENDED"
            )
            if (lockManual && !isWhole) {
                repository.saveStableRangeManualLock(clip.filePath, duration, s, e, now, "素材详情确认应用并锁定")
            }
            if (inCurrentProject) {
                val after = before.map { snap ->
                    if (snap.clipId == clipId) snap.copy(trimStartMs = s, trimEndMs = e) else snap
                }
                pushUndoSnapshots(before, if (isWhole) "恢复整段" else "应用推荐区间", afterSnapshots = after)
                _previewRevision.value += 1
            }
            val rangeLabel = "${StableRangeTimeMath.formatSourceMs(s)}–${StableRangeTimeMath.formatSourceMs(e)}"
            _planSummaryNote.value = when {
                isWhole -> "已恢复整段（源 $rangeLabel）；源文件未改动"
                inCurrentProject -> {
                    val wholePlay = StableRangeTimeMath.playDurationMs(0L, duration, clip.speed)
                    val rangePlay = StableRangeTimeMath.playDurationMs(s, e, clip.speed)
                    val savedSec = StableRangeTimeMath.formatSeconds((wholePlay - rangePlay).coerceAtLeast(0L))
                    "已确认应用区间 源 $rangeLabel（比整段少 $savedSec 秒，可撤销一次）；只改裁剪，源文件未改动"
                }
                else -> "已应用到该片段的裁剪记录（源 $rangeLabel）；源文件未改动"
            }
        } catch (e2: CancellationException) {
            throw e2
        } catch (e2: Exception) {
            _planSummaryNote.value = "暂时无法应用该区间，片段裁剪未改动"
        }
    }
}

/** 保存 / 解除手动锁定区间（手动锁定优先于自动推荐）；[startMs] 或 [endMs] 为 null 表示解除。 */
fun MainViewModel.saveStableRangeLock(clipId: Long, startMs: Long?, endMs: Long?) {
    viewModelScope.launch {
        val clip = repository.getClip(clipId) ?: return@launch
        try {
            val record = repository.saveStableRangeManualLock(
                filePath = clip.filePath,
                durationMs = clip.durationMs,
                startMs = startMs,
                endMs = endMs,
                nowMs = System.currentTimeMillis(),
                note = if (startMs != null) "素材详情手动锁定" else ""
            )
            val lock = record?.manualLock
            _planSummaryNote.value = if (lock != null) {
                "已手动锁定区间 源 ${StableRangeTimeMath.formatSourceMs(lock.startMs)}–${StableRangeTimeMath.formatSourceMs(lock.endMs)}（推荐优先采用，不自动扩展）"
            } else if (startMs == null) {
                "已解除手动锁定区间"
            } else {
                "手动锁定区间无效（需在当前片段时长内且不少于 0.5 秒）"
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _planSummaryNote.value = "暂时无法保存手动锁定区间"
        }
    }
}
