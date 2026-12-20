package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Videocam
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
import com.cuelens.app.model.ActScorecard
import com.cuelens.app.model.ArcGrade
import com.cuelens.app.model.ArcScoreItem
import com.cuelens.app.model.DirectorNote
import com.cuelens.app.model.NoteSeverity
import com.cuelens.app.model.StoryArcAct
import com.cuelens.app.model.StoryArcReport
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale

/**
 * 「导演笔记 · 叙事结构诊断（故事弧）」卡片（剪辑台）与缺口报告内的紧凑区块。
 *
 * - 展示结构评分（0–100，6 项明细可展开）、四幕分布（开场—铺垫—高潮—收尾，点击某幕定位首段）、亮点与可执行建议；
 * - 每条建议可「定位片段」（跳到预览播放器对应时间）或打开「补拍 / 替换建议」详情（去取景页补拍 / 仅给替换方案）；
 * - 全部沿用 CueDesign / CueComponents（StudioCard / CueTag / CueTonalButton / CuePrimaryButton / CueAlertDialog 等）；
 * - 明确标注「离线确定性启发式，不调用大模型」，且所有操作都不会自动改动用户时间线。
 */
@Composable
fun DirectorNotesCard(
    report: StoryArcReport,
    onLocateClip: (clipId: Long, globalStartMs: Long) -> Unit,
    onStartReshoot: (DirectorNote) -> Unit,
    modifier: Modifier = Modifier
) {
    var showBreakdown by remember(report) { mutableStateOf(false) }
    var showAllNotes by remember(report) { mutableStateOf(false) }
    var planNote by remember(report) { mutableStateOf<DirectorNote?>(null) }

    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusXl,
        contentPadding = CueDimens.spaceMd
    ) {
        DirectorNotesHeader(report, onToggleBreakdown = { showBreakdown = !showBreakdown }, showBreakdown = showBreakdown)

        if (report.clipCount == 0) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueStatusBanner(message = report.headline, status = CueStatus.NEUTRAL)
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Text(
                text = report.disclaimer,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            return@StudioCard
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        ScoreHeadlineBlock(report)
        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        Text(
            text = "四幕分布（${if (report.chaptersAnchored) "已按 ${report.chapterCount} 个章节锚定" else "按时间与能量推断"} · 点击有片段的幕可定位首段）",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            report.acts.forEach { card ->
                val firstClipId = card.clipIds.firstOrNull()
                StoryArcActCell(
                    card = card,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    onClick = if (firstClipId != null) {
                        { onLocateClip(firstClipId, card.startMs) }
                    } else null
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = report.inferenceNote,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )

        if (showBreakdown) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                report.scoreItems.forEach { item -> ArcScoreItemRow(item) }
            }
        }

        if (report.highlights.isNotEmpty()) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            Text(
                text = "做得好的地方",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            report.highlights.forEach { line ->
                Text(
                    text = "· $line",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        if (report.notes.isEmpty()) {
            CueStatusBanner(
                message = "未发现明显结构问题：四幕完整、节奏均衡，继续保持。",
                status = CueStatus.SUCCESS
            )
        } else {
            Text(
                text = "建议（${report.notes.size} 条 · 优先处理 ${report.highPriorityCount} 条）",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            Spacer(modifier = Modifier.height(6.dp))
            val visibleNotes = if (showAllNotes) report.notes else report.notes.take(CARD_PREVIEW_NOTE_COUNT)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                visibleNotes.forEach { note ->
                    DirectorNoteRow(
                        note = note,
                        onLocate = note.targetClipId?.let { clipId ->
                            { onLocateClip(clipId, note.targetClipStartMs ?: 0L) }
                        },
                        onOpenPlan = { planNote = note }
                    )
                }
            }
            if (report.notes.size > CARD_PREVIEW_NOTE_COUNT) {
                Spacer(modifier = Modifier.height(2.dp))
                CueTextAction(
                    text = if (showAllNotes) "收起建议" else "展开全部 ${report.notes.size} 条建议",
                    onClick = { showAllNotes = !showAllNotes },
                    status = CueStatus.INFO
                )
            }
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        Text(
            text = report.disclaimer,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }

    planNote?.let { note ->
        DirectorNotePlanDialog(
            note = note,
            onLocate = note.targetClipId?.let { clipId ->
                {
                    planNote = null
                    onLocateClip(clipId, note.targetClipStartMs ?: 0L)
                }
            },
            onReshoot = if (note.canReshoot) {
                {
                    planNote = null
                    onStartReshoot(note)
                }
            } else null,
            onDismiss = { planNote = null }
        )
    }
}

/**
 * 缺口报告弹窗内的紧凑「导演笔记」区块：评分 + 四幕分布 + 最多 2 条优先建议（可定位 / 打开补拍或替换建议），
 * 完整明细在剪辑台卡片查看。
 */
@Composable
fun DirectorNotesGapSection(
    report: StoryArcReport,
    onLocateClip: (clipId: Long, globalStartMs: Long) -> Unit,
    onStartReshoot: (DirectorNote) -> Unit,
    modifier: Modifier = Modifier
) {
    var planNote by remember(report) { mutableStateOf<DirectorNote?>(null) }
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(CueDimens.spaceMd),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Outlined.AutoAwesome,
                contentDescription = null,
                tint = CueColors.AccentViolet,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "导演笔记 · 叙事结构诊断",
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            if (report.isDemoData) {
                CueTag(text = "演示数据", status = CueStatus.DEMO)
            }
        }
        Text(
            text = "离线确定性启发式 · 不调用大模型 · 只给建议不改时间线",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        if (report.clipCount == 0) {
            Text(
                text = report.headline,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkPrimary
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${report.score}",
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    fontWeight = CueTypography.titleWeight,
                    color = gradeStatus(report.grade).content
                )
                Text(
                    text = " /100",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
                Spacer(modifier = Modifier.width(8.dp))
                CueTag(text = report.grade.label, status = gradeStatus(report.grade))
                Spacer(modifier = Modifier.weight(1f))
                if (report.highPriorityCount > 0) {
                    CueTag(text = "优先处理 ${report.highPriorityCount} 条", status = CueStatus.ERROR)
                }
            }
            Text(
                text = report.headline,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                report.acts.forEach { card ->
                    MiniActCell(
                        card = card,
                        modifier = Modifier.weight(1f),
                        onClick = card.clipIds.firstOrNull()?.let { clipId ->
                            { onLocateClip(clipId, card.startMs) }
                        }
                    )
                }
            }
            Text(
                text = report.inferenceNote,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            val preview = report.notes.take(GAP_PREVIEW_NOTE_COUNT)
            if (preview.isEmpty()) {
                CueStatusBanner(message = "未发现明显结构问题：四幕完整、节奏均衡。", status = CueStatus.SUCCESS)
            } else {
                preview.forEach { note ->
                    DirectorNoteRow(
                        note = note,
                        onLocate = note.targetClipId?.let { clipId ->
                            { onLocateClip(clipId, note.targetClipStartMs ?: 0L) }
                        },
                        onOpenPlan = { planNote = note }
                    )
                }
                if (report.notes.size > preview.size) {
                    Text(
                        text = "另有 ${report.notes.size - preview.size} 条建议与评分明细，见剪辑台「导演笔记」卡片。",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }
            }
            Text(
                text = "点击「定位片段」将关闭本弹窗并跳到剪辑台预览位置；补拍建议不会改动时间线。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
    }

    planNote?.let { note ->
        DirectorNotePlanDialog(
            note = note,
            onLocate = note.targetClipId?.let { clipId ->
                {
                    planNote = null
                    onLocateClip(clipId, note.targetClipStartMs ?: 0L)
                }
            },
            onReshoot = if (note.canReshoot) {
                {
                    planNote = null
                    onStartReshoot(note)
                }
            } else null,
            onDismiss = { planNote = null }
        )
    }
}

internal const val CARD_PREVIEW_NOTE_COUNT = 3
internal const val GAP_PREVIEW_NOTE_COUNT = 2

// ---------------------------------------------------------------------------
// 卡片内部区块
// ---------------------------------------------------------------------------

@Composable
private fun DirectorNotesHeader(
    report: StoryArcReport,
    showBreakdown: Boolean,
    onToggleBreakdown: () -> Unit
) {
    Row(verticalAlignment = Alignment.Top) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = null,
                    tint = CueColors.AccentViolet,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "导演笔记 · 叙事结构诊断",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
            }
            Text(
                text = "离线确定性启发式（${report.engineLabel}）· 不调用大模型 · 只给建议不改时间线",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.width(CueDimens.spaceSm))
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CueTag(text = "确定性启发式", status = CueStatus.INFO)
            if (report.isDemoData) {
                CueTag(text = "演示数据", status = CueStatus.DEMO)
            }
        }
    }
    if (report.clipCount > 0) {
        Spacer(modifier = Modifier.height(2.dp))
        CueTextAction(
            text = if (showBreakdown) "收起评分明细" else "查看评分明细（6 项 / 100 分）",
            onClick = onToggleBreakdown,
            status = CueStatus.INFO
        )
    }
}

@Composable
private fun ScoreHeadlineBlock(report: StoryArcReport) {
    val status = gradeStatus(report.grade)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "${report.score}",
            fontSize = 30.sp,
            lineHeight = 34.sp,
            fontWeight = CueTypography.titleWeight,
            color = status.content
        )
        Text(
            text = " /100",
            fontSize = CueTypography.bodySize,
            lineHeight = CueTypography.bodyLine,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.width(10.dp))
        CueTag(text = report.grade.label, status = status)
        Spacer(modifier = Modifier.weight(1f))
        Text(
            text = "${report.clipCount} 段 · ${formatSeconds(report.totalDurationMs)}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
    Spacer(modifier = Modifier.height(2.dp))
    Text(
        text = report.headline,
        fontSize = CueTypography.bodySize,
        lineHeight = CueTypography.bodyLine,
        fontWeight = CueTypography.emphasisWeight,
        color = CueColors.InkPrimary
    )
}

@Composable
private fun StoryArcActCell(
    card: ActScorecard,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)?
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    val accent = actAccent(card.act)
    val base = modifier
        .clip(shape)
        .background(CueColors.SurfaceMuted)
        .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Column(modifier = base.then(clickModifier)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(if (card.clipCount > 0) accent else CueColors.BorderHairline)
        )
        Column(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = card.act.label,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = CueTypography.titleWeight,
                    color = if (card.clipCount > 0) CueColors.InkPrimary else CueColors.InkSecondary,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "${card.sharePercent}%",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = if (card.clipCount > 0) accentInk(card.act) else CueColors.InkSecondary,
                    maxLines = 1
                )
            }
            Text(
                text = if (card.clipCount == 0) "无片段" else "${card.clipCount} 段 · ${formatSeconds(card.durationMs)}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (card.clipCount > 0) {
                Text(
                    text = card.shotTypes.joinToString("/") { it.label.substringBefore('/') },
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (card.emotionWordCount + card.exclamationCount + card.verifiedFactCount > 0) {
                    Text(
                        text = buildString {
                            if (card.emotionWordCount > 0) append("情绪 ${card.emotionWordCount} · ")
                            if (card.exclamationCount > 0) append("感叹 ${card.exclamationCount} · ")
                            if (card.verifiedFactCount > 0) append("事实 ${card.verifiedFactCount}")
                        }.trim().trimEnd('·').trim(),
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun MiniActCell(
    card: ActScorecard,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)?
) {
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    val accent = actAccent(card.act)
    val clickModifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Column(
        modifier = modifier
            .clip(shape)
            .background(CueColors.CardSurface)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .then(clickModifier)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = card.act.label,
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                maxLines = 1
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${card.sharePercent}%",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                fontWeight = CueTypography.emphasisWeight,
                color = accentInk(card.act),
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(CueColors.SurfaceMuted)
        ) {
            if (card.sharePercent > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(card.sharePercent.coerceIn(0, 100) / 100f)
                        .fillMaxHeight()
                        .background(accent)
                )
            }
        }
        Text(
            text = if (card.clipCount == 0) "无片段" else "${card.clipCount} 段",
            fontSize = 10.sp,
            lineHeight = CueTypography.tagLine,
            color = CueColors.InkSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun ArcScoreItemRow(item: ArcScoreItem) {
    val status = when {
        item.earned >= item.max -> CueStatus.SUCCESS
        item.earned * 2 >= item.max -> CueStatus.WARNING
        else -> CueStatus.ERROR
    }
    val shape = RoundedCornerShape(CueDimens.radiusSm)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.label,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${item.earned} / ${item.max}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = status.content
            )
        }
        Text(
            text = item.detail,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DirectorNoteRow(
    note: DirectorNote,
    onLocate: (() -> Unit)?,
    onOpenPlan: () -> Unit
) {
    val shape = RoundedCornerShape(CueDimens.radiusMd)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CueColors.SurfaceSubtle)
            .border(CueDimens.strokeHairline, CueColors.BorderHairline, shape)
            .padding(CueDimens.spaceSm),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CueTag(text = note.severity.label, status = severityStatus(note.severity))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = noteScopeLabel(note),
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = note.title,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        Text(
            text = "依据：${note.evidence}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "建议：${note.suggestion}",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        if (onLocate != null || note.hasPlan) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                if (onLocate != null) {
                    CueTextAction(text = "定位片段", onClick = onLocate, status = CueStatus.INFO)
                }
                if (note.hasPlan) {
                    CueTonalButton(
                        text = if (note.canReshoot) "补拍 / 替换建议" else "替换建议",
                        onClick = onOpenPlan,
                        status = CueStatus.INFO,
                        icon = if (note.canReshoot) Icons.Outlined.Videocam else Icons.Outlined.Edit
                    )
                }
            }
        }
    }
}

/**
 * 「补拍 / 替换建议」详情弹窗：依据、建议、对应片段、替换方案、补拍方案与口径说明；
 * 用户可选择「去取景页补拍」（不改时间线）或「定位片段」查看后再决定。
 */
@Composable
private fun DirectorNotePlanDialog(
    note: DirectorNote,
    onLocate: (() -> Unit)?,
    onReshoot: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val canLocateHere = note.targetClipId != null && onLocate != null
    val canReshootHere = note.canReshoot && onReshoot != null
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = note.title,
                subtitle = "${noteScopeLabel(note)} · ${note.severity.label}",
                icon = Icons.Outlined.AutoAwesome,
                iconTint = severityStatus(note.severity).accent
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PlanTextBlock(label = "依据", body = note.evidence)
                PlanTextBlock(label = "建议", body = note.suggestion)
                if (note.targetClipId != null) {
                    PlanTextBlock(label = "对应片段", body = note.targetClipLabel.ifBlank { "已定位片段" })
                }
                if (note.replaceHint.isNotBlank()) {
                    PlanTextBlock(label = "替换 / 调整建议", body = note.replaceHint)
                }
                if (note.canReshoot) {
                    PlanTextBlock(
                        label = "补拍方案 · ${note.reshootTitle.ifBlank { "补拍镜头" }}",
                        body = note.reshootHint
                    )
                    Text(
                        text = if (note.slotId != null) {
                            "去取景页将锁定未覆盖的缺口槽位「${note.slotTitle}」，拍完自动归位。"
                        } else {
                            "未匹配到未覆盖的对应缺口槽位：去取景页可自选槽位补拍，不会自动新建或改动槽位。"
                        },
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )
                }
                CueStatusBanner(
                    message = "仅提供建议：不会自动改动你的时间线、片段顺序或素材；是否补拍、替换或调整由你决定。",
                    status = CueStatus.NEUTRAL
                )
            }
        },
        confirmButton = {
            if (canReshootHere) {
                CuePrimaryButton(
                    text = "去取景页补拍",
                    onClick = { onReshoot!!() },
                    icon = Icons.Outlined.Videocam
                )
            } else if (canLocateHere) {
                CuePrimaryButton(
                    text = "定位片段",
                    onClick = { onLocate!!() },
                    icon = Icons.Outlined.PlayArrow
                )
            } else {
                CueTextAction(text = "知道了", onClick = onDismiss, status = CueStatus.NEUTRAL)
            }
        },
        dismissButton = {
            if (canReshootHere && canLocateHere) {
                CueTextAction(text = "定位片段", onClick = { onLocate!!() }, status = CueStatus.INFO)
            } else if (canReshootHere || canLocateHere) {
                CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
            }
        }
    )
}

@Composable
private fun PlanTextBlock(label: String, body: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkSecondary
        )
        Text(
            text = body,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
    }
}

