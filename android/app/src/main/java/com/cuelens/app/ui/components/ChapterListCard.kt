package com.cuelens.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.edge.ChapterCodec
import com.cuelens.app.edge.ChapterEditor
import com.cuelens.app.model.StoryChapter
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/** 章节卡片中某一步正在等待的对话框。 */
private sealed class ChapterDialog {
    data class Rename(val chapter: StoryChapter) : ChapterDialog()
    data class Split(val chapter: StoryChapter) : ChapterDialog()
    data class Boundary(val chapter: StoryChapter) : ChapterDialog()
}

/**
 * 「自动章节与小标题」卡片（手机 / 平板共用）：
 * 生成 / 云端优化 / 导出入口、来源标注、章节列表（点击跳转播放位置）与重命名 / 合并 / 拆分 / 调边界操作。
 * 所有可点击元素沿用 CueComponents（≥48dp 触控），来源如实标注（端侧规则 / 云端优化 / 手动编辑）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChapterListCard(
    chapters: List<StoryChapter>,
    engineLabel: String,
    isCloudRefined: Boolean,
    isStale: Boolean,
    isDemoData: Boolean,
    isGenerating: Boolean,
    generatingHint: String,
    message: String?,
    hasCloudKey: Boolean,
    cloudModel: String,
    includeInOtio: Boolean,
    onToggleIncludeInOtio: (Boolean) -> Unit,
    onGenerate: () -> Unit,
    onRefineWithCloud: () -> Unit,
    onJumpTo: (StoryChapter) -> Unit,
    onRename: (chapterId: String, title: String) -> Unit,
    onMerge: (chapterId: String, withNext: Boolean) -> Unit,
    onSplit: (chapterId: String, atMs: Long) -> Unit,
    onAdjustBoundary: (chapterId: String, startMs: Long, endMs: Long) -> Unit,
    onClear: () -> Unit,
    onExportTimestamps: () -> Unit,
    exportPath: String?,
    onShareExport: (String) -> Unit,
    onDismissMessage: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dialog by remember { mutableStateOf<ChapterDialog?>(null) }

    StudioCard(modifier = modifier.fillMaxWidth(), cornerRadius = CueDimens.radiusXl, contentPadding = CueDimens.spaceMd) {
        Row(verticalAlignment = Alignment.Top) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "自动章节与小标题",
                    fontSize = CueTypography.cardTitleSize,
                    lineHeight = CueTypography.cardTitleLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.InkPrimary
                )
                Text(
                    text = if (chapters.isEmpty()) {
                        "尚未生成：基于片段顺序、镜头槽位 / 景别、口述场记与字幕自动切分 3–6 章并起小标题"
                    } else {
                        "来源：${ChapterCodec.sourceSummary(chapters, engineLabel)} · 点击章节跳到对应播放位置"
                    },
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
            }
            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            if (isDemoData) {
                CueTag(text = "演示数据", status = CueStatus.DEMO)
            }
        }
        Text(
            text = if (hasCloudKey) {
                "已配置云端 Key（${cloudModel.ifBlank { "未填写模型名" }}）：可选「云端优化标题」，仅上传章节标题与口述 / 字幕文本（不含画面），失败自动回退端侧标题。"
            } else {
                "未配置云端 Key：章节切分与小标题均由端侧规则离线生成，不上传任何数据。"
            },
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        if (isCloudRefined) {
            Text(
                text = "当前小标题经云端优化；章节边界仍由端侧规则决定。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.AccentAmberInk
            )
        }

        if (isStale && chapters.isNotEmpty()) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueStatusBanner(
                message = "时间线已变化：部分章节引用的片段已不在时间线中，章节起止仍按成片时间保留，建议重新生成。",
                status = CueStatus.WARNING
            )
        }

        message?.let { msg ->
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueStatusBanner(
                message = msg,
                status = when {
                    msg.contains("失败") || msg.contains("无法") -> CueStatus.WARNING
                    msg.contains("未配置云端 Key") -> CueStatus.NEUTRAL
                    msg.contains("云端") -> CueStatus.WARNING
                    else -> CueStatus.SUCCESS
                },
                actionLabel = "知道了",
                onAction = onDismissMessage
            )
        }

        Spacer(modifier = Modifier.height(CueDimens.spaceSm))
        if (isGenerating) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(CueDimens.iconSizeSm), strokeWidth = 2.dp, color = CueColors.AccentBlue)
                Spacer(modifier = Modifier.width(CueDimens.spaceSm))
                Text(generatingHint, fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, color = CueColors.InkSecondary)
            }
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(CueDimens.spaceXs + 2.dp),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceXs)
            ) {
                if (chapters.isEmpty()) {
                    CuePrimaryButton(
                        text = "生成章节（端侧规则）",
                        onClick = onGenerate,
                        icon = Icons.Outlined.AutoAwesome,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    CueTonalButton(text = "重新生成", onClick = onGenerate, status = CueStatus.INFO, icon = Icons.Outlined.AutoAwesome)
                    if (hasCloudKey) {
                        CueTonalButton(text = "云端优化标题", onClick = onRefineWithCloud, status = CueStatus.WARNING, icon = Icons.Outlined.CloudSync)
                    }
                    CueTonalButton(text = "导出章节时间戳 .txt", onClick = onExportTimestamps, status = CueStatus.SUCCESS, icon = Icons.Outlined.FileUpload)
                    CueTextAction(text = "清除章节", onClick = onClear, status = CueStatus.ERROR)
                }
            }
        }

        if (chapters.isNotEmpty()) {
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            CueSwitchRow(
                title = "导出 .OTIO 时写入章节标记",
                checked = includeInOtio,
                onCheckedChange = onToggleIncludeInOtio,
                subtitle = "作为工程元数据（Timeline Marker + metadata.chapters）供专业 NLE 识别，不改动成片画面"
            )
            exportPath?.let { path ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "章节时间戳已导出：${path.substringAfterLast('/').substringAfterLast('\\')}",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.AccentEmeraldInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    CueTextAction(text = "分享", onClick = { onShareExport(path) }, status = CueStatus.INFO)
                }
            }
        }

        chapters.forEachIndexed { idx, ch ->
            Spacer(modifier = Modifier.height(CueDimens.spaceSm))
            ChapterRow(
                index = idx,
                chapter = ch,
                isFirst = idx == 0,
                isLast = idx == chapters.lastIndex,
                onJump = { onJumpTo(ch) },
                onRename = { dialog = ChapterDialog.Rename(ch) },
                onSplit = { dialog = ChapterDialog.Split(ch) },
                onMergePrev = { onMerge(ch.id, false) },
                onMergeNext = { onMerge(ch.id, true) },
                onAdjust = { dialog = ChapterDialog.Boundary(ch) }
            )
        }
    }

    when (val d = dialog) {
        is ChapterDialog.Rename -> {
            var title by remember(d.chapter.id) { mutableStateOf(d.chapter.title) }
            CueAlertDialog(
                onDismissRequest = { dialog = null },
                title = { CueDialogTitle(title = "重命名章节", subtitle = "来源标注将改为「手动编辑」") },
                text = {
                    CueTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = "章节小标题",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    CueTextAction(
                        text = "保存",
                        onClick = {
                            onRename(d.chapter.id, title)
                            dialog = null
                        },
                        status = CueStatus.INFO,
                        enabled = title.trim().isNotEmpty()
                    )
                },
                dismissButton = { CueTextAction(text = "取消", onClick = { dialog = null }, status = CueStatus.NEUTRAL) }
            )
        }

        is ChapterDialog.Split -> {
            val start = d.chapter.startMs
            val end = d.chapter.endMs
            val min = ChapterEditor.MIN_CHAPTER_MS
            var ratio by remember(d.chapter.id) { mutableFloatStateOf(0.5f) }
            val splitMs = (start + min) + ((end - start - 2 * min) * ratio).toLong()
            CueAlertDialog(
                onDismissRequest = { dialog = null },
                title = { CueDialogTitle(title = "拆分章节", subtitle = "在章内插入一个边界，拆成上下两章；跨越拆分点的片段同时属于两章") },
                text = {
                    Column {
                        Text(
                            text = "${d.chapter.title}\n拆分点：${ChapterCodec.formatTimestamp(splitMs)}（${ChapterCodec.formatTimestamp(start)}–${ChapterCodec.formatTimestamp(end)}）",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary
                        )
                        Slider(
                            value = ratio,
                            onValueChange = { ratio = it },
                            valueRange = 0f..1f,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    CueTextAction(
                        text = "拆分",
                        onClick = {
                            onSplit(d.chapter.id, splitMs)
                            dialog = null
                        },
                        status = CueStatus.INFO
                    )
                },
                dismissButton = { CueTextAction(text = "取消", onClick = { dialog = null }, status = CueStatus.NEUTRAL) }
            )
        }

        is ChapterDialog.Boundary -> {
            val ch = d.chapter
            val idx = chapters.indexOfFirst { it.id == ch.id }.coerceAtLeast(0)
            val min = ChapterEditor.MIN_CHAPTER_MS
            // 起点下限 = 上一章起点 + 最短时长（首章固定 0）；终点上限 = 下一章终点 - 最短时长（末章固定为成片终点）
            val startLo = if (idx == 0) 0L else chapters[idx - 1].startMs + min
            val startHi = if (idx == 0) 0L else (ch.endMs - min).coerceAtLeast(startLo)
            val endHi = if (idx == chapters.lastIndex) ch.endMs else (chapters[idx + 1].endMs - min).coerceAtLeast(ch.endMs)
            var range by remember(ch.id) { mutableStateOf(ch.startMs.toFloat()..ch.endMs.toFloat()) }
            val canMoveStart = idx > 0 && startHi > startLo
            val canMoveEnd = idx < chapters.lastIndex && endHi > ch.endMs
            CueAlertDialog(
                onDismissRequest = { dialog = null },
                title = { CueDialogTitle(title = "调整章节边界", subtitle = "起点 = 上一章终点，终点 = 下一章起点（保持首尾相接，相邻章节同步衔接）") },
                text = {
                    Column {
                        Text(
                            text = "${ch.title}\n当前：${ChapterCodec.formatTimestamp(ch.startMs)}–${ChapterCodec.formatTimestamp(ch.endMs)}\n" +
                                "调整后：${ChapterCodec.formatTimestamp(range.start.toLong())}–${ChapterCodec.formatTimestamp(range.endInclusive.toLong())}" +
                                if (!canMoveStart && !canMoveEnd) "\n本章为当前唯一可调范围不足的章节（相邻章节已是最短时长）" else "",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkSecondary
                        )
                        RangeSlider(
                            value = range,
                            onValueChange = { next ->
                                val s = next.start.coerceIn(startLo.toFloat(), startHi.toFloat())
                                val eLo = (s + min.toFloat()).coerceAtMost(endHi.toFloat())
                                val e = next.endInclusive.coerceIn(eLo, endHi.toFloat())
                                if (e - s >= min.toFloat()) range = s..e
                            },
                            valueRange = startLo.toFloat()..endHi.toFloat(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    CueTextAction(
                        text = "应用",
                        onClick = {
                            onAdjustBoundary(ch.id, range.start.toLong(), range.endInclusive.toLong())
                            dialog = null
                        },
                        status = CueStatus.INFO,
                        enabled = range.start.toLong() != ch.startMs || range.endInclusive.toLong() != ch.endMs
                    )
                },
                dismissButton = { CueTextAction(text = "取消", onClick = { dialog = null }, status = CueStatus.NEUTRAL) }
            )
        }

        null -> Unit
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChapterRow(
    index: Int,
    chapter: StoryChapter,
    isFirst: Boolean,
    isLast: Boolean,
    onJump: () -> Unit,
    onRename: () -> Unit,
    onSplit: () -> Unit,
    onMergePrev: () -> Unit,
    onMergeNext: () -> Unit,
    onAdjust: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CueDimens.radiusMd))
            .background(CueColors.SurfaceMuted)
            .padding(horizontal = CueDimens.spaceSm, vertical = CueDimens.spaceXs + 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CueDimens.touchTarget)
                .clickable(onClick = onJump),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(CueColors.AccentViolet.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "${index + 1}",
                    fontSize = CueTypography.tagSize,
                    lineHeight = CueTypography.tagLine,
                    fontWeight = CueTypography.titleWeight,
                    color = CueColors.AccentViolet
                )
            }
            Spacer(modifier = Modifier.width(CueDimens.spaceSm))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = chapter.title.ifBlank { "未命名章节" },
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${ChapterCodec.formatTimestamp(chapter.startMs)}–${ChapterCodec.formatTimestamp(chapter.endMs)}" +
                        " · ${chapter.clipIds.size} 段 · ${chapter.source.label}" +
                        if (chapter.reason.isNotBlank()) " · ${chapter.reason}" else "",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(CueDimens.spaceXs))
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = "跳转到本章",
                tint = CueColors.AccentViolet,
                modifier = Modifier.size(CueDimens.iconSizeMd)
            )
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(CueDimens.spaceXs),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            CueTextAction(text = "重命名", onClick = onRename, status = CueStatus.INFO)
            if (chapter.endMs - chapter.startMs >= 2 * ChapterEditor.MIN_CHAPTER_MS) {
                CueTextAction(text = "拆分", onClick = onSplit, status = CueStatus.INFO)
            }
            CueTextAction(text = "合并上一章", onClick = onMergePrev, status = CueStatus.NEUTRAL, enabled = !isFirst)
            CueTextAction(text = "合并下一章", onClick = onMergeNext, status = CueStatus.NEUTRAL, enabled = !isLast)
            CueTextAction(text = "调边界", onClick = onAdjust, status = CueStatus.INFO)
        }
    }
}
