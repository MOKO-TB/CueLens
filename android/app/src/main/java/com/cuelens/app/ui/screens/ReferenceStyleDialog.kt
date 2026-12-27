package com.cuelens.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.VideoLibrary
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
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.cuelens.app.model.BgmTrack
import com.cuelens.app.model.ClipTransition
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.SubtitleStylePreset
import com.cuelens.app.refstyle.ReferenceStyleRecipe
import com.cuelens.app.refstyle.ReferenceStyleReport
import com.cuelens.app.refstyle.ReferenceStyleUiState
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueChoiceChips
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueSwitchRow
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.PrivacyAccessConsentDialog
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography

/**
 * 参考片风格临摹弹窗：
 * - 导入参考片（系统照片选择器 / 本地文件，走现有 GALLERY_MEDIA 同意与权限机制）；
 * - 端侧解析镜头切分 / 节奏 / 颜色 / 运镜 / 转场 / BPM，展示「提取特征 + 映射参数 + 依据 + 引擎来源」；
 * - 可选云端 VLM 关键帧风格标签（明确标注来源，失败回退端侧）；
 * - 映射参数可编辑；「应用到当前项目」生成可回滚的风格临摹草稿；「另存为配方预设」跨项目复用。
 * 隐私边界：仅提取统计风格参数，不复制参考片画面 / 音频，不把参考片导入素材库。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReferenceStyleDialog(
    uiState: ReferenceStyleUiState,
    hasCloudKey: Boolean,
    onAnalyze: (android.net.Uri, Boolean) -> Unit,
    onUpdateRecipe: (ReferenceStyleRecipe) -> Unit,
    onApplyToProject: () -> Unit,
    onSaveAsPreset: (String) -> Unit,
    onDismissMessage: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var useCloud by remember { mutableStateOf(false) }
    var showConsent by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }

    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) onAnalyze(uri, useCloud)
    }
    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        pickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    fun launchPicker() {
        pickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    }

    fun launchSafePicker() {
        val perms = PrivacyConsentStore.galleryRuntimePermissions()
        val missingRuntime = perms.any {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (PrivacyConsentStore.hasConsented(context, PrivacyAccessType.GALLERY_MEDIA) && !missingRuntime) {
            launchPicker()
        } else {
            showConsent = true
        }
    }

    if (showConsent) {
        PrivacyAccessConsentDialog(
            type = PrivacyAccessType.GALLERY_MEDIA,
            onAllow = {
                showConsent = false
                PrivacyConsentStore.recordConsent(context, PrivacyAccessType.GALLERY_MEDIA)
                val missing = PrivacyConsentStore.galleryRuntimePermissions().filter {
                    ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                }.toTypedArray()
                if (missing.isNotEmpty()) permLauncher.launch(missing) else launchPicker()
            },
            onDeny = { showConsent = false }
        )
    }

    val report = uiState.report
    val busy = uiState.isAnalyzing

    CueAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            CueDialogTitle(
                title = "参考片风格临摹",
                subtitle = "导入参考片 → 解析节奏 / 调色 / 转场 / 配乐 → 生成可应用风格配方",
                icon = Icons.Outlined.AutoAwesome
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CueStatusBanner(
                    status = CueStatus.INFO,
                    message = "仅提取统计风格参数（节奏 / 颜色 / 运动 / 节拍），不复制参考片画面或音频，参考片不会进入素材库；应用时生成可回滚草稿，不改动原素材。"
                )

                CueSecondaryButton(
                    text = if (report == null) "导入参考片（本地 / 相册）" else "重新导入参考片",
                    onClick = { launchSafePicker() },
                    enabled = !busy,
                    icon = Icons.Outlined.VideoLibrary,
                    modifier = Modifier.fillMaxWidth()
                )
                CueSwitchRow(
                    title = "云端 VLM 补充风格标签（可选）",
                    subtitle = if (hasCloudKey) {
                        "仅发送 ≤3 张 384px 低带宽关键帧；失败自动回退端侧，来源明确标注"
                    } else {
                        "未配置 API Key：即使开启也仅使用端侧启发式并如实标注"
                    },
                    checked = useCloud,
                    onCheckedChange = { useCloud = it }
                )

                if (busy && !uiState.progressText.isNullOrBlank()) {
                    CueStatusBanner(status = CueStatus.WARNING, message = uiState.progressText)
                }
                if (!uiState.message.isNullOrBlank()) {
                    CueStatusBanner(
                        status = CueStatus.SUCCESS,
                        message = uiState.message,
                        actionLabel = "知道了",
                        onAction = onDismissMessage
                    )
                }

                if (report != null) {
                    ReferenceFeatureSection(report)

                    if (!report.cloudFallbackNote.isNullOrBlank()) {
                        CueStatusBanner(status = CueStatus.WARNING, message = report.cloudFallbackNote)
                    }

                    ReferenceRecipeSection(recipe = report.recipe, onUpdateRecipe = onUpdateRecipe)

                    StudioCard(
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = CueDimens.radiusMd,
                        containerColor = CueColors.SurfaceMuted,
                        contentPadding = 10.dp
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "映射依据（确定性启发式规则）",
                                fontSize = CueTypography.noteSize,
                                fontWeight = FontWeight.Bold,
                                color = CueColors.InkPrimary
                            )
                            report.basisLines.forEach { line ->
                                Text(
                                    text = "· $line",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }
                    }

                    CueTextField(
                        value = presetName,
                        onValueChange = { presetName = it.take(12) },
                        label = "配方预设名（≤ 12 字，留空用默认名）",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    CueSecondaryButton(
                        text = "另存为配方预设（其它项目可复用）",
                        onClick = { onSaveAsPreset(presetName) },
                        enabled = !busy,
                        icon = Icons.Outlined.BookmarkBorder,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "应用到当前项目（可回滚）",
                onClick = onApplyToProject,
                enabled = report != null && !busy
            )
        },
        dismissButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, enabled = !busy, status = CueStatus.NEUTRAL)
        }
    )
}

/** 提取特征卡：数值统计 + 风格标签 + 引擎来源标注。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReferenceFeatureSection(report: ReferenceStyleReport) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusMd,
        containerColor = CueColors.SurfaceMuted,
        contentPadding = 10.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "提取特征",
                    fontSize = CueTypography.noteSize,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.InkPrimary
                )
                CueTag(text = report.engineLabel, status = CueStatus.NEUTRAL, showDot = false)
            }
            FeatureRow("参考片时长", "${"%.1f".format(report.durationMs / 1000f)}s · 采样 ${report.frameSampleCount} 帧")
            FeatureRow(
                "镜头节奏",
                "${report.rhythm.shotCount} 镜 · 平均 ${"%.1f".format(report.rhythm.avgShotMs / 1000f)}s · 切点 ${"%.1f".format(report.rhythm.cutsPerMinute)}/分钟"
            )
            FeatureRow(
                "转场频率",
                "硬切 ${report.rhythm.hardCutCount} · 叠化 ${report.rhythm.dissolveCount}（占比 ${(report.rhythm.transitionRatio * 100).toInt()}%）"
            )
            FeatureRow(
                "主色 / 色温 / 明暗",
                "${report.color.toneLabel} · 亮度 ${report.color.meanLuma.toInt()} · 饱和 ${"%.2f".format(report.color.saturation)} · 对比 ${"%.2f".format(report.color.contrast)}"
            )
            FeatureRow("运镜倾向", report.motion.tendencyLabel)
            FeatureRow(
                "音频节拍",
                if (report.audio.hasAudio) {
                    if (report.audio.bpm > 0) {
                        "BPM ${report.audio.bpm} · 节拍密度 ${"%.1f".format(report.audio.beatsPerMinute)}/分钟（${report.audio.beatCount} 拍）"
                    } else {
                        "有音轨但未检出稳定节拍（${report.audio.beatCount} 拍）"
                    }
                } else {
                    "无音轨（按画面节奏推断配乐）"
                }
            )
            if (report.recipe.styleTags.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    report.recipe.styleTags.forEach { tag ->
                        CueTag(text = tag, status = CueStatus.INFO, showDot = false)
                    }
                }
                Text(
                    text = "标签来源：${report.recipe.tagSource}",
                    fontSize = CueTypography.noteSize,
                    color = CueColors.InkSecondary
                )
            }
        }
    }
}

@Composable
private fun FeatureRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = CueTypography.noteSize,
            color = CueColors.InkSecondary,
            modifier = Modifier.weight(0.36f)
        )
        Text(
            text = value,
            fontSize = CueTypography.noteSize,
            lineHeight = CueTypography.noteLine,
            color = CueColors.InkPrimary,
            modifier = Modifier.weight(0.64f)
        )
    }
}

/** 映射参数卡（全部可编辑，选择即更新配方）。 */
@Composable
private fun ReferenceRecipeSection(
    recipe: ReferenceStyleRecipe,
    onUpdateRecipe: (ReferenceStyleRecipe) -> Unit
) {
    StudioCard(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = CueDimens.radiusMd,
        containerColor = CueColors.SurfaceMuted,
        contentPadding = 10.dp
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "映射参数（可编辑）",
                fontSize = CueTypography.noteSize,
                fontWeight = FontWeight.Bold,
                color = CueColors.InkPrimary
            )

            Text("建议单镜头时长", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            val shotOptions = (listOf(1500L, 2500L, 4000L, 6000L) + recipe.suggestedShotMs).distinct().sorted()
            CueChoiceChips(
                options = shotOptions,
                selected = recipe.suggestedShotMs,
                onSelect = { onUpdateRecipe(recipe.copy(suggestedShotMs = it)) },
                label = { "${"%.1f".format(it / 1000f)}s" },
                modifier = Modifier.fillMaxWidth()
            )

            Text("调色 LUT", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            CueChoiceChips(
                options = ColorLutPreset.entries,
                selected = ColorLutPreset.fromNameSafe(recipe.colorLut),
                onSelect = { onUpdateRecipe(recipe.copy(colorLut = it.name)) },
                label = { it.displayName },
                modifier = Modifier.fillMaxWidth()
            )

            Text("转场倾向（应用到未锁定片段）", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            CueChoiceChips(
                options = ClipTransition.entries,
                selected = ClipTransition.fromNameSafe(recipe.transition),
                onSelect = { onUpdateRecipe(recipe.copy(transition = it.name)) },
                label = { it.displayName },
                modifier = Modifier.fillMaxWidth()
            )

            Text("配乐 BGM / BPM", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            CueChoiceChips(
                options = BgmTrack.entries,
                selected = BgmTrack.fromNameSafe(recipe.bgmTrack),
                onSelect = { onUpdateRecipe(recipe.copy(bgmTrack = it.name)) },
                label = { if (it.bpm > 0) "${it.displayName} ${it.bpm}" else it.displayName },
                modifier = Modifier.fillMaxWidth()
            )

            Text("字幕风格", fontSize = CueTypography.noteSize, color = CueColors.InkSecondary)
            CueChoiceChips(
                options = SubtitleStylePreset.entries,
                selected = SubtitleStylePreset.fromNameSafe(recipe.subtitleStyle),
                onSelect = { onUpdateRecipe(recipe.copy(subtitleStyle = it.name)) },
                label = { it.displayName },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
