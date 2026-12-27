package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.animatic.AnimaticBudgetPlan
import com.cuelens.app.animatic.AnimaticCopy
import com.cuelens.app.animatic.AnimaticCountdown
import com.cuelens.app.animatic.AnimaticCountdownCopy
import com.cuelens.app.animatic.AnimaticCountdownEngine
import com.cuelens.app.animatic.AnimaticCountdownPhase
import com.cuelens.app.animatic.AnimaticCountdownSnapshot
import com.cuelens.app.animatic.AnimaticEditItem
import com.cuelens.app.animatic.AnimaticItemKind
import com.cuelens.app.animatic.AnimaticMode
import com.cuelens.app.animatic.AnimaticNextStepKind
import com.cuelens.app.animatic.AnimaticPreview
import com.cuelens.app.animatic.AnimaticPreviewEngine
import com.cuelens.app.animatic.AnimaticPreviewItem
import com.cuelens.app.animatic.AnimaticShootSuggestion
import com.cuelens.app.animatic.AnimaticSwapOption
import com.cuelens.app.remedy.RemedyEntryState
import com.cuelens.app.ui.PendingReusePrompt
import com.cuelens.app.ui.pinnedTitle
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.VideoClipPreviewPlayer
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.delay

/**
 * 任务卡 09 · 用已拍素材试看，还剩 30 秒该拍什么（入口：分镜预演 / 收工检查）。
 *
 * - 试看序列按分镜顺序：已确认目标播放真实素材有效范围（临时裁剪副本，不改数据库）；未确认候选标「待选」；
 *   缺口用明确的临时文字占位（[AnimaticCopy.PLACEHOLDER_PREFIX]），可切换到「现有剪辑稿」比较；
 * - 可选还可拍 15 / 30 / 60 秒：结合必需镜头、离场成本、准备与拍摄秒数、重复覆盖与替代项给出 1–2 条预算内建议，
 *   逐条公开估算依据；允许固定一项、改时间；没有合适镜头时明确建议直接剪辑；
 * - 点击缺口 / 建议镜头跳定向补拍（复用 06 的 startRemedyShoot 与取景器原有下一镜），确认后回到同一位置回看；
 * - 换片先试看再确认；跳过 / 恢复 / 重排都只作用于本次临时试看；占位文字永远不会进入正式导出、素材库、事实账本或完成率；
 * - 底部固定「生成草稿」（只用已确认真实素材并保留旧版）、「直接剪辑」与「关闭」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AnimaticPreviewDialog(
    preview: AnimaticPreview,
    feedbackMessage: String? = null,
    pendingReusePrompt: PendingReusePrompt? = null,
    isGeneratingDraft: Boolean = false,
    onDismiss: () -> Unit,
    onGoEdit: () -> Unit,
    onSetMode: (AnimaticMode) -> Unit,
    onSetBudget: (Int) -> Unit,
    onTogglePin: (Long) -> Unit,
    onSelectItem: (Long) -> Unit,
    onSkipItem: (Long) -> Unit,
    onRestoreItem: (Long) -> Unit,
    onMoveItem: (Long, Int) -> Unit,
    onPickSwap: (Long, Long) -> Unit,
    onCancelSwap: (Long) -> Unit,
    onConfirmSwap: (Long, Long) -> Unit,
    onStartShoot: (Long) -> Unit,
    onGenerateDraft: () -> Unit,
    onConfirmPendingReuse: () -> Unit,
    onDismissPendingReuse: () -> Unit,
    // S04：收工倒计时自愿开启 / 暂停 / 继续 / 重置 / 手动重算。默认直接操作进程内内存控制器（不持久化、
    // 不新增后台服务），因此无需改动 MainActivity 与录制主流程；接入方可按需覆盖这些回调。
    onCountdownStart: () -> Unit = {
        AnimaticCountdown.controller.start(preview.projectId, preview.session.budgetSeconds)
    },
    onCountdownPause: () -> Unit = { AnimaticCountdown.controller.pause(preview.projectId) },
    onCountdownResume: () -> Unit = { AnimaticCountdown.controller.resume(preview.projectId) },
    onCountdownReset: () -> Unit = { AnimaticCountdown.controller.reset(preview.projectId) },
    onCountdownRecalc: () -> Unit = { AnimaticCountdown.controller.recalc(preview.projectId) }
) {
    val mode = preview.session.mode
    var swapPickSlotId by remember(preview.projectId) { mutableStateOf<Long?>(null) }
    var isSequencePlaying by remember(preview.projectId) { mutableStateOf(false) }
    var activeEditClipId by remember(preview.projectId) { mutableStateOf<Long?>(null) }

    val visiblePreviewItems = remember(preview.items) {
        preview.items.filter { !it.skipped }.ifEmpty { preview.items }
    }
    LaunchedEffect(swapPickSlotId, preview.items) {
        val id = swapPickSlotId ?: return@LaunchedEffect
        val item = preview.items.firstOrNull { it.slotId == id }
        if (item == null || item.skipped || item.swapOptions.isEmpty()) swapPickSlotId = null
    }
    val sequenceKeys: List<Pair<Long, Long>> = when (mode) {
        AnimaticMode.PREVIEW -> visiblePreviewItems.map { it.slotId to it.previewHoldMs.coerceIn(900L, 6000L) }
        AnimaticMode.EDIT_DRAFT -> preview.editItems.map { it.clipId to it.durationMs.coerceIn(900L, 6000L) }
    }
    val currentSlotId = preview.activeItem?.slotId
    LaunchedEffect(isSequencePlaying, mode, currentSlotId, activeEditClipId, sequenceKeys) {
        if (!isSequencePlaying || sequenceKeys.isEmpty()) return@LaunchedEffect
        when (mode) {
            AnimaticMode.PREVIEW -> {
                val idx = sequenceKeys.indexOfFirst { it.first == currentSlotId }
                if (idx < 0) {
                    onSelectItem(sequenceKeys.first().first)
                    return@LaunchedEffect
                }
                delay(sequenceKeys[idx].second)
                onSelectItem(sequenceKeys[(idx + 1) % sequenceKeys.size].first)
            }
            AnimaticMode.EDIT_DRAFT -> {
                val idx = sequenceKeys.indexOfFirst { it.first == activeEditClipId }
                if (idx < 0) {
                    activeEditClipId = sequenceKeys.first().first
                    return@LaunchedEffect
                }
                delay(sequenceKeys[idx].second)
                activeEditClipId = sequenceKeys[(idx + 1) % sequenceKeys.size].first
            }
        }
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = AnimaticCopy.TITLE,
                subtitle = "${preview.projectTitle} · 实拍 ${AnimaticPreviewEngine.formatSeconds(preview.stats.realDurationMs)} 秒 · 缺口 ${preview.stats.gapCount} 处 · ${preview.stats.estimatedReshootLabel}",
                icon = Icons.Outlined.PlayArrow,
                iconTint = if (preview.isDemoData) CueColors.AccentCoral else CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (preview.isDemoData) {
                    CueStatusBanner(
                        message = "演示数据：以下为程序生成素材的试看序列与规则建议，不代表真实拍摄。",
                        status = CueStatus.DEMO
                    )
                }
                feedbackMessage?.let { message ->
                    CueStatusBanner(message = message, status = CueStatus.SUCCESS)
                }
                pendingReusePrompt?.let { prompt ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                            .background(CueColors.AccentAmberSoft)
                            .padding(CueDimens.spaceMd),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = prompt.message,
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CueTonalButton(
                                text = "明确复用同一时间段",
                                onClick = onConfirmPendingReuse,
                                status = CueStatus.WARNING
                            )
                            CueTextAction(text = "取消", onClick = onDismissPendingReuse, status = CueStatus.NEUTRAL)
                        }
                    }
                }

                Text(
                    text = preview.stats.summaryLine,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )

                // 模式切换 + 试看序列自动轮播
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CueTonalButton(
                        text = AnimaticCopy.PREVIEW_MODE_LABEL,
                        onClick = { onSetMode(AnimaticMode.PREVIEW) },
                        status = if (mode == AnimaticMode.PREVIEW) CueStatus.INFO else CueStatus.NEUTRAL
                    )
                    CueTonalButton(
                        text = AnimaticCopy.EDIT_MODE_LABEL,
                        onClick = { onSetMode(AnimaticMode.EDIT_DRAFT) },
                        status = if (mode == AnimaticMode.EDIT_DRAFT) CueStatus.INFO else CueStatus.NEUTRAL
                    )
                    CueTonalButton(
                        text = if (isSequencePlaying) "暂停序列" else "播放试看序列",
                        onClick = { isSequencePlaying = !isSequencePlaying },
                        status = if (isSequencePlaying) CueStatus.INFO else CueStatus.NEUTRAL
                    )
                }

                // 与现有剪辑稿的比较（公开差异）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(CueDimens.radiusMd))
                        .background(CueColors.SurfaceSubtle)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    preview.compareLines.forEach { line ->
                        Text(
                            text = line,
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary
                        )
                    }
                }

                // 试看舞台（当前模式）
                if (mode == AnimaticMode.PREVIEW) {
                    val active = preview.activeItem
                    if (active == null) {
                        Text(
                            text = "尚未生成分镜槽位，暂无可试看序列。",
                            fontSize = CueTypography.noteSize,
                            color = CueColors.InkSecondary
                        )
                    } else {
                        val visibleIndex = visiblePreviewItems.indexOfFirst { it.slotId == active.slotId }
                        val visibleCount = visiblePreviewItems.size
                        PreviewStage(
                            item = active,
                            isSequencePlaying = isSequencePlaying
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CueTextAction(
                                text = "← 上一镜",
                                onClick = {
                                    if (visibleCount > 0) {
                                        val from = if (visibleIndex >= 0) visibleIndex else 0
                                        onSelectItem(visiblePreviewItems[(from - 1 + visibleCount) % visibleCount].slotId)
                                    }
                                },
                                enabled = visibleCount > 1
                            )
                            Text(
                                text = "第 ${active.sequenceIndex} / ${preview.items.size} 镜" +
                                    (if (visibleCount != preview.items.size) "（试看 ${visibleCount} 镜）" else ""),
                                fontSize = CueTypography.captionSize,
                                color = CueColors.InkSecondary
                            )
                            CueTextAction(
                                text = "下一镜 →",
                                onClick = {
                                    if (visibleCount > 0) {
                                        val from = if (visibleIndex >= 0) visibleIndex else 0
                                        onSelectItem(visiblePreviewItems[(from + 1) % visibleCount].slotId)
                                    }
                                },
                                enabled = visibleCount > 1
                            )
                        }
                    }
                } else {
                    val editActive = preview.editItems.firstOrNull { it.clipId == activeEditClipId } ?: preview.editItems.firstOrNull()
                    if (editActive == null) {
                        Text(
                            text = "当前剪辑稿为空（0 段）。",
                            fontSize = CueTypography.noteSize,
                            color = CueColors.InkSecondary
                        )
                    } else {
                        EditDraftStage(item = editActive, isSequencePlaying = isSequencePlaying)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CueTextAction(
                                text = "← 上一段",
                                onClick = {
                                    val idx = preview.editItems.indexOfFirst { it.clipId == editActive.clipId }
                                    if (idx >= 0) activeEditClipId = preview.editItems[(idx - 1 + preview.editItems.size) % preview.editItems.size].clipId
                                },
                                enabled = preview.editItems.size > 1
                            )
                            Text(
                                text = "第 ${editActive.index} / ${preview.editItems.size} 段",
                                fontSize = CueTypography.captionSize,
                                color = CueColors.InkSecondary
                            )
                            CueTextAction(
                                text = "下一段 →",
                                onClick = {
                                    val idx = preview.editItems.indexOfFirst { it.clipId == editActive.clipId }
                                    if (idx >= 0) activeEditClipId = preview.editItems[(idx + 1) % preview.editItems.size].clipId
                                },
                                enabled = preview.editItems.size > 1
                            )
                        }
                    }
                }

                // 预算建议：S04 收工倒计时仅在用户自愿开启后接管显示；未开始 / 已停止 / 重置后仍显示原静态 15 / 30 / 60 秒方案。
                if (preview.countdown.active) {
                    CountdownSection(
                        preview = preview,
                        onStartShoot = onStartShoot,
                        onPickSwap = onPickSwap,
                        onSelectItem = onSelectItem,
                        onTogglePin = onTogglePin,
                        onGoEdit = onGoEdit,
                        onDismiss = onDismiss,
                        onCountdownPause = onCountdownPause,
                        onCountdownResume = onCountdownResume,
                        onCountdownReset = onCountdownReset,
                        onCountdownRecalc = onCountdownRecalc
                    )
                } else {
                    CountdownStarter(
                        preview = preview,
                        onCountdownStart = onCountdownStart,
                        onCountdownReset = onCountdownReset
                    )
                    BudgetSection(
                        preview = preview,
                        onSetBudget = onSetBudget,
                        onTogglePin = onTogglePin,
                        onStartShoot = onStartShoot,
                        onPickSwap = onPickSwap,
                        onSelectItem = onSelectItem
                    )
                }

                // 试看列表（分镜试看模式）或现有剪辑稿列表
                if (mode == AnimaticMode.PREVIEW) {
                    if (preview.items.isNotEmpty()) {
                        Text(
                            text = "试看序列明细（分镜顺序，可跳过 / 恢复 / 重排 / 换片；都是临时试看）",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary
                        )
                        preview.items.forEachIndexed { idx, item ->
                            val openGap = item.gapSlot && item.entry?.state == RemedyEntryState.OPEN
                            PreviewItemCard(
                                item = item,
                                isActive = item.slotId == preview.activeItem?.slotId,
                                canMoveUp = idx > 0,
                                canMoveDown = idx < preview.items.lastIndex,
                                swapPickOpen = swapPickSlotId == item.slotId,
                                openGap = openGap,
                                leftScene = preview.leftScene,
                                onSelect = { onSelectItem(item.slotId) },
                                onSkip = { onSkipItem(item.slotId) },
                                onRestore = { onRestoreItem(item.slotId) },
                                onMoveUp = { onMoveItem(item.slotId, -1) },
                                onMoveDown = { onMoveItem(item.slotId, 1) },
                                onTogglePin = { onTogglePin(item.slotId) },
                                onOpenSwapPick = { swapPickSlotId = item.slotId },
                                onCloseSwapPick = { swapPickSlotId = null },
                                onPickSwap = { clipId ->
                                    onPickSwap(item.slotId, clipId)
                                    swapPickSlotId = null
                                },
                                onCancelSwap = { onCancelSwap(item.slotId) },
                                onConfirmSwap = { clipId -> onConfirmSwap(item.slotId, clipId) },
                                onStartShoot = { onStartShoot(item.slotId) }
                            )
                        }
                    }
                } else {
                    if (preview.editItems.isNotEmpty()) {
                        Text(
                            text = "现有剪辑稿明细（实际时间线：includeInEdit，按 timelineOrder；只读比较）",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary
                        )
                        preview.editItems.forEach { item ->
                            EditDraftCard(
                                item = item,
                                isActive = item.clipId == (activeEditClipId ?: preview.editItems.firstOrNull()?.clipId),
                                onClick = { activeEditClipId = item.clipId }
                            )
                        }
                    }
                }

                // 生成草稿说明与状态
                Text(
                    text = AnimaticCopy.DRAFT_NOTE,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                if (preview.draftPlan.blockedReason != null) {
                    CueStatusBanner(message = preview.draftPlan.blockedReason, status = CueStatus.WARNING)
                } else {
                    Text(
                        text = preview.draftPlan.summaryLine,
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkPrimary
                    )
                }
                Text(
                    text = preview.engineLabel,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkMuted
                )
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = if (isGeneratingDraft) "生成中…" else AnimaticCopy.DRAFT_BUTTON,
                onClick = onGenerateDraft,
                enabled = preview.draftPlan.canGenerate && !isGeneratingDraft
            )
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                CueTextAction(text = "直接剪辑", onClick = onGoEdit, status = CueStatus.INFO)
                CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
            }
        }
    )
}

@Composable
private fun KindBadge(kind: AnimaticItemKind) {
    when (kind) {
        AnimaticItemKind.REAL -> CueTag(text = "实拍", status = CueStatus.SUCCESS)
        AnimaticItemKind.CANDIDATE -> CueTag(text = "待选", status = CueStatus.WARNING)
        AnimaticItemKind.PLACEHOLDER -> CueTag(text = "占位", status = CueStatus.ERROR)
    }
}

/** 试看舞台：真实素材按有效区间临时裁剪播放；待选 / 待确认候选可试看；缺口显示明确文字占位。 */
@Composable
private fun PreviewStage(
    item: AnimaticPreviewItem,
    isSequencePlaying: Boolean
) {
    val playable = item.playbackClip
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0F172A))
            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(14.dp))
    ) {
        if (playable != null) {
            key(item.slotId, item.kind, item.effectiveStartMs, item.effectiveEndMs, item.candidateClipId, item.candidateStartMs, item.candidateEndMs) {
                VideoClipPreviewPlayer(
                    clip = playable,
                    modifier = Modifier.fillMaxSize(),
                    autoPlay = isSequencePlaying,
                    loopSingleClip = true,
                    fillParentHeight = true
                )
            }
        } else {
            // 无真实 / 候选画面可播：画面中央只放明确的临时占位文字（标题与状态在下方信息条，避免重复叠字）。
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = item.placeholderText.ifBlank { item.kindLabel },
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFFDE68A),
                    textAlign = TextAlign.Center
                )
            }
        }

        // 顶部标签
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(
                        when (item.kind) {
                            AnimaticItemKind.REAL -> Color(0xCC059669)
                            AnimaticItemKind.CANDIDATE -> Color(0xCCB45309)
                            AnimaticItemKind.PLACEHOLDER -> Color(0xCCB91C1C)
                        }
                    )
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "第${item.sequenceIndex}镜 · ${item.kindLabel}",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.swappedByUser) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xCC7C3AED))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("换片预览（未确认）", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            if (item.skipped) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xCC475569))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("试看已跳过", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            if (item.pinned) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xCC1D4ED8))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("已固定", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
        }

        // 底部信息（含临时占位文字；始终显式标示）
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color(0xB30B0F19))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = item.title + if (item.kind == AnimaticItemKind.REAL) " · 实拍 ${AnimaticPreviewEngine.formatSeconds(item.realDurationMs)} 秒" else "",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val detail = when (item.kind) {
                AnimaticItemKind.REAL -> "有效区间 ${AnimaticPreviewEngine.formatSeconds(item.effectiveStartMs)}–${AnimaticPreviewEngine.formatSeconds(item.effectiveEndMs)} 秒 · ${item.rangeSourceLabel}" +
                    (if (item.inEdit) " · 已入剪" else " · 未入剪") +
                    (if (item.mediaNote.isNotBlank()) " · ${item.mediaNote}" else "")
                AnimaticItemKind.CANDIDATE -> "待选 · 未确认候选（不写入草稿）· 有效 ${AnimaticPreviewEngine.formatSeconds(item.candidateDurationMs)} 秒" +
                    (if (item.candidateRelation.isNotBlank()) " · ${item.candidateRelation}" else "")
                // 无候选可播时占位文字已在画面中央显示；有候选可播时在信息条再次明确剩余缺口。
                AnimaticItemKind.PLACEHOLDER -> if (playable != null && item.pendingConfirm) item.placeholderText else ""
            }
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = if (item.kind == AnimaticItemKind.PLACEHOLDER) Color(0xFFFDE68A) else Color(0xFFCBD5E1),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** 现有剪辑稿试看舞台（只读比较）。 */
@Composable
private fun EditDraftStage(
    item: AnimaticEditItem,
    isSequencePlaying: Boolean
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0F172A))
            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(14.dp))
    ) {
        val clip = item.clip
        if (clip != null) {
            key(item.clipId) {
                VideoClipPreviewPlayer(
                    clip = clip,
                    modifier = Modifier.fillMaxSize(),
                    autoPlay = isSequencePlaying,
                    loopSingleClip = true,
                    fillParentHeight = true
                )
            }
        } else {
            Text(
                text = "当前剪辑稿第 ${item.index} 段：${item.title}",
                fontSize = 12.sp,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).padding(16.dp)
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .clip(RoundedCornerShape(50))
                .background(Color(0xCC334155))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                text = "现有剪辑稿 · 第${item.index}段",
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(Color(0xB30B0F19))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text(
                text = item.title + " · " + AnimaticPreviewEngine.formatSeconds(item.durationMs) + " 秒",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "裁剪 ${AnimaticPreviewEngine.formatSeconds(item.startMs)}–${AnimaticPreviewEngine.formatSeconds(item.endMs)} 秒 · ${item.note}",
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = Color(0xFFCBD5E1),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreviewItemCard(
    item: AnimaticPreviewItem,
    isActive: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    swapPickOpen: Boolean,
    openGap: Boolean,
    leftScene: Boolean,
    onSelect: () -> Unit,
    onSkip: () -> Unit,
    onRestore: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onTogglePin: () -> Unit,
    onOpenSwapPick: () -> Unit,
    onCloseSwapPick: () -> Unit,
    onPickSwap: (Long) -> Unit,
    onCancelSwap: () -> Unit,
    onConfirmSwap: (Long) -> Unit,
    onStartShoot: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isActive) CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) CueColors.AccentBlue else CueColors.BorderHairline,
                shape = shape
            )
            .clickable { onSelect() }
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "#${item.sequenceIndex}",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkSecondary
            )
            KindBadge(item.kind)
            if (item.pinned) CueTag(text = "已固定", status = CueStatus.INFO, showDot = false)
            if (item.skipped) CueTag(text = "试看跳过", status = CueStatus.NEUTRAL, showDot = false)
            if (item.pendingConfirm) CueTag(text = "待确认", status = CueStatus.WARNING, showDot = false)
            Text(
                text = item.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = when (item.kind) {
                AnimaticItemKind.REAL ->
                    "已确认真实素材 · 有效 ${AnimaticPreviewEngine.formatSeconds(item.realDurationMs)} 秒（${item.rangeSourceLabel}）· " +
                        (if (item.inEdit) "已入剪" else "未入剪") +
                        (if (item.mediaNote.isNotBlank()) " · ${item.mediaNote}" else "")
                AnimaticItemKind.CANDIDATE ->
                    "待选 · 未确认候选（不写入草稿）· 有效 ${AnimaticPreviewEngine.formatSeconds(item.candidateDurationMs)} 秒" +
                        (if (item.candidateRelation.isNotBlank()) " · ${item.candidateRelation}" else "") +
                        (if (item.swappedByUser) " · 换片预览（未确认）" else "")
                AnimaticItemKind.PLACEHOLDER ->
                    item.placeholderText + " · " + item.gapStateLabel +
                        (if (item.estimatedTimeLabel.isNotBlank()) " · ${item.estimatedTimeLabel}" else "")
            },
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
        if (item.afterLeaveHint.isNotBlank()) {
            Text(
                text = item.afterLeaveHint,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }

        // 换片预览横幅（未确认；真实素材的换片要确认后才替换旧目标）
        val swapPreview = item.swapPreview
        if (swapPreview != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusSm))
                    .background(CueColors.AccentAmberSoft)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = if (swapPreview.replacesConfirmed) {
                        "换片预览：素材 #${swapPreview.clipId}（${AnimaticPreviewEngine.formatSeconds(swapPreview.durationMs)} 秒，${swapPreview.sourceLabel}）· " +
                            "${swapPreview.relationLabel} — 未确认前原已确认真实素材与草稿不变，确认后才替换。"
                    } else {
                        "换片预览：素材 #${swapPreview.clipId}（${AnimaticPreviewEngine.formatSeconds(swapPreview.durationMs)} 秒，${swapPreview.sourceLabel}）· " +
                            "${swapPreview.relationLabel} — 未确认前仍算缺口、不写入草稿，只有确认关系后才生效。"
                    },
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkPrimary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CueTonalButton(
                        text = if (swapPreview.replacesConfirmed) "确认换片（替换已确认素材）"
                        else if (item.pendingConfirm) "确认用于该分镜「${item.title.take(8)}」"
                        else "确认用于该分镜「${item.title.take(8)}」",
                        onClick = { onConfirmSwap(swapPreview.clipId) },
                        status = CueStatus.INFO
                    )
                    CueTextAction(text = "取消换片", onClick = onCancelSwap, status = CueStatus.NEUTRAL)
                }
            }
        }

        // 操作区：去补拍 / 确认候选 / 换片 / 固定 / 跳过 / 恢复 / 重排
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (item.canShoot && openGap && swapPreview == null) {
                CueTonalButton(
                    text = "去补拍（${item.estimatedTimeLabel.ifBlank { "预计拍摄" }}）",
                    onClick = onStartShoot,
                    status = CueStatus.INFO,
                    icon = Icons.Outlined.Videocam
                )
            }
            // 待确认候选（未换片时）直接确认
            if (swapPreview == null && item.pendingConfirm && item.canConfirmCandidate) {
                val pendingId = item.pendingClipId ?: item.candidateClipId
                if (pendingId != null) {
                    CueTonalButton(
                        text = "确认用于该分镜「${item.title.take(8)}」",
                        onClick = { onConfirmSwap(pendingId) },
                        status = CueStatus.INFO
                    )
                }
            }
            // 待选候选（未换片时）确认关系
            if (swapPreview == null && item.isCandidate && item.canConfirmCandidate && item.candidateClipId != null) {
                CueTonalButton(
                    text = "确认用于该分镜「${item.title.take(8)}」",
                    onClick = { onConfirmSwap(item.candidateClipId) },
                    status = CueStatus.INFO
                )
            }
            if (item.swapOptions.isNotEmpty()) {
                CueTextAction(
                    text = if (swapPickOpen) "收起换片" else "换片（${item.swapOptions.size}）",
                    onClick = { if (swapPickOpen) onCloseSwapPick() else onOpenSwapPick() },
                    status = CueStatus.INFO
                )
            }
            if (openGap && !leftScene) {
                CueTextAction(
                    text = if (item.pinned) "取消固定" else "固定到建议",
                    onClick = onTogglePin,
                    status = if (item.pinned) CueStatus.WARNING else CueStatus.INFO
                )
            }
            CueTextAction(
                text = if (item.skipped) "恢复" else "跳过（仅试看）",
                onClick = { if (item.skipped) onRestore() else onSkip() },
                status = CueStatus.NEUTRAL
            )
            CueTextAction(text = "上移", onClick = onMoveUp, enabled = canMoveUp, status = CueStatus.NEUTRAL)
            CueTextAction(text = "下移", onClick = onMoveDown, enabled = canMoveDown, status = CueStatus.NEUTRAL)
        }

        if (swapPreview == null && item.swapOptions.isEmpty() && item.kind != AnimaticItemKind.REAL && !item.pendingConfirm) {
            Text(
                text = "换片：暂无可用的本项目真实素材替代（不会拿无关素材冒充已拍）。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkMuted
            )
        }

        if (swapPickOpen && item.swapOptions.isNotEmpty()) {
            SwapOptionsPanel(item = item, onPick = onPickSwap, onClose = onCloseSwapPick)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwapOptionsPanel(
    item: AnimaticPreviewItem,
    onPick: (Long) -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CueDimens.radiusSm))
            .background(CueColors.CardSurface)
            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusSm))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "换片：选择一段本项目已有真实素材先试看（未确认前不替换、不消除缺口、不写入草稿）。",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
        item.swapOptions.forEach { option: AnimaticSwapOption ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusSm))
                    .background(CueColors.SurfaceSubtle)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "素材 #${option.clipId} · ${option.kindLabel} · 有效 ${AnimaticPreviewEngine.formatSeconds(option.effectiveDurationMs)} 秒" +
                        (if (option.ownMaterial) " · 该分镜已有素材" else ""),
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = "${option.relationLabel} · ${option.sourceLabel}",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                val isPicked = item.swapPreview?.clipId == option.clipId
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CueTonalButton(
                        text = if (isPicked) "已选 · 试看中" else "试看此素材",
                        onClick = { onPick(option.clipId) },
                        status = if (isPicked) CueStatus.INFO else CueStatus.NEUTRAL
                    )
                }
            }
        }
        CueTextAction(text = "收起换片", onClick = onClose, status = CueStatus.NEUTRAL)
    }
}

