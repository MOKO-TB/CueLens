package com.cuelens.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.cuelens.app.benchmark.AbandonReason
import com.cuelens.app.benchmark.EditingExperience
import com.cuelens.app.benchmark.FinalFileStatus
import com.cuelens.app.benchmark.TrialArm
import com.cuelens.app.benchmark.TrialBenchmarkAggregator
import com.cuelens.app.benchmark.TrialBenchmarkDefaults
import com.cuelens.app.benchmark.TrialBenchmarkExporter
import com.cuelens.app.benchmark.TrialBenchmarkFormDraft
import com.cuelens.app.benchmark.TrialBenchmarkFormParser
import com.cuelens.app.benchmark.TrialBenchmarkRecord
import com.cuelens.app.benchmark.TrialBenchmarkSnapshot
import com.cuelens.app.benchmark.TrialErrorCategory
import com.cuelens.app.benchmark.TrialOrder
import com.cuelens.app.benchmark.TrialSampleSource
import com.cuelens.app.benchmark.TrialScenario
import com.cuelens.app.benchmark.TrialTaskType
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueSwitchRow
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 体验反馈与评测面板的「真人试用」页签（任务卡 10）。
 * 仅展示/录入匿名枚举与计数；默认不记录，需明确同意；可查看、逐条删除、一键清除与导出。
 */
