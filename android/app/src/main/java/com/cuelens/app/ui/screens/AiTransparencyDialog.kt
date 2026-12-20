@file:OptIn(ExperimentalLayoutApi::class)

package com.cuelens.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cuelens.app.data.AiTransparencyFileExporter
import com.cuelens.app.transparency.AiTransparencyBuilder
import com.cuelens.app.transparency.AiTransparencyReport
import com.cuelens.app.transparency.ClipDecisionItem
import com.cuelens.app.transparency.DataFlowStatus
import com.cuelens.app.transparency.ProjectDataFlowItem
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

private enum class AiTransparencyTab(val displayName: String) {
    CLIPS("片段依据"),
    DATA("数据与素材"),
    EXPORT("导出说明")
}

/**
 * 「AI 决策说明」透明度面板：按时间线片段展示入选 / 剪掉依据、引擎标签、AI 改编、事实核对与演示数据标注；
 * 项目级汇总实际会离开设备的数据、AI 声明状态、素材与配乐来源；支持复制纯文本与导出 TXT / Markdown。
 * 全部内容来自 [AiTransparencyReport]（由真实字段生成），沿用 CueDesign / CueComponents。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiTransparencyDialog(
    report: AiTransparencyReport,
    exportedFiles: List<String>,
    message: String?,
    onExportFiles: () -> Unit,
    onCreateShareIntent: (path: String, mimeType: String) -> Intent?,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(AiTransparencyTab.CLIPS) }
    var copied by remember { mutableStateOf(false) }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.FactCheck,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.padding(top = 6.dp)
            )
        },
        title = {
            CueDialogTitle(
                title = "AI 决策说明",
                subtitle = "依据、引擎、AI 改编与数据流均来自本项目真实字段，不编造"
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)
            ) {
                CueChoiceChips(
                    options = AiTransparencyTab.entries,
                    selected = tab,
                    onSelect = { tab = it },
                    label = { it.displayName },
                    columns = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                message?.let { msg ->
                    CueStatusBanner(
                        message = msg,
                        status = CueStatus.INFO,
                        actionLabel = "知道了",
                        onAction = onDismissMessage
                    )
                }

                when (tab) {
                    AiTransparencyTab.CLIPS -> ClipsTab(report)
                    AiTransparencyTab.DATA -> DataTab(report)
                    AiTransparencyTab.EXPORT -> ExportTab(
                        report = report,
                        exportedFiles = exportedFiles,
                        copied = copied,
                        onCopy = {
                            val txt = AiTransparencyBuilder.formatPlainText(report)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("CueLens AI Decisions", txt))
                            copied = true
                        },
                        onExportFiles = onExportFiles,
                        onCreateShareIntent = onCreateShareIntent
                    )
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = if (tab == AiTransparencyTab.EXPORT) "导出 TXT + Markdown" else "导出说明",
                icon = Icons.Outlined.FactCheck,
                onClick = {
                    if (tab == AiTransparencyTab.EXPORT) onExportFiles() else tab = AiTransparencyTab.EXPORT
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

// ---------------------------------------------------------------------------
// 页签 1：片段依据
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipsTab(report: AiTransparencyReport) {
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "时间线 ${report.clipItems.size} 段 · 入选 ${report.includedCount} · 剪掉 ${report.excludedCount}",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary,
                modifier = Modifier.weight(1f)
            )
            if (report.isDemoData) {
                Spacer(modifier = Modifier.width(6.dp))
                CueTag(text = "含演示数据 · 非真实拍摄", status = CueStatus.DEMO)
            }
        }
        Text(
            text = "最近一次编排引擎：${report.lastPlanEngine}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        if (report.clipItems.isEmpty()) {
            Text(
                text = "当前项目还没有素材，拍摄或导入后这里会逐段列出依据。",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                color = CueColors.InkSecondary
            )
        }
        report.clipItems.forEach { clip -> ClipDecisionCard(clip) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClipDecisionCard(clip: ClipDecisionItem) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = CueColors.SurfaceSubtle,
        cornerRadius = CueDimens.radiusLg,
        contentPadding = CueDimens.spaceMd
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = clip.title,
                fontSize = CueTypography.cardTitleSize,
                lineHeight = CueTypography.cardTitleLine,
                fontWeight = CueTypography.titleWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            CueTag(
                text = clip.decisionLabel,
                status = if (clip.included) CueStatus.SUCCESS else CueStatus.NEUTRAL
            )
            if (clip.isDemoData) {
                Spacer(modifier = Modifier.width(4.dp))
                CueTag(text = "演示数据", status = CueStatus.DEMO)
            }
        }
        Text(
            text = "依据：${clip.reason.ifBlank { "（片段未记录依据）" }}",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkPrimary
        )
        Text(
            text = "来源：${clip.reasonSource}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            clip.engines.forEach { engine ->
                CueTag(text = engine, status = if (clip.touchedCloud) CueStatus.INFO else CueStatus.NEUTRAL)
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "画质：${clip.qualityLabel}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "裁剪：${clip.trimLabel}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "AI / 时间线改编",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        clip.adaptations.forEach { adaptation ->
            Text(
                text = "✓ $adaptation",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            CueTag(
                text = clip.factCheckLabel,
                status = when {
                    clip.factTotalCount == 0 -> CueStatus.NEUTRAL
                    clip.factVerifiedCount >= clip.factTotalCount -> CueStatus.SUCCESS
                    else -> CueStatus.WARNING
                }
            )
            CueTag(text = "素材：${clip.materialSource}", status = CueStatus.NEUTRAL)
        }
    }
}

// ---------------------------------------------------------------------------
// 页签 2：数据与素材
// ---------------------------------------------------------------------------

@Composable
private fun DataTab(report: AiTransparencyReport) {
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        CueStatusBanner(
            message = report.cloudSummary,
            status = if (report.anyCloudUpload) CueStatus.WARNING else CueStatus.SUCCESS,
            title = if (report.anyCloudUpload) "曾有数据离开设备" else "未上传云端"
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            CueTag(
                text = if (report.hasCloudKey) "云端 Key 已配置（${report.cloudModelLabel.ifBlank { "未填写模型" }}）" else "云端 Key 未配置",
                status = if (report.hasCloudKey) CueStatus.INFO else CueStatus.NEUTRAL
            )
            CueTag(
                text = report.aiDisclosureLabel.substringBefore("（"),
                status = if (report.aiDisclosureEnabled) CueStatus.SUCCESS else CueStatus.NEUTRAL
            )
        }

        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
            Text("本项目数据流（按现有真实数据路径列出）", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
            Text(
                text = "「未上传云端」为可确定结论；「本项目无上传记录」表示该操作不持久化引擎记录，无法确认是否触发。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            Spacer(modifier = Modifier.height(6.dp))
            report.dataFlowItems.forEachIndexed { index, item ->
                if (index > 0) Spacer(modifier = Modifier.height(8.dp))
                DataFlowRow(item)
            }
        }

        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
            Text("素材与配乐来源", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
            Text("素材：${report.materialSourceLabel}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
            Text("配乐：${report.bgmSourceLabel}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
            Text(report.factCheckSummary, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
        }

        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
            Text("AI 改编汇总", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
            report.aiAdaptationSummary.forEach { Text("✓ $it", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary) }
            Spacer(modifier = Modifier.height(6.dp))
            Text("出现过的引擎", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.InkPrimary)
            Spacer(modifier = Modifier.height(4.dp))
            if (report.engineSummary.isEmpty()) {
                Text("尚无引擎记录（未运行过编排，素材也未标注拍摄分析引擎）", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                report.engineSummary.forEach { CueTag(text = it, status = CueStatus.NEUTRAL) }
            }
        }

        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
            Text("自动章节与小标题", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
            Text(
                text = "来源：${report.chapterSourceLabel}（章节仅用于导航、文案与工程元数据，不改动成片画面）",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            if (report.chapterItems.isEmpty()) {
                Text("尚未生成章节：可在剪辑台「自动章节与小标题」卡片中生成", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
            } else {
                Spacer(modifier = Modifier.height(6.dp))
                report.chapterItems.forEach { ch ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${ch.rangeLabel}  ${ch.title}",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            color = CueColors.InkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        CueTag(text = ch.sourceLabel, status = ch.sourceLabel.toChapterCueStatus())
                    }
                    Text("依据：${ch.reason.ifBlank { "未标注" }}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                }
            }
        }
    }
}

private fun String.toChapterCueStatus(): CueStatus = when (this) {
    "端侧规则（离线）" -> CueStatus.SUCCESS
    "云端优化标题" -> CueStatus.WARNING
    else -> CueStatus.INFO
}

@Composable
private fun DataFlowRow(item: ProjectDataFlowItem) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = item.kind,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            CueTag(text = item.status.displayName, status = item.status.toCueStatus())
        }
        Text(item.payload, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
        Text("触发：${item.trigger}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
        Text("去向：${item.destination}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
        Text(
            text = "依据：${item.evidence}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }
}

private fun DataFlowStatus.toCueStatus(): CueStatus = when (this) {
    DataFlowStatus.NOT_SENT -> CueStatus.SUCCESS
    DataFlowStatus.NO_RECORD -> CueStatus.NEUTRAL
    DataFlowStatus.SENT, DataFlowStatus.INFERRED -> CueStatus.WARNING
    DataFlowStatus.FAILED -> CueStatus.ERROR
}

// ---------------------------------------------------------------------------
// 页签 3：导出说明
// ---------------------------------------------------------------------------

@Composable
private fun ExportTab(
    report: AiTransparencyReport,
    exportedFiles: List<String>,
    copied: Boolean,
    onCopy: () -> Unit,
    onExportFiles: () -> Unit,
    onCreateShareIntent: (path: String, mimeType: String) -> Intent?
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(CueDimens.spaceMd)) {
        Text(
            text = "导出内容与面板一致：片段依据、引擎标签、AI 改编、事实核对、数据流、素材与配乐来源、自动章节与小标题（含起止时间与来源）及口径说明。文件为纯文本 / Markdown，不含本机文件路径、账号或任何个人凭证。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CueSecondaryButton(
                text = if (copied) "已复制纯文本" else "复制纯文本",
                onClick = onCopy,
                icon = Icons.Outlined.ContentCopy,
                modifier = Modifier.weight(1f)
            )
            CuePrimaryButton(
                text = "导出文件",
                onClick = onExportFiles,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            text = "导出位置：应用外部私有目录 Documents/CueLens/${AiTransparencyFileExporter.EXPORT_DIR_NAME}/（可经系统分享面板发送）",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        exportedFiles.forEach { path ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = path.substringAfterLast('/').substringAfterLast('\\'),
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.AccentBlue,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                CueTextAction(
                    text = "分享",
                    onClick = {
                        val mime = if (path.endsWith(".md")) AiTransparencyFileExporter.MIME_MARKDOWN else AiTransparencyFileExporter.MIME_TEXT
                        onCreateShareIntent(path, mime)?.let { intent ->
                            runCatching { context.startActivity(Intent.createChooser(intent, "分享 AI 决策说明")) }
                        }
                    }
                )
            }
        }
        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
            Text("口径与已知限制", fontSize = CueTypography.cardTitleSize, lineHeight = CueTypography.cardTitleLine, fontWeight = FontWeight.Bold, color = CueColors.InkPrimary)
            report.notes.forEach { note ->
                Text("· $note", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
            }
        }
    }
}