/**
 * S04 · 收工倒计时入口（自愿开启）。未开始时静态 15 / 30 / 60 秒预算与建议保持原样；
 * 切工程后显示明确的「计时已停止」提示，可重新开始计时。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CountdownStarter(
    preview: AnimaticPreview,
    onCountdownStart: () -> Unit,
    onCountdownReset: () -> Unit
) {
    val countdown = preview.countdown
    val shape = RoundedCornerShape(CueDimens.radiusLg)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.CardSurface)
            .border(1.dp, CueColors.BorderHairline, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = AnimaticCountdownCopy.OPTIONAL_TITLE,
            fontSize = CueTypography.sectionTitleSize,
            lineHeight = CueTypography.sectionTitleLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        countdown.stoppedNotice?.let { notice ->
            CueStatusBanner(message = notice, status = CueStatus.WARNING)
        }
        Text(
            text = countdown.statusLine,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            CueTonalButton(
                text = "${AnimaticCountdownCopy.START_BUTTON}（还可拍 ${preview.session.budgetSeconds} 秒）",
                onClick = onCountdownStart,
                status = CueStatus.INFO
            )
            if (countdown.phase == AnimaticCountdownPhase.STOPPED) {
                CueTextAction(
                    text = AnimaticCountdownCopy.RESET_BUTTON,
                    onClick = onCountdownReset,
                    status = CueStatus.NEUTRAL
                )
            }
        }
        Text(
            text = countdown.startNote,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = countdown.noteLine,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
    }
}

/**
 * 每秒（每 250 ms）只刷新这一个视觉倒计时文本：
 * - 状态局部化在独立小组件里，结算建议卡片不会随每秒跳动重组；
 * - 通过 clearAndSetSemantics 从读屏树隐藏，且全文件不设置实时播报区域（无障碍 live 区域），
 *   因此屏幕阅读器不会每秒朗读；读屏按焦点读取下方结算后的剩余时间 / 下一镜 / 估算依据。
 */
