package com.cuelens.app.ui.screens

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.SubtitleCueEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.ExportAspectRatio
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.quote.KeepShortDraft
import com.cuelens.app.quote.KeepShortDraftKind
import com.cuelens.app.quote.KeepShortIssue
import com.cuelens.app.quote.KeepShortReviewItem
import com.cuelens.app.quote.KeepShortTarget
import com.cuelens.app.quote.QuoteKeepShortUiState
import com.cuelens.app.quote.QuotePictureEngine
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/** 弹窗动作（由 MainActivity 绑定到 MainViewModel；所有状态变更都走 ViewModel）。 */
class QuoteKeepShortDialogActions(
    val onSelectQuote: (String) -> Unit = {},
    val onSetTarget: (KeepShortTarget) -> Unit = {},
    val onManualRangeChange: (Long?, Long?) -> Unit = { _, _ -> },
    val onManualRangeConfirmed: (Boolean) -> Unit = {},
    val onListenConfirmed: (Boolean) -> Unit = {},
    val onGenerate: () -> Unit = {},
    val onPreview: (KeepShortDraftKind) -> Unit = {},
    val onStopPreview: () -> Unit = {},
    val onSave: (KeepShortDraftKind) -> Unit = {},
    val onRestoreBeforeSave: () -> Unit = {},
    val onDismissMessage: () -> Unit = {},
    val onClose: () -> Unit = {}
)

/**
 * S03 · 「保留原话做短版」弹窗（入口：版本面板唯一入口）。
 *
 * - 复用现有选句组件 [QuoteLinePicker] 与试听组件 [VideoClipPreviewPlayer]；
 * - 首版只保护一条用户确认的带时间码原话，15 / 30 秒两档；重复句按位置区分；
 * - 片段级 / 低可信 / 已剪掉时必须手动选范围或听原声确认，不猜词级时间；
 * - 普通版与保护版草稿都只在内存；确认前由 ViewModel 复核，采用时走既有版本事务，可撤销；
 * - 临时保护选择（原句 / 手动范围 / 听原声确认）仅本次会话有效，不持久化。
 */
