package com.cuelens.app.ui.screens

import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.cuelens.app.feedback.ComparisonArm
import com.cuelens.app.feedback.ComparisonFormParser
import com.cuelens.app.feedback.ComparisonRecord
import com.cuelens.app.feedback.FeedbackLabels
import com.cuelens.app.feedback.FeedbackPanelAggregator
import com.cuelens.app.feedback.FeedbackPanelExporter
import com.cuelens.app.feedback.FeedbackPanelSnapshot
import com.cuelens.app.feedback.FeedbackSanitizer
import com.cuelens.app.feedback.TrialFeedbackInput
import com.cuelens.app.feedback.TriState
import com.cuelens.app.benchmark.TrialBenchmarkRecord
import com.cuelens.app.benchmark.TrialBenchmarkSnapshot
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CueEmptyState
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueSwitchRow
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale

/** 面板页签。 */
enum class FeedbackPanelTab(val displayName: String) {
    TRIAL("试用反馈"),
    COMPARISON("对照评测"),
    HUMAN_TRIAL("真人试用"),
    SUMMARY("汇总与导出")
}

/**
 * 「体验反馈与评测」面板：结构化试用反馈、CueLens vs 系统相机+通用剪辑对照记录、匿名导出与一键清除。
 * 沿用 CueDesign / CueComponents；所有数据仅存本机。
 */
