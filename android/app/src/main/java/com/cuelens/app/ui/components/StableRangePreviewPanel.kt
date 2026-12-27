package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.camera.StableBasis
import com.cuelens.app.camera.StableRangeContexts
import com.cuelens.app.camera.StableRangeDecision
import com.cuelens.app.camera.StableRangeInput
import com.cuelens.app.camera.StableRangeMode
import com.cuelens.app.camera.StableRangeOption
import com.cuelens.app.camera.StableRangeRecord
import com.cuelens.app.camera.StableRangeSelector
import com.cuelens.app.camera.StableRangeTimeMath
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import kotlin.math.roundToLong

/** 当前预览页所选区间（源媒体毫秒 `[startMs, endMs)`）。 */
internal data class StableRangeSelection(
    val mode: StableRangeMode,
    val startMs: Long,
    val endMs: Long,
    val coreStartMs: Long,
    val coreEndMs: Long,
    val padBeforeMs: Long,
    val padAfterMs: Long,
    val manualAdjusted: Boolean,
    val lockedByUser: Boolean,
    val optionIndex: Int,
    val basis: StableBasis,
    val anchoredByHighlight: Boolean
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

/**
 * 任务卡 05 · 「整段 / 推荐区间」预览状态（补拍确认页、素材详情、04 候选预览共用同一套规则与文案）。
 *
 * - 默认优先「推荐区间」（仅当有可用推荐时），证据不足时自动退回「整段」；
 * - 手动拖动两端 / ±0.5 秒步进即为手调，手调结果在用户确认前不会写入片段；
 * - [wholeSource] 为 true 时「整段」= 完整源文件（素材详情用于对比/恢复整段）；否则 = 当前有效裁剪窗口。
 * - [ignoreTrim] 为 true 时推荐范围在完整源文件内计算（素材详情），否则限制在当前有效裁剪窗口内（04 候选可用窗口 / 补拍候选）。
 */
@Stable
internal class StableRangePreviewState(
    initialClip: ClipEntity,
    initialRecord: StableRangeRecord?,
    initialCues: List<SubtitleCueEntity>,
    initialMode: StableRangeMode = StableRangeMode.RECOMMENDED,
    val wholeSource: Boolean = false,
    val ignoreTrim: Boolean = false
) {
    var clip by mutableStateOf(initialClip)
        private set
    var record by mutableStateOf(initialRecord)
        private set
    var cues by mutableStateOf(initialCues)
        private set

    var mode by mutableStateOf(
        if (initialMode == StableRangeMode.RECOMMENDED && hasAnyRecommendation(initialRecord, initialClip, initialCues, wholeSource, ignoreTrim)) {
            StableRangeMode.RECOMMENDED
        } else {
            StableRangeMode.WHOLE
        }
    )
        private set
    var loopPreview by mutableStateOf(true)
        private set
    var optionIndex by mutableIntStateOf(0)
        private set
    var manualStartMs by mutableLongStateOf(-1L)
        private set
    var manualEndMs by mutableLongStateOf(-1L)
        private set
    private var modeChosenByUser by mutableStateOf(false)
    private var hadRecommendation by mutableStateOf(
        initialRecord?.evidence?.hasCandidates == true || initialRecord?.manualLock != null
    )

    val input: StableRangeInput
        get() = StableRangeContexts.buildInput(clip, cues, record, wholeSource = wholeSource, ignoreTrim = ignoreTrim)

    val decision: StableRangeDecision
        get() = StableRangeSelector.evaluate(input, record?.evidence, preferredOptionIndex = optionIndex.takeIf { it >= 0 })

    val manualAdjusted: Boolean get() = manualStartMs >= 0L && manualEndMs > manualStartMs
    val hasRecordEvidence: Boolean get() = record?.evidence != null

    val effectiveMode: StableRangeMode
        get() = if (mode == StableRangeMode.RECOMMENDED && decision.available) StableRangeMode.RECOMMENDED else StableRangeMode.WHOLE

    val selection: StableRangeSelection
        get() {
            val d = decision
            if (manualAdjusted) {
                val clamped = StableRangeTimeMath.clampRange(manualStartMs, manualEndMs, d.validStartMs, d.validEndMs)
                if (clamped != null) {
                    val opt = d.selected
                    val coreStart = (opt?.coreStartMs ?: clamped.first).coerceIn(clamped.first, clamped.second)
                    val coreEnd = (opt?.coreEndMs ?: clamped.second).coerceIn(coreStart, clamped.second)
                    return StableRangeSelection(
                        mode = StableRangeMode.RECOMMENDED,
                        startMs = clamped.first,
                        endMs = clamped.second,
                        coreStartMs = coreStart,
                        coreEndMs = coreEnd,
                        padBeforeMs = (coreStart - clamped.first).coerceAtLeast(0L),
                        padAfterMs = (clamped.second - coreEnd).coerceAtLeast(0L),
                        manualAdjusted = true,
                        lockedByUser = false,
                        optionIndex = if (opt != null) d.selectedIndex else -1,
                        basis = opt?.basis ?: StableBasis.STEADY,
                        anchoredByHighlight = opt?.anchoredByHighlight ?: false
                    )
                }
            }
            val opt = d.selected
            if (effectiveMode == StableRangeMode.WHOLE || opt == null) {
                return StableRangeSelection(
                    mode = StableRangeMode.WHOLE,
                    startMs = d.wholeStartMs,
                    endMs = d.wholeEndMs,
                    coreStartMs = d.wholeStartMs,
                    coreEndMs = d.wholeEndMs,
                    padBeforeMs = 0L,
                    padAfterMs = 0L,
                    manualAdjusted = false,
                    lockedByUser = false,
                    optionIndex = -1,
                    basis = StableBasis.STEADY,
                    anchoredByHighlight = false
                )
            }
            return StableRangeSelection(
                mode = StableRangeMode.RECOMMENDED,
                startMs = opt.startMs,
                endMs = opt.endMs,
                coreStartMs = opt.coreStartMs,
                coreEndMs = opt.coreEndMs,
                padBeforeMs = opt.padBeforeMs,
                padAfterMs = opt.padAfterMs,
                manualAdjusted = false,
                lockedByUser = opt.lockedByUser,
                optionIndex = d.selectedIndex,
                basis = opt.basis,
                anchoredByHighlight = opt.anchoredByHighlight
            )
        }

    /** 供预览播放器使用的裁剪副本（仅内存对象，不写数据库、不碰源文件）。 */
    fun previewClip(base: ClipEntity = clip): ClipEntity {
        val sel = selection
        return base.copy(trimStartMs = sel.startMs, trimEndMs = sel.endMs)
    }

    /** 补拍确认页要写入候选的裁剪区间：整段或与当前有效范围相同则返回 null（保持完整素材）。 */
    fun trimToApply(): Pair<Long, Long>? {
        val sel = selection
        val eff = StableRangeTimeMath.effectiveWindow(clip.durationMs, clip.trimStartMs, clip.trimEndMs)
        if (sel.mode == StableRangeMode.WHOLE) return null
        if (sel.startMs <= eff.startMs && sel.endMs >= eff.endMs) return null
        return sel.startMs to sel.endMs
    }

    fun sync(newClip: ClipEntity, newRecord: StableRangeRecord?, newCues: List<SubtitleCueEntity>) {
        if (clip != newClip) clip = newClip
        if (cues != newCues) cues = newCues
        if (record != newRecord) {
            record = newRecord
            val nowHas = newRecord?.evidence?.hasCandidates == true || newRecord?.manualLock != null
            if (nowHas && !hadRecommendation && !modeChosenByUser) mode = StableRangeMode.RECOMMENDED
            hadRecommendation = nowHas
        }
        if (optionIndex !in decision.options.indices) optionIndex = 0
    }

    fun selectMode(newMode: StableRangeMode) {
        if (newMode == StableRangeMode.RECOMMENDED && !decision.available) return
        modeChosenByUser = true
        mode = newMode
        manualStartMs = -1L
        manualEndMs = -1L
    }

    fun selectOption(index: Int) {
        if (index !in decision.options.indices) return
        optionIndex = index
        modeChosenByUser = true
        mode = StableRangeMode.RECOMMENDED
        manualStartMs = -1L
        manualEndMs = -1L
    }

    fun toggleLoop() {
        loopPreview = !loopPreview
    }

    fun setManualRange(startMs: Long, endMs: Long) {
        val valid = StableRangeTimeMath.effectiveWindow(
            clip.durationMs,
            if (ignoreTrim) 0L else clip.trimStartMs,
            if (ignoreTrim) 0L else clip.trimEndMs
        )
        val clamped = StableRangeTimeMath.clampRange(startMs, endMs, valid.startMs, valid.endMs) ?: return
        modeChosenByUser = true
        mode = StableRangeMode.RECOMMENDED
        manualStartMs = clamped.first
        manualEndMs = clamped.second
    }

    fun resetManual() {
        manualStartMs = -1L
        manualEndMs = -1L
    }

    private companion object {
        fun hasAnyRecommendation(
            record: StableRangeRecord?,
            clip: ClipEntity,
            cues: List<SubtitleCueEntity>,
            wholeSource: Boolean,
            ignoreTrim: Boolean
        ): Boolean {
            val input = StableRangeContexts.buildInput(clip, cues, record, wholeSource = wholeSource, ignoreTrim = ignoreTrim)
            return StableRangeSelector.evaluate(input, record?.evidence).available
        }
    }
}

@Composable
internal fun rememberStableRangePreviewState(
    clip: ClipEntity,
    record: StableRangeRecord?,
    cues: List<SubtitleCueEntity>,
    initialMode: StableRangeMode = StableRangeMode.RECOMMENDED,
    wholeSource: Boolean = false,
    ignoreTrim: Boolean = false
): StableRangePreviewState {
    val state = remember(clip.id) {
        StableRangePreviewState(clip, record, cues, initialMode, wholeSource, ignoreTrim)
    }
    LaunchedEffect(clip, record, cues) {
        state.sync(clip, record, cues)
    }
    return state
}

/**
 * 共享「整段 / 推荐区间」控制面板：切换、循环试看、时长差、推荐原因、候选切换、手动调整、手动锁定与确认应用。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun StableRangeControlPanel(
    state: StableRangePreviewState,
    modifier: Modifier = Modifier,
    showLoopToggle: Boolean = true,
    showManualAdjust: Boolean = true,
    showApplyButton: Boolean = false,
    applyLabel: String = "确认应用推荐区间",
    applying: Boolean = false,
    onApply: ((StableRangeSelection) -> Unit)? = null,
    onSaveLock: ((StableRangeSelection) -> Unit)? = null,
    onClearLock: (() -> Unit)? = null,
    maxReasons: Int = 6,
    showEvidenceSummary: Boolean = true,
    footerHint: String? = null
) {
    val decision = state.decision
    val selection = state.selection
    val wholeLabel = "整段 ${StableRangeTimeMath.formatSeconds(decision.wholePlayMs)} 秒"
    val recLabel = if (decision.available) {
        "推荐区间 ${StableRangeTimeMath.formatSeconds(decision.recommendedPlayMs)} 秒"
    } else {
        "推荐区间（证据不足）"
    }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CueChoiceChips(
                options = listOf(StableRangeMode.WHOLE, StableRangeMode.RECOMMENDED),
                selected = state.effectiveMode,
                onSelect = { state.selectMode(it) },
                label = { if (it == StableRangeMode.WHOLE) wholeLabel else recLabel }
            )
            if (showLoopToggle) {
                CueSecondaryButton(
                    text = if (state.loopPreview) "循环试看：开" else "循环试看：关",
                    onClick = { state.toggleLoop() },
                    compact = true
                )
            }
            if (state.manualAdjusted) {
                CueTextAction(text = "恢复推荐 / 默认", onClick = { state.resetManual() })
            }
        }

        if (decision.hasMultipleOptions) {
            CueChoiceChips(
                options = decision.options,
                selected = decision.selected,
                onSelect = { opt -> state.selectOption(opt.index) },
                label = { opt ->
                    val suffix = when {
                        opt.lockedByUser -> "手动锁定"
                        opt.highlightOnly -> "手动高光"
                        opt.anchoredByHighlight -> "含高光"
                        else -> opt.basis.label
                    }
                    "候选 ${opt.index + 1} · ${StableRangeTimeMath.formatSeconds(opt.coreDurationMs)} 秒核心 · $suffix"
                }
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(CueDimens.radiusLg))
                .background(CueColors.SurfaceMuted)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = when {
                    state.manualAdjusted -> "已手动调整：源 ${StableRangeTimeMath.formatSourceMs(selection.startMs)}–${StableRangeTimeMath.formatSourceMs(selection.endMs)}" +
                        "（${StableRangeTimeMath.formatSeconds(selection.durationMs)} 秒，成片 ${StableRangeTimeMath.formatSeconds(decision.playMsOf(selection.startMs, selection.endMs))} 秒）；确认前不写入片段。"
                    selection.mode == StableRangeMode.WHOLE ->
                        "整段：源 ${StableRangeTimeMath.formatSourceMs(decision.wholeStartMs)}–${StableRangeTimeMath.formatSourceMs(decision.wholeEndMs)}" +
                            "（成片 ${StableRangeTimeMath.formatSeconds(decision.wholePlayMs)} 秒）；推荐不会自动应用。"
                    else -> {
                        val opt = decision.selected
                        if (opt != null) "推荐区间：源 ${StableRangeTimeMath.formatSourceMs(opt.startMs)}–${StableRangeTimeMath.formatSourceMs(opt.endMs)}" +
                            "（${StableRangeTimeMath.formatSeconds(opt.durationMs)} 秒）；${decision.deltaLabel(opt)}"
                        else "暂无可用推荐区间"
                    }
                },
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            val opt = decision.selected
            if (opt != null && (selection.mode == StableRangeMode.RECOMMENDED || state.manualAdjusted)) {
                if (!state.manualAdjusted) {
                    Text(
                        text = "推荐核心 源 ${StableRangeTimeMath.formatSourceMs(opt.coreStartMs)}–${StableRangeTimeMath.formatSourceMs(opt.coreEndMs)}" +
                            "（${StableRangeTimeMath.formatSeconds(opt.coreDurationMs)} 秒）· 留白 前 ${StableRangeTimeMath.formatSeconds(opt.padBeforeMs)} 秒 / 后 ${StableRangeTimeMath.formatSeconds(opt.padAfterMs)} 秒",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = CueColors.InkSecondary
                    )
                }
                opt.reasons.take(maxReasons).forEach { reason ->
                    Text("· $reason", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
                }
            } else if (!decision.available) {
                Text(
                    text = decision.insufficientReason.ifBlank { "证据不足：请使用整段或手动调整区间。" },
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    color = CueColors.AccentCoral
                )
                Text(
                    text = "证据不足时不会虚构推荐：可直接试看整段，或在下方手动调整区间并锁定 / 确认应用。",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary
                )
            } else if (decision.evidenceInsufficient) {
                Text(
                    text = decision.insufficientReason.ifBlank { "画面采样证据不足：当前推荐仅依据手动信息，可手动调整。" },
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.AccentCoral
                )
            }
            val lock = state.record?.manualLock
            if (lock != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "手动锁定优先：源 ${StableRangeTimeMath.formatSourceMs(lock.startMs)}–${StableRangeTimeMath.formatSourceMs(lock.endMs)}" +
                            "（${StableRangeTimeMath.formatSeconds(lock.durationMs)} 秒）",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.AccentBlue,
                        modifier = Modifier.weight(1f)
                    )
                    if (onClearLock != null) {
                        CueTextAction(text = "解除锁定", onClick = onClearLock, enabled = !applying)
                    }
                }
            }
            decision.notes.forEach { note ->
                Text("· $note", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
            }
            if (showEvidenceSummary && decision.evidenceSummary.isNotBlank()) {
                Text("证据：${decision.evidenceSummary}", fontSize = 9.sp, lineHeight = 13.sp, color = CueColors.InkSecondary)
            }
        }

        if (showManualAdjust) {
            val lo = decision.validStartMs
            val hi = decision.validEndMs
            val canDrag = hi - lo >= 500L && !applying
            val sliderValue = (selection.startMs / 1000f)..(selection.endMs / 1000f)
            val rangeEnd = (hi.coerceAtLeast(lo + 1L)) / 1000f
            RangeSlider(
                value = sliderValue,
                onValueChange = { r ->
                    if (!canDrag) return@RangeSlider
                    state.setManualRange((r.start * 1000f).roundToLong(), (r.endInclusive * 1000f).roundToLong())
                },
                valueRange = (lo / 1000f)..rangeEnd,
                enabled = canDrag,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = "手动调整推荐区间两端" }
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val step = 500L
                val start = selection.startMs
                val end = selection.endMs
                CueSecondaryButton(
                    text = "起点 −0.5 秒",
                    onClick = { state.setManualRange(start - step, end) },
                    compact = true,
                    enabled = canDrag && start > lo
                )
                CueSecondaryButton(
                    text = "起点 +0.5 秒",
                    onClick = { state.setManualRange(start + step, end) },
                    compact = true,
                    enabled = canDrag && start + step <= end - 500L
                )
                CueSecondaryButton(
                    text = "终点 −0.5 秒",
                    onClick = { state.setManualRange(start, end - step) },
                    compact = true,
                    enabled = canDrag && end - step >= start + 500L
                )
                CueSecondaryButton(
                    text = "终点 +0.5 秒",
                    onClick = { state.setManualRange(start, end + step) },
                    compact = true,
                    enabled = canDrag && end < hi
                )
            }
        }

        val canLock = selection.durationMs >= 500L && (selection.mode == StableRangeMode.RECOMMENDED || selection.startMs > 0L || selection.endMs < state.clip.durationMs)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (onSaveLock != null) {
                CueSecondaryButton(
                    text = if (selection.lockedByUser) "更新手动锁定为当前区间" else "锁定当前区间（优先）",
                    onClick = { onSaveLock(selection) },
                    compact = true,
                    enabled = !applying && canLock
                )
            }
            if (showApplyButton && onApply != null) {
                CuePrimaryButton(
                    text = if (selection.mode == StableRangeMode.WHOLE) "确认应用整段" else applyLabel,
                    onClick = { onApply(selection) },
                    enabled = !applying && (selection.mode == StableRangeMode.WHOLE || decision.available),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        val hint = footerHint ?: if (showApplyButton) "只有点击确认后才会把所选区间写入片段裁剪（可撤销）；只改裁剪记录，源文件不会被修改或覆盖。" else null
        if (hint != null) {
            Text(hint, fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
        }
    }
}

/**
 * 精简版推荐摘要（04 候选预览 ⑤ 范围区等已有自己滑块的场景复用同一套文案与规则）。
 */
@Composable
internal fun StableRangeDecisionSummary(
    decision: StableRangeDecision,
    option: StableRangeOption?,
    modifier: Modifier = Modifier,
    maxReasons: Int = 5
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (decision.available && option != null) {
            Text(
                text = "推荐核心 源 ${StableRangeTimeMath.formatSourceMs(option.coreStartMs)}–${StableRangeTimeMath.formatSourceMs(option.coreEndMs)}" +
                    "（${StableRangeTimeMath.formatSeconds(option.coreDurationMs)} 秒）· 留白 前 ${StableRangeTimeMath.formatSeconds(option.padBeforeMs)} 秒 / 后 ${StableRangeTimeMath.formatSeconds(option.padAfterMs)} 秒" +
                    " · ${decision.deltaLabel(option)}",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            option.reasons.take(maxReasons).forEach { reason ->
                Text("· $reason", fontSize = 9.sp, lineHeight = 13.sp, color = CueColors.InkSecondary)
            }
            if (decision.notes.isNotEmpty()) {
                Text("· ${decision.notes.joinToString(" ")}", fontSize = 9.sp, lineHeight = 13.sp, color = CueColors.InkSecondary)
            }
        } else {
            Text(
                text = decision.insufficientReason.ifBlank { "证据不足：可按整段或手动调整范围。" },
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}