@Composable
internal fun QuoteKeepShortDialog(
    project: ProjectEntity,
    clips: List<ClipEntity>,
    subtitles: List<SubtitleCueEntity>,
    state: QuoteKeepShortUiState,
    sensitiveRedactionEnabled: Boolean,
    actions: QuoteKeepShortDialogActions
) {
    val lines = remember(clips, subtitles) { QuotePictureEngine.buildLines(clips, subtitles) }
    val currentLine = lines.firstOrNull { it.key == state.selectedKey }
    var pickerOpen by remember(state.selectedKey) { mutableStateOf(state.selectedKey == null) }
    val selected = state.selected
    val selectedClip = selected?.let { o -> clips.firstOrNull { it.id == o.clipId } }

    // 听原声（只读原片指定区间，不写入任何数据）
    var playingOriginal by remember { mutableStateOf(false) }
    val playerRef = remember { mutableStateOf<MediaPlayer?>(null) }
    val scope = rememberCoroutineScope()
    fun stopOriginal() {
        val p = playerRef.value
        playerRef.value = null
        playingOriginal = false
        runCatching { p?.stop() }
        runCatching { p?.release() }
    }
    fun playOriginal(startMs: Long, endMs: Long) {
        val clip = selectedClip ?: return
        if (clip.filePath.isBlank() || !File(clip.filePath).exists()) return
        stopOriginal()
        runCatching {
            val mp = MediaPlayer()
            mp.setDataSource(clip.filePath)
            mp.prepare()
            mp.seekTo(startMs.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
            mp.start()
            playerRef.value = mp
            playingOriginal = true
            val dur = (endMs - startMs).coerceIn(300L, 60_000L)
            mp.setOnCompletionListener { stopOriginal() }
            mp.setOnErrorListener { _, _, _ ->
                stopOriginal()
                true
            }
            scope.launch {
                delay(dur)
                if (playerRef.value === mp) stopOriginal()
            }
        }.onFailure { stopOriginal() }
    }
    DisposableEffect(Unit) {
        onDispose { stopOriginal() }
    }

    fun msToSec(ms: Long?): String = if (ms == null) "" else String.format(Locale.US, "%.1f", ms / 1000f)
    var startText by remember(state.selectedKey) { mutableStateOf(msToSec(state.manualRangeStartMs)) }
    var endText by remember(state.selectedKey) { mutableStateOf(msToSec(state.manualRangeEndMs)) }
    val parsedStart = startText.trim().toDoubleOrNull()?.let { (it * 1000.0).toLong() }
    val parsedEnd = endText.trim().toDoubleOrNull()?.let { (it * 1000.0).toLong() }
    val rangeValid = parsedStart != null && parsedEnd != null && parsedStart >= 0L && parsedEnd > parsedStart

    Dialog(
        onDismissRequest = actions.onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = CueColors.BgCanvas) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "保留原话做短版 · 这句话别剪反",
                            fontSize = CueTypography.dialogTitleSize,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "${project.title.ifBlank { "未命名随拍" }} · 端侧确定性规则（非模型推理）· 草稿只在内存，不改原稿",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(CueDimens.touchTarget)
                            .clip(CircleShape)
                            .clickable { actions.onClose() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "关闭保留原话做短版",
                            tint = CueColors.InkPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 1 · 选一句必须保留的原话
                    StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                        Text(
                            text = "1 · 选一句必须保留的原话（带时间码）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary
                        )
                        Spacer(Modifier.height(4.dp))
                        QuoteLinePicker(
                            lines = lines,
                            current = currentLine,
                            enabled = !state.isGenerating && !state.isSaving,
                            open = pickerOpen,
                            onOpenChange = { pickerOpen = it },
                            onSelect = { actions.onSelectQuote(it.key) }
                        )
                        if (selected != null) {
                            Spacer(Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (selected.isClipLevel) CueTag("片段级", status = CueStatus.WARNING)
                                if (selected.isCutAway) CueTag("已剪掉", status = CueStatus.ERROR)
                                if (selected.lowConfidence) CueTag("低可信转写", status = CueStatus.WARNING)
                                if (selected.needsManualRange) CueTag("需手动选范围", status = CueStatus.WARNING)
                                if (selected.needsListenConfirm) CueTag("需听原声确认", status = CueStatus.WARNING)
                                if (!selected.needsManualRange && !selected.needsListenConfirm) {
                                    CueTag("可保护", status = CueStatus.SUCCESS)
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "绑定：${selected.locationLabel}",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkSecondary
                            )
                            if (selected.occurrenceLabel.isNotBlank()) {
                                Text(
                                    text = "重复句按位置区分：${selected.occurrenceLabel}（绑定字幕 ${selected.cueId?.let { "#$it" } ?: "无"} / 片段 #${selected.clipId} / 源 ${selected.sourceStartMs?.let { fmtTime(it) } ?: "无时间码"}–${selected.sourceEndMs?.let { fmtTime(it) } ?: ""}；不按文本匹配）",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                            Text(
                                text = selected.stateLabel,
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = if (selected.needsManualRange || selected.needsListenConfirm) CueStatus.WARNING.accent else CueStatus.SUCCESS.accent
                            )
                            if (selected.needsManualRange || selected.needsListenConfirm) {
                                Spacer(Modifier.height(4.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    CueTextField(
                                        value = startText,
                                        onValueChange = { startText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(7) },
                                        label = "源起点（秒）",
                                        singleLine = true,
                                        enabled = !state.isGenerating && !state.isSaving,
                                        modifier = Modifier.weight(1f)
                                    )
                                    CueTextField(
                                        value = endText,
                                        onValueChange = { endText = it.filter { ch -> ch.isDigit() || ch == '.' }.take(7) },
                                        label = "源终点（秒）",
                                        singleLine = true,
                                        enabled = !state.isGenerating && !state.isSaving,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val audioStart = if (rangeValid) parsedStart!! else selected.audioStartMs
                                    val audioEnd = if (rangeValid) parsedEnd!! else selected.audioEndMs
                                    CueTonalButton(
                                        text = if (playingOriginal) "停止原声" else "听原声 ${fmtTime(audioStart)}–${fmtTime(audioEnd)}",
                                        onClick = {
                                            if (playingOriginal) stopOriginal() else playOriginal(audioStart, audioEnd)
                                        },
                                        enabled = selected.clipFileReadable && audioEnd > audioStart,
                                        status = CueStatus.INFO
                                    )
                                    if (selected.needsManualRange) {
                                        CueTonalButton(
                                            text = if (state.manualRangeConfirmed) "已确认手动范围 ✓" else "确认手动范围",
                                            onClick = {
                                                if (state.manualRangeConfirmed) {
                                                    actions.onManualRangeConfirmed(false)
                                                } else if (parsedStart != null && parsedEnd != null) {
                                                    actions.onManualRangeChange(parsedStart, parsedEnd)
                                                    actions.onManualRangeConfirmed(true)
                                                }
                                            },
                                            enabled = state.manualRangeConfirmed || rangeValid,
                                            status = if (state.manualRangeConfirmed) CueStatus.SUCCESS else CueStatus.WARNING
                                        )
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                CueTonalButton(
                                    text = if (state.listenConfirmed) "已听原声确认 ✓" else "我已听原声确认",
                                    onClick = { actions.onListenConfirmed(!state.listenConfirmed) },
                                    enabled = !state.isGenerating && !state.isSaving,
                                    status = if (state.listenConfirmed) CueStatus.SUCCESS else CueStatus.NEUTRAL
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "只有片段级记录、低可信转写或已剪掉时才需要这一步：手动选范围 / 听原声确认，不猜测词级时间；确认仅在本次会话有效，不写入工程。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }
                    }

                    // 2 · 时长档位
                    StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                        Text(
                            text = "2 · 目标时长（按变速后的播放时长计预算；重叠区间只计一次）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.InkPrimary
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            KeepShortTarget.entries.forEach { t ->
                                val on = state.target == t
                                StudioPill(
                                    onClick = { actions.onSetTarget(t) },
                                    enabled = !state.isGenerating && !state.isSaving,
                                    containerColor = if (on) CueColors.InkPrimary else CueColors.SurfaceMuted,
                                    horizontalPadding = 14.dp,
                                    verticalPadding = 6.dp
                                ) {
                                    Text(
                                        text = t.label,
                                        fontSize = 12.sp,
                                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                        color = if (on) CueColors.OnInkPrimary else CueColors.InkPrimary
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "先给完整原句留位置（原声 + 同步字幕 + 用户锁定内容），再从其余现有镜头按原顺序选可用片段；尽量复用已有候选计划；不为凑时长强行加速。",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.InkSecondary
                        )
                    }

                    CuePrimaryButton(
                        text = if (state.isGenerating) "正在生成两版内存草稿…" else "生成普通版 + 保护版草稿（仅内存，不改时间线）",
                        onClick = actions.onGenerate,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = state.selected != null && !state.isGenerating && !state.isSaving,
                        loading = state.isGenerating
                    )

                    state.message?.let { msg ->
                        CueStatusBanner(
                            message = msg,
                            status = CueStatus.INFO,
                            actionLabel = "知道了",
                            onAction = actions.onDismissMessage
                        )
                    }

                    val set = state.draftSet
                    if (set != null) {
                        val blocking = set.issues.filter { it.isBlocking }
                        if (blocking.isNotEmpty()) {
                            StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                                Text(
                                    text = "为什么还不能采用保护版（具体原因与可行选择）",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CueStatus.ERROR.accent
                                )
                                blocking.forEach { issue -> IssueRow(issue) }
                            }
                        }
                        val warnings = set.issues.filter { !it.isBlocking }
                        if (warnings.isNotEmpty()) {
                            StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                                Text(
                                    text = "需要注意（不阻断，但请确认）",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = CueStatus.WARNING.accent
                                )
                                warnings.forEach { issue -> IssueRow(issue) }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            CueTonalButton(
                                text = if (state.previewKind == KeepShortDraftKind.ORDINARY) "停止试听普通版" else "试听普通版",
                                onClick = {
                                    if (state.previewKind == KeepShortDraftKind.ORDINARY) actions.onStopPreview()
                                    else actions.onPreview(KeepShortDraftKind.ORDINARY)
                                },
                                enabled = set.ordinary != null && !state.isGenerating && !state.isSaving,
                                status = if (state.previewKind == KeepShortDraftKind.ORDINARY) CueStatus.SUCCESS else CueStatus.INFO
                            )
                            CueTonalButton(
                                text = if (state.previewKind == KeepShortDraftKind.PROTECTED) "停止试听保护版" else "试听保护版",
                                onClick = {
                                    if (state.previewKind == KeepShortDraftKind.PROTECTED) actions.onStopPreview()
                                    else actions.onPreview(KeepShortDraftKind.PROTECTED)
                                },
                                enabled = set.protected != null && !state.isGenerating && !state.isSaving,
                                status = if (state.previewKind == KeepShortDraftKind.PROTECTED) CueStatus.SUCCESS else CueStatus.INFO
                            )
                        }

                        val activeDraft = state.previewKind?.let { set.draftOf(it) }
                        if (activeDraft != null) {
                            StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                                Text(
                                    text = "试听：${activeDraft.kind.label} · 预计 ${fmtSec(activeDraft.totalPlayMs)} 秒 / 目标 ${set.target.seconds} 秒（内存草稿，未保存）",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CueColors.InkPrimary
                                )
                                Spacer(Modifier.height(6.dp))
                                key(activeDraft.kind, state.previewNonce, activeDraft.fingerprint) {
                                    VideoClipPreviewPlayer(
                                        clip = activeDraft.includedClips.firstOrNull(),
                                        playlistClips = activeDraft.includedClips,
                                        subtitleCues = activeDraft.cues,
                                        motionOverlays = emptyList(),
                                        sfxEvents = emptyList(),
                                        bgmTrack = BgmTrack.NONE,
                                        colorLut = ColorLutPreset.fromNameSafe(project.colorLut),
                                        aspectRatio = ExportAspectRatio.fromNameSafe(project.aspectRatio),
                                        blurPasserbyFaces = project.blurPasserbyFaces,
                                        showSequenceToggle = true,
                                        defaultFullSequence = true,
                                        fillParentHeight = true,
                                        subtitleStyle = SubtitleStylePreset.fromNameSafe(project.subtitleStyle),
                                        previewRevision = state.previewNonce,
                                        muted = false,
                                        suspendPlayback = false,
                                        holdOriginalEnabled = false,
                                        pictureReplacements = activeDraft.validPictureReplacements,
                                        manualRedactionsByClip = activeDraft.includedClips.associate { c ->
                                            c.id to ManualRedactionCodec.decode(c.manualRedactRegionsJson)
                                        },
                                        sensitiveRedactionEnabled = sensitiveRedactionEnabled,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(200.dp)
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "试听只使用主轨原声与同步字幕；换画面只覆盖画面、补充片保持静音，不带入补充片声音。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }

                        DraftCard(
                            draft = set.ordinary,
                            expectedKind = KeepShortDraftKind.ORDINARY,
                            state = state,
                            onPreview = { actions.onPreview(KeepShortDraftKind.ORDINARY) },
                            onSave = { actions.onSave(KeepShortDraftKind.ORDINARY) }
                        )
                        DraftCard(
                            draft = set.protected,
                            expectedKind = KeepShortDraftKind.PROTECTED,
                            state = state,
                            onPreview = { actions.onPreview(KeepShortDraftKind.PROTECTED) },
                            onSave = { actions.onSave(KeepShortDraftKind.PROTECTED) },
                            recommended = true
                        )
                    }

                    if (state.savedVersionName != null) {
                        StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
                            Text(
                                text = "已采用并保存版本",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = CueStatus.SUCCESS.accent
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "版本：「${state.savedVersionName}」（${state.savedKind?.label ?: ""}）。原稿未改动；已记录一次可撤销步骤与版本切换检查点，可在版本列表切换 / A/B 对比 / 删除。",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "重启后已保存草稿仍可在版本列表中打开；临时保护选择（原句绑定 / 手动范围 / 听原声确认）仅本次会话有效，未写入工程。",
                                fontSize = 10.sp,
                                lineHeight = 14.sp,
                                color = CueColors.InkSecondary
                            )
                            Spacer(Modifier.height(6.dp))
                            CueTonalButton(
                                text = if (state.canRestoreAfterSave) "还原到采用前" else "已还原到采用前",
                                onClick = actions.onRestoreBeforeSave,
                                enabled = state.canRestoreAfterSave && !state.isSaving,
                                status = CueStatus.WARNING
                            )
                        }
                    }

                    Text(
                        text = "说明：本功能把剪后原意检查提前到草稿阶段，全部为端侧确定性规则（选句、时间窗、预算、换画面校验、原意规则），不是模型推理，也不判断客观真伪。关闭弹窗或切换工程会丢弃内存草稿与临时保护选择。",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = CueColors.InkMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun DraftCard(
    draft: KeepShortDraft?,
    expectedKind: KeepShortDraftKind,
    state: QuoteKeepShortUiState,
    onPreview: () -> Unit,
    onSave: () -> Unit,
    recommended: Boolean = false
) {
    StudioCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp, contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "${draft?.kind?.label ?: expectedKind.label}${if (recommended) "（保留原话 · 推荐）" else ""}",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (draft != null) {
                CueTag(
                    text = "预计 ${fmtSec(draft.totalPlayMs)} 秒 / 目标 ${draft.target.seconds} 秒",
                    status = if (draft.totalPlayMs <= draft.budgetMs) CueStatus.SUCCESS else CueStatus.ERROR,
                    showDot = false
                )
            }
        }
        if (draft == null) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "本版未生成：请查看上方「具体原因与可行选择」。",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
            return@StudioCard
        }
        Spacer(Modifier.height(4.dp))
        CueTag(
            text = if (draft.quotePreserved) "原句保留：${draft.quotePreservedNote}" else "原句保留：否 — ${draft.quotePreservedNote}",
            status = if (draft.quotePreserved) CueStatus.SUCCESS else CueStatus.WARNING
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = draft.quoteMeaningNote,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        Spacer(Modifier.height(4.dp))
        Text(text = "变化", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
        draft.changes.forEach { line ->
            Text(text = "· $line", fontSize = 10.sp, lineHeight = 14.sp, color = CueColors.InkSecondary)
        }
        if (draft.reviewItems.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "需复核的转折 / 关键限定（${draft.reviewItems.size} 条）",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            draft.reviewItems.forEach { item -> ReviewRow(item) }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "原意规则检查（沿用剪后检查，非模型推理）：${draft.meaningHeadline}",
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = CueColors.InkSecondary
        )
        draft.meaningItems.forEach { item ->
            val risky = item.riskLabel == "高风险" || item.riskLabel == "中风险"
            Text(
                text = "· [${item.riskLabel}] ${item.headline}",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = if (risky) CueStatus.ERROR.accent else CueColors.InkSecondary
            )
        }
        if (draft.issues.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            draft.issues.forEach { issue -> IssueRow(issue) }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CueTonalButton(
                text = "试听本版",
                onClick = onPreview,
                enabled = !state.isGenerating && !state.isSaving,
                status = CueStatus.INFO
            )
            CuePrimaryButton(
                text = when {
                    state.isSaving -> "正在保存…"
                    recommended -> "采用保护版并保存版本"
                    else -> "采用普通版并保存版本"
                },
                onClick = onSave,
                enabled = draft.canSave && !state.isGenerating && !state.isSaving && state.savedVersionName == null,
                loading = state.isSaving,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun IssueRow(issue: KeepShortIssue) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Text(
            text = issue.message,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            color = if (issue.isBlocking) CueStatus.ERROR.accent else CueColors.InkPrimary
        )
        issue.options.forEach { opt ->
            Text(
                text = "· 可行选择：$opt",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
private fun ReviewRow(item: KeepShortReviewItem) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            CueTag(
                text = item.kind.label,
                status = if (item.critical) CueStatus.WARNING else CueStatus.NEUTRAL,
                showDot = false
            )
            Text(
                text = item.title,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
        }
        if (item.detail.isNotBlank()) {
            Text(
                text = item.detail,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary
            )
        }
    }
}

private fun fmtTime(ms: Long): String = QuotePictureEngine.formatSourceMs(ms.coerceAtLeast(0L))

private fun fmtSec(ms: Long): String = String.format(Locale.US, "%.1f", ms.coerceAtLeast(0L) / 1000f)