@Composable
fun FeedbackPanelDialog(
    snapshot: FeedbackPanelSnapshot,
    message: String?,
    hasApiKey: Boolean,
    liveDirectorCallCount: Int,
    telemetryRecordCount: Int,
    exportFiles: List<String>,
    onSubmitFeedback: (TrialFeedbackInput) -> Unit,
    onDeleteFeedback: (Long) -> Unit,
    onSaveComparison: (ComparisonRecord) -> Unit,
    onDeleteComparison: (Long) -> Unit,
    onExport: () -> Unit,
    onClearAll: () -> Unit,
    trialSnapshot: TrialBenchmarkSnapshot,
    trialMessage: String?,
    trialExportFiles: List<String>,
    onSetTrialRecordingConsent: (Boolean) -> Unit,
    onSetTrialMediaSharingConsent: (Boolean) -> Unit,
    onAddTrialRecord: (TrialBenchmarkRecord) -> Unit,
    onDeleteTrialRecord: (Long) -> Unit,
    onClearTrialRecords: () -> Unit,
    onExportTrial: () -> Unit,
    onDismissTrialMessage: () -> Unit,
    onCreateShareIntent: (path: String, mimeType: String) -> Intent?,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit
) {
    var tab by remember { mutableStateOf(FeedbackPanelTab.TRIAL) }

    // —— 试用反馈表单（提升到弹窗层级，切换页签不丢失）——
    var satisfaction by remember { mutableStateOf<Int?>(null) }
    var guidance by remember { mutableStateOf<TriState?>(null) }
    var meets by remember { mutableStateOf<TriState?>(null) }
    var disturbing by remember { mutableStateOf<TriState?>(null) }
    var wouldUseAgain by remember { mutableStateOf<Boolean?>(null) }
    var scene by remember { mutableStateOf<String?>(null) }
    var suggestion by remember { mutableStateOf("") }

    // —— 对照评测编辑器 ——
    var showComparisonEditor by remember { mutableStateOf(false) }
    var editingRecord by remember { mutableStateOf<ComparisonRecord?>(null) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val summary = remember(snapshot) { FeedbackPanelAggregator.aggregate(snapshot) }
    val suggestionSensitive = remember(suggestion) { FeedbackSanitizer.containsSensitivePattern(suggestion) }

    if (showClearConfirm) {
        CueAlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { CueDialogTitle(title = "确认清除全部反馈与评测数据？") },
            text = {
                Text(
                    text = "将删除本机保存的 ${snapshot.feedbacks.size} 条试用反馈、${snapshot.comparisons.size} 条对照记录与导出统计，无法恢复；已导出的文件不受影响。",
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkSecondary
                )
            },
            confirmButton = {
                CuePrimaryButton(text = "确认清除", onClick = {
                    showClearConfirm = false
                    onClearAll()
                })
            },
            dismissButton = {
                CueTextAction(text = "取消", onClick = { showClearConfirm = false }, status = CueStatus.NEUTRAL)
            }
        )
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.RateReview,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.padding(top = 6.dp)
            )
        },
        title = { CueDialogTitle(title = "体验反馈与评测（仅存本机 · 匿名）") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "为比赛「真实验证」留下可导出的证据：记录只保存在本机应用私有存储，需你同意后才会记录；导出前自动脱敏。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                CueChoiceChips(
                    options = FeedbackPanelTab.entries,
                    selected = tab,
                    onSelect = { tab = it },
                    label = { it.displayName },
                    columns = 2,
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
                    FeedbackPanelTab.TRIAL -> TrialFeedbackTab(
                        snapshot = snapshot,
                        summary = summary,
                        satisfaction = satisfaction,
                        guidance = guidance,
                        meets = meets,
                        disturbing = disturbing,
                        wouldUseAgain = wouldUseAgain,
                        scene = scene,
                        suggestion = suggestion,
                        suggestionSensitive = suggestionSensitive,
                        hasApiKey = hasApiKey,
                        liveDirectorCallCount = liveDirectorCallCount,
                        telemetryRecordCount = telemetryRecordCount,
                        onSatisfaction = { satisfaction = it },
                        onGuidance = { guidance = it },
                        onMeets = { meets = it },
                        onDisturbing = { disturbing = it },
                        onWouldUseAgain = { wouldUseAgain = it },
                        onScene = { scene = it },
                        onSuggestion = { suggestion = it },
                        onSubmit = {
                            val stars = satisfaction ?: return@TrialFeedbackTab
                            onSubmitFeedback(
                                TrialFeedbackInput(
                                    overallSatisfaction = stars,
                                    shootingGuidanceUseful = guidance,
                                    editResultMeetsExpectation = meets,
                                    aiHintsDisturbing = disturbing,
                                    wouldUseAgain = wouldUseAgain,
                                    sceneTemplate = scene ?: "",
                                    suggestion = suggestion
                                )
                            )
                            satisfaction = null; guidance = null; meets = null; disturbing = null
                            wouldUseAgain = null; scene = null; suggestion = ""
                        },
                        onDelete = onDeleteFeedback
                    )

                    FeedbackPanelTab.COMPARISON -> if (showComparisonEditor) {
                        ComparisonEditorForm(
                            initial = editingRecord,
                            onCancel = {
                                showComparisonEditor = false
                                editingRecord = null
                            },
                            onSave = { record ->
                                onSaveComparison(record)
                                showComparisonEditor = false
                                editingRecord = null
                            }
                        )
                    } else {
                        ComparisonListTab(
                            snapshot = snapshot,
                            summary = summary,
                            onAdd = {
                                editingRecord = null
                                showComparisonEditor = true
                            },
                            onEdit = { record ->
                                editingRecord = record
                                showComparisonEditor = true
                            },
                            onDelete = onDeleteComparison
                        )
                    }

                    FeedbackPanelTab.HUMAN_TRIAL -> TrialBenchmarkTab(
                        snapshot = trialSnapshot,
                        message = trialMessage,
                        exportFiles = trialExportFiles,
                        onSetRecordingConsent = onSetTrialRecordingConsent,
                        onSetMediaSharingConsent = onSetTrialMediaSharingConsent,
                        onAddRecord = onAddTrialRecord,
                        onDeleteRecord = onDeleteTrialRecord,
                        onClearRecords = onClearTrialRecords,
                        onExport = onExportTrial,
                        onCreateShareIntent = onCreateShareIntent,
                        onDismissMessage = onDismissTrialMessage
                    )

                    FeedbackPanelTab.SUMMARY -> SummaryExportTab(
                        summary = summary,
                        exportFiles = exportFiles,
                        onExport = onExport,
                        onClearAll = { showClearConfirm = true },
                        onCreateShareIntent = onCreateShareIntent
                    )
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(text = "完成", onClick = onDismiss)
        }
    )
}

// ---------------------------------------------------------------------------
// 页签 1：结构化试用反馈
// ---------------------------------------------------------------------------

