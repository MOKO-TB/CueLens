package com.cuelens.app.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cuelens.app.prepublish.PrePublishStatus
import com.cuelens.app.releasepack.ReleasePackLogic
import com.cuelens.app.releasepack.ReleasePackState
import com.cuelens.app.releasepack.ReleasePhase
import com.cuelens.app.releasepack.ReleaseStepKind
import com.cuelens.app.releasepack.ReleaseStepState
import com.cuelens.app.releasepack.ReleaseStepStatus
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 「一句话发布物料包」弹窗：
 * 输入一句发布需求 → 端侧解析参数（未识别项明示默认值）→ 方案与变更预览（不改动原时间线）→
 * 用户确认后依次产出成片 / 封面 / 长图 / 文案 + 章节 / 创作回执 / manifest 清单（可选 zip）；
 * 每项显示状态与路径，失败可单步重试或跳过，已完成产物不覆盖。
 * 全流程端侧离线；可选云端仅用于文案润色并标注来源 / 回退；不自动上传到任何平台。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReleasePackDialog(
    state: ReleasePackState,
    hasCloudKey: Boolean,
    onUpdateText: (String) -> Unit,
    onParse: (String) -> Unit,
    onConfirm: () -> Unit,
    onSetMakeZip: (Boolean) -> Unit,
    onSetUseCloudCopy: (Boolean) -> Unit,
    onRetryStep: (ReleaseStepKind) -> Unit,
    onSkipStep: (ReleaseStepKind) -> Unit,
    onReset: () -> Unit,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit
) {
    val inputPhase = state.phase == ReleasePhase.INPUT || state.phase == ReleasePhase.PREVIEW

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "一句话发布物料包",
                icon = Icons.Outlined.Inventory2,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "输入一句发布需求，端侧离线解析为参数并编排现有能力，产出成片 + 封面 + 长图 + 文案 + 章节 + 创作回执的发布包。不会自动上传到任何平台。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                state.message?.let { msg ->
                    CueStatusBanner(
                        message = msg,
                        status = CueStatus.WARNING,
                        actionLabel = "关闭",
                        onAction = onDismissMessage
                    )
                }

                if (inputPhase) {
                    CueTextField(
                        value = state.requestText,
                        onValueChange = onUpdateText,
                        label = "发布需求（一句话）",
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "做一版 30 秒竖屏、活泼点、发小红书",
                            "剪一版 1 分钟横屏、干货专业、发B站",
                            "45 秒 3:4 舒缓治愈、发抖音"
                        ).forEach { example ->
                            CueTextAction(
                                text = example,
                                onClick = {
                                    onUpdateText(example)
                                    onParse(example)
                                },
                                status = CueStatus.INFO
                            )
                        }
                    }
                    CuePrimaryButton(
                        text = "解析需求并生成方案",
                        onClick = { onParse(state.requestText) },
                        enabled = !state.isRunning,
                        icon = Icons.Outlined.AutoAwesome,
                        modifier = Modifier.fillMaxWidth()
                    )

                    val spec = state.spec
                    val plan = state.plan
                    if (spec != null && plan != null) {
                        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
                            Text("解析参数（「默认」为未识别项，已明示）", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                spec.fields.forEach { field ->
                                    CueTag(
                                        text = "${field.label}：${field.value}${if (field.defaulted) "（默认）" else ""}",
                                        status = if (field.defaulted) CueStatus.WARNING else CueStatus.SUCCESS,
                                        showDot = false
                                    )
                                }
                            }
                            if (spec.defaultNotes.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                spec.defaultNotes.forEach { note ->
                                    Text("· $note", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                                }
                            }
                        }

                        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusLg, contentPadding = CueDimens.spaceMd) {
                            Text("变更预览（确认后才应用，原时间线保存为版本草稿「${plan.draftVersionName}」）", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                            Spacer(modifier = Modifier.height(6.dp))
                            plan.changes.forEach { change ->
                                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(change.label, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary, modifier = Modifier.weight(0.9f))
                                    Text(
                                        text = "${change.before} → ${change.after}",
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        fontWeight = if (change.changed) CueTypography.emphasisWeight else FontWeight.Normal,
                                        color = if (change.changed) CueColors.InkPrimary else CueColors.InkSecondary,
                                        modifier = Modifier.weight(1.6f)
                                    )
                                }
                                Spacer(modifier = Modifier.height(3.dp))
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            plan.notes.forEach { note ->
                                Text("· $note", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                            }
                        }

                        if (state.prePublishHeadline.isNotEmpty()) {
                            CueStatusBanner(
                                message = "发布前合规总检：${state.prePublishHeadline}",
                                status = when (state.prePublishOverall) {
                                    PrePublishStatus.PASS -> CueStatus.SUCCESS
                                    PrePublishStatus.WARN -> CueStatus.WARNING
                                    PrePublishStatus.FAIL -> CueStatus.ERROR
                                    null -> CueStatus.INFO
                                },
                                icon = Icons.Outlined.HealthAndSafety
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("打包为同名 zip", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.InkPrimary)
                                Text("清单 manifest.json 始终生成；zip 便于一次分享全部产物", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                            }
                            Switch(checked = state.makeZip, onCheckedChange = onSetMakeZip)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("云端文案润色（可选）", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.InkPrimary)
                                Text(
                                    text = if (hasCloudKey) "仅上传文本润色文案，标注来源；失败自动回退端侧。其余步骤始终离线" else "未配置云端 Key：文案保持端侧离线生成",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                            Switch(checked = state.useCloudCopy, onCheckedChange = onSetUseCloudCopy, enabled = hasCloudKey)
                        }

                        CuePrimaryButton(
                            text = if (state.isPreparing) "正在编排版本草稿…" else "确认方案并生成发布包",
                            onClick = onConfirm,
                            enabled = !state.isRunning,
                            loading = state.isPreparing,
                            icon = Icons.Outlined.AutoAwesome,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "确认前沿用既有导出门禁：相册写入隐私同意 + 公开发布范围的事实核对确认；脱敏与 AI 声明设置不变。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                } else {
                    val summary = ReleasePackLogic.summaryText(state)
                    if (summary.isNotEmpty()) {
                        CueStatusBanner(
                            message = summary,
                            status = when (state.phase) {
                                ReleasePhase.PAUSED -> CueStatus.WARNING
                                ReleasePhase.FINISHED -> if (state.failedCount > 0) CueStatus.WARNING else CueStatus.SUCCESS
                                else -> CueStatus.INFO
                            }
                        )
                    }
                    if (state.phase == ReleasePhase.RUNNING) {
                        LinearProgressIndicator(
                            progress = { state.overallPercent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    state.steps.forEach { step ->
                        ReleaseStepRow(
                            step = step,
                            canDecide = state.phase == ReleasePhase.PAUSED && step.status == ReleaseStepStatus.FAILED,
                            canRetry = (state.phase == ReleasePhase.PAUSED || state.phase == ReleasePhase.FINISHED) &&
                                (step.status == ReleaseStepStatus.FAILED || step.status == ReleaseStepStatus.SKIPPED),
                            onRetry = { onRetryStep(step.kind) },
                            onSkip = { onSkipStep(step.kind) }
                        )
                    }

                    if (state.copySourceLabel.isNotEmpty()) {
                        Text("文案来源：${state.copySourceLabel}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                    }
                    if (state.folderPath.isNotEmpty()) {
                        StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceMuted, contentPadding = 12.dp) {
                            Text("发布包文件夹", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary)
                            Text(state.folderPath, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                            if (state.manifestPath.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Text("清单：${state.manifestPath}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                            }
                            if (state.zipPath.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Text("zip：${state.zipPath}", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                            }
                        }
                    }
                    if (state.phase == ReleasePhase.FINISHED || state.phase == ReleasePhase.PAUSED) {
                        CueSecondaryButton(
                            text = "重新输入需求（已生成产物保留）",
                            onClick = onReset,
                            icon = Icons.Outlined.Refresh,
                            compact = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            CueTextAction(text = "完成", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

@Composable
private fun ReleaseStepRow(
    step: ReleaseStepState,
    canDecide: Boolean,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onSkip: () -> Unit
) {
    val status = when (step.status) {
        ReleaseStepStatus.SUCCESS -> CueStatus.SUCCESS
        ReleaseStepStatus.FAILED -> CueStatus.ERROR
        ReleaseStepStatus.RUNNING -> CueStatus.INFO
        ReleaseStepStatus.SKIPPED -> CueStatus.WARNING
        ReleaseStepStatus.PENDING -> CueStatus.NEUTRAL
    }
    StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, contentPadding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (step.status) {
                ReleaseStepStatus.RUNNING -> CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = CueColors.AccentBlue)
                ReleaseStepStatus.SUCCESS -> Icon(Icons.Outlined.CheckCircle, contentDescription = "已完成", tint = CueStatus.SUCCESS.accent, modifier = Modifier.size(16.dp))
                ReleaseStepStatus.FAILED -> Icon(Icons.Outlined.ErrorOutline, contentDescription = "失败", tint = CueStatus.ERROR.accent, modifier = Modifier.size(16.dp))
                else -> Unit
            }
            if (step.status == ReleaseStepStatus.RUNNING || step.status == ReleaseStepStatus.SUCCESS || step.status == ReleaseStepStatus.FAILED) {
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(step.kind.displayName, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.titleWeight, color = CueColors.InkPrimary, modifier = Modifier.weight(1f))
            CueTag(text = step.status.label, status = status, showDot = false)
        }
        if (step.status == ReleaseStepStatus.RUNNING && step.progressPercent > 0) {
            Spacer(modifier = Modifier.height(4.dp))
            Text("进度 ${step.progressPercent}%", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.AccentBlue)
        }
        if (step.fileName.isNotEmpty()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(step.fileName, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkPrimary)
        }
        if (step.detail.isNotEmpty()) {
            Text(step.detail, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
        }
        if (step.errorMessage.isNotEmpty()) {
            Text(step.errorMessage, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueStatus.ERROR.content)
        }
        if (canDecide || canRetry) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (canRetry) {
                    CueSecondaryButton(text = "重试本步", onClick = onRetry, icon = Icons.Outlined.Refresh, compact = true)
                }
                if (canDecide) {
                    CueSecondaryButton(text = "跳过并继续", onClick = onSkip, icon = Icons.Outlined.SkipNext, compact = true)
                }
            }
        }
    }
}
