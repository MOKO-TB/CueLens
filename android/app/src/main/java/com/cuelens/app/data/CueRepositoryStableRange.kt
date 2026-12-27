package com.cuelens.app.data

import com.cuelens.app.camera.StableRangeEvidence
import com.cuelens.app.camera.StableRangeRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 任务卡 05 · 稳定区间元数据的仓库层入口（轻量 JSON 写入既有 cuelens_settings，不改 Room schema）。
 *
 * - [saveStableRangeEvidence] 只在录制 Finalize 后或历史按需分析成功后调用一次（帧循环不写库）；
 * - [stableRangeRecord] 供补拍确认页 / 素材详情 / 04 候选预览读取轻量元数据；
 * - 手动锁定与确认应用只写元数据与片段裁剪字段（[updateClipTrim]），从不修改源媒体文件。
 */
internal suspend fun CueRepository.saveStableRangeEvidence(
    filePath: String,
    evidence: StableRangeEvidence,
    nowMs: Long = System.currentTimeMillis()
): StableRangeRecord? = withContext(Dispatchers.IO) {
    stableRangeStore.saveEvidence(filePath, evidence, nowMs)
}

internal fun CueRepository.stableRangeRecord(filePath: String): StableRangeRecord? =
    if (filePath.isBlank()) null else stableRangeStore.find(filePath)

internal suspend fun CueRepository.saveStableRangeManualLock(
    filePath: String,
    durationMs: Long,
    startMs: Long?,
    endMs: Long?,
    nowMs: Long = System.currentTimeMillis(),
    note: String = ""
): StableRangeRecord? = withContext(Dispatchers.IO) {
    stableRangeStore.saveManualLock(filePath, durationMs, startMs, endMs, nowMs, note)
}

internal suspend fun CueRepository.saveStableRangeApplied(
    filePath: String,
    durationMs: Long,
    range: Pair<Long, Long>?,
    nowMs: Long = System.currentTimeMillis(),
    lockedByUser: Boolean = false,
    source: String = "RECOMMENDED"
): StableRangeRecord? = withContext(Dispatchers.IO) {
    stableRangeStore.saveApplied(filePath, durationMs, range, nowMs, lockedByUser, source)
}
