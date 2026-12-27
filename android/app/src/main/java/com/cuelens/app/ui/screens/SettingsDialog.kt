package com.cuelens.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.audio.EdgeAsrDownloadProgress
import com.cuelens.app.audio.EdgeAsrModelManager
import com.cuelens.app.audio.EdgeAsrModelPreset
import com.cuelens.app.audio.EdgeOfflineAsrEngine
import com.cuelens.app.cloud.LiveDirectorVlmClient
import com.cuelens.app.edge.narrative.EdgeNarrativeAndroid
import com.cuelens.app.edge.narrative.EdgeNarrativeCapabilityProbe
import com.cuelens.app.edge.narrative.EdgeNarrativeDownloadProgress
import com.cuelens.app.edge.narrative.EdgeNarrativeModelCatalog
import com.cuelens.app.edge.narrative.EdgeNarrativeModelManager
import com.cuelens.app.edge.narrative.EdgeNarrativeModelPreset
import com.cuelens.app.edge.narrative.EdgeNarrativeModelState
import com.cuelens.app.model.ThemeMode
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.styledna.StyleDnaOverrides
import com.cuelens.app.styledna.StyleDnaProfile
import com.cuelens.app.ui.components.StyleDnaCard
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
import com.cuelens.app.ui.components.CueTonalButton
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun SettingsDialog(
    initialConfig: VlmConfig,
    onSave: (VlmConfig) -> Unit,
    onDismiss: () -> Unit,
    onOpenFeedbackPanel: () -> Unit = {},
    onResetPrivacyConsents: () -> Unit = {},
    onOpenPrivacyDataManager: () -> Unit = {},
    styleDnaProfile: StyleDnaProfile? = null,
    onUpdateStyleDnaOverrides: (StyleDnaOverrides) -> Unit = {},
    onClearStyleDna: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(initialConfig.baseUrl) }
    var apiKey by remember { mutableStateOf(initialConfig.apiKey) }
    var model by remember { mutableStateOf(initialConfig.model) }
    var earphoneHints by remember { mutableStateOf(initialConfig.earphoneHintsEnabled) }
    var aiDisclosure by remember { mutableStateOf(initialConfig.aiDisclosureEnabled) }
    var themeMode by remember { mutableStateOf(initialConfig.themeMode) }
    var aiLiveDirector by remember { mutableStateOf(initialConfig.aiLiveDirectorEnabled) }
    var voiceEnhanceDsp by remember { mutableStateOf(initialConfig.voiceEnhanceDspEnabled) }
    var soundHighlight by remember { mutableStateOf(initialConfig.soundHighlightEnabled) }
    var sensitiveRedaction by remember { mutableStateOf(initialConfig.sensitiveRedactionEnabled) }
    var voiceCommand by remember { mutableStateOf(initialConfig.voiceCommandEnabled) }
    var edgeNarrativeEnabled by remember { mutableStateOf(initialConfig.edgeNarrativeModelEnabled) }

    var edgeModelRefresh by remember { mutableIntStateOf(0) }
    var edgeDownloadProgress by remember { mutableStateOf<EdgeNarrativeDownloadProgress?>(null) }
    var edgeModelMessage by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    val edgeStore = remember(context) { EdgeNarrativeAndroid.store(context) }
    val edgeImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            edgeModelMessage = null
            scope.launch {
                val res = withContext(Dispatchers.IO) { EdgeNarrativeModelManager.importFromUri(context, uri) }
                edgeModelRefresh++
                edgeModelMessage = if (res.isSuccess) {
                    val m = res.getOrNull()
                    true to "已导入并校验：${m?.displayName ?: "自定义 GGUF"}（${m?.bytes?.let { EdgeNarrativeModelCatalog.formatMb(it) } ?: "?"}MB，仅本地保存；当前构建未集成推理运行时，暂不会被执行）"
                } else {
                    false to "导入失败：${res.exceptionOrNull()?.message ?: "未知错误"}"
                }
            }
        }
    }

    var testingConnection by remember { mutableStateOf(false) }
    var showApiKey by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var modelRefreshTick by remember { mutableIntStateOf(0) }
    var downloadingProgress by remember { mutableStateOf<EdgeAsrDownloadProgress?>(null) }
    var edgeDownloadError by remember { mutableStateOf<String?>(null) }

    fun draftConfig(): VlmConfig = VlmConfig(
        baseUrl = baseUrl,
        apiKey = apiKey,
        model = model,
        earphoneHintsEnabled = earphoneHints,
        aiDisclosureEnabled = aiDisclosure,
        themeMode = themeMode,
        aiLiveDirectorEnabled = aiLiveDirector,
        voiceEnhanceDspEnabled = voiceEnhanceDsp,
        soundHighlightEnabled = soundHighlight,
        sensitiveRedactionEnabled = sensitiveRedaction,
        voiceCommandEnabled = voiceCommand,
        edgeNarrativeModelEnabled = edgeNarrativeEnabled
    )

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = { CueDialogTitle(title = "外观、端云协同与 AI 配置") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SettingsGroupLabel("外观模式")
                CueChoiceChips(
                    options = ThemeMode.entries,
                    selected = themeMode,
                    onSelect = { themeMode = it },
                    label = { it.displayName },
                    columns = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "API Key 通过系统 Android Keystore（AES-256-GCM）加密保存于本机私有存储（设备 Keystore 不可用时自动降级并如实标注）。配置后解锁实时看图导演与视觉 AI 精剪。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )
                CueTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it; testResult = null },
                    label = "OpenAI 兼容 Base URL",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                CueTextField(
                    value = model,
                    onValueChange = { model = it; testResult = null },
                    label = "多模态视觉模型名 (如 glm-4v-flash)",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                CueTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it; testResult = null },
                    label = "API Key (可选)",
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showApiKey = !showApiKey }) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = if (showApiKey) "隐藏 API Key" else "显示 API Key",
                                tint = CueColors.InkSecondary
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                CueSecondaryButton(
                    text = if (testingConnection) "正在探测模型连通性..." else "测试 AI 连通性",
                    onClick = {
                        if (!testingConnection) {
                            testingConnection = true
                            testResult = null
                            val cfg = draftConfig()
                            scope.launch {
                                testResult = LiveDirectorVlmClient.testConnection(cfg)
                                testingConnection = false
                            }
                        }
                    },
                    enabled = !testingConnection,
                    icon = Icons.Outlined.CloudSync,
                    modifier = Modifier.fillMaxWidth()
                )

                testResult?.let { (ok, msg) ->
                    CueStatusBanner(message = msg, status = if (ok) CueStatus.SUCCESS else CueStatus.ERROR)
                }

                CueSwitchRow(
                    title = "拍摄现场 AI 实时看图导演",
                    subtitle = "随取景变化自动给出机位、光线与下一镜建议",
                    checked = aiLiveDirector,
                    onCheckedChange = { aiLiveDirector = it }
                )
                CueSwitchRow(
                    title = "耳机/TTS 缺口轻提示",
                    checked = earphoneHints,
                    onCheckedChange = { earphoneHints = it }
                )
                CueSwitchRow(
                    title = "导出保留 AI 辅助声明",
                    checked = aiDisclosure,
                    onCheckedChange = { aiDisclosure = it }
                )

                Spacer(modifier = Modifier.height(4.dp))
                SettingsGroupLabel("音频处理（端侧离线）")
                CueSwitchRow(
                    title = "端侧基础降噪(DSP)",
                    subtitle = "默认关闭。对含人声 / 口述的片段原声与配音做高通 + 噪音底估计 + 平滑门限处理，改善现场口播与成片原声；纯规则 DSP，非 AI 模型，离线运行，可随时关闭。",
                    checked = voiceEnhanceDsp,
                    onCheckedChange = { voiceEnhanceDsp = it }
                )
                CueSwitchRow(
                    title = "端侧声音高光打点（启发式）",
                    subtitle = "默认开启。对当前时间线片段音轨做纯 Kotlin 规则 DSP 分析（笑声 / 掌声 / 欢呼 / 碰杯·碗筷 / 环境突变），在时间线与片段上打高光点并作为 AI 粗剪参考；不含 AI 模型，规则分不代表准确率，离线运行、不上传音频；关闭后隐藏全部高光标记且不纳入 AI 参考（已保存结果保留）。",
                    checked = soundHighlight,
                    onCheckedChange = { soundHighlight = it }
                )
                CueSwitchRow(
                    title = "语音口令免触打点 / 锁定槽位（端侧离线）",
                    subtitle = "默认开启。取景页用内置端侧离线 ASR 做 16kHz 短窗关键词匹配：录像中喊「记住这个 / 高光 / 咔」免触打高光点，待机或录像中喊「锁定槽位」锁定 / 解锁当前槽位；关键词可在取景页「口令设置」中修改。" +
                        "录像中与 CameraX 同应用共享麦克风，说场记 / 录像切换时自动暂停；全程离线、不保存不上传音频，匹配置信度为规则分非模型概率、可能受同音词或噪声影响；关闭后立即停止采集并释放麦克风。",
                    checked = voiceCommand,
                    onCheckedChange = { voiceCommand = it }
                )

                Spacer(modifier = Modifier.height(4.dp))
                SettingsGroupLabel("隐私脱敏（端侧离线）")
                CueSwitchRow(
                    title = "敏感信息脱敏（车牌 / 门牌地址 / 证件 / 屏幕通知）",
                    subtitle = "默认开启。在自动路人脱敏与手动打码框之外，用纯 Kotlin 像素启发式（颜色 / 矩形几何 / 边缘密度 / 文本行周期）识别疑似车牌、门牌 / 地址文本、证件、手机屏幕通知 / 聊天界面，" +
                        "自动生成马赛克框并进入预览与导出；不含 OCR / 文本识别模型（离线探测不可用，读不出具体文字），可能误报或漏检，请人工核对，误报可删、漏检用四类模板框或手绘框补打。" +
                        "纯本机处理、不上传画面帧；关闭后自动框不参与预览与导出，手动 / 模板框保留，可在剪辑台「敏感信息脱敏」卡片重新开启。",
                    checked = sensitiveRedaction,
                    onCheckedChange = { sensitiveRedaction = it }
                )

                Spacer(modifier = Modifier.height(4.dp))
                val installedAsr = remember(modelRefreshTick, context) {
                    EdgeAsrModelManager.getInstalledModel(context)
                }
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceSubtle,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "端侧离线语音听写引擎 (Sherpa-ONNX INT8)",
                            fontSize = CueTypography.cardTitleSize,
                            lineHeight = CueTypography.cardTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = if (installedAsr != null) {
                                "已就绪：${installedAsr.preset.displayName}（本地 0 流量听写原话，兼容任意云端模型双语翻译）"
                            } else {
                                "未安装：下载后可在手机离线听清视频原话，再配合任意云端 AI 精准出中英双语字幕。"
                            },
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )

                        EdgeAsrModelPreset.entries.forEach { preset ->
                            val isInstalled = remember(modelRefreshTick, context, preset) {
                                EdgeAsrModelManager.isModelInstalled(context, preset)
                            }
                            val isDownloadingThis = downloadingProgress?.preset == preset
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = preset.displayName,
                                        fontSize = CueTypography.captionSize,
                                        lineHeight = CueTypography.captionLine,
                                        fontWeight = CueTypography.emphasisWeight,
                                        color = CueColors.InkPrimary
                                    )
                                    Text(
                                        text = preset.badgeText,
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        color = CueColors.InkSecondary
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                if (isInstalled) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CueTag(
                                            text = if (preset.isBundled) "内置已就绪" else "已就绪",
                                            status = CueStatus.SUCCESS
                                        )
                                        if (!preset.isBundled) {
                                            CueTextAction(
                                                text = "删除",
                                                onClick = {
                                                    EdgeOfflineAsrEngine.releaseRecognizer()
                                                    EdgeAsrModelManager.deleteModel(context, preset)
                                                    modelRefreshTick++
                                                },
                                                status = CueStatus.ERROR
                                            )
                                        }
                                    }
                                } else {
                                    CueTonalButton(
                                        text = if (isDownloadingThis) "下载中" else "一键下载",
                                        onClick = {
                                            edgeDownloadError = null
                                            downloadingProgress = EdgeAsrDownloadProgress(
                                                preset = preset,
                                                percent = 0,
                                                downloadedMb = 0f,
                                                totalMb = preset.approxSizeMb.toFloat(),
                                                stageLabel = "连接镜像"
                                            )
                                            scope.launch {
                                                val res = withContext(Dispatchers.IO) {
                                                    EdgeAsrModelManager.downloadModel(context, preset) { prog ->
                                                        scope.launch { downloadingProgress = prog }
                                                    }
                                                }
                                                downloadingProgress = null
                                                if (res.isSuccess) {
                                                    modelRefreshTick++
                                                } else {
                                                    edgeDownloadError = "下载失败：${res.exceptionOrNull()?.message ?: "请检查网络"}"
                                                }
                                            }
                                        },
                                        status = CueStatus.INFO,
                                        enabled = downloadingProgress == null
                                    )
                                }
                            }
                        }

                        downloadingProgress?.let { prog ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                LinearProgressIndicator(
                                    progress = { (prog.percent / 100f).coerceIn(0f, 1f) },modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = CueColors.AccentBlue,
                                    trackColor = CueColors.SurfaceMuted
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "正在下载 %s：%.1f / %.1f MB (%d%%)",
                                        prog.stageLabel,
                                        prog.downloadedMb,
                                        prog.totalMb,
                                        prog.percent
                                    ),
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }

                        edgeDownloadError?.let { errMsg ->
                            CueStatusBanner(message = errMsg, status = CueStatus.ERROR)
                        }
                    }
                }

                // 端侧小模型 · 离线叙事规划：可插拔提供器 + 模型管理（下载/导入/校验/删除）+ 诚实边界标注
                Spacer(modifier = Modifier.height(4.dp))
                SettingsGroupLabel("端侧小模型 · 离线叙事规划（可选）")
                CueSwitchRow(
                    title = "离线编排优先尝试端侧小模型",
                    subtitle = "默认开启。无 Key 执行整片离线编排时，若已下载/导入 0.5B–1.5B 量化小模型且端侧推理运行时可用，" +
                        "则由小模型生成分镜/叙事方案、口播要点与字幕文案；输出严格校验 JSON 协议，失败或不可用时自动回退现有端侧规则。" +
                        "当前安装包未集成端侧推理运行时，开启也会如实回退并标注「未使用端侧小模型」。",
                    checked = edgeNarrativeEnabled,
                    onCheckedChange = { edgeNarrativeEnabled = it }
                )
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceSubtle,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (EdgeNarrativeCapabilityProbe.RUNTIME_INTEGRATED) {
                                    "端侧小模型离线叙事规划（可插拔）"
                                } else {
                                    "端侧小模型离线叙事规划（可选下载/导入 · 运行时未集成）"
                                },
                                fontSize = CueTypography.cardTitleSize,
                                lineHeight = CueTypography.cardTitleLine,
                                fontWeight = CueTypography.titleWeight,
                                color = CueColors.InkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            CueTag(
                                text = if (EdgeNarrativeCapabilityProbe.RUNTIME_INTEGRATED) "运行时已集成" else "运行时未集成",
                                status = if (EdgeNarrativeCapabilityProbe.RUNTIME_INTEGRATED) CueStatus.SUCCESS else CueStatus.NEUTRAL
                            )
                        }
                        CueStatusBanner(
                            message = EdgeNarrativeCapabilityProbe.RUNTIME_STATUS_TEXT,
                            status = CueStatus.INFO
                        )
                        Text(
                            text = "可选模型（Qwen2.5 官方 GGUF 量化，Apache-2.0，不随安装包分发）：下载或导入后仅保存在应用私有目录，校验 SHA-256 后可删除；" +
                                "桌面端（llama.cpp）已实测下列时延与内存，手机端尚未实测，不作为端侧性能承诺。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )

                        EdgeNarrativeModelPreset.entries.forEach { preset ->
                            val status = remember(edgeModelRefresh, edgeStore, preset) { edgeStore.status(preset) }
                            val downloadingThis = edgeDownloadProgress?.preset == preset
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(CueColors.SurfaceMuted)
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = preset.displayName,
                                        fontSize = CueTypography.captionSize,
                                        lineHeight = CueTypography.captionLine,
                                        fontWeight = CueTypography.emphasisWeight,
                                        color = CueColors.InkPrimary
                                    )
                                    Text(
                                        text = preset.badgeText,
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        color = CueColors.InkSecondary
                                    )
                                    CueTag(
                                        text = status.state.label,
                                        status = when (status.state) {
                                            EdgeNarrativeModelState.READY -> CueStatus.SUCCESS
                                            EdgeNarrativeModelState.NEEDS_VERIFY -> CueStatus.WARNING
                                            EdgeNarrativeModelState.CORRUPT -> CueStatus.ERROR
                                            EdgeNarrativeModelState.NOT_INSTALLED -> CueStatus.NEUTRAL
                                        }
                                    )
                                }
                                Text(
                                    text = "许可：${preset.licenseName} · 上游：${preset.licenseUrl}",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                                Text(
                                    text = preset.desktopMeasuredHint,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                                Text(
                                    text = "SHA-256 ${preset.sha256.take(16)}… · 内存与性能提示：推理需约 ≥ ${preset.minFreeRamMb}MB 可用内存，下载/导入需 ≥ ${preset.minStorageMb}MB 存储；" +
                                        "本机 CPU 推理会占用约 ${preset.recommendedThreads} 线程并增加耗电与发热，建议充电时使用。",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                                Text(
                                    text = "本地状态：${status.detail}",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (status.state != EdgeNarrativeModelState.NOT_INSTALLED) {
                                        CueTextAction(
                                            text = "校验",
                                            status = CueStatus.INFO,
                                            onClick = {
                                                if (edgeDownloadProgress == null) {
                                                    edgeModelMessage = null
                                                    scope.launch {
                                                        val st = withContext(Dispatchers.IO) { EdgeNarrativeModelManager.verify(context, preset) }
                                                        edgeModelRefresh++
                                                        edgeModelMessage = (st.state == EdgeNarrativeModelState.READY) to "校验 ${preset.displayName}：${st.detail}"
                                                    }
                                                }
                                            }
                                        )
                                        CueTextAction(
                                            text = "删除",
                                            status = CueStatus.ERROR,
                                            onClick = {
                                                if (edgeDownloadProgress == null) {
                                                    EdgeNarrativeModelManager.delete(context, preset)
                                                    edgeModelRefresh++
                                                    edgeModelMessage = true to "已删除 ${preset.displayName}，释放本地存储"
                                                }
                                            }
                                        )
                                    }
                                    Spacer(modifier = Modifier.weight(1f))
                                    if (status.state == EdgeNarrativeModelState.NOT_INSTALLED || status.state == EdgeNarrativeModelState.CORRUPT) {
                                        CueTonalButton(
                                            text = when {
                                                downloadingThis -> "下载中"
                                                status.state == EdgeNarrativeModelState.CORRUPT -> "重新下载"
                                                else -> "一键下载"
                                            },
                                            status = CueStatus.INFO,
                                            enabled = edgeDownloadProgress == null,
                                            onClick = {
                                                edgeModelMessage = null
                                                edgeDownloadProgress = EdgeNarrativeDownloadProgress(
                                                    preset = preset,
                                                    percent = 0,
                                                    downloadedMb = 0f,
                                                    totalMb = preset.approxBytes / 1_048_576f,
                                                    stageLabel = "连接镜像"
                                                )
                                                scope.launch {
                                                    val res = withContext(Dispatchers.IO) {
                                                        EdgeNarrativeModelManager.downloadModel(context, preset) { prog ->
                                                            scope.launch { edgeDownloadProgress = prog }
                                                        }
                                                    }
                                                    edgeDownloadProgress = null
                                                    edgeModelRefresh++
                                                    edgeModelMessage = if (res.isSuccess) {
                                                        true to "已下载并校验 ${preset.displayName}（仅本地保存；当前构建未集成推理运行时，暂不会被执行）"
                                                    } else {
                                                        false to "下载失败：${res.exceptionOrNull()?.message ?: "请检查网络"}"
                                                    }
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        val customModel = remember(edgeModelRefresh, edgeStore) { edgeStore.customStatus() }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CueColors.SurfaceMuted)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "导入本地 GGUF（0.5B–1.5B 级量化模型，约 0.2–2.2GB）",
                                    fontSize = CueTypography.captionSize,
                                    lineHeight = CueTypography.captionLine,
                                    fontWeight = CueTypography.emphasisWeight,
                                    color = CueColors.InkPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (customModel != null) {
                                    CueTag(text = customModel.state.label, status = CueStatus.SUCCESS)
                                }
                            }
                            if (customModel != null) {
                                Text(
                                    text = "${customModel.displayName} · ${EdgeNarrativeModelCatalog.formatMb(customModel.bytes)}MB · 原文件名 ${customModel.originalName.ifBlank { "（未知）" }}",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkPrimary
                                )
                                Text(
                                    text = "SHA-256 ${customModel.sha256.take(16)}… · 许可由模型来源决定，请自行确认；${customModel.detail}",
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp,
                                    color = CueColors.InkSecondary
                                )
                            } else {
                                Text(
                                    text = "仅接受 .gguf 扩展名、文件头为 GGUF 魔数且体积在 200MB–2200MB 的量化模型；只做本地保存、SHA-256 校验与删除，不加载执行。",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                CueTonalButton(
                                    text = "选择 .gguf 文件导入",
                                    status = CueStatus.INFO,
                                    enabled = edgeDownloadProgress == null,
                                    onClick = {
                                        edgeModelMessage = null
                                        edgeImportLauncher.launch(arrayOf("*/*"))
                                    }
                                )
                                if (customModel != null) {
                                    CueTextAction(
                                        text = "删除导入模型",
                                        status = CueStatus.ERROR,
                                        onClick = {
                                            EdgeNarrativeModelManager.deleteCustom(context)
                                            edgeModelRefresh++
                                            edgeModelMessage = true to "已删除自定义导入的 GGUF 模型"
                                        }
                                    )
                                }
                            }
                        }

                        edgeDownloadProgress?.let { prog ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                LinearProgressIndicator(
                                    progress = { (prog.percent / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp)),
                                    color = CueColors.AccentBlue,
                                    trackColor = CueColors.SurfaceMuted
                                )
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "正在下载 %s：%.1f / %.1f MB (%d%%)",
                                        prog.stageLabel,
                                        prog.downloadedMb,
                                        prog.totalMb,
                                        prog.percent
                                    ),
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }

                        edgeModelMessage?.let { (ok, msg) ->
                            CueStatusBanner(message = msg, status = if (ok) CueStatus.SUCCESS else CueStatus.ERROR)
                        }
                        Text(
                            text = EdgeNarrativeCapabilityProbe.FUTURE_INTEGRATION_NOTE,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = CueColors.InkSecondary
                        )
                    }
                }

                // 个人创作风格档案（Style DNA，纯本机统计，非 AI 模型）
                if (styleDnaProfile != null) {
                    StyleDnaCard(
                        profile = styleDnaProfile,
                        onUpdateOverrides = onUpdateStyleDnaOverrides,
                        onClear = onClearStyleDna,
                        compact = false
                    )
                }

                // 隐私与数据管理：本机数据类别 / 云端数据流摘要 / 局部与全部清除
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceMuted,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "隐私与数据管理",
                                fontSize = CueTypography.cardTitleSize,
                                lineHeight = CueTypography.cardTitleLine,
                                fontWeight = CueTypography.titleWeight,
                                color = CueColors.InkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            CueTag(
                                text = if (apiKey.isNotBlank()) "Key 已配置" else "完全离线",
                                status = if (apiKey.isNotBlank()) CueStatus.INFO else CueStatus.SUCCESS
                            )
                        }
                        Text(
                            text = "查看本机存储的数据类别（项目与片段元数据、离线模型、反馈校准、授权审计日志、API Key 配置状态等）与云端数据流摘要（哪些操作上传什么、何时发生）；支持局部清除与全部本地数据清除。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        CueSecondaryButton(
                            text = "打开隐私与数据管理面板",
                            onClick = onOpenPrivacyDataManager,
                            icon = Icons.Outlined.PrivacyTip,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // 隐私安全访问状态与审计说明
                var privacyRefreshTick by remember { mutableIntStateOf(0) }
                val privacyLines = remember(privacyRefreshTick, context) {
                    PrivacyConsentStore.getAuditSummaryLines(context)
                }
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceMuted,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "隐私授权与本地处理审计",
                                fontSize = CueTypography.cardTitleSize,
                                lineHeight = CueTypography.cardTitleLine,
                                fontWeight = CueTypography.titleWeight,
                                color = CueColors.InkPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            CueTextAction(
                                text = "重置弹窗",
                                onClick = {
                                    PrivacyConsentStore.resetAllConsents(context)
                                    onResetPrivacyConsents()
                                    privacyRefreshTick++
                                },
                                status = CueStatus.INFO
                            )
                        }
                        privacyLines.forEach { line ->
                            Text(
                                text = line,
                                fontSize = CueTypography.noteSize,
                                lineHeight = CueTypography.noteLine,
                                color = CueColors.InkSecondary
                            )
                        }
                    }
                }

                // 体验反馈与评测入口：仅存本机、匿名导出，用于比赛「真实验证」证据收集
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceSubtle,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "体验反馈与评测（仅存本机 · 匿名）",
                            fontSize = CueTypography.cardTitleSize,
                            lineHeight = CueTypography.cardTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "记录结构化试用反馈、「CueLens vs 系统相机+通用剪辑」对照体验，以及任务卡 10 的真人试用匿名记录（耗时、完成、撤销、错误类别、候选命中/缺口/推荐/原意检查计数）。真人试用默认关闭、需单独同意；导出脱敏 CSV 与 Markdown 汇总，无数据写「待实测」，可查看、逐条删除与一键清除。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        CueSecondaryButton(
                            text = "打开体验反馈与评测面板",
                            onClick = onOpenFeedbackPanel,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                // 桌面小组件说明（Android 标准 AppWidget，适配 OPPO ColorOS 等桌面；不含专有 SDK）
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    cornerRadius = CueDimens.radiusLg,
                    containerColor = CueColors.SurfaceSubtle,
                    contentPadding = 12.dp
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "桌面小组件（5 款 · 适配 ColorOS 等桌面）",
                            fontSize = CueTypography.cardTitleSize,
                            lineHeight = CueTypography.cardTitleLine,
                            fontWeight = CueTypography.titleWeight,
                            color = CueColors.InkPrimary
                        )
                        Text(
                            text = "随拍工作台 · 项目进度 · 待补拍与事实 · 章节金句 · 遥测评测。添加路径：在桌面双指捏合或长按空白进入编辑态 → 点「+」或「插件 / 卡片」→ 选择「CueLens 随拍场记」下的组件 → 按提示选择外观 / 刷新策略 / 内容侧重。添加后在桌面长按组件可拖动调整 2×2、4×2、4×3 等尺寸，或长按选择编辑重新配置。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                        Text(
                            text = "全部内容来自本机真实工程数据，数据变化时自动刷新；基于 Android 标准 AppWidget 实现，未接入 OPPO 泛在小组件 / 速览卡片等专有 SDK，ColorOS 的负一屏 / 锁屏组件与系统级叠放由桌面决定。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "保存设置",
                onClick = {
                    onSave(draftConfig())
                    onDismiss()
                }
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

@Composable
private fun SettingsGroupLabel(text: String) {
    Text(
        text = text,
        fontSize = CueTypography.captionSize,
        lineHeight = CueTypography.captionLine,
        fontWeight = CueTypography.emphasisWeight,
        color = CueColors.InkSecondary
    )
}
