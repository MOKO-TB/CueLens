package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.highlight.SoundEventType
import com.cuelens.app.highlight.SoundHighlightCodec
import com.cuelens.app.highlight.SoundHighlightEngineInfo
import com.cuelens.app.highlight.TimelineSoundHighlight
import com.cuelens.app.highlight.formatEventTime
import com.cuelens.app.model.ShotType
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale

/** 事件类型 → 统一语义状态色（卡片、片段标签与时间线高光轨共用）。 */
@Composable
fun soundEventStatus(type: SoundEventType): CueStatus = when (type) {
    SoundEventType.LAUGHTER -> CueStatus.WARNING
    SoundEventType.APPLAUSE -> CueStatus.INFO
    SoundEventType.CHEER -> CueStatus.SUCCESS
    SoundEventType.CLINK -> CueStatus.DEMO
    SoundEventType.AMBIENCE_SHIFT -> CueStatus.NEUTRAL
    SoundEventType.OTHER -> CueStatus.NEUTRAL
}

/** 不可点击的声音高光小标签（片段卡等处复用；纯展示，沿用 CueColors 语义色）。 */
@Composable
fun SoundEventTag(
    type: SoundEventType,
    text: String? = null,
    modifier: Modifier = Modifier
) {
    val status = soundEventStatus(type)
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    Row(
        modifier = modifier
            .clip(shape)
            .background(status.container)
            .border(CueDimens.strokeHairline, status.border, shape)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = type.shortLabel,
            fontSize = CueTypography.tagSize,
            lineHeight = CueTypography.tagLine,
            fontWeight = FontWeight.Bold,
            color = status.content
        )
        Spacer(modifier = Modifier.width(3.dp))
        Text(
            text = text ?: type.displayName,
            fontSize = CueTypography.tagSize,
            lineHeight = CueTypography.tagLine,
            fontWeight = FontWeight.Medium,
            color = status.content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * 「端侧声音高光打点」卡片（手机 / 平板共用，沿用 StudioCard + CueComponents）：
 * - 诚实标注：端侧声音启发式（纯 Kotlin 规则 DSP、离线、非 AI 模型、规则分不代表准确率）；
 * - 总开关可关闭（关闭后隐藏全部标记且不纳入 AI 粗剪参考，保存结果保留）；
 * - 一键分析 / 重新分析当前时间线（自动打点，失败 / 无音轨如实提示）；
 * - 高光点清单：类型、时间、来源、规则分、标签、特征依据，点击定位、逐条删除；
 * - 手动添加对话框（片段 / 类型 / 起点 / 时长 / 备注，带输入校验）；清除自动打点（保留手动）与导出 .txt。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundHighlightCard(
    enabled: Boolean,
    highlights: List<TimelineSoundHighlight>,
    includedClips: List<ClipEntity>,
    includedClipCount: Int,
    analyzedClipCount: Int,
    noAudioClipCount: Int,
    isDemoData: Boolean,
    isAnalyzing: Boolean,
    progress: Pair<Int, Int>?,
    message: String?,
    exportPath: String?,
    preferredClipId: Long?,
    onToggleEnabled: (Boolean) -> Unit,
    onAnalyze: () -> Unit,
    onAddManual: (clipId: Long, type: SoundEventType, offsetFromTrimStartMs: Long, durationMs: Long, note: String) -> Unit,
    onRemoveEvent: (clipId: Long, eventId: String) -> Unit,
    onClearAuto: () -> Unit,
    onExportList: () -> Unit,
    onJumpTo: (TimelineSoundHighlight) -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showAddDialog by remember { mutableStateOf(false) }

    StudioCard(modifier = modifier.fillMaxWidth(), cornerRadius = CueDimens.radiusXl, contentPadding = CueDimens.spaceMd) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = SoundHighlightEngineInfo.DISPLAY_NAME,
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = "${SoundHighlightEngineInfo.SHORT_NAME} · 纯 Kotlin 规则 DSP · 离线 · 非 AI 模型",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            CueTag(text = "启发式", status = CueStatus.INFO, showDot = false)
            if (isDemoData) {
                Spacer(modifier = Modifier.width(CueDimens.spaceXs))
                CueTag(text = "演示数据", status = CueStatus.DEMO)
            }
        }
        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        Text(
            text = "自动识别笑声 / 掌声 / 欢呼 / 碰杯·碗筷 / 环境突变，在时间线与片段上自动打高光点并给出可解释标签，供 AI 粗剪与高光推荐参考。" +
                "结果为端侧声音启发式估计，可能误判或漏检；规则分仅表示特征匹配强度，不代表准确率；可手动增删。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )

        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        CueSwitchRow(
            title = "启用声音高光打点",
            subtitle = "关闭后隐藏时间线 / 片段上的高光标记，且不纳入 AI 粗剪与高光推荐参考；已保存的分析结果与手动打点保留，可随时重新开启",
            checked = enabled,
            onCheckedChange = onToggleEnabled
        )

        message?.let { msg ->
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueStatusBanner(
                message = msg,
                status = when {
                    msg.contains("失败") || msg.contains("无法") || msg.contains("未检测到") -> CueStatus.WARNING
                    msg.startsWith("已") -> CueStatus.SUCCESS
                    else -> CueStatus.INFO
                },
                actionLabel = "知道了",
                onAction = onDismissMessage
            )
        }

        if (!enabled) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueStatusBanner(
                message = "声音高光打点已关闭：时间线、片段卡与 AI 粗剪参考均不使用声音高光点。重新开启后将恢复已保存的分析结果与手动打点。",
                status = CueStatus.NEUTRAL
            )
            return@StudioCard
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        if (isAnalyzing) {
            val done = progress?.first ?: 0
            val total = (progress?.second ?: includedClipCount).coerceAtLeast(1)
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(CueDimens.iconSizeSm),
                    strokeWidth = 2.dp,
                    color = CueColors.AccentBlue
                )
                Spacer(modifier = Modifier.width(CueDimens.spaceSm))
                Text(
                    text = "正在端侧分析第 ${(done + 1).coerceAtMost(total)}/$total 段（16kHz 分块处理，不阻塞界面）…",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.AccentBlue,
                    fontWeight = FontWeight.Medium
                )
            }
        } else {
            Text(
                text = buildString {
                    append("已分析 $analyzedClipCount/$includedClipCount 段启用片段")
                    if (noAudioClipCount > 0) append(" · $noAudioClipCount 段未检测到可解码音轨")
                    append(" · ")
                    append(SoundHighlightCodec.summaryLine(highlights.map { it.event }))
                },
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CueDimens.spaceXs + 2.dp),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceXs)
            ) {
                if (analyzedClipCount == 0) {
                    CuePrimaryButton(
                        text = "分析当前时间线（端侧离线）",
                        onClick = onAnalyze,
                        icon = Icons.Outlined.GraphicEq,
                        enabled = includedClipCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    CueTonalButton(
                        text = "重新分析",
                        onClick = onAnalyze,
                        status = CueStatus.INFO,
                        icon = Icons.Outlined.GraphicEq
                    )
                }
            }
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CueDimens.spaceXs + 2.dp),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceXs)
            ) {
                CueTonalButton(
                    text = "手动添加",
                    onClick = { showAddDialog = true },
                    status = CueStatus.INFO,
                    icon = Icons.Outlined.Add,
                    enabled = includedClips.isNotEmpty()
                )
                if (highlights.any { it.event.isAuto }) {
                    CueTonalButton(
                        text = "清除自动打点",
                        onClick = onClearAuto,
                        status = CueStatus.WARNING,
                        icon = Icons.Outlined.DeleteSweep
                    )
                }
                if (highlights.any { it.withinTrim }) {
                    CueTonalButton(
                        text = "导出高光清单 .txt",
                        onClick = onExportList,
                        status = CueStatus.SUCCESS,
                        icon = Icons.Outlined.FileUpload
                    )
                }
            }
        }

        exportPath?.let { path ->
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            Text(
                text = "已导出清单：$path",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (!isAnalyzing && analyzedClipCount > 0 && highlights.isEmpty()) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Text(
                text = "未识别到明显的高光声音事件。可点「手动添加」补充；若素材含嘲讽 / 环境噪声等复杂声音，端侧启发式可能漏检或误判。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }

        if (highlights.isNotEmpty()) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Text(
                text = "高光点清单（${highlights.size} 个，点击「定位」跳到成片对应位置；删除按钮可移除自动或手动打点）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            val clipsById = remember(includedClips) { includedClips.associateBy { it.id } }
            highlights.take(60).forEach { item ->
                val clip = clipsById[item.clipId]
                val shotLabel = ShotType.fromNameSafe(clip?.userShotType ?: clip?.shotType ?: "MEDIUM").label
                SoundHighlightEventRow(
                    item = item,
                    clipHeader = "片段 #${item.clipIndex} · $shotLabel",
                    onJump = { onJumpTo(item) },
                    onRemove = { onRemoveEvent(item.clipId, item.event.id) }
                )
                Spacer(modifier = Modifier.height(CueDimens.spaceXs))
            }
            if (highlights.size > 60) {
                Text(
                    text = "仅显示前 60 个高光点（共 ${highlights.size} 个）；可通过「导出高光清单 .txt」查看完整列表。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceXs))
        Text(
            text = "引擎：${SoundHighlightEngineInfo.ENGINE_LABEL}。${SoundHighlightEngineInfo.MODEL_PROBE_NOTE}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }

    if (showAddDialog) {
        ManualSoundHighlightDialog(
            includedClips = includedClips,
            preferredClipId = preferredClipId,
            onDismiss = { showAddDialog = false },
            onConfirm = { clipId, type, offsetMs, durationMs, note ->
                showAddDialog = false
                onAddManual(clipId, type, offsetMs, durationMs, note)
            }
        )
    }
}

@Composable
private fun SoundHighlightEventRow(
    item: TimelineSoundHighlight,
    clipHeader: String,
    onJump: () -> Unit,
    onRemove: () -> Unit
) {
    val e = item.event
    val status = soundEventStatus(e.type)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CueDimens.radiusMd))
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusMd))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SoundEventTag(type = e.type)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "${formatEventTime(e.startMs)}–${formatEventTime(e.endMs)}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            CueTextAction(
                text = if (item.withinTrim) "定位" else "选中片段",
                onClick = onJump,
                status = CueStatus.INFO
            )
            IconButton(onClick = onRemove, modifier = Modifier.size(CueDimens.touchTarget)) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "删除该高光点",
                    tint = CueColors.AccentCoral,
                    modifier = Modifier.size(CueDimens.iconSizeSm)
                )
            }
        }
        Text(
            text = buildString {
                append(clipHeader)
                append(" · 原片 ${formatEventTime(e.startMs)}–${formatEventTime(e.endMs)}")
                append(" · 成片 ${formatEventTime(item.globalStartMs)}")
                append(if (e.isManual) " · 手动打点" else String.format(Locale.US, " · 规则分 %.2f（把握度，非准确率）", e.confidence))
                if (!item.withinTrim) append(" · 当前裁剪范围外，不显示在时间线")
            },
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        if (e.tags.isNotEmpty()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "标签：" + e.tags.joinToString(" / "),
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = status.content,
                fontWeight = FontWeight.Medium
            )
        }
        if (e.evidence.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "依据：${e.evidence}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (e.note.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "备注：${e.note}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkPrimary
            )
        }
    }
}

