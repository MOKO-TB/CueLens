package com.cuelens.app.quote

import com.cuelens.app.data.ClipEntity
import com.cuelens.app.replace.PictureReplacementDraft
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.ReplacementStatus
import com.cuelens.app.replace.ResolvedPictureReplacement

/** 只筛选原话，保留相同文字的不同时间点。选择前不触发素材检索。 */
internal fun filterQuoteLines(lines: List<QuoteLine>, query: String): List<QuoteLine> {
    if (query.isBlank()) return lines
    val words = query.trim().split(Regex("\\s+"))
    return lines.filter { line ->
        words.all { word ->
            line.textZh.contains(word, ignoreCase = true) ||
                line.textEn.contains(word, ignoreCase = true) ||
                line.displayText.contains(word, ignoreCase = true)
        }
    }
}

/** 仅试放当前替换，主片前后各带约 1 秒上下文。临时片段与关联绝不写回工程。 */
internal fun replacementPreview(
    main: ClipEntity,
    supplement: ClipEntity,
    draft: PictureReplacementDraft
): ResolvedPictureReplacement? {
    if (main.id != draft.mainClipId || supplement.id != draft.supplementClipId ||
        main.projectId != draft.projectId || supplement.projectId != draft.projectId ||
        main.userLocked || !main.includeInEdit) return null
    val window = QuotePictureEngine.effectiveWindow(main) ?: return null
    if (draft.targetStartMs < window.startMs || draft.targetEndMs > window.endMs) return null
    val context = (main.speed.coerceIn(0.5f, 2f) * 1000).toLong()
    val preview = main.copy(
        trimStartMs = maxOf(window.startMs, draft.targetStartMs - context),
        trimEndMs = minOf(window.endMs, draft.targetEndMs + context)
    )
    // 补充片即使已入剪，在这个临时播放列表里也只能提供画面，不能占用时间。
    val clips = listOf(preview, supplement.copy(includeInEdit = false))
    val association = PictureReplacementEngine.associationFromDraft(draft, nowMs = 0L)
    return PictureReplacementEngine.resolveAll(draft.projectId, clips, listOf(association))
        .singleOrNull()?.takeIf { it.status == ReplacementStatus.VALID }
}