// ---------------------------------------------------------------------------
// 颜色 / 格式化辅助
// ---------------------------------------------------------------------------

/** 建议维度 + 幕标签（维度与幕同名时只显示一次，如「开场」而不是「开场 · 开场」）。 */
private fun noteScopeLabel(note: DirectorNote): String =
    listOfNotNull(note.category.label, note.act?.label?.takeIf { it != note.category.label }).joinToString(" · ")

@Composable
private fun severityStatus(severity: NoteSeverity): CueStatus = when (severity) {
    NoteSeverity.HIGH -> CueStatus.ERROR
    NoteSeverity.MEDIUM -> CueStatus.WARNING
    NoteSeverity.LOW -> CueStatus.NEUTRAL
}

@Composable
private fun gradeStatus(grade: ArcGrade): CueStatus = when (grade) {
    ArcGrade.SOLID -> CueStatus.SUCCESS
    ArcGrade.GOOD -> CueStatus.INFO
    ArcGrade.FAIR -> CueStatus.WARNING
    ArcGrade.LOOSE -> CueStatus.ERROR
}

@Composable
private fun actAccent(act: StoryArcAct): Color = when (act) {
    StoryArcAct.OPENING -> CueColors.AccentBlue
    StoryArcAct.BUILD -> CueColors.AccentViolet
    StoryArcAct.CLIMAX -> CueColors.AccentCoral
    StoryArcAct.ENDING -> CueColors.AccentEmerald
}

@Composable
private fun accentInk(act: StoryArcAct): Color = when (act) {
    StoryArcAct.OPENING -> CueColors.AccentBlue
    StoryArcAct.BUILD -> CueColors.AccentViolet
    StoryArcAct.CLIMAX -> CueColors.AccentCoralInk
    StoryArcAct.ENDING -> CueColors.AccentEmeraldInk
}

private fun formatSeconds(ms: Long): String = String.format(Locale.US, "%.1fs", ms.coerceAtLeast(0L) / 1000f)