/**
 * 手动添加声音高光点对话框：片段 / 类型 / 起点（秒，自当前裁剪起点）/ 时长（秒）/ 备注。
 * 起点与时长在确认前做数值校验并给出可读错误提示；真正落库仍由 [SoundHighlightCodec.buildManualEvent] 夹取兜底。
 */
@Composable
private fun ManualSoundHighlightDialog(
    includedClips: List<ClipEntity>,
    preferredClipId: Long?,
    onDismiss: () -> Unit,
    onConfirm: (clipId: Long, type: SoundEventType, offsetFromTrimStartMs: Long, durationMs: Long, note: String) -> Unit
) {
    var selectedClip by remember {
        mutableStateOf(includedClips.firstOrNull { it.id == preferredClipId } ?: includedClips.first())
    }
    var selectedType by remember { mutableStateOf(SoundEventType.LAUGHTER) }
    var offsetText by remember { mutableStateOf("0.0") }
    var durationText by remember { mutableStateOf("1.2") }
    var noteText by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }

    val range = SoundHighlightCodec.trimRangeMs(selectedClip)
    val spanSec = (range.last - range.first) / 1000f
    val maxOffsetMs = SoundHighlightCodec.manualMaxOffsetMs(selectedClip)
    val maxOffsetSec = maxOffsetMs / 1000f

    CueAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(CueDimens.radiusMd))
                    .background(CueColors.AccentBlueSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = CueColors.AccentBlue, modifier = Modifier.size(22.dp))
            }
        },
        title = {
            CueDialogTitle(
                title = "手动添加声音高光点",
                subtitle = "不经过自动识别，直接写入片段原片时间轴；可随时删除"
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("选择片段", fontSize = CueTypography.captionSize, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
                CueChoiceChips(
                    options = includedClips,
                    selected = selectedClip,
                    onSelect = { selectedClip = it; errorText = null },
                    label = { c ->
                        val idx = includedClips.indexOf(c) + 1
                        val label = ShotType.fromNameSafe(c.userShotType ?: c.shotType).label
                        val r = SoundHighlightCodec.trimRangeMs(c)
                        "#$idx $label ${String.format(Locale.US, "%.1fs", (r.last - r.first) / 1000f)}"
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Text("高光类型", fontSize = CueTypography.captionSize, fontWeight = FontWeight.SemiBold, color = CueColors.InkPrimary)
                CueChoiceChips(
                    options = SoundHighlightEngineInfo.ORDERED_TYPES,
                    selected = selectedType,
                    onSelect = { selectedType = it },
                    label = { it.displayName },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CueTextField(
                        value = offsetText,
                        onValueChange = { offsetText = it.take(6); errorText = null },
                        label = "起点（秒，自裁剪起点）",
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    CueTextField(
                        value = durationText,
                        onValueChange = { durationText = it.take(5); errorText = null },
                        label = "时长（秒）",
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "当前片段裁剪后源时长 %.1fs；起点允许 0.0–%.1fs，时长至少 0.2s（超出窗口会自动夹取）。",
                        spanSec, maxOffsetSec
                    ),
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                CueTextField(
                    value = noteText,
                    onValueChange = { noteText = it.take(80) },
                    label = "备注（可选，最多 80 字）",
                    placeholder = "如：朋友碰杯 / 全场大笑",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                errorText?.let { err ->
                    Text(
                        text = err,
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.AccentCoralInk,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "添加高光点",
                icon = Icons.Outlined.Add,
                onClick = {
                    val offsetSec = offsetText.trim().replace(',', '.').toDoubleOrNull()
                    val durationSec = durationText.trim().replace(',', '.').toDoubleOrNull()
                    when {
                        offsetSec == null || offsetSec.isNaN() || offsetSec.isInfinite() ->
                            errorText = "起点请输入秒数（如 1.5）"
                        offsetSec < 0.0 ->
                            errorText = "起点不能为负数"
                        offsetSec * 1000.0 > maxOffsetMs + 1.0 ->
                            errorText = String.format(Locale.US, "起点超出当前片段范围（最大 %.1f 秒）", maxOffsetSec)
                        durationSec == null || durationSec.isNaN() || durationSec.isInfinite() ->
                            errorText = "时长请输入秒数（如 1.2）"
                        durationSec < 0.2 ->
                            errorText = "时长至少 0.2 秒"
                        durationSec > 30.0 ->
                            errorText = "单次手动高光时长不超过 30 秒"
                        else -> onConfirm(
                            selectedClip.id,
                            selectedType,
                            (offsetSec * 1000.0).toLong(),
                            (durationSec * 1000.0).toLong(),
                            noteText
                        )
                    }
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}