@Composable
private fun TrialFeedbackTab(
    snapshot: FeedbackPanelSnapshot,
    summary: com.cuelens.app.feedback.FeedbackPanelSummary,
    satisfaction: Int?,
    guidance: TriState?,
    meets: TriState?,
    disturbing: TriState?,
    wouldUseAgain: Boolean?,
    scene: String?,
    suggestion: String,
    suggestionSensitive: Boolean,
    hasApiKey: Boolean,
    liveDirectorCallCount: Int,
    telemetryRecordCount: Int,
    onSatisfaction: (Int) -> Unit,
    onGuidance: (TriState) -> Unit,
    onMeets: (TriState) -> Unit,
    onDisturbing: (TriState) -> Unit,
    onWouldUseAgain: (Boolean) -> Unit,
    onScene: (String) -> Unit,
    onSuggestion: (String) -> Unit,
    onSubmit: () -> Unit,
    onDelete: (Long) -> Unit
) {
    val p50 = FeedbackPanelAggregator.percentile(snapshot.exportDurationSamplesMs, 50)
    val p95 = FeedbackPanelAggregator.percentile(snapshot.exportDurationSamplesMs, 95)

    FeedbackSectionCard(title = "1. 整体满意度（必填）") {
        CueChoiceChips(
            options = (1..5).toList(),
            selected = satisfaction,
            onSelect = onSatisfaction,
            label = { FeedbackLabels.satisfactionStars(it) },
            columns = 5,
            modifier = Modifier.fillMaxWidth()
        )
    }

    FeedbackSectionCard(title = "2. 拍摄引导是否有用（缺口雷达 / 镜头清单 / 实时看图导演）") {
        TriStateChips(selected = guidance, onSelect = onGuidance) { FeedbackLabels.guidanceUseful(it) }
    }

    FeedbackSectionCard(title = "3. 剪辑结果是否符合预期") {
        TriStateChips(selected = meets, onSelect = onMeets) { FeedbackLabels.meetsExpectation(it) }
    }

    FeedbackSectionCard(title = "4. AI 提示是否打扰") {
        TriStateChips(selected = disturbing, onSelect = onDisturbing) { FeedbackLabels.aiHintsDisturbing(it) }
    }

    FeedbackSectionCard(title = "5. 是否愿意再用") {
        CueChoiceChips(
            options = listOf(true, false),
            selected = wouldUseAgain,
            onSelect = onWouldUseAgain,
            label = { FeedbackLabels.yesNo(it) },
            columns = 2,
            modifier = Modifier.fillMaxWidth()
        )
    }

    FeedbackSectionCard(title = "6. 使用的场景模板") {
        CueChoiceChips(
            options = FeedbackLabels.SCENE_OPTIONS,
            selected = scene,
            onSelect = onScene,
            label = { it },
            modifier = Modifier.fillMaxWidth()
        )
    }

    FeedbackSectionCard(title = "7. 补充建议（可选，导出时自动脱敏）") {
        CueTextField(
            value = suggestion,
            onValueChange = onSuggestion,
            modifier = Modifier.fillMaxWidth(),
            placeholder = "例如：希望补拍清单能按时间排序……",
            minLines = 3,
            maxLines = 4
        )
        if (suggestionSensitive) {
            Spacer(modifier = Modifier.height(6.dp))
            CueStatusBanner(
                message = "检测到疑似路径 / 联系方式 / 校名，导出时会被替换为占位符。",
                status = CueStatus.WARNING
            )
        }
    }

    FeedbackSectionCard(title = "提交时将匿名附带的信息（不含姓名 / 账号 / 路径）") {
        Text(
            text = "设备：${Build.MODEL} · Android ${Build.VERSION.RELEASE} · AI Key：${if (hasApiKey) "已配置" else "未配置"}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "导出：成功 ${snapshot.exportSuccessCount} 次 / 失败 ${snapshot.exportFailCount} 次 · 耗时 P50 ${FeedbackPanelExporter.formatDurationMs(p50)} / P95 ${FeedbackPanelExporter.formatDurationMs(p95)}",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        Text(
            text = "本机遥测：实时看图导演调用 ${liveDirectorCallCount} 次 · 遥测记录 ${telemetryRecordCount} 条",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }

    CuePrimaryButton(
        text = "提交反馈（仅存本机）",
        onClick = onSubmit,
        modifier = Modifier.fillMaxWidth(),
        enabled = satisfaction != null
    )

    FeedbackSectionCard(title = "已收录 ${summary.feedbackCount} 条 · 满意度均分 ${if (summary.feedbackCount > 0) String.format(Locale.US, "%.2f", summary.avgSatisfaction) else "—"} · NPS ${summary.nps?.let { if (it >= 0) "+$it" else "$it" } ?: "—"}") {
        if (snapshot.feedbacks.isEmpty()) {
            Text(
                text = "还没有反馈。提交后可在此查看与删除。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        } else {
            snapshot.feedbacks.reversed().forEach { f ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${f.input.overallSatisfaction}★ · 引导${FeedbackLabels.guidanceUseful(f.input.shootingGuidanceUseful).ifEmpty { "未答" }} · 剪辑${FeedbackLabels.meetsExpectation(f.input.editResultMeetsExpectation).ifEmpty { "未答" }} · AI ${FeedbackLabels.aiHintsDisturbing(f.input.aiHintsDisturbing).ifEmpty { "未答" }}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "${FeedbackPanelExporter.formatDateTime(f.createdAtMs)} · ${f.input.sceneTemplate.ifBlank { "未选场景" }} · 愿意再用：${FeedbackLabels.yesNo(f.input.wouldUseAgain).ifEmpty { "未答" }}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                    CueTextAction(
                        text = "删除",
                        onClick = { onDelete(f.id) },
                        status = CueStatus.ERROR
                    )
                }
            }
        }
    }
}

