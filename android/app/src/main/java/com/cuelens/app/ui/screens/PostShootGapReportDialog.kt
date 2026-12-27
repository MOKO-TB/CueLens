package com.cuelens.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.PostShootGapReport
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGapReportItem
import com.cuelens.app.model.SlotGapStatus
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.DirectorNotesGapSection
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox

/**
 * 项目页/剪辑台/收工检查共用的拍后缺口报告，可逐槽位跳转取景器。
 * 传入 [directorNotes] 时可展开叙事结构诊断。
 *
 * 任务卡 02：
 * - 每个槽位分开显示「有素材」「目标已确认」「已入剪」，不再把仅靠景别/用途匹配的旧素材当作已完成；
 * - 展开素材可看缩略图，并确认目标、换目标、移除关联、校准标签（错配但画质良好时提示检查目标）；
 * - 重叠时间段需明确复用：顶部显示提示与「明确复用」按钮；
 * - 拒绝错配与低画质的文案不同（来自统一引擎）。
 */
@Composable
fun PostShootGapReportDialog(
    report: PostShootGapReport,
    feedbackMessage: String? = null,
    onShootSlot: (Long) -> Unit,
    onCalibrateHint: (ShotType, Boolean) -> Unit,
    onDismiss: () -> Unit,
    directorNotes: StoryArcReport? = null,
    onLocateStoryArcClip: (clipId: Long, globalStartMs: Long) -> Unit = { _, _ -> },
    onStartStoryArcReshoot: (DirectorNote) -> Unit = {},
    clips: List<ClipEntity> = emptyList(),
    onConfirmClip: (slotId: Long, clipId: Long, acceptMismatch: Boolean) -> Unit = { _, _, _ -> },
    onChangeClipTarget: (clipId: Long, newSlotId: Long) -> Unit = { _, _ -> },
    onRemoveClip: (slotId: Long, clipId: Long) -> Unit = { _, _ -> },
    onCalibrateClip: (ClipEntity) -> Unit = {},
    pendingReuseMessage: String? = null,
    onConfirmReuse: () -> Unit = {},
    onDismissReuse: () -> Unit = {},
    /** 任务卡 06：从首页 / 剪辑台的「查看清单」主动进入收工补救方案（四选一 / 已离开现场）。 */
    onOpenRemedy: (() -> Unit)? = null
) {
    var showDiagnosis by rememberSaveable(report.projectId) { mutableStateOf(false) }
    val clipById = clips.associateBy { it.id }
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "拍摄清单",
                subtitle = "${report.projectTitle} · 有素材 ${report.coveredSlots}/${report.totalSlots} · 目标已确认 ${report.confirmedSlots} · 已入剪 ${report.inEditSlots}",
                icon = Icons.Outlined.Assignment,
                iconTint = if (report.isDemoData) CueColors.AccentCoral else CueColors.AccentBlue
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (report.isDemoData) {
                    CueStatusBanner(
                        message = "演示数据：以下为程序生成素材的示例报告，不代表真实拍摄。",
                        status = CueStatus.DEMO
                    )
                }
                if (directorNotes != null) {
                    CueTextAction(
                        text = if (showDiagnosis) "返回拍摄清单" else "查看导演笔记",
                        onClick = { showDiagnosis = !showDiagnosis }
                    )
                }
                if (pendingReuseMessage != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(CueDimens.radiusMd))
                            .background(CueColors.AccentAmberSoft)
                            .padding(CueDimens.spaceMd),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = pendingReuseMessage,
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkPrimary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CueTonalButton(
                                text = "明确复用同一时间段",
                                onClick = onConfirmReuse,
                                status = CueStatus.WARNING
                            )
                            CueTextAction(text = "取消", onClick = onDismissReuse, status = CueStatus.NEUTRAL)
                        }
                    }
                }
                // 复用提示已在上方警告卡中展示同一句文案时不再重复显示成功横幅。
                feedbackMessage?.takeIf { it != pendingReuseMessage }?.let {
                    CueStatusBanner(message = it, status = CueStatus.SUCCESS)
                }
                // 任务卡 06：首页 / 剪辑台主动查看入口 —— 进入收工补救方案（排序建议、四选一、已离开现场）。
                if (onOpenRemedy != null) {
                    CueTonalButton(
                        text = "收工补救方案 · 四选一 / 已离开现场",
                        onClick = onOpenRemedy,
                        status = CueStatus.INFO
                    )
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (showDiagnosis && directorNotes != null) {
                        item(key = "director_notes_section") {
                            DirectorNotesGapSection(
                                report = directorNotes,
                                onLocateClip = onLocateStoryArcClip,
                                onStartReshoot = onStartStoryArcReshoot
                            )
                        }
                    } else {
                        items(report.items, key = { it.slotId }) { item ->
                            GapReportItemCard(
                                item = item,
                                clipById = clipById,
                                otherSlots = report.items.filter { it.slotId != item.slotId }.map { it.slotId to it.title },
                                onShootSlot = { onShootSlot(item.slotId) },
                                onCalibrateHint = { onCalibrateHint(item.shotType, it) },
                                onConfirmClip = { clipId, acceptMismatch -> onConfirmClip(item.slotId, clipId, acceptMismatch) },
                                onChangeClipTarget = onChangeClipTarget,
                                onRemoveClip = { clipId -> onRemoveClip(item.slotId, clipId) },
                                onCalibrateClip = onCalibrateClip
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(text = "完成", onClick = onDismiss)
        },
        dismissButton = {
            CueTextAction(text = "稍后再看", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/** 三态标签：有素材 / 目标已确认 / 已入剪。 */
@Composable
private fun SlotStateChip(label: String, on: Boolean) {
    CueTag(
        text = (if (on) "✓ " else "· ") + label,
        status = if (on) CueStatus.SUCCESS else CueStatus.NEUTRAL,
        showDot = false
    )
}

/** 单个槽位清单项：三态 + 状态标签 + 素材列表（缩略图 / 确认 / 换目标 / 移除）+ 底部操作区。 */
@Composable
private fun GapReportItemCard(
    item: SlotGapReportItem,
    clipById: Map<Long, ClipEntity>,
    otherSlots: List<Pair<Long, String>>,
    onShootSlot: () -> Unit,
    onCalibrateHint: (Boolean) -> Unit,
    onConfirmClip: (clipId: Long, acceptMismatch: Boolean) -> Unit,
    onChangeClipTarget: (clipId: Long, newSlotId: Long) -> Unit,
    onRemoveClip: (clipId: Long) -> Unit,
    onCalibrateClip: (ClipEntity) -> Unit
) {
    val status = when (item.status) {
        SlotGapStatus.COVERED -> if (item.goalConfirmed) CueStatus.SUCCESS else CueStatus.WARNING
        SlotGapStatus.LOW_QUALITY -> CueStatus.ERROR
        SlotGapStatus.MISSING -> CueStatus.INFO
    }
    val statusText = when {
        item.goalConfirmed && item.inEdit -> "目标已确认 · 已入剪"
        item.goalConfirmed -> "目标已确认 · 未入剪"
        item.candidateOnly -> "有素材 · 候选待确认"
        item.status == SlotGapStatus.LOW_QUALITY && item.mismatchGood -> "景别/用途不符 · 请检查目标"
        item.status == SlotGapStatus.LOW_QUALITY -> "画质偏低 · 建议补拍"
        item.status == SlotGapStatus.COVERED -> "已有可用素材"
        else -> "缺失"
    }
    var expandDetails by rememberSaveable(item.slotId) { mutableStateOf(false) }
    var showMaterials by rememberSaveable(item.slotId) { mutableStateOf(false) }
    var retargetClipId by rememberSaveable(item.slotId) { mutableStateOf<Long?>(null) }
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(CueDimens.spaceMd),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${item.title}（${item.goal.shortLabel}）",
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                fontSize = CueTypography.bodySize,
                lineHeight = CueTypography.bodyLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            CueTag(text = statusText, status = status)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SlotStateChip("有素材", item.hasMaterial)
            SlotStateChip("目标已确认", item.goalConfirmed)
            SlotStateChip("已入剪", item.inEdit)
            if (item.reuseClipIds.isNotEmpty()) {
                CueTag(text = "复用同一时间段", status = CueStatus.WARNING, showDot = false)
            }
        }
        Text(
            text = "已有 ${item.clipCount} 段 / 可用 ${item.usableClipCount} 段" +
                if (item.legacyLinkedClipIds.isNotEmpty() && !item.goalConfirmed) " · 旧版自动关联仅作候选" else "",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = if (expandDetails) item.advice else item.guidance,
            maxLines = if (expandDetails) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CueTonalButton(
                text = if (item.status == SlotGapStatus.COVERED) "再拍一条" else "去补拍",
                onClick = onShootSlot,
                status = CueStatus.INFO,
                icon = Icons.Outlined.Videocam
            )
            if (item.clipIds.isNotEmpty()) {
                CueTextAction(
                    text = if (showMaterials) "收起素材" else "素材(${item.clipIds.size})",
                    onClick = { showMaterials = !showMaterials }
                )
            }
            CueTextAction(
                text = if (expandDetails) "收起" else "查看建议",
                onClick = { expandDetails = !expandDetails }
            )
        }
        if (expandDetails && item.status != SlotGapStatus.COVERED) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                CueTextAction("有用", onClick = { onCalibrateHint(true) }, status = CueStatus.SUCCESS)
                CueTextAction("没用", onClick = { onCalibrateHint(false) }, status = CueStatus.ERROR)
            }
        }
        if (showMaterials) {
            val orderedIds = (item.confirmedClipIds + item.candidateClipIds + item.mismatchGoodClipIds + item.lowQualityClipIds).distinct()
            orderedIds.forEach { clipId ->
                val clip = clipById[clipId] ?: return@forEach
                MaterialRow(
                    clip = clip,
                    item = item,
                    otherSlots = otherSlots,
                    retargeting = retargetClipId == clipId,
                    onToggleRetarget = { retargetClipId = if (retargetClipId == clipId) null else clipId },
                    onConfirm = { acceptMismatch -> onConfirmClip(clipId, acceptMismatch) },
                    onChangeTarget = { newSlotId ->
                        retargetClipId = null
                        onChangeClipTarget(clipId, newSlotId)
                    },
                    onRemove = { onRemoveClip(clipId) },
                    onCalibrate = { onCalibrateClip(clip) }
                )
            }
        }
    }
}

/** 单个素材行：缩略图 + 状态 + 确认 / 换目标 / 移除关联 / 校准。 */
@Composable
private fun MaterialRow(
    clip: ClipEntity,
    item: SlotGapReportItem,
    otherSlots: List<Pair<Long, String>>,
    retargeting: Boolean,
    onToggleRetarget: () -> Unit,
    onConfirm: (acceptMismatch: Boolean) -> Unit,
    onChangeTarget: (Long) -> Unit,
    onRemove: () -> Unit,
    onCalibrate: () -> Unit
) {
    val confirmed = clip.id in item.confirmedClipIds
    val inEdit = clip.id in item.inEditClipIds
    val candidate = clip.id in item.candidateClipIds
    val mismatch = clip.id in item.mismatchGoodClipIds
    val lowQuality = clip.id in item.lowQualityClipIds
    val reused = clip.id in item.reuseClipIds
    val legacy = clip.id in item.legacyLinkedClipIds
    val rowShape = RoundedCornerShape(CueDimens.radiusSm)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(CueColors.CardSurface)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            VideoThumbnailBox(
                thumbnailPath = clip.thumbnailPath,
                modifier = Modifier
                    .width(64.dp)
                    .height(48.dp),
                cornerRadius = 8.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val label = clip.voiceNote.ifBlank { clip.subtitleDraft }.trim().take(18).ifBlank { "片段 #${clip.id}" }
                Text(
                    text = label,
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    when {
                        confirmed && inEdit -> CueTag("已确认 · 已入剪", status = CueStatus.SUCCESS, showDot = false)
                        confirmed -> CueTag("目标已确认 · 未入剪", status = CueStatus.SUCCESS, showDot = false)
                        candidate -> CueTag("候选 · 待确认", status = CueStatus.WARNING, showDot = false)
                        mismatch -> CueTag("景别/用途不符 · 画质良好", status = CueStatus.WARNING, showDot = false)
                        lowQuality -> CueTag("画质偏低", status = CueStatus.ERROR, showDot = false)
                        else -> CueTag("旧版自动关联", status = CueStatus.NEUTRAL, showDot = false)
                    }
                    if (legacy && (candidate || mismatch)) {
                        CueTag("旧版关联", status = CueStatus.NEUTRAL, showDot = false)
                    }
                    if (reused) {
                        CueTag("复用", status = CueStatus.WARNING, showDot = false)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!confirmed) {
                CueTextAction("确认目标", onClick = { onConfirm(false) }, status = CueStatus.SUCCESS)
                if (mismatch) {
                    CueTextAction("仍用于此目标", onClick = { onConfirm(true) }, status = CueStatus.WARNING)
                }
            }
            if (otherSlots.isNotEmpty()) {
                CueTextAction(text = if (retargeting) "收起换目标" else "换目标", onClick = onToggleRetarget)
            }
            CueTextAction("移除关联", onClick = onRemove, status = CueStatus.ERROR)
            CueTextAction("校准", onClick = onCalibrate, status = CueStatus.NEUTRAL)
        }
        if (retargeting) {
            Text(
                text = "换到哪个目标？（确认后原目标的关联会迁移到新目标）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                otherSlots.forEach { (slotId, title) ->
                    CueTextAction(text = "→ $title", onClick = { onChangeTarget(slotId) })
                }
            }
        }
    }
}