@Composable
fun TrialBenchmarkTab(
    snapshot: TrialBenchmarkSnapshot,
    message: String?,
    exportFiles: List<String>,
    onSetRecordingConsent: (Boolean) -> Unit,
    onSetMediaSharingConsent: (Boolean) -> Unit,
    onAddRecord: (TrialBenchmarkRecord) -> Unit,
    onDeleteRecord: (Long) -> Unit,
    onClearRecords: () -> Unit,
    onExport: () -> Unit,
    onCreateShareIntent: (String, String) -> Intent?,
    onDismissMessage: () -> Unit
) {
    val context = LocalContext.current
    var showClearConfirm by remember { mutableStateOf(false) }
    val records = snapshot.records
    val summary = remember(snapshot.records) { TrialBenchmarkAggregator.aggregate(snapshot) }
    // 默认版本标签取当前安装包 versionName（候选标识，如 0.23.0）；取不到或非法时回退到当前候选版本。
    val defaultVersionTag = remember {
        TrialBenchmarkDefaults.defaultVersionTag(
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        )
    }

    if (showClearConfirm) {
        CueAlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { CueDialogTitle(title = "确认清除全部匿名试用记录？") },
            text = {
                Text(
                    text = "将删除本机保存的 ${records.size} 条匿名试用记录，并撤回“记录匿名试用数据”与“分享原片/截图”两个同意开关；此操作无法恢复。已导出的 CSV/Markdown 文件、已有工程与成片不受影响。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            },
            confirmButton = {
                CuePrimaryButton(text = "确认清除", onClick = {
                    showClearConfirm = false
                    onClearRecords()
                })
            },
            dismissButton = {
                CueTextAction(text = "取消", onClick = { showClearConfirm = false }, status = CueStatus.NEUTRAL)
            }
        )
    }

    message?.let { msg ->
        CueStatusBanner(
            message = msg,
            status = CueStatus.INFO,
            actionLabel = "知道了",
            onAction = onDismissMessage
        )
    }

    Text(
        text = "为“做能对比的真人试用”记录匿名证据：与现有体验反馈共用本机导出目录，但单独开关、单独清除。只在明确同意后录入，拒绝或撤回不影响拍摄、剪辑与导出。",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )

    // ------------------------------------------------------------------ 1. 同意与匿名边界
    TrialSectionCard(title = "1. 同意与匿名边界（默认关闭）") {
        CueSwitchRow(
            title = "同意记录匿名试用数据",
            checked = snapshot.recordingConsent,
            onCheckedChange = onSetRecordingConsent,
            subtitle = "仅存本机；记录匿名编号、版本标签、任务、耗时、完成、撤销、错误类别与聚合计数"
        )
        CueSwitchRow(
            title = "单独同意在需要时分享原片/截图",
            checked = snapshot.mediaSharingConsent,
            onCheckedChange = onSetMediaSharingConsent,
            subtitle = "与匿名统计导出互不绑定；本页导出的 CSV/Markdown 不包含原片或截图"
        )
        Text(
            text = "不采集：原话、原片、文件路径、地点、设备型号/标识、姓名、学号、账号或任何可识别个人的信息。当前记录开关：" +
                if (snapshot.recordingConsent) "已同意" else "未同意（新增记录会被拒绝）",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }

    // ------------------------------------------------------------------ 2. 录入匿名记录
    TrialSectionCard(title = "2. 录入一条匿名试用记录（仅同意后保存）") {
        if (!snapshot.recordingConsent) {
            Text(
                text = "记录开关未开启：可先查看 / 删除 / 导出已有记录，或直接拒绝并继续正常创作。需要录入时请先打开上方“同意记录匿名试用数据”。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        } else {
            TrialRecordForm(defaultAppVersion = defaultVersionTag, onAddRecord = onAddRecord)
        }
    }

    // ------------------------------------------------------------------ 3. 已保存记录
    TrialSectionCard(title = "3. 已保存的匿名记录（${records.size} 条）") {
        Text(
            text = "保存明细：真实用户 ${summary.realUserRecords} 条；内部样本 ${summary.totalRecords - summary.realUserRecords - summary.sourceOverviews.first { it.source == TrialSampleSource.CONSTRUCTED }.totalRecords} 条；" +
                "构造样本 ${summary.sourceOverviews.first { it.source == TrialSampleSource.CONSTRUCTED }.totalRecords} 条。构造/内部样本不得替代真实用户结论。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        if (records.isEmpty()) {
            Text(
                text = "还没有匿名试用记录；未录入前，导出报告中的指标一律显示“待实测”。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        } else {
            records.reversed().forEach { r ->
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceSubtle,
                    contentPadding = 10.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "#${r.id} · ${r.sampleSource.label} · ${r.taskType.label} · ${r.arm.label} · 版本 ${r.appVersion}",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "会话 ${r.sessionCode} · 参与者 ${r.participantCode} · ${r.scenario.label} · ${r.order.label} · ${r.editingExperience.label} · 第 ${r.attemptOrdinal} 次",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        Text(
                            text = "耗时 ${TrialBenchmarkExporter.formatMillisSeconds(r.durationMs)} · ${if (r.completed) "已完成" else "未完成（${r.abandonReason.label}）"} · " +
                                "帮助 ${r.helpCount} · 撤销 ${r.undoCount} · 错误 ${r.primaryError.label} · 文件 ${r.finalFileStatus.label}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        r.trialCountsSummary()?.let { extra ->
                            Text(
                                text = extra,
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        }
                        CueTextAction(
                            text = "删除这条记录",
                            onClick = { onDeleteRecord(r.id) },
                            status = CueStatus.ERROR
                        )
                    }
                }
            }
            CueSecondaryButton(
                text = "清除全部匿名试用记录并撤回同意",
                onClick = { showClearConfirm = true },
                destructive = true,
                icon = Icons.Outlined.Delete,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    // ------------------------------------------------------------------ 4. 导出
    TrialSectionCard(title = "4. 导出匿名 CSV 与 Markdown 汇总") {
        Text(
            text = "导出内容：原始记录 CSV（空数据仅表头）+ Markdown 汇总（来源分列、分母与失败定义、中位数/范围、配对耗时差）；无数据或分母为 0 写“待实测”，不估算。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "落盘位置：应用专属外部目录 Android/data/com.cuelens.app/files/Documents/CueLens/feedback/（不在系统公共 Documents 下；卸载应用会清除该目录）。如需长期保存或交给他人，请用下方每个文件的「分享」另存到公共 Documents / 网盘，或在测试机上用 adb pull 拉取。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        CueSecondaryButton(
            text = "导出匿名 CSV 与 Markdown 汇总",
            onClick = onExport,
            icon = Icons.Outlined.Download,
            modifier = Modifier.fillMaxWidth()
        )
        exportFiles.forEach { path ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已导出：${path.substringAfterLast('/')}",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.AccentEmeraldInk,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                CueTextAction(
                    text = "分享",
                    onClick = {
                        val mime = if (path.endsWith(".md")) "text/markdown" else "text/csv"
                        onCreateShareIntent(path, mime)?.let { intent ->
                            runCatching { context.startActivity(Intent.createChooser(intent, "分享匿名试用统计")) }
                        }
                    },
                    status = CueStatus.SUCCESS
                )
            }
        }
        if (exportFiles.isNotEmpty()) {
            Text(
                text = "实际目录：${exportFiles.first().substringBeforeLast('/')}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkMuted
            )
        }
    }
}

private fun TrialBenchmarkRecord.trialCountsSummary(): String? {
    val parts = mutableListOf<String>()
    if (queriesWithUsableClip != null) {
        parts += "检索命中 $top3HitCount/$queriesWithUsableClip"
    }
    if (noMatchQueryCount != null) {
        parts += "无匹配 $noMatchQueryCount（错推 $noMatchFalseRecommendationCount / 无法退出 $noMatchExitFailureCount）"
    }
    if (requiredGoalCount != null) {
        parts += "目标离场仍缺 $missingGoalAfterLeaveCount/$requiredGoalCount"
    }
    if (recommendedClipCount != null) {
        parts += "推荐保留 $retainedRecommendationCount/$recommendedClipCount（手动调整 $manualAdjustedRecommendationCount）"
    }
    if (totalPromptCount != null) {
        parts += "原意正确提示 $correctPromptCount/$totalPromptCount（风险 $promptedRiskCount/$annotatedRiskCount）"
    }
    return if (parts.isEmpty()) null else parts.joinToString(" · ")
}

@Composable
private fun TrialRecordForm(defaultAppVersion: String, onAddRecord: (TrialBenchmarkRecord) -> Unit) {
    var draft by remember(defaultAppVersion) { mutableStateOf(TrialBenchmarkFormDraft(appVersion = defaultAppVersion)) }
    var formError by remember { mutableStateOf<String?>(null) }

    fun update(block: (TrialBenchmarkFormDraft) -> TrialBenchmarkFormDraft) {
        draft = block(draft)
        formError = null
    }

    Text(
        text = "只填匿名编号、枚举与计数，没有自由文本栏；耗时按秒填写（例如 42.5）。录入时刻为结束时刻，起点按耗时反推。",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CueTextField(
            value = draft.sessionCode,
            onValueChange = { v -> update { it.copy(sessionCode = v.filter { ch -> ch.isLetterOrDigit() }.take(8)) } },
            label = "会话编号",
            placeholder = "S001",
            singleLine = true,
            compactLabel = true,
            modifier = Modifier.weight(1f)
        )
        CueTextField(
            value = draft.participantCode,
            onValueChange = { v -> update { it.copy(participantCode = v.filter { ch -> ch.isLetterOrDigit() }.take(4)) } },
            label = "参与者编号",
            placeholder = "P01",
            singleLine = true,
            compactLabel = true,
            modifier = Modifier.weight(1f)
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        CueTextField(
            value = draft.appVersion,
            onValueChange = { v -> update { it.copy(appVersion = v.filter { ch -> ch.isLetterOrDigit() || ch == '.' || ch == '-' || ch == '_' }.take(32)) } },
            label = "版本标签",
            placeholder = defaultAppVersion,
            singleLine = true,
            compactLabel = true,
            modifier = Modifier.weight(1.2f)
        )
        TrialNumberField(
            value = draft.durationSeconds,
            onValueChange = { v -> update { it.copy(durationSeconds = v) } },
            label = "耗时/秒",
            allowDecimal = true,
            modifier = Modifier.weight(1f)
        )
    }

    TrialChoiceRow(
        title = "样本来源（分开统计）",
        options = TrialSampleSource.entries,
        selected = draft.sampleSource,
        onSelect = { v -> update { it.copy(sampleSource = v) } },
        label = { it.label },
        columns = 3
    )
    TrialChoiceRow(
        title = "实验臂",
        options = TrialArm.entries,
        selected = draft.arm,
        onSelect = { v -> update { it.copy(arm = v) } },
        label = { it.label },
        columns = 2
    )
    TrialChoiceRow(
        title = "场景（两个均已获使用授权）",
        options = TrialScenario.entries,
        selected = draft.scenario,
        onSelect = { v -> update { it.copy(scenario = v) } },
        label = { it.label },
        columns = 2
    )
    TrialChoiceRow(
        title = "顺序组（平衡练习效应）",
        options = TrialOrder.entries,
        selected = draft.order,
        onSelect = { v -> update { it.copy(order = v) } },
        label = { it.label },
        columns = 2
    )
    TrialChoiceRow(
        title = "任务类型",
        options = TrialTaskType.entries,
        selected = draft.taskType,
        onSelect = { v -> update { it.copy(taskType = v) } },
        label = { it.label },
        columns = 2
    )
    TrialChoiceRow(
        title = "剪辑熟练度",
        options = EditingExperience.entries,
        selected = draft.editingExperience,
        onSelect = { v -> update { it.copy(editingExperience = v) } },
        label = { it.label },
        columns = 3
    )
    TrialChoiceRow(
        title = "第几次尝试（1=交叉前首次；2=交叉后二次）",
        options = listOf(1, 2),
        selected = draft.attemptOrdinal,
        onSelect = { v -> update { it.copy(attemptOrdinal = v) } },
        label = { "第 $it 次" },
        columns = 2
    )

    CueSwitchRow(
        title = "已完成本次任务",
        checked = draft.completed,
        onCheckedChange = { done ->
            update {
                it.copy(
                    completed = done,
                    abandonReason = if (done) AbandonReason.NONE else null
                )
            }
        },
        subtitle = "未完成/中途退出也必须保留记录；完成率分母包含它们"
    )
    if (!draft.completed) {
        TrialChoiceRow(
            title = "放弃原因（未完成时必选）",
            options = AbandonReason.entries.filter { it != AbandonReason.NONE },
            selected = draft.abandonReason,
            onSelect = { v -> update { it.copy(abandonReason = v) } },
            label = { it.label },
            columns = 2
        )
    }
    TrialChoiceRow(
        title = "主要错误类别（可留空=无）",
        options = TrialErrorCategory.entries,
        selected = draft.primaryError,
        onSelect = { v -> update { it.copy(primaryError = v) } },
        label = { it.label },
        columns = 2
    )
    TrialChoiceRow(
        title = "最终文件状态（“确认并导出”任务必选；其余默认不适用）",
        options = FinalFileStatus.entries,
        selected = draft.finalFileStatus,
        onSelect = { v -> update { it.copy(finalFileStatus = v) } },
        label = { it.label },
        columns = 2
    )

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TrialNumberField(
            value = draft.helpCount,
            onValueChange = { v -> update { it.copy(helpCount = v) } },
            label = "帮助次数",
            modifier = Modifier.weight(1f)
        )
        TrialNumberField(
            value = draft.undoCount,
            onValueChange = { v -> update { it.copy(undoCount = v) } },
            label = "撤销次数",
            modifier = Modifier.weight(1f)
        )
        TrialNumberField(
            value = draft.wrongSelectionCount,
            onValueChange = { v -> update { it.copy(wrongSelectionCount = v) } },
            label = "误选次数",
            modifier = Modifier.weight(1f)
        )
        TrialNumberField(
            value = draft.falseAlertCount,
            onValueChange = { v -> update { it.copy(falseAlertCount = v) } },
            label = "误报次数",
            modifier = Modifier.weight(1f)
        )
    }

    Text(
        text = "可选计数（以下每组要么整组留空=本次未采集，要么整组填写；分子不得超过分母）",
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        fontWeight = CueTypography.emphasisWeight,
        color = CueColors.InkPrimary
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TrialNumberField(value = draft.queriesWithUsableClip, onValueChange = { v -> update { it.copy(queriesWithUsableClip = v) } }, label = "可用片段查询数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.top3HitCount, onValueChange = { v -> update { it.copy(top3HitCount = v) } }, label = "前三命中数", modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TrialNumberField(value = draft.noMatchQueryCount, onValueChange = { v -> update { it.copy(noMatchQueryCount = v) } }, label = "无匹配查询数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.noMatchFalseRecommendationCount, onValueChange = { v -> update { it.copy(noMatchFalseRecommendationCount = v) } }, label = "错误推荐数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.noMatchExitFailureCount, onValueChange = { v -> update { it.copy(noMatchExitFailureCount = v) } }, label = "无法退出数", modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TrialNumberField(value = draft.requiredGoalCount, onValueChange = { v -> update { it.copy(requiredGoalCount = v) } }, label = "必需目标数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.missingGoalAfterLeaveCount, onValueChange = { v -> update { it.copy(missingGoalAfterLeaveCount = v) } }, label = "离场仍缺数", modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TrialNumberField(value = draft.recommendedClipCount, onValueChange = { v -> update { it.copy(recommendedClipCount = v) } }, label = "推荐素材数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.retainedRecommendationCount, onValueChange = { v -> update { it.copy(retainedRecommendationCount = v) } }, label = "保留推荐数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.manualAdjustedRecommendationCount, onValueChange = { v -> update { it.copy(manualAdjustedRecommendationCount = v) } }, label = "手动调整数", modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TrialNumberField(value = draft.annotatedRiskCount, onValueChange = { v -> update { it.copy(annotatedRiskCount = v) } }, label = "标注风险数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.promptedRiskCount, onValueChange = { v -> update { it.copy(promptedRiskCount = v) } }, label = "已提示风险数", modifier = Modifier.weight(1f))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TrialNumberField(value = draft.correctPromptCount, onValueChange = { v -> update { it.copy(correctPromptCount = v) } }, label = "正确提示数", modifier = Modifier.weight(1f))
        TrialNumberField(value = draft.totalPromptCount, onValueChange = { v -> update { it.copy(totalPromptCount = v) } }, label = "总提示数", modifier = Modifier.weight(1f))
    }

    formError?.let { err ->
        CueStatusBanner(message = err, status = CueStatus.WARNING)
    }

    CuePrimaryButton(
        text = "校验并保存匿名记录",
        onClick = {
            val result = TrialBenchmarkFormParser.buildRecord(draft, System.currentTimeMillis())
            if (result.record != null) {
                onAddRecord(result.record!!)
                draft = TrialBenchmarkFormDraft(appVersion = defaultAppVersion)
                formError = null
            } else {
                formError = result.error
            }
        },
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun <T> TrialChoiceRow(
    title: String,
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    columns: Int? = null
) {
    Text(
        text = title,
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        color = CueColors.InkSecondary
    )
    CueChoiceChips(
        options = options,
        selected = selected,
        onSelect = onSelect,
        label = label,
        columns = columns,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun TrialNumberField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    allowDecimal: Boolean = false
) {
    CueTextField(
        value = value,
        onValueChange = { raw ->
            val filtered = raw.filter { ch -> ch.isDigit() || (allowDecimal && ch == '.') }.take(10)
            onValueChange(filtered)
        },
        label = label,
        singleLine = true,
        compactLabel = true,
        modifier = modifier
    )
}

@Composable
private fun TrialSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusLg,
        containerColor = CueColors.SurfaceSubtle,
        contentPadding = 12.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = title,
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.InkPrimary
            )
            content()
        }
    }
}