/** 三态单选胶囊（正向 / 中立 / 负向）。 */
@Composable
private fun TriStateChips(
    selected: TriState?,
    onSelect: (TriState) -> Unit,
    label: (TriState) -> String
) {
    CueChoiceChips(
        options = TriState.entries,
        selected = selected,
        onSelect = onSelect,
        label = label,
        columns = 3,
        modifier = Modifier.fillMaxWidth()
    )
}

// ---------------------------------------------------------------------------
// 页签 2：对照评测（CueLens vs 系统相机 + 通用剪辑）
// ---------------------------------------------------------------------------

@Composable
private fun ComparisonListTab(
    snapshot: FeedbackPanelSnapshot,
    summary: com.cuelens.app.feedback.FeedbackPanelSummary,
    onAdd: () -> Unit,
    onEdit: (ComparisonRecord) -> Unit,
    onDelete: (Long) -> Unit
) {
    Text(
        text = "记录一次用 CueLens 与「系统相机 + 通用剪辑 App」完成同类视频的真实对比：场景、素材数、废片数、总耗时、是否成片与主观评分。请只填写真实发生过的数据。",
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary
    )

    if (snapshot.comparisons.isEmpty()) {
        CueEmptyState(
            title = "还没有对照记录",
            body = "新增一条记录后，这里会给出 CueLens 与基线在废片率、耗时 P50 / P95、成片率与评分上的对比。",
            icon = Icons.Outlined.RateReview,
            status = CueStatus.INFO
        )
    } else {
        snapshot.comparisons.reversed().forEach { r ->
            StudioCard(
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = CueDimens.radiusLg,
                containerColor = CueColors.SurfaceSubtle,
                contentPadding = 12.dp
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = r.scene,
                            fontSize = CueTypography.cardTitleSize,
                            lineHeight = CueTypography.cardTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = FeedbackPanelExporter.formatDateTime(r.createdAtMs),
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                    ComparisonArmRow(label = "CueLens", arm = r.cueLens, accent = CueColors.AccentBlue)
                    ComparisonArmRow(label = "系统相机+通用剪辑", arm = r.baseline, accent = CueColors.InkSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        CueTextAction(text = "编辑", onClick = { onEdit(r) }, status = CueStatus.INFO, modifier = Modifier.weight(1f))
                        CueTextAction(text = "删除", onClick = { onDelete(r.id) }, status = CueStatus.ERROR, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Text(
            text = "合计 ${summary.comparisonCount} 条：CueLens 耗时 P50 ${summary.cueLens.totalTimeP50Min} 分钟 vs 基线 ${summary.baseline.totalTimeP50Min} 分钟；废片率 ${FeedbackPanelExporter.percent(summary.cueLens.wasteRatePercent)} vs ${FeedbackPanelExporter.percent(summary.baseline.wasteRatePercent)}。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
    }

    CuePrimaryButton(
        text = "新增对照记录",
        onClick = onAdd,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun ComparisonArmRow(label: String, arm: ComparisonArm, accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = accent,
            modifier = Modifier.width(132.dp)
        )
        Text(
            text = "素材 ${arm.materialCount} · 废片 ${arm.wasteCount}（${FeedbackPanelExporter.percent(arm.wasteRatePercent)}）· ${arm.totalMinutes} 分钟 · ${FeedbackLabels.finished(arm.finished)} · ${arm.score}★",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkPrimary
        )
    }
}

/** 对照记录草稿（Compose 可观察）。 */
private class ComparisonDraft(initial: ComparisonRecord?) {
    var scene by mutableStateOf(initial?.scene)
    var cueMaterial by mutableStateOf(initial?.cueLens?.materialCount?.toString() ?: "")
    var cueWaste by mutableStateOf(initial?.cueLens?.wasteCount?.toString() ?: "")
    var cueMinutes by mutableStateOf(initial?.cueLens?.totalMinutes?.toString() ?: "")
    var cueFinished by mutableStateOf(initial?.cueLens?.finished ?: true)
    var cueScore by mutableStateOf<Int?>(initial?.cueLens?.score)
    var baseMaterial by mutableStateOf(initial?.baseline?.materialCount?.toString() ?: "")
    var baseWaste by mutableStateOf(initial?.baseline?.wasteCount?.toString() ?: "")
    var baseMinutes by mutableStateOf(initial?.baseline?.totalMinutes?.toString() ?: "")
    var baseFinished by mutableStateOf(initial?.baseline?.finished ?: true)
    var baseScore by mutableStateOf<Int?>(initial?.baseline?.score)

    fun toRecord(id: Long, createdAtMs: Long): ComparisonRecord? {
        val sceneName = scene ?: return null
        val cue = ComparisonFormParser.parseArm(cueMaterial, cueWaste, cueMinutes, cueFinished, cueScore) ?: return null
        val base = ComparisonFormParser.parseArm(baseMaterial, baseWaste, baseMinutes, baseFinished, baseScore) ?: return null
        return ComparisonRecord(id = id, createdAtMs = createdAtMs, scene = sceneName, cueLens = cue, baseline = base)
    }
}

@Composable
private fun ComparisonEditorForm(
    initial: ComparisonRecord?,
    onCancel: () -> Unit,
    onSave: (ComparisonRecord) -> Unit
) {
    val draft = remember(initial) { ComparisonDraft(initial) }
    val record = draft.toRecord(initial?.id ?: 0L, initial?.createdAtMs ?: 0L)

    Text(
        text = if (initial == null) "新增对照记录" else "编辑对照记录 #${initial.id}",
        fontSize = CueTypography.cardTitleSize,
        lineHeight = CueTypography.cardTitleLine,
        fontWeight = CueTypography.titleWeight,
        color = CueColors.InkPrimary
    )

    FeedbackSectionCard(title = "场景") {
        CueChoiceChips(
            options = FeedbackLabels.SCENE_OPTIONS,
            selected = draft.scene,
            onSelect = { draft.scene = it },
            label = { it },
            modifier = Modifier.fillMaxWidth()
        )
    }

    ArmEditor(title = "CueLens", accent = CueColors.AccentBlue,
        material = draft.cueMaterial, waste = draft.cueWaste, minutes = draft.cueMinutes,
        finished = draft.cueFinished, score = draft.cueScore,
        onMaterial = { draft.cueMaterial = it }, onWaste = { draft.cueWaste = it }, onMinutes = { draft.cueMinutes = it },
        onFinished = { draft.cueFinished = it }, onScore = { draft.cueScore = it }
    )
    ArmEditor(title = "系统相机 + 通用剪辑 App", accent = CueColors.InkSecondary,
        material = draft.baseMaterial, waste = draft.baseWaste, minutes = draft.baseMinutes,
        finished = draft.baseFinished, score = draft.baseScore,
        onMaterial = { draft.baseMaterial = it }, onWaste = { draft.baseWaste = it }, onMinutes = { draft.baseMinutes = it },
        onFinished = { draft.baseFinished = it }, onScore = { draft.baseScore = it }
    )

    if (record == null) {
        Text(
            text = "请完整填写：场景、两臂素材数（≥ 废片数）、耗时（分钟）与主观评分（1–5）。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.AccentAmberInk
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CueSecondaryButton(
            text = "取消",
            onClick = onCancel,
            modifier = Modifier.weight(1f)
        )
        CuePrimaryButton(
            text = if (initial == null) "保存记录" else "保存修改",
            onClick = { record?.let(onSave) },
            modifier = Modifier.weight(1f),
            enabled = record != null
        )
    }
}

@Composable
private fun ArmEditor(
    title: String,
    accent: Color,
    material: String,
    waste: String,
    minutes: String,
    finished: Boolean,
    score: Int?,
    onMaterial: (String) -> Unit,
    onWaste: (String) -> Unit,
    onMinutes: (String) -> Unit,
    onFinished: (Boolean) -> Unit,
    onScore: (Int) -> Unit
) {
    FeedbackSectionCard(title = title, titleColor = accent) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CueTextField(
                value = material,
                onValueChange = { onMaterial(it.filter(Char::isDigit).take(4)) },
                label = "素材数",
                singleLine = true,
                compactLabel = true,
                modifier = Modifier.weight(1f)
            )
            CueTextField(
                value = waste,
                onValueChange = { onWaste(it.filter(Char::isDigit).take(4)) },
                label = "废片数",
                singleLine = true,
                compactLabel = true,
                modifier = Modifier.weight(1f)
            )
            CueTextField(
                value = minutes,
                onValueChange = { onMinutes(it.filter(Char::isDigit).take(5)) },
                label = "耗时/分",
                singleLine = true,
                compactLabel = true,
                modifier = Modifier.weight(1f)
            )
        }
        CueSwitchRow(
            title = "是否最终成片",
            checked = finished,
            onCheckedChange = onFinished
        )
        Text(
            text = "主观评分",
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            color = CueColors.InkSecondary
        )
        CueChoiceChips(
            options = (1..5).toList(),
            selected = score,
            onSelect = onScore,
            label = { FeedbackLabels.satisfactionStars(it) },
            columns = 5,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ---------------------------------------------------------------------------
// 页签 3：汇总与导出
// ---------------------------------------------------------------------------

@Composable
private fun SummaryExportTab(
    summary: com.cuelens.app.feedback.FeedbackPanelSummary,
    exportFiles: List<String>,
    onExport: () -> Unit,
    onClearAll: () -> Unit,
    onCreateShareIntent: (path: String, mimeType: String) -> Intent?
) {
    val context = LocalContext.current

    FeedbackSectionCard(title = "试用反馈汇总（样本 ${summary.feedbackCount}）") {
        StatRow("满意度均分（1–5）", if (summary.feedbackCount > 0) String.format(Locale.US, "%.2f", summary.avgSatisfaction) else "—")
        StatRow(
            "NPS（5★推荐 / 4★中立 / ≤3★贬损）",
            summary.nps?.let { if (it >= 0) "+$it" else "$it" } ?: "样本不足"
        )
        StatRow("星级分布 1★–5★", (1..5).joinToString(" / ") { summary.satisfactionCounts[it].toString() })
        StatRow("拍摄引导有用占比", FeedbackPanelExporter.percent(summary.guidanceUsefulPercent) + "（作答 ${summary.guidanceAnsweredCount}）")
        StatRow("剪辑符合预期占比", FeedbackPanelExporter.percent(summary.editMeetsExpectationPercent) + "（作答 ${summary.editAnsweredCount}）")
        StatRow("AI 提示「经常打扰」占比", FeedbackPanelExporter.percent(summary.aiHintDisturbingPercent) + "（作答 ${summary.aiHintAnsweredCount}）")
        StatRow("愿意再用占比", FeedbackPanelExporter.percent(summary.wouldReusePercent) + "（作答 ${summary.wouldReuseAnsweredCount}）")
        StatRow("场景分布", if (summary.sceneCounts.isEmpty()) "—" else summary.sceneCounts.entries.joinToString("、") { "${it.key} ×${it.value}" })
        StatRow("已配置 AI Key 占比", FeedbackPanelExporter.percent(summary.apiKeyConfiguredPercent))
    }

    FeedbackSectionCard(title = "对照评测：CueLens vs 系统相机 + 通用剪辑（${summary.comparisonCount} 条）") {
        if (summary.comparisonCount == 0) {
            Text(
                text = "尚无对照记录。到「对照评测」页签新增后，这里会显示废片率、耗时 P50 / P95、成片率与评分对比。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        } else {
            // 列头：明确两列数值分别对应 CueLens 与基线，避免读者只能靠颜色猜测。
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "指标",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "CueLens",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.AccentBlue,
                    modifier = Modifier.weight(0.8f)
                )
                Text(
                    text = "基线",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    fontWeight = CueTypography.emphasisWeight,
                    color = CueColors.InkPrimary,
                    modifier = Modifier.weight(0.8f)
                )
            }
            Text(
                text = "基线 = 系统相机 + 通用剪辑 App；数值来自你手动录入的真实对照记录。",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
            ComparisonStatRow("平均素材数", String.format(Locale.US, "%.2f", summary.cueLens.avgMaterialCount), String.format(Locale.US, "%.2f", summary.baseline.avgMaterialCount))
            ComparisonStatRow("废片率", FeedbackPanelExporter.percent(summary.cueLens.wasteRatePercent), FeedbackPanelExporter.percent(summary.baseline.wasteRatePercent))
            ComparisonStatRow("总耗时 P50 / P95", "${summary.cueLens.totalTimeP50Min} / ${summary.cueLens.totalTimeP95Min} 分钟", "${summary.baseline.totalTimeP50Min} / ${summary.baseline.totalTimeP95Min} 分钟")
            ComparisonStatRow("成片率", FeedbackPanelExporter.percent(summary.cueLens.finishRatePercent), FeedbackPanelExporter.percent(summary.baseline.finishRatePercent))
            ComparisonStatRow("主观评分均分", String.format(Locale.US, "%.2f", summary.cueLens.avgScore), String.format(Locale.US, "%.2f", summary.baseline.avgScore))
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "差值（CueLens − 基线）：耗时 P50 节省 ${FeedbackPanelExporter.percent(summary.totalTimeSavedPercent)} · 废片率 ${signed(summary.wasteRateDeltaPoints, " pt")} · 成片率 ${signed(summary.finishRateDeltaPoints, " pt")} · 评分 ${signed(summary.scoreDelta, "")}",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkPrimary
            )
        }
    }

    FeedbackSectionCard(title = "匿名导出（CSV ×2 + Markdown 汇总报告）") {
        Text(
            text = "导出内容已脱敏：不含姓名、账号、本机路径；自由文本中的路径 / 链接 / 邮箱 / 手机号 / 疑似校名会被替换为占位符。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        CueSecondaryButton(
            text = "导出匿名 CSV 与 Markdown 报告",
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
                            runCatching { context.startActivity(Intent.createChooser(intent, "分享匿名反馈数据")) }
                        }
                    },
                    status = CueStatus.SUCCESS
                )
            }
        }
    }

    FeedbackSectionCard(title = "数据管理") {
        Text(
            text = "所有数据仅保存在本机应用私有存储；清除后无法恢复，已导出的文件不受影响。",
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        CueSecondaryButton(
            text = "一键清除全部反馈与评测数据",
            onClick = onClearAll,
            destructive = true,
            icon = Icons.Outlined.Delete,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

// ---------------------------------------------------------------------------
// 通用小组件
// ---------------------------------------------------------------------------

@Composable
private fun FeedbackSectionCard(
    title: String,
    titleColor: Color = CueColors.InkPrimary,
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
                color = titleColor
            )
            content()
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
    }
}

@Composable
private fun ComparisonStatRow(label: String, cueLens: String, baseline: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = cueLens,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.AccentBlue,
            modifier = Modifier.weight(0.8f)
        )
        Text(
            text = baseline,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkPrimary,
            modifier = Modifier.weight(0.8f)
        )
    }
}

private fun signed(value: Float?, suffix: String): String =
    if (value == null) "—" else String.format(Locale.US, "%+.1f", value) + suffix
