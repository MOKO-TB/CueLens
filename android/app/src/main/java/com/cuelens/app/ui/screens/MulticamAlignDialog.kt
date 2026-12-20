package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CallMerge
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.model.ShotType
import com.cuelens.app.multicam.MulticamAlignmentSource
import com.cuelens.app.multicam.MulticamAlignmentStatus
import com.cuelens.app.multicam.MulticamCamera
import com.cuelens.app.multicam.MulticamCameraPreference
import com.cuelens.app.multicam.MulticamCodec
import com.cuelens.app.multicam.MulticamCutPlanner
import com.cuelens.app.multicam.MulticamCutSegment
import com.cuelens.app.multicam.MulticamEngineInfo
import com.cuelens.app.multicam.MulticamPlannerCamera
import com.cuelens.app.multicam.MulticamProjectState
import com.cuelens.app.multicam.MulticamSuggestionResult
import com.cuelens.app.multicam.MulticamTimelineGap
import com.cuelens.app.multicam.buildCameraLabels
import com.cuelens.app.multicam.formatOffsetSeconds
import com.cuelens.app.multicam.formatSignedMs
import com.cuelens.app.multicam.formatTimelineTime
import com.cuelens.app.ui.MulticamUiState
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「多机位自动对齐（端侧音频对齐 · 启发式）」弹窗：手机 / 平板共用，从接力弹窗、项目页顶栏与剪辑台顶栏进入。
 *
 * 内容分区：
 * 1. 诚实标注（端侧音频对齐启发式 / 纯 Kotlin 互相关 / 非 AI 模型 / 置信度不是准确率）与一键对齐（含进度）；
 * 2. 机位与对齐结果：偏移、自动估算值、置信度、可解释依据，±10ms / ±100ms 微调、精确输入、恢复自动、设为基准、机位偏好（自动 / 优先 / 不参与）；
 * 3. 机位建议：按时间线比例的可视化条 + 分段清单（全局时间、原片范围、切换依据、置信度偏低标记），每段可「换机位」手动指定或恢复自动；
 * 4. 同步切换到时间线（按建议重建分段；存在用户锁定片段时阻止；可撤销）与限制说明。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MulticamAlignDialog(
    ui: MulticamUiState,
    isAligning: Boolean,
    progress: Pair<Int, Int>?,
    message: String?,
    onAlign: () -> Unit,
    onAdjustOffset: (clipId: Long, deltaMs: Long) -> Unit,
    onSetOffset: (clipId: Long, offsetMs: Long) -> Unit,
    onResetOffset: (clipId: Long) -> Unit,
    onSetAnchor: (clipId: Long) -> Unit,
    onSetPreference: (clipId: Long, preference: MulticamCameraPreference) -> Unit,
    onPinSegment: (startMs: Long, endMs: Long, clipId: Long) -> Unit,
    onClearPin: (startMs: Long, endMs: Long) -> Unit,
    onClearAllPins: () -> Unit,
    onApplySyncCut: () -> Unit,
    onUndoMulticamSync: () -> Unit,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit,
    onOpenRelay: (() -> Unit)? = null
) {
    val state = ui.state
    val syncApplied = ui.syncCutApplied
    var editingOffsetCam by remember { mutableStateOf<MulticamCamera?>(null) }
    var editingOffsetLabel by remember { mutableStateOf("") }
    var expandedChooserKey by remember { mutableStateOf<String?>(null) }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = MulticamEngineInfo.DISPLAY_NAME,
                subtitle = "端侧音频对齐（启发式）· 局域网接力多机位素材 · 离线可用",
                icon = Icons.Outlined.CallMerge,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 1) 诚实标注
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CueTag(text = "端侧音频对齐（启发式）", status = CueStatus.INFO, showDot = false)
                    CueTag(text = "纯 Kotlin 互相关 · 非 AI 模型", status = CueStatus.NEUTRAL, showDot = false)
                    if (ui.isDemoData) CueTag(text = "演示数据", status = CueStatus.DEMO)
                }
                Text(
                    text = "对同一场景的多机位片段按音频包络互相关、拍板声配对与环境 / 语音包络特征估算时间偏移并给出置信度；" +
                        "置信度为启发式规则分（0..1），不是概率、不代表准确率，低置信度或失败时请手动微调确认。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                // 2) 操作反馈
                message?.let { msg ->
                    CueStatusBanner(
                        message = msg,
                        status = when {
                            // 失败 / 不可用 / 需注意的反馈用警示色；成功操作（已…）用成功色
                            msg.contains("失败：") || msg.contains("失败，") || msg.contains("无法") || msg.contains("至少需要") ||
                                msg.contains("未检测到") || msg.contains("未找到可靠对齐") || msg.contains("未自动改写") ||
                                msg.contains("不存在") || msg.contains("超出范围") || msg.contains("请输入整数") ||
                                msg.contains("尚未对齐") || msg.contains("没有可应用") || msg.contains("存在用户锁定") || msg.contains("已失效") -> CueStatus.WARNING
                            msg.startsWith("已") -> CueStatus.SUCCESS
                            else -> CueStatus.INFO
                        },
                        actionLabel = "知道了",
                        onAction = onDismissMessage
                    )
                }

                // 3) 对齐概览与一键对齐
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = CueColors.SurfaceMuted,
                    borderColor = CueColors.BorderHairline,
                    cornerRadius = CueDimens.radiusLg,
                    contentPadding = CueDimens.spaceMd
                ) {
                    Text(
                        text = "当前项目启用片段 ${ui.includedClips.size} 段（${ui.clipBreakdown}）",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    if (state.isAligned) {
                        Text(
                            text = state.summaryLine(),
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkPrimary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CueTag(text = "已端侧对齐 ${state.autoAlignedCount} 个机位", status = if (state.autoAlignedCount > 0) CueStatus.SUCCESS else CueStatus.NEUTRAL, showDot = false)
                            if (state.lowConfidenceCount > 0) {
                                CueTag(text = "置信度偏低 ${state.lowConfidenceCount}", status = CueStatus.WARNING)
                            }
                            if (state.manualAdjustedCount > 0) {
                                CueTag(text = "手动微调 ${state.manualAdjustedCount}", status = CueStatus.INFO, showDot = false)
                            }
                            if (state.unavailableCount > 0) {
                                CueTag(text = "未对齐 / 无音轨 ${state.unavailableCount}", status = CueStatus.WARNING)
                            }
                            if (state.pins.isNotEmpty()) {
                                CueTag(text = "手动指定机位 ${state.pins.size} 处", status = CueStatus.INFO, showDot = false)
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "对齐时间：${formatAlignedTime(state.alignedAtMs)}（${state.engineLabel.ifBlank { MulticamEngineInfo.ENGINE_LABEL }}）",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        if (ui.staleCameraCount > 0) {
                            Spacer(modifier = Modifier.height(4.dp))
                            if (syncApplied) {
                                Text(
                                    text = "已按机位建议同步切换时间线：原机位片段已停用并保留，当前启用片段为分段新片段（${ui.includedClips.size} 段）。" +
                                        "可点「撤销同步切换」恢复原机位与机位建议，或点「重新一键对齐」对当前分段重新对齐。",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.AccentBlue,
                                    fontWeight = FontWeight.Medium
                                )
                            } else {
                                Text(
                                    text = "对齐结果中有 ${ui.staleCameraCount} 个机位已不在当前启用片段中（片段被停用 / 删除或新增了片段），建议重新「一键对齐」。",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.AccentAmberInk
                                )
                            }
                        }
                    } else {
                        Text(
                            text = "尚未对齐：点「一键对齐」在端侧解码各片段音轨（16kHz 单声道，仅内存、不上传），估算各机位相对基准机位的时间偏移与置信度。",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary
                        )
                    }

                    if (isAligning) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val done = progress?.first ?: 0
                        val total = (progress?.second ?: ui.includedClips.size).coerceAtLeast(1)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(CueDimens.iconSizeSm),
                                strokeWidth = 2.dp,
                                color = CueColors.AccentBlue
                            )
                            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
                            Text(
                                text = "正在端侧处理第 ${(done + 1).coerceAtMost(total)}/$total 段（解码音轨 + 包络互相关 + 拍板声配对，不阻塞界面）…",
                                fontSize = CueTypography.captionSize,
                                lineHeight = CueTypography.captionLine,
                                color = CueColors.AccentBlue,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        CuePrimaryButton(
                            text = if (state.isAligned) "重新一键对齐（端侧音频）" else "一键对齐（端侧音频）",
                            onClick = onAlign,
                            enabled = ui.canAlign && !isAligning,
                            loading = isAligning,
                            icon = if (state.isAligned) Icons.Outlined.Sync else Icons.Outlined.AutoFixHigh
                        )
                        if (ui.canUndoMulticamSync) {
                            CueTonalButton(
                                text = "撤销同步切换",
                                onClick = onUndoMulticamSync,
                                status = CueStatus.WARNING,
                                icon = Icons.Outlined.Undo
                            )
                        }
                        if (ui.includedClips.isNotEmpty() && state.pins.isNotEmpty()) {
                            CueTonalButton(
                                text = "清除全部手动指定机位",
                                onClick = onClearAllPins,
                                status = CueStatus.NEUTRAL
                            )
                        }
                    }
                    if (!ui.canAlign) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = if (ui.includedClips.isEmpty()) {
                                "当前项目还没有启用的视频片段。" + MulticamEngineInfo.EMPTY_HINT
                            } else {
                                "当前仅有 ${ui.includedClips.size} 段启用片段：多机位对齐至少需要 2 段同一场景的含音轨片段（主机位 + 至少 1 段同行伙伴机位）。"
                            },
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        if (onOpenRelay != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            CueTonalButton(
                                text = "打开局域网接力（手机 ↔ 平板）",
                                onClick = onOpenRelay,
                                status = CueStatus.INFO,
                                icon = Icons.Outlined.CastConnected
                            )
                        }
                    }
                }

                // 4) 机位与对齐结果（刚应用同步切换且可撤销时隐藏，避免把分段新片段误显示为「尚未对齐」）
                if (!syncApplied && ui.includedClips.isNotEmpty()) {
                    Text(
                        text = "机位与对齐结果（${ui.includedClips.size} 段启用片段；偏移 = 本机位 t=0 对应基准机位时间轴上的时刻）",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                    val alignedPairs = state.cameras.mapNotNull { cam ->
                        ui.includedClips.firstOrNull { it.id == cam.clipId }?.let { clip -> clip to cam }
                    }
                    val alignedIds = alignedPairs.map { it.first.id }.toSet()
                    val rows = alignedPairs + ui.includedClips.filter { it.id !in alignedIds }.map { it to null }
                    rows.forEachIndexed { index, (clip, cam) ->
                        val label = ui.cameraLabels[clip.id] ?: clip.contributorTag.trim().ifBlank { "机位" }
                        MulticamCameraRow(
                            index = index,
                            clip = clip,
                            cam = cam,
                            state = state,
                            label = label,
                            isAligning = isAligning,
                            onAdjustOffset = { delta -> onAdjustOffset(clip.id, delta) },
                            onResetOffset = { onResetOffset(clip.id) },
                            onOpenPreciseInput = {
                                if (cam != null) {
                                    editingOffsetCam = cam
                                    editingOffsetLabel = label
                                }
                            },
                            onSetAnchor = { onSetAnchor(clip.id) },
                            onSetPreference = { pref -> onSetPreference(clip.id, pref) }
                        )
                    }
                }

                // 5) 机位建议
                if (!syncApplied && state.isAligned) {
                    val suggestions = ui.suggestions
                    val plannerCameras = remember(state, ui.includedClips) {
                        MulticamCutPlanner.plannerCameras(state, ui.includedClips)
                    }
                    Text(
                        text = "机位建议（按时间线同步切换 · 自动生成，尊重手动选择）",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                    if (!suggestions.isUsable) {
                        Text(
                            text = suggestions.warnings.firstOrNull()
                                ?: "暂无可用的机位建议：请先对含音轨的机位完成「一键对齐」，或对无音轨 / 未对齐机位手动输入偏移（演示数据的无声片段无法参与）。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    } else {
                        Text(
                            text = "节目时间轴 ${formatTimelineTime(suggestions.programStartMs)}–${formatTimelineTime(suggestions.programEndMs)}" +
                                "（${String.format(Locale.US, "%.1f", suggestions.programDurationMs / 1000.0)}s，以基准机位当前覆盖窗口为准）；" +
                                "共 ${suggestions.segments.size} 段 · ${suggestions.switchCount} 次机位切换 · 覆盖 ${String.format(Locale.US, "%.1f", suggestions.coveredMs / 1000.0)}s。",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = FontWeight.Medium,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "规则：基准机位 + 画质综合分（0.45×清晰 + 0.20×曝光 + 0.35×稳定，基准 +5）+ 切换滞回 8 分 + 最短停留 2.5s；手动选择优先于一切自动规则。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        MulticamSuggestionBar(segments = suggestions.segments, gaps = suggestions.gaps)
                        Spacer(modifier = Modifier.height(4.dp))
                        suggestions.segments.forEachIndexed { segIndex, seg ->
                            val segKey = "${seg.startMs}-${seg.endMs}-${seg.clipId}"
                            val covering = plannerCameras.filter {
                                it.isUsable && it.coverageStartMs <= seg.startMs && it.coverageEndMs >= seg.endMs
                            }
                            MulticamSuggestionRow(
                                index = segIndex,
                                segment = seg,
                                coveringCameras = covering,
                                chooserExpanded = expandedChooserKey == segKey,
                                onToggleChooser = {
                                    expandedChooserKey = if (expandedChooserKey == segKey) null else segKey
                                },
                                onPickCamera = { clipId ->
                                    expandedChooserKey = null
                                    onPinSegment(seg.startMs, seg.endMs, clipId)
                                },
                                onRestoreAuto = {
                                    expandedChooserKey = null
                                    onClearPin(seg.startMs, seg.endMs)
                                }
                            )
                        }
                        suggestions.gaps.forEach { gap ->
                            Text(
                                text = "空档 ${formatTimelineTime(gap.startMs)}–${formatTimelineTime(gap.endMs)}（${String.format(Locale.US, "%.1f", gap.durationMs / 1000.0)}s）：${gap.reason}",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.AccentAmberInk
                            )
                        }
                        suggestions.warnings.forEach { w ->
                            Text(
                                text = "· $w",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CuePrimaryButton(
                                text = "按建议同步切换到时间线（${suggestions.segments.size} 段）",
                                onClick = onApplySyncCut,
                                enabled = suggestions.isUsable && !isAligning && !suggestions.hasLockedCameras,
                                icon = Icons.Outlined.SwapHoriz
                            )
                            if (ui.canUndoMulticamSync) {
                                CueTonalButton(
                                    text = "撤销同步切换",
                                    onClick = onUndoMulticamSync,
                                    status = CueStatus.WARNING,
                                    icon = Icons.Outlined.Undo
                                )
                            }
                        }
                        if (suggestions.hasLockedCameras) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "存在用户锁定（已锁定）的机位片段：已停用同步切换按钮以尊重手动选择；请先在时间线解锁对应片段。",
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.AccentAmberInk
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "同步切换说明：按建议生成分段新片段（1.0x 原速、无转场，沿用来源机位的画面编辑与脱敏框、复制来源字幕），原参与机位片段停用并保留；" +
                                "非多机位片段顺延到多机位序列之后；可随时「撤销同步切换」恢复应用前的时间线。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                }

                // 6) 引擎与限制
                Text(
                    text = "引擎：${MulticamEngineInfo.ENGINE_LABEL}。${MulticamEngineInfo.ALGORITHM_NOTE}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = "${MulticamEngineInfo.CONFIDENCE_NOTE}${MulticamEngineInfo.LIMITS_NOTE}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                if (ui.isDemoData) {
                    Text(
                        text = MulticamEngineInfo.DEMO_NOTE,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }
            }
        },
        confirmButton = {
            CueTextAction(text = "完成", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )

    editingOffsetCam?.let { cam ->
        MulticamOffsetInputDialog(
            camera = cam,
            label = editingOffsetLabel,
            onDismiss = { editingOffsetCam = null },
            onConfirm = { ms -> onSetOffset(cam.clipId, ms) }
        )
    }
}

/** 单个机位行：状态 / 偏移 / 可解释依据 / 微调 / 基准 / 偏好。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MulticamCameraRow(
    index: Int,
    clip: ClipEntity,
    cam: MulticamCamera?,
    state: MulticamProjectState,
    label: String,
    isAligning: Boolean,
    onAdjustOffset: (Long) -> Unit,
    onResetOffset: () -> Unit,
    onOpenPreciseInput: () -> Unit,
    onSetAnchor: () -> Unit,
    onSetPreference: (MulticamCameraPreference) -> Unit
) {
    val isAnchor = state.isAligned && state.anchorClipId == clip.id
    val shotLabel = ShotType.fromNameSafe(clip.userShotType ?: clip.shotType).label
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceMuted,
        borderColor = if (isAnchor) CueColors.AccentBlue.copy(alpha = 0.45f) else CueColors.BorderHairline,
        cornerRadius = CueDimens.radiusMd,
        contentPadding = 10.dp
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "机位 ${index + 1} · $label${if (isAnchor) "（基准）" else ""}",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = "$shotLabel · 时长 ${formatTimelineTime(clip.durationMs)} · 清晰 ${clip.sharpnessScore} / 曝光 ${clip.exposureScore} / 稳定 ${clip.stabilityScore}" +
                        if (clip.userLocked) " · 已锁定" else "",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
            if (clip.userLocked) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = "用户已锁定",
                    tint = CueColors.AccentAmberInk,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .size(16.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            when {
                cam == null -> CueTag(text = "尚未对齐", status = CueStatus.NEUTRAL, showDot = false)
                isAnchor -> {
                    CueTag(text = "基准机位 · 偏移 0.000s", status = CueStatus.INFO, showDot = false)
                    if (!cam.audioAvailable) CueTag(text = "基准无可用音轨", status = CueStatus.WARNING)
                }
                else -> {
                    if (cam.isManual) {
                        CueTag(text = "手动微调", status = CueStatus.WARNING, showDot = false)
                        CueTag(text = autoStatusTagText(cam), status = autoStatusTagColor(cam), showDot = false)
                    } else {
                        CueTag(text = "${cam.status.displayName} · 置信度 ${MulticamEngineInfo.confidenceText(cam.confidence)}", status = autoStatusTagColor(cam))
                    }
                    if (cam.preference == MulticamCameraPreference.PREFERRED) {
                        CueTag(text = "优先机位", status = CueStatus.INFO, showDot = false)
                    } else if (cam.preference == MulticamCameraPreference.DISABLED) {
                        CueTag(text = "不参与建议", status = CueStatus.NEUTRAL, showDot = false)
                    }
                }
            }
        }

        if (cam != null && !isAnchor) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "当前偏移 ${formatOffsetSeconds(cam.offsetMs)}（${cam.offsetMs} ms）· 自动估算 ${formatOffsetSeconds(cam.autoOffsetMs)}（置信度 ${MulticamEngineInfo.confidenceText(cam.autoConfidence.let { if (cam.isManual) it else cam.confidence })}）" +
                    if (cam.isManual) " · 已采用手动值" else "",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.Medium,
                color = CueColors.InkPrimary
            )
        }

        val evidenceText = when {
            cam == null -> "尚未参与对齐；点上方「一键对齐」后生成偏移、置信度与依据。"
            isAnchor -> cam.evidence
            else -> buildString {
                if (cam.failureReason.isNotBlank() && !cam.audioAvailable) append("${cam.failureReason}；")
                if (cam.evidence.isNotBlank()) append(cam.evidence)
            }
        }
        if (evidenceText.isNotBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = evidenceText,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }

        if (cam != null && !isAnchor) {
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                Text(
                    text = "微调",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    modifier = Modifier.padding(top = 14.dp, end = 2.dp)
                )
                listOf(-100L, -10L, 10L, 100L).forEach { delta ->
                    StudioPill(
                        onClick = { onAdjustOffset(delta) },
                        containerColor = CueColors.CardSurface,
                        borderColor = CueColors.BorderHairline,
                        horizontalPadding = 8.dp,
                        verticalPadding = 0.dp,
                        cornerRadius = CueDimens.radiusMd,
                        minHeight = 34.dp,
                        minTouchTarget = true,
                        enabled = !isAligning
                    ) {
                        Text(
                            text = formatSignedMs(delta),
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = FontWeight.Medium,
                            color = CueColors.InkPrimary
                        )
                    }
                }
                CueTextAction(text = "精确输入", onClick = onOpenPreciseInput, status = CueStatus.INFO, enabled = !isAligning)
                if (cam.isManual) {
                    CueTextAction(text = "恢复自动", onClick = onResetOffset, status = CueStatus.SUCCESS, enabled = !isAligning)
                }
                CueTextAction(text = "设为基准", onClick = onSetAnchor, status = CueStatus.NEUTRAL, enabled = !isAligning)
            }
            if (cam.source == MulticamAlignmentSource.MANUAL && (cam.status == MulticamAlignmentStatus.NO_AUDIO || cam.status == MulticamAlignmentStatus.FAILED)) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "自动对齐不可用，已采用你手动输入的偏移参与机位建议（点「恢复自动」可回到自动结果）。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "机位建议偏好（自动 = 按画质与滞回；优先 = 覆盖当前时段时优先采用；不参与 = 不进入自动建议）",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(2.dp))
            CueChoiceChips(
                options = MulticamCameraPreference.entries,
                selected = cam.preference,
                onSelect = { pref -> if (!isAligning) onSetPreference(pref) },
                label = { it.displayName }
            )
        }
    }
}

/** 机位建议时间线条：按全局时间比例绘制各建议分段与空档（机位语义色与卡片一致）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MulticamSuggestionBar(
    segments: List<MulticamCutSegment>,
    gaps: List<MulticamTimelineGap>
) {
    if (segments.isEmpty()) return
    val blocks = remember(segments, gaps) {
        val list = ArrayList<Triple<Long, Long, Int>>() // start, end, cameraIndex (0 = gap)
        segments.forEach { list.add(Triple(it.startMs, it.endMs, it.cameraIndex)) }
        gaps.forEach { if (it.endMs > it.startMs) list.add(Triple(it.startMs, it.endMs, 0)) }
        list.sortedBy { it.first }
    }
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .clip(shape)
            .border(1.dp, CueColors.BorderHairline, shape)
    ) {
        blocks.forEach { (start, end, cameraIndex) ->
            val weight = (end - start).coerceAtLeast(1L).toFloat()
            val (container, content) = if (cameraIndex <= 0) {
                CueColors.SurfaceMuted to CueColors.InkSecondary
            } else {
                cameraBarColors(cameraIndex)
            }
            Box(
                modifier = Modifier
                    .weight(weight)
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(container),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (cameraIndex <= 0) "空档" else "机位$cameraIndex",
                    fontSize = 9.sp,
                    lineHeight = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = content,
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
    Spacer(modifier = Modifier.height(2.dp))
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        segments.map { it.cameraIndex }.distinct().sorted().forEach { camIdx ->
            val (container, content) = cameraBarColors(camIdx)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(container)
                        .border(1.dp, content.copy(alpha = 0.5f), RoundedCornerShape(2.dp))
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = "机位$camIdx",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }
    }
}

/** 单段机位建议行：时间 / 原片范围 / 依据 / 换机位（手动指定）或恢复自动。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MulticamSuggestionRow(
    index: Int,
    segment: MulticamCutSegment,
    coveringCameras: List<MulticamPlannerCamera>,
    chooserExpanded: Boolean,
    onToggleChooser: () -> Unit,
    onPickCamera: (clipId: Long) -> Unit,
    onRestoreAuto: () -> Unit
) {
    val (container, content) = cameraBarColors(segment.cameraIndex)
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.CardSurface,
        borderColor = if (segment.isManualChoice) CueColors.AccentAmber.copy(alpha = 0.5f) else CueColors.BorderHairline,
        cornerRadius = CueDimens.radiusMd,
        contentPadding = 9.dp
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(container)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "第${index + 1}段 · 机位${segment.cameraIndex}",
                            fontSize = CueTypography.tagSize,
                            lineHeight = CueTypography.tagLine,
                            fontWeight = FontWeight.Bold,
                            color = content
                        )
                    }
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "${formatTimelineTime(segment.startMs)}–${formatTimelineTime(segment.endMs)}（${String.format(Locale.US, "%.1f", segment.durationMs / 1000.0)}s）",
                        fontSize = CueTypography.captionSize,
                        lineHeight = CueTypography.captionLine,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.InkPrimary
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${segment.cameraLabel} · 原片 ${formatTimelineTime(segment.sourceStartMs)}–${formatTimelineTime(segment.sourceEndMs)}" +
                        if (segment.confidence > 0f && !segment.isManualChoice) " · 置信度 ${MulticamEngineInfo.confidenceText(segment.confidence)}" else "",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = "依据：${segment.reason}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Spacer(modifier = Modifier.height(3.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    if (segment.isManualChoice) CueTag(text = "手动选择", status = CueStatus.WARNING, showDot = false)
                    if (segment.isPreferred && !segment.isManualChoice) CueTag(text = "优先机位", status = CueStatus.INFO, showDot = false)
                    if (segment.isLowConfidence) CueTag(text = "置信度偏低 · 仅作参考", status = CueStatus.WARNING, showDot = false)
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            CueTextAction(
                text = if (chooserExpanded) "收起机位列表" else "换机位（手动指定）",
                onClick = onToggleChooser,
                status = CueStatus.INFO
            )
            if (segment.isManualChoice) {
                CueTextAction(text = "恢复自动", onClick = onRestoreAuto, status = CueStatus.SUCCESS)
            }
        }
        if (chooserExpanded) {
            Text(
                text = "选择该时段使用的机位（覆盖自动建议；仅列出覆盖本时段的可用机位）：",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(4.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                coveringCameras.forEach { cam ->
                    val isCurrent = cam.clipId == segment.clipId
                    CueTonalButton(
                        text = "机位${cam.cameraIndex} · ${cam.label}${if (isCurrent) "（当前）" else ""}${if (cam.preference == MulticamCameraPreference.DISABLED) " · 已设不参与" else ""}",
                        onClick = { if (!isCurrent) onPickCamera(cam.clipId) },
                        status = if (isCurrent) CueStatus.SUCCESS else CueStatus.INFO,
                        enabled = !isCurrent
                    )
                }
                if (coveringCameras.isEmpty()) {
                    Text(
                        text = "没有其他可用机位覆盖本时段",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }
            }
        }
    }
}

/** 精确输入偏移弹窗（毫秒整数，范围 ±1 小时）。 */
@Composable
private fun MulticamOffsetInputDialog(
    camera: MulticamCamera,
    label: String,
    onDismiss: () -> Unit,
    onConfirm: (Long) -> Unit
) {
    var text by remember(camera.clipId) { mutableStateOf(camera.offsetMs.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "精确输入偏移 · $label",
                subtitle = "正数 = 本机位晚于基准开始；负数 = 本机位早于基准开始（毫秒）",
                icon = Icons.Outlined.Tune,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "自动估算：${formatOffsetSeconds(camera.autoOffsetMs)}（${camera.autoOffsetMs} ms，置信度 ${MulticamEngineInfo.confidenceText(camera.autoConfidence)}）；" +
                        "允许范围 ±${MulticamCodec.MAX_ABS_OFFSET_MS} ms（±1 小时）。手动值在下次一键对齐时保留。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                CueTextField(
                    value = text,
                    onValueChange = { v ->
                        text = v.filter { it.isDigit() || it == '-' || it == '+' }.take(9)
                        error = null
                    },
                    label = "偏移（毫秒）",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let { msg ->
                    CueStatusBanner(message = msg, status = CueStatus.WARNING)
                }
            }
        },
        confirmButton = {
            CueTextAction(
                text = "确定",
                status = CueStatus.INFO,
                onClick = {
                    val parsed = text.trim().trimStart('+').toLongOrNull()
                    when {
                        parsed == null -> error = "请输入整数毫秒值，例如 2350 或 -420"
                        parsed < -MulticamCodec.MAX_ABS_OFFSET_MS || parsed > MulticamCodec.MAX_ABS_OFFSET_MS ->
                            error = "偏移超出范围（±${MulticamCodec.MAX_ABS_OFFSET_MS} ms，即 ±1 小时）"
                        else -> {
                            onConfirm(parsed)
                            onDismiss()
                        }
                    }
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/**
 * 剪辑台内容区的多机位入口卡（不占顶栏）：展示当前项目对齐状态与机位建议摘要，点击打开「多机位自动对齐」弹窗。
 * 与接力弹窗入口共用同一弹窗；「多轨剪辑」区域即可直达。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MulticamEditEntryCard(
    project: ProjectEntity,
    includedClips: List<ClipEntity>,
    onOpenMulticam: () -> Unit,
    modifier: Modifier = Modifier,
    syncApplied: Boolean = false
) {
    val state = remember(project.multicamAlignJson) { MulticamCodec.decodeFromProject(project) }
    val plannerCameras = remember(state, includedClips) {
        if (state.isAligned) MulticamCutPlanner.plannerCameras(state, includedClips) else emptyList()
    }
    val suggestions = remember(state, plannerCameras) {
        if (state.isAligned && plannerCameras.isNotEmpty()) {
            MulticamCutPlanner.suggest(plannerCameras, state.anchorClipId, state.pins)
        } else {
            MulticamSuggestionResult()
        }
    }
    val peerCount = includedClips.count { com.cuelens.app.multicam.isPeerCameraTag(it.contributorTag) }
    val mainCount = includedClips.count { com.cuelens.app.multicam.isMainCameraTag(it.contributorTag) }
    val otherCount = (includedClips.size - mainCount - peerCount).coerceAtLeast(0)
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusXl,
        contentPadding = CueDimens.spaceMd
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = MulticamEngineInfo.DISPLAY_NAME,
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = MulticamEngineInfo.CARD_SUBTITLE,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.width(CueDimens.spaceXs))
            CueTag(text = "启发式", status = CueStatus.INFO, showDot = false)
            if (project.isDemoData) {
                Spacer(modifier = Modifier.width(CueDimens.spaceXs))
                CueTag(text = "演示数据", status = CueStatus.DEMO)
            }
        }
        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        if (syncApplied) {
            Text(
                text = "已按机位建议同步切换时间线：原机位片段已停用并保留，当前启用片段为分段新片段（${includedClips.size} 段）。打开弹窗可撤销同步切换或重新对齐。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.Medium,
                color = CueColors.AccentBlue
            )
        } else if (state.isAligned) {
            val anchorLabel = state.anchor?.let { buildCameraLabels(state.cameras)[it.clipId] ?: it.contributorTag } ?: "—"
            Text(
                text = "已端侧对齐 ${state.autoAlignedCount} 个机位（基准「$anchorLabel」）· 置信度偏低 ${state.lowConfidenceCount} · 未对齐 / 无音轨 ${state.unavailableCount} · 手动微调 ${state.manualAdjustedCount}" +
                    if (suggestions.isUsable) " · 机位建议 ${suggestions.segments.size} 段 / ${suggestions.switchCount} 次切换" else "",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.Medium,
                color = CueColors.InkPrimary
            )
            Text(
                text = state.summaryLine(),
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Text(
                text = "尚未对齐：当前启用 ${includedClips.size} 段片段（主机位 $mainCount 段 · 同行伙伴机位 $peerCount 段" +
                    (if (otherCount > 0) " · 其他来源 $otherCount 段" else "") + "）。" +
                    "对齐后自动估算各机位偏移与置信度，生成按时间线同步切换的机位建议，并支持手动微调与手动指定机位。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            CueTonalButton(
                text = when {
                    syncApplied -> "查看 / 撤销同步切换"
                    state.isAligned -> "打开多机位对齐 / 机位建议"
                    else -> "打开多机位自动对齐"
                },
                onClick = onOpenMulticam,
                status = CueStatus.INFO,
                icon = Icons.Outlined.CallMerge
            )
            if (peerCount == 0 && includedClips.isNotEmpty()) {
                Text(
                    text = "尚无同行伙伴机位：可先用「接力」把伙伴机位原片传回本机",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        }
        if (includedClips.isEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = MulticamEngineInfo.EMPTY_HINT,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        Text(
            text = "端侧音频对齐（启发式）：纯 Kotlin 音频包络互相关 + 拍板声配对，离线、音频不上传；置信度为规则分，不是准确率。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
}

/**
 * 接力弹窗内的多机位入口卡：在现有局域网接力入口里直接进入「多机位自动对齐」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MulticamRelayEntryCard(
    aligned: Boolean,
    summary: String,
    clipCount: Int,
    onOpenMulticam: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceMuted,
        borderColor = CueColors.BorderHairline,
        cornerRadius = CueDimens.radiusLg,
        contentPadding = CueDimens.spaceMd
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "多机位自动对齐（端侧音频对齐 · 启发式）",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = summary,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                Text(
                    text = "对同一场景的多机位片段按音频包络互相关 / 拍板声估算偏移与置信度，支持手动微调、机位建议与同步切换；纯 Kotlin 离线，非 AI 模型。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (aligned) CueTag(text = "已对齐", status = CueStatus.SUCCESS)
            CueTag(text = "启用片段 $clipCount 段", status = CueStatus.NEUTRAL, showDot = false)
            CueTonalButton(
                text = "打开多机位自动对齐",
                onClick = onOpenMulticam,
                status = CueStatus.INFO,
                icon = Icons.Outlined.CallMerge
            )
        }
    }
}

// ---------------------------------------------------------------------------
// 展示辅助
// ---------------------------------------------------------------------------

@Composable
private fun cameraBarColors(cameraIndex: Int): Pair<Color, Color> = when ((cameraIndex - 1).mod(5)) {
    0 -> CueColors.AccentBlueSoft to CueColors.AccentBlue
    1 -> CueColors.AccentEmeraldSoft to CueColors.AccentEmeraldInk
    2 -> CueColors.AccentAmberSoft to CueColors.AccentAmberInk
    3 -> CueColors.AccentCoralSoft to CueColors.AccentCoralInk
    else -> CueColors.TintLavenderSoft to CueColors.AccentViolet
}

@Composable
private fun autoStatusTagColor(cam: MulticamCamera): CueStatus = when (cam.status) {
    MulticamAlignmentStatus.ALIGNED -> if (cam.confidence >= MulticamEngineInfo.HIGH_CONFIDENCE) CueStatus.SUCCESS else CueStatus.INFO
    MulticamAlignmentStatus.LOW_CONFIDENCE -> CueStatus.WARNING
    MulticamAlignmentStatus.FAILED -> CueStatus.ERROR
    MulticamAlignmentStatus.NO_AUDIO -> CueStatus.NEUTRAL
}

private fun autoStatusTagText(cam: MulticamCamera): String = when (cam.status) {
    MulticamAlignmentStatus.ALIGNED, MulticamAlignmentStatus.LOW_CONFIDENCE ->
        "自动：${cam.status.displayName} ${MulticamEngineInfo.confidenceText(cam.autoConfidence)}"
    MulticamAlignmentStatus.FAILED -> "自动：未找到可靠对齐 ${MulticamEngineInfo.confidenceText(cam.autoConfidence)}"
    MulticamAlignmentStatus.NO_AUDIO -> "自动：无可用音轨"
}

private fun formatAlignedTime(ms: Long): String {
    if (ms <= 0L) return "—"
    return runCatching { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms)) }.getOrDefault("—")
}
