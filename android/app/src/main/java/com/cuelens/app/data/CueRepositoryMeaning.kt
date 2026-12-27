package com.cuelens.app.data

import com.cuelens.app.meaning.MeaningDecision
import com.cuelens.app.meaning.MeaningOrigin
import com.cuelens.app.meaning.MeaningProjectState
import com.cuelens.app.meaning.MeaningSemantics
import com.cuelens.app.meaning.MeaningSourceKind
import com.cuelens.app.meaning.MeaningSourceRecord
import com.cuelens.app.meaning.MeaningText
import com.cuelens.app.meaning.TranscriptionConfidence

/**
 * 任务卡 08 · 仓库层原意检查接口（委托 [MeaningStore]，沿用 cuelens_settings 键值存储，零 Room 迁移）。
 *
 * - 原句记录只在自动听写提交 / 首次检查 / 用户确认时写入；不随字幕编辑自动覆盖，保证可追溯；
 * - 人工确认（保留当前剪法 / 授权改写 / 已核对新画面）与「确认 / 修正原句」由 ViewModel 调用；
 * - [meaningExportState] / [meaningImportState] 留给任务卡 11 的工程包往返与升级迁移。
 */

fun CueRepository.meaningSources(projectId: Long): List<MeaningSourceRecord> = meaningStore.sources(projectId)

fun CueRepository.meaningDecisions(projectId: Long): List<MeaningDecision> = meaningStore.decisions(projectId)

internal fun CueRepository.meaningSaveBaselines(records: List<MeaningSourceRecord>): Int =
    meaningStore.saveBaselines(records)

internal fun CueRepository.meaningConfirmSource(
    projectId: Long,
    utteranceKey: String,
    confirmedText: String,
    clipId: Long = 0L,
    kind: MeaningSourceKind = MeaningSourceKind.CLIP_LEVEL,
    sourceStartMs: Long? = null,
    sourceEndMs: Long? = null,
    nowMs: Long = System.currentTimeMillis()
): MeaningSourceRecord? = meaningStore.confirmSource(
    projectId = projectId,
    utteranceKey = utteranceKey,
    confirmedText = confirmedText,
    clipId = clipId,
    kind = kind,
    sourceStartMs = sourceStartMs,
    sourceEndMs = sourceEndMs,
    nowMs = nowMs
)

internal fun CueRepository.meaningSaveDecision(decision: MeaningDecision) = meaningStore.saveDecision(decision)

internal fun CueRepository.meaningRemoveDecision(decisionId: String): Boolean = meaningStore.removeDecision(decisionId)

internal fun CueRepository.meaningRemoveDecisionsForUtterance(projectId: Long, utteranceKey: String): Int =
    meaningStore.removeDecisionsForUtterance(projectId, utteranceKey)

/** 给任务卡 11：导出整项目原意检查状态（JSON 可随工程包往返）。 */
fun CueRepository.meaningExportState(projectId: Long): MeaningProjectState = meaningStore.exportProjectState(projectId)

/** 给任务卡 11：导入 / 迁移整项目原意检查状态（不改 Room schema）。 */
fun CueRepository.meaningImportState(state: MeaningProjectState) = meaningStore.importProjectState(state)

/**
 * 自动听写成功提交后登记原始转写基线（自动听写来源）。
 * 已存在同句键的记录不覆盖（用户确认 / 修正过的原句永久优先）；离线 ASR 默认可信度中，过短文本标记为低可信。
 */
internal suspend fun CueRepository.recordAutoTranscriptionMeaningBaselines(
    projectId: Long,
    clipId: Long,
    nowMs: Long = System.currentTimeMillis()
) {
    if (projectId <= 0L || clipId <= 0L) return
    val clip = runCatching { dao.getClip(clipId) }.getOrNull() ?: return
    if (clip.projectId != projectId) return
    val cues = runCatching { dao.getSubtitleCuesForClip(clipId) }.getOrDefault(emptyList())
        .filter { it.textZh.isNotBlank() }
        .sortedBy { it.startMs }
    if (cues.isEmpty()) return
    val seen = meaningStore.sources(projectId).map { it.utteranceKey }.toMutableSet()
    val records = mutableListOf<MeaningSourceRecord>()
    cues.forEach { cue ->
        val base = "cue:$clipId:${cue.startMs}-${cue.endMs}"
        var key = base
        var ordinal = 2
        while (key in seen) {
            key = "$base#$ordinal"
            ordinal++
        }
        seen += key
        val text = MeaningText.clean(cue.textZh)
        val letters = text.count { it.isLetterOrDigit() }
        records += MeaningSourceRecord(
            projectId = projectId,
            utteranceKey = key,
            clipId = clipId,
            kind = MeaningSourceKind.TIMED_CUE,
            sourceStartMs = cue.startMs,
            sourceEndMs = cue.endMs,
            rawText = text,
            origin = MeaningOrigin.AUTO_ASR,
            confidence = if (letters <= 2) TranscriptionConfidence.LOW else TranscriptionConfidence.MEDIUM,
            hasWordTimestamps = false,
            note = "自动听写提交时登记的原始转写基线（${MeaningSemantics.VERSION}）",
            createdAtMs = nowMs,
            updatedAtMs = nowMs
        )
    }
    meaningStore.saveBaselines(records)
}
