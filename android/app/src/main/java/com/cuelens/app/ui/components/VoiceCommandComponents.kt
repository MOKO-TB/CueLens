package com.cuelens.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.command.VoiceCommandConfig
import com.cuelens.app.command.VoiceCommandKeywords
import com.cuelens.app.command.VoiceCommandMicMode
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/** 口令反馈横幅的语气（仅影响图标与描边色）。 */
enum class VoiceCommandFeedbackTone { SUCCESS, INFO, WARNING }

/** 取景页顶部口令反馈横幅数据（2.4 秒左右自动消失）。 */
data class VoiceCommandFeedback(
    val title: String,
    val detail: String,
    val tone: VoiceCommandFeedbackTone = VoiceCommandFeedbackTone.SUCCESS,
    val durationMs: Long = 2_400L
)

/**
 * 取景页 HUD 中的语音口令状态行：
 * 左侧状态胶囊（实时展示监听 / 暂停 / 关闭原因，点按切换总开关），右侧「口令设置」打开关键词配置弹窗。
 * 沿用 StudioPill / CueColors.HudSurface 体系，与顶栏其它 HUD 胶囊风格一致。
 */
@Composable
fun VoiceCommandStatusRow(
    enabled: Boolean,
    mode: VoiceCommandMicMode,
    captureError: String?,
    onToggle: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listening = mode.isListening
    val active = enabled && listening
    val statusText = when {
        enabled && listening && !captureError.isNullOrBlank() ->
            "语音口令：不可用（${captureError.take(14)}…）"
        else -> "语音口令：${mode.shortStatus}"
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioPill(
            onClick = onToggle,
            modifier = Modifier.weight(1f, fill = false),
            containerColor = if (active) CueColors.InkPrimary else CueColors.HudSurface,
            borderColor = CueColors.BorderHairline,
            horizontalPadding = 11.dp,
            verticalPadding = 7.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (enabled) Icons.Outlined.RecordVoiceOver else Icons.Outlined.MicOff,
                    contentDescription = if (enabled) "关闭语音口令" else "开启语音口令",
                    tint = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = statusText,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (active) CueColors.OnInkPrimary else CueColors.InkPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        StudioPill(
            onClick = onOpenSettings,
            containerColor = CueColors.HudSurface,
            borderColor = CueColors.BorderHairline,
            horizontalPadding = 10.dp,
            verticalPadding = 7.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = null,
                    tint = CueColors.InkPrimary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "口令设置",
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

/** 取景页顶部口令反馈横幅：轻量、不遮挡取景主体，展示动作、口令、匹配方式、置信度与识别来源。 */
@Composable
fun VoiceCommandFeedbackBanner(
    feedback: VoiceCommandFeedback,
    modifier: Modifier = Modifier
) {
    val accent = when (feedback.tone) {
        VoiceCommandFeedbackTone.SUCCESS -> Color(0xFF34D399)
        VoiceCommandFeedbackTone.INFO -> Color(0xFF93C5FD)
        VoiceCommandFeedbackTone.WARNING -> Color(0xFFFBBF24)
    }
    StudioCard(
        modifier = modifier.fillMaxWidth(),
        cornerRadius = 12.dp,
        containerColor = Color(0xF20F172A),
        borderColor = accent.copy(alpha = 0.75f),
        contentPadding = 8.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = when (feedback.tone) {
                    VoiceCommandFeedbackTone.SUCCESS -> Icons.Outlined.CheckCircle
                    VoiceCommandFeedbackTone.INFO -> Icons.Outlined.Info
                    VoiceCommandFeedbackTone.WARNING -> Icons.Outlined.WarningAmber
                },
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = feedback.title,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = feedback.detail,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * 语音口令设置弹窗：总开关、高光 / 锁定槽位关键词编辑（可配置、留空即关闭该类口令、可恢复默认），
 * 以及识别来源、低功耗、防误触阈值与各模式麦克风占用冲突处理的如实说明。
 */
@Composable
fun VoiceCommandSettingsDialog(
    enabled: Boolean,
    config: VoiceCommandConfig,
    onToggleEnabled: (Boolean) -> Unit,
    onSaveKeywords: (highlight: List<String>, lock: List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    var highlightDraft by remember { mutableStateOf(VoiceCommandKeywords.format(config.highlightKeywords)) }
    var lockDraft by remember { mutableStateOf(VoiceCommandKeywords.format(config.lockSlotKeywords)) }
    val highlightParsed = remember(highlightDraft) { VoiceCommandKeywords.parse(highlightDraft) }
    val lockParsed = remember(lockDraft) { VoiceCommandKeywords.parse(lockDraft) }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "语音口令设置",
                subtitle = "免触打高光点 / 锁定槽位 · 端侧离线短窗关键词（关键词可配置）",
                icon = Icons.Outlined.RecordVoiceOver,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CueSwitchRow(
                    title = "启用语音口令",
                    subtitle = "关闭后立即停止采集并释放麦克风；与设置页同一个开关，保存在本机",
                    checked = enabled,
                    onCheckedChange = onToggleEnabled
                )
                VoiceKeywordSection(
                    title = "高光口令关键词（仅录像中生效）",
                    hint = "录像中喊出即打高光点；可补充常见同音写法提高命中率",
                    draft = highlightDraft,
                    onDraftChange = { highlightDraft = it },
                    parsed = highlightParsed,
                    emptyHint = "留空 = 关闭高光口令"
                )
                VoiceKeywordSection(
                    title = "锁定槽位口令关键词（待机 / 录像中均可）",
                    hint = "锁定当前槽位；当前已锁定同一槽位时再说一次即解锁",
                    draft = lockDraft,
                    onDraftChange = { lockDraft = it },
                    parsed = lockParsed,
                    emptyHint = "留空 = 关闭锁定口令"
                )
                CueTextAction(
                    text = "恢复默认关键词",
                    onClick = {
                        highlightDraft = VoiceCommandConfig.DEFAULT_HIGHLIGHT_KEYWORDS_TEXT
                        lockDraft = VoiceCommandConfig.DEFAULT_LOCK_KEYWORDS_TEXT
                    },
                    status = CueStatus.INFO
                )
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceSubtle,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(
                            text = "识别来源与低功耗（如实说明）",
                            fontSize = CueTypography.cardTitleSize,
                            lineHeight = CueTypography.cardTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        VoiceInfoLine("识别来源：内置端侧离线 ASR（Paraformer-zh-small INT8）+ 16kHz 短窗关键词匹配；全程离线、不保存不上传音频。置信度为规则分，不是模型概率，也不代表准确率。")
                        VoiceInfoLine("低功耗：16kHz 单声道、20ms 帧能量门控；只有“说完一句 + 停顿约 320ms”（或连续说满 2.4 秒）才跑一次短句识别，静音 / 稳态噪声不推理；同口令 2.5 秒防抖、任意口令 0.7 秒冷却、置信度阈值 0.70 抑制误触发。")
                        VoiceInfoLine("轻量反馈：震动 + 顶部横幅；非录像时附 90ms 轻提示音（录像中不发声，避免把提示音录进原声）。")
                        VoiceInfoLine("麦克风占用：①待机时口令独占麦克风；②录像中与 CameraX 录像同应用共享麦克风（同进程同 UID、独立 16kHz 采集，不改动录像音源 / 采样率 / 编码 / 音频焦点），起录与停录切换瞬间先释放口令麦克风；若本机不支持共享采集则自动暂停并提示，录像不受影响，录像结束自动恢复；③开始「说场记」前先释放口令麦克风，说场记期间口令暂停，说完自动恢复；④离开取景页或退到后台立即释放麦克风。")
                        VoiceInfoLine("识别局限：短口令、同音词、嘈杂环境可能听错或漏听；可添加同音写法，或用上方 / 设置页开关关闭。")
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "保存口令",
                onClick = {
                    onSaveKeywords(highlightParsed, lockParsed)
                    onDismiss()
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceKeywordSection(
    title: String,
    hint: String,
    draft: String,
    onDraftChange: (String) -> Unit,
    parsed: List<String>,
    emptyHint: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            fontSize = CueTypography.captionSize,
            lineHeight = CueTypography.captionLine,
            fontWeight = CueTypography.emphasisWeight,
            color = CueColors.InkPrimary
        )
        CueTextField(
            value = draft,
            onValueChange = onDraftChange,
            label = "逗号 / 顿号 / 空格分隔，最多 10 个，每个 ≤16 字",
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = hint,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkSecondary
        )
        if (parsed.isEmpty()) {
            CueTag(text = emptyHint, status = CueStatus.WARNING)
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                parsed.forEach { keyword ->
                    CueTag(text = keyword, status = CueStatus.INFO)
                }
            }
        }
    }
}

@Composable
private fun VoiceInfoLine(text: String) {
    Text(
        text = text,
        fontSize = CueTypography.noteSize,
        lineHeight = CueTypography.noteLine,
        color = CueColors.InkSecondary,
        modifier = Modifier.padding(top = 1.dp)
    )
}