@Composable
private fun LiveCountdownLine(
    snapshot: AnimaticCountdownSnapshot,
    phase: AnimaticCountdownPhase
) {
    var nowMono by remember(snapshot.settleSequence, phase) {
        mutableStateOf(AnimaticCountdown.controller.now())
    }
    LaunchedEffect(snapshot.settleSequence, phase) {
        while (phase == AnimaticCountdownPhase.RUNNING) {
            nowMono = AnimaticCountdown.controller.now()
            delay(250L)
        }
    }
    val liveOvertimeMs = snapshot.overtimeMsAt(nowMono)
    val liveRemainingMs = snapshot.liveRemainingMsAt(nowMono)
    val text = if (liveOvertimeMs > 0L) {
        "已超时 ${AnimaticCountdownEngine.formatClock(liveOvertimeMs)}（可继续）"
    } else {
        "剩余 ${AnimaticCountdownEngine.formatClock(liveRemainingMs)}"
    }
    Text(
        text = text,
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        color = if (liveOvertimeMs > 0L) CueColors.AccentCoral else CueColors.InkPrimary,
        modifier = Modifier.clearAndSetSemantics { }
    )
}

/**
 * S04 · 计时中的预算面板：显示实时剩余（仅视觉）、结算后的剩余 / 下一镜 / 估算依据，可暂停 / 继续 / 重置 / 点击重算；
 * 建议只在事件结算时按剩余整秒重算（复用 [AnimaticPreviewEngine.planBudget] 与现有建议卡片），
 * 剩余不足时只给最小选择（沿用已有素材 / 原画 / 结束），固定项与已确认素材始终保留。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CountdownSection(
    preview: AnimaticPreview,
    onStartShoot: (Long) -> Unit,
    onPickSwap: (Long, Long) -> Unit,
    onSelectItem: (Long) -> Unit,
    onTogglePin: (Long) -> Unit,
    onGoEdit: () -> Unit,
    onDismiss: () -> Unit,
    onCountdownPause: () -> Unit,
    onCountdownResume: () -> Unit,
    onCountdownReset: () -> Unit,
    onCountdownRecalc: () -> Unit
) {
    val view = preview.countdown
    val timedPlan: AnimaticBudgetPlan = view.timedPlan ?: preview.budgetPlan
    val shape = RoundedCornerShape(CueDimens.radiusLg)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.CardSurface)
            .border(1.dp, CueColors.BorderHairline, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "收工倒计时",
                fontSize = CueTypography.sectionTitleSize,
                lineHeight = CueTypography.sectionTitleLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTag(
                text = if (view.phase == AnimaticCountdownPhase.PAUSED) "已暂停" else "计时中",
                status = if (view.phase == AnimaticCountdownPhase.PAUSED) CueStatus.WARNING else CueStatus.INFO
            )
            CueTag(text = "可拍 ${view.budgetSeconds} 秒", status = CueStatus.NEUTRAL, showDot = false)
        }

        LiveCountdownLine(snapshot = view.snapshot, phase = view.phase)

        // 到达 0 秒时只自动结算一次（不是每秒）：结算后建议切到「剩余 0 秒 + 最小选择」，倒计时仍可继续走。
        if (view.phase == AnimaticCountdownPhase.RUNNING && view.settledRemainingMs > 0L) {
            LaunchedEffect(view.snapshot.settleSequence, view.snapshot.phase) {
                val snapshot = view.snapshot
                while (true) {
                    val remaining = snapshot.liveRemainingMsAt(AnimaticCountdown.controller.now())
                    if (remaining <= 0L) {
                        onCountdownRecalc()
                        break
                    }
                    delay(minOf(remaining, 250L).coerceAtLeast(50L))
                }
            }
        }

        Text(
            text = view.statusLine,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        Text(
            text = "读屏说明：${AnimaticCountdownCopy.LIVE_TICKER_NOTE}",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkMuted
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (view.phase == AnimaticCountdownPhase.RUNNING) {
                CueTonalButton(
                    text = AnimaticCountdownCopy.PAUSE_BUTTON,
                    onClick = onCountdownPause,
                    status = CueStatus.WARNING
                )
            } else {
                CueTonalButton(
                    text = AnimaticCountdownCopy.RESUME_BUTTON,
                    onClick = onCountdownResume,
                    status = CueStatus.INFO
                )
            }
            CueTonalButton(
                text = AnimaticCountdownCopy.RECALC_BUTTON,
                onClick = onCountdownRecalc,
                status = CueStatus.INFO
            )
            CueTonalButton(
                text = AnimaticCountdownCopy.RESET_BUTTON,
                onClick = onCountdownReset,
                status = CueStatus.NEUTRAL
            )
        }

        // 下一镜（结算后的下一镜，不随每秒变化）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(CueDimens.radiusMd))
                .background(CueColors.AccentBlueSoft)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = view.nextStepSummary,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            view.nextStep?.let { step ->
                Text(
                    text = step.detail,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                if (step.kind == AnimaticNextStepKind.SHOOT && step.slotId != null &&
                    preview.items.firstOrNull { it.slotId == step.slotId }?.canShoot == true
                ) {
                    CueTonalButton(
                        text = "去拍「${step.title.take(10)}」",
                        onClick = { onStartShoot(step.slotId) },
                        status = CueStatus.INFO,
                        icon = Icons.Outlined.Videocam
                    )
                }
                if (step.kind == AnimaticNextStepKind.USE_EXISTING && step.slotId != null && step.clipId != null) {
                    CueTonalButton(
                        text = "试看并确认此素材（0 秒）",
                        onClick = {
                            onSelectItem(step.slotId)
                            onPickSwap(step.slotId, step.clipId)
                        },
                        status = CueStatus.INFO
                    )
                }
            }
        }

        Text(
            text = view.basisLine,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = view.noteLine,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )

        // 剩余不足时的最小选择：沿用已有素材（0 秒）/ 沿用原画 / 结束补拍；都需要用户点击，不自动替用户决定。
        if (view.minimalChoices.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueColors.AccentAmberSoft)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = AnimaticCountdownCopy.MINIMAL_TITLE,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                view.minimalChoices.forEach { choice ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(CueDimens.radiusSm))
                            .background(CueColors.CardSurface)
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = choice.title,
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = FontWeight.SemiBold,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = choice.detail,
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary
                        )
                        when (choice.kind) {
                            AnimaticNextStepKind.USE_EXISTING -> {
                                val slotId = choice.slotId
                                val clipId = choice.clipId
                                if (slotId != null && clipId != null) {
                                    CueTonalButton(
                                        text = "试看并确认此素材（0 秒）",
                                        onClick = {
                                            onSelectItem(slotId)
                                            onPickSwap(slotId, clipId)
                                        },
                                        status = CueStatus.INFO
                                    )
                                }
                            }
                            AnimaticNextStepKind.KEEP_ORIGINAL -> CueTonalButton(
                                text = "沿用原画 · 直接剪辑",
                                onClick = onGoEdit,
                                status = CueStatus.INFO
                            )
                            AnimaticNextStepKind.END -> CueTonalButton(
                                text = "结束补拍 · 关闭",
                                onClick = onDismiss,
                                status = CueStatus.WARNING
                            )
                            else -> Unit
                        }
                    }
                }
            }
        }

        // 按结算后的剩余整秒重算的建议（复用现有建议卡片与公开估算依据）。
        Text(
            text = "按剩余 ${view.settledRemainingSeconds} 秒重算的建议 · 原静态方案保留，重置后恢复",
            fontSize = CueTypography.sectionTitleSize,
            lineHeight = CueTypography.sectionTitleLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        Text(
            text = timedPlan.summaryLine,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        val pinnedTitle = preview.pinnedTitle()
        if (timedPlan.pinnedSlotId != null && pinnedTitle != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CueTag(text = "已固定（保留）：$pinnedTitle", status = CueStatus.INFO)
                CueTextAction(
                    text = "取消固定",
                    onClick = { onTogglePin(timedPlan.pinnedSlotId) },
                    status = CueStatus.NEUTRAL
                )
            }
        }
        timedPlan.pinNote?.let { note ->
            Text(
                text = note,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.AccentAmber
            )
        }
        if (preview.leftScene) {
            CueStatusBanner(
                message = "已离开现场：不推荐现场补拍；可直接剪辑，并用已有素材 / 口述说明兜底（均不算已拍）。",
                status = CueStatus.WARNING
            )
        }
        if (timedPlan.pendingNote.isNotBlank()) {
            Text(
                text = timedPlan.pendingNote,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        if (timedPlan.deferredNote.isNotBlank()) {
            Text(
                text = timedPlan.deferredNote,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        if (timedPlan.suggestions.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueColors.AccentAmberSoft)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                timedPlan.noSuggestionReason?.let { reason ->
                    Text(
                        text = reason,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                }
                Text(
                    text = timedPlan.directEditAdvice,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkPrimary
                )
            }
        } else {
            timedPlan.suggestions.forEach { suggestion ->
                SuggestionCard(
                    suggestion = suggestion,
                    preview = preview,
                    onStartShoot = onStartShoot,
                    onPickSwap = onPickSwap,
                    onSelectItem = onSelectItem
                )
            }
            if (timedPlan.budgetInsufficient || timedPlan.suggestions.all { it.shots.isEmpty() }) {
                Text(
                    text = timedPlan.directEditAdvice,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
            }
        }
        Text(
            text = "公开估算依据",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        Text(
            text = timedPlan.baseBasisLine,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetSection(
    preview: AnimaticPreview,
    onSetBudget: (Int) -> Unit,
    onTogglePin: (Long) -> Unit,
    onStartShoot: (Long) -> Unit,
    onPickSwap: (Long, Long) -> Unit,
    onSelectItem: (Long) -> Unit
) {
    val plan: AnimaticBudgetPlan = preview.budgetPlan
    val shape = RoundedCornerShape(CueDimens.radiusLg)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.CardSurface)
            .border(1.dp, CueColors.BorderHairline, shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "还剩 ${plan.budgetSeconds} 秒该拍什么 · 先选还可拍多久",
            fontSize = CueTypography.sectionTitleSize,
            lineHeight = CueTypography.sectionTitleLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            AnimaticCopy.BUDGET_OPTIONS.forEach { seconds ->
                CueTonalButton(
                    text = "还可拍 $seconds 秒",
                    onClick = { onSetBudget(seconds) },
                    status = if (seconds == plan.budgetSeconds) CueStatus.INFO else CueStatus.NEUTRAL
                )
            }
        }
        Text(
            text = plan.summaryLine,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        val pinnedTitle = preview.pinnedTitle()
        if (plan.pinnedSlotId != null && pinnedTitle != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                CueTag(text = "已固定：${pinnedTitle}", status = CueStatus.INFO)
                CueTextAction(text = "取消固定", onClick = { onTogglePin(plan.pinnedSlotId) }, status = CueStatus.NEUTRAL)
            }
        }
        plan.pinNote?.let { note ->
            Text(
                text = note,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.AccentAmber
            )
        }
        if (preview.leftScene) {
            CueStatusBanner(
                message = "已离开现场：不推荐现场补拍；可直接剪辑，并用已有素材 / 口述说明兜底（均不算已拍）。",
                status = CueStatus.WARNING
            )
        }
        if (plan.pendingNote.isNotBlank()) {
            Text(
                text = plan.pendingNote,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        if (plan.deferredNote.isNotBlank()) {
            Text(
                text = plan.deferredNote,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        if (plan.suggestions.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueColors.AccentAmberSoft)
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                plan.noSuggestionReason?.let { reason ->
                    Text(
                        text = reason,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                }
                Text(
                    text = plan.directEditAdvice,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkPrimary
                )
            }
        } else {
            plan.suggestions.forEach { suggestion ->
                SuggestionCard(
                    suggestion = suggestion,
                    preview = preview,
                    onStartShoot = onStartShoot,
                    onPickSwap = onPickSwap,
                    onSelectItem = onSelectItem
                )
            }
            if (plan.budgetInsufficient || plan.suggestions.all { it.shots.isEmpty() }) {
                Text(
                    text = plan.directEditAdvice,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
            }
        }
        Text(
            text = "公开估算依据",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        Text(
            text = plan.baseBasisLine,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionCard(
    suggestion: AnimaticShootSuggestion,
    preview: AnimaticPreview,
    onStartShoot: (Long) -> Unit,
    onPickSwap: (Long, Long) -> Unit,
    onSelectItem: (Long) -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (suggestion.id == "primary") CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
            .border(1.dp, CueColors.BorderHairline, shape)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = suggestion.title,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkPrimary
        )
        Text(
            text = suggestion.summaryLine,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = FontWeight.SemiBold,
            color = CueColors.InkPrimary
        )
        suggestion.shots.forEach { shot ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusSm))
                    .background(CueColors.CardSurface)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "「${shot.title}」${if (shot.pinned) " · 已固定" else ""} · 预计拍摄约 ${shot.estimatedShootSeconds} 秒（目标 ${shot.targetSeconds} 秒 + 准备 ${shot.prepSeconds} 秒）",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = "${shot.necessityLabel} · ${shot.afterLeaveLabel}（${shot.leaveCostLabel}）· ${shot.substituteKindLabel}",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                val canShoot = preview.items.firstOrNull { it.slotId == shot.slotId }?.canShoot == true
                if (canShoot) {
                    CueTonalButton(
                        text = "去拍「${shot.title.take(10)}」",
                        onClick = { onStartShoot(shot.slotId) },
                        status = CueStatus.INFO,
                        icon = Icons.Outlined.Videocam
                    )
                } else {
                    Text(
                        text = "当前不可现场补拍（已离开现场或不在待处理缺口）。",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        color = CueColors.InkMuted
                    )
                }
            }
        }
        suggestion.substituteUses.forEach { sub ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(CueDimens.radiusSm))
                    .background(CueColors.CardSurface)
                    .padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "「${sub.title}」用已有${sub.kindLabel}替代（0 秒，不占拍摄预算，需试看确认）· ${sub.relationLabel}",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CueTonalButton(
                        text = "试看此素材并确认",
                        onClick = {
                            onSelectItem(sub.slotId)
                            onPickSwap(sub.slotId, sub.clipId)
                        },
                        status = CueStatus.INFO
                    )
                }
            }
        }
        suggestion.unfit.forEach { unfit ->
            Text(
                text = "未排入「${unfit.title}」：${unfit.reason}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = "估算依据（可核对）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            suggestion.basisLines.forEach { line ->
                Text(
                    text = "· $line",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            }
        }
    }
}

@Composable
private fun EditDraftCard(
    item: AnimaticEditItem,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (isActive) CueColors.AccentBlueSoft else CueColors.SurfaceSubtle)
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) CueColors.AccentBlue else CueColors.BorderHairline,
                shape = shape
            )
            .clickable { onClick() }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "#${item.index}",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = CueColors.InkSecondary
        )
        if (item.confirmedForSlot) {
            CueTag(text = "已确认", status = CueStatus.SUCCESS, showDot = false)
        } else {
            CueTag(text = "未确认目标", status = CueStatus.WARNING, showDot = false)
        }
        if (item.userLocked) CueTag(text = "已锁定", status = CueStatus.NEUTRAL, showDot = false)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${AnimaticPreviewEngine.formatSeconds(item.durationMs)} 秒 · ${item.note}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
