package com.cuelens.app.ui.screens

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cuelens.app.cloud.TelemetryCsvExporter
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.TelemetryRecordEntity
import com.cuelens.app.model.ClipTranscript
import com.cuelens.app.model.LanRelayState
import com.cuelens.app.model.WordToken
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueSecondaryButton
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import java.util.Locale

/**
 * 端云协同量化监控面板（P1-5）：展示带宽节省率、端侧延迟、云端延迟与 CSV 实验报告导出。
 */
@Composable
fun TelemetryDashboardDialog(
    records: List<TelemetryRecordEntity>,
    projects: List<ProjectEntity> = emptyList(),
    allClips: List<ClipEntity> = emptyList(),
    exportedCsvPath: String?,
    onExportCsv: () -> Unit,
    onClearRecords: () -> Unit,
    onCreateShareIntent: (path: String, mimeType: String) -> Intent?,
    onDismiss: () -> Unit,
    benchmarkReport: com.cuelens.app.benchmark.BenchmarkReport? = null,
    isRunningBenchmark: Boolean = false,
    benchmarkProgressText: String = "",
    benchmarkMdPath: String? = null,
    onRunBenchmark: () -> Unit = {},
    onExportBenchmarkMd: () -> Unit = {}
) {
    val context = LocalContext.current
    val evalSummary = remember(projects, allClips, records) {
        TelemetryCsvExporter.computeEvaluationSummary(projects, allClips, records)
    }
    val hasRecords = records.isNotEmpty()
    val totalRawBytes = records.sumOf { it.rawVideoBytes }
    val totalCloudBytes = records.sumOf { it.cloudPayloadBytes }
    val avgSavedPct = evalSummary.avgBandwidthSavedPercent
    val p50EdgeMs = evalSummary.p50EdgeMs
    val p95EdgeMs = evalSummary.p95EdgeMs
    val cloudRecords = records.filter { it.cloudLatencyMs > 0L }
    val avgCloudMs = if (cloudRecords.isNotEmpty()) cloudRecords.map { it.cloudLatencyMs }.average().toLong() else 0L
    val totalSteps = records.sumOf { it.toolStepsCount }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CueDialogTitle(
                    title = "端云协同量化监控",
                    modifier = Modifier.weight(1f),
                    icon = Icons.Outlined.Assessment,
                    iconTint = CueColors.AccentBlue
                )
                if (records.isNotEmpty()) {
                    CueTextAction(text = "清空", onClick = onClearRecords, status = CueStatus.NEUTRAL)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "原片全程保留在本机端侧；仅提取紧凑 JSON 摘要上云，大幅节省移动网络带宽。",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary
                )

                com.cuelens.app.ui.components.BenchmarkLabCard(
                    report = benchmarkReport,
                    isRunning = isRunningBenchmark,
                    progressText = benchmarkProgressText,
                    exportedMdPath = benchmarkMdPath,
                    onRunBenchmark = onRunBenchmark,
                    onExportMarkdown = onExportBenchmarkMd,
                    onCreateShareIntent = onCreateShareIntent
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricBox(
                        label = "带宽节省（遥测实测）",
                        value = if (hasRecords) String.format(Locale.US, "%.2f%%", avgSavedPct) else "—",
                        accent = CueColors.AccentEmerald,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        label = "端侧 P50 / P95",
                        value = if (hasRecords) "${p50EdgeMs} / ${p95EdgeMs}ms" else "—",
                        accent = CueColors.AccentBlue,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricBox(
                        label = "云端均值",
                        value = when {
                            !hasRecords -> "—"
                            avgCloudMs > 0L -> "${avgCloudMs}ms"
                            else -> "纯离线（无云端耗时）"
                        },
                        accent = CueColors.InkPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        label = "累计工具步",
                        value = if (hasRecords) "$totalSteps 步" else "—",
                        accent = CueColors.AccentViolet,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricBox(
                        label = "拦截废片 (${evalSummary.interceptedLowQualityCount}/${evalSummary.totalCapturedCount})",
                        value = String.format(Locale.US, "%.1f%%", evalSummary.wasteRatePercent),
                        accent = CueColors.AccentAmber,
                        modifier = Modifier.weight(1f)
                    )
                    MetricBox(
                        label = "原声保留 / 平均制作耗时",
                        value = String.format(
                            Locale.US,
                            "%.0f%% / %s",
                            evalSummary.voiceRetainedPercent,
                            if (evalSummary.totalCreationSec > 0L) "${evalSummary.totalCreationSec}s" else "—"
                        ),
                        accent = CueColors.AccentEmerald,
                        modifier = Modifier.weight(1f)
                    )
                }

                // 端云体积对比条形图（原片字节 vs 上云字节）
                StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceMuted, cornerRadius = CueDimens.radiusMd, contentPadding = 10.dp) {
                    val rawMb = totalRawBytes / (1024f * 1024f)
                    val cloudKb = totalCloudBytes / 1024f
                    val cloudRatio = if (totalRawBytes > 0L) (totalCloudBytes.toFloat() / totalRawBytes.toFloat()).coerceIn(0.01f, 1f) else 0.01f
                    Text(
                        text = String.format(Locale.US, "传输体积对比：本地原片 %.2fMB vs 上云摘要 %.1fKB", rawMb, cloudKb),
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        fontWeight = CueTypography.emphasisWeight,
                        color = CueColors.InkPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val rawBarColor = CueColors.InkMuted.copy(alpha = 0.45f)
                    val cloudBarColor = CueColors.AccentEmerald
                    Canvas(modifier = Modifier.fillMaxWidth().height(22.dp)) {
                        drawRoundRect(
                            color = rawBarColor,
                            topLeft = Offset(0f, 0f),
                            size = Size(size.width, 8.dp.toPx())
                        )
                        drawRoundRect(
                            color = cloudBarColor,
                            topLeft = Offset(0f, 12.dp.toPx()),
                            size = Size((size.width * cloudRatio).coerceAtLeast(8.dp.toPx()), 8.dp.toPx())
                        )
                    }
                    Text("灰条=本地留存原片 · 绿条=仅传摘要上云", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                }

                if (records.isEmpty()) {
                    StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceMuted, contentPadding = 12.dp) {
                        Text(
                            text = "暂无实验记录，遥测相关指标暂显示「—」，不预估、不编造。执行一次「AI 一键剪辑」「离线编排」「导出 MP4」或「多机位对齐」后将自动采集实测数据。",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        records.take(12).forEach { rec ->
                            val saved = TelemetryCsvExporter.computeBandwidthSavedPercent(rec.rawVideoBytes, rec.cloudPayloadBytes)
                            StudioCard(modifier = Modifier.fillMaxWidth(), containerColor = CueColors.SurfaceSubtle, cornerRadius = CueDimens.radiusMd, contentPadding = 9.dp) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${rec.taskType} · ${rec.engineLabel}",
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        fontWeight = CueTypography.emphasisWeight,
                                        color = CueColors.InkPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = String.format(Locale.US, "省 %.1f%%", saved),
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        fontWeight = CueTypography.titleWeight,
                                        color = CueColors.AccentEmerald
                                    )
                                }
                                Text(
                                    text = "原片 ${rec.rawVideoBytes / 1024}KB / 云端 ${rec.cloudPayloadBytes}B · 端 ${rec.edgeLatencyMs}ms · 云 ${rec.cloudLatencyMs}ms",
                                    fontSize = CueTypography.noteSize,
                                    lineHeight = CueTypography.noteLine,
                                    color = CueColors.InkSecondary
                                )
                            }
                        }
                    }
                }

                exportedCsvPath?.let { path ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "已导出：${path.substringAfterLast('/')}",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.AccentEmerald,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            onCreateShareIntent(path, "text/csv")?.let { intent ->
                                runCatching { context.startActivity(Intent.createChooser(intent, "分享实验数据 CSV")) }
                            }
                        }) {
                            Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("分享 CSV", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.AccentBlue)
                        }
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(text = "导出实验 CSV", onClick = onExportCsv, icon = Icons.Outlined.Download)
        },
        dismissButton = {
            CueTextAction(text = "关闭", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

@Composable
private fun MetricBox(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(CueDimens.radiusMd))
            .background(CueColors.SurfaceMuted)
            .border(1.dp, CueColors.BorderHairline, RoundedCornerShape(CueDimens.radiusMd))
            .padding(10.dp)
    ) {
        Text(label, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
        Spacer(modifier = Modifier.height(2.dp))
        Text(value, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = CueTypography.titleWeight, color = accent)
    }
}

/**
 * 手机随拍 + 平板大屏局域网「拍剪接力」协同面板（P0-2）。
 * 底部附带「多机位自动对齐」入口卡：接力入库的同行伙伴机位素材可直接进入端侧音频对齐。
 */
@Composable
fun LanRelayDialog(
    state: LanRelayState,
    defaultAsReceiver: Boolean,
    clipCount: Int,
    onStartReceiver: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopRelay: () -> Unit,
    onPushClipsToHost: (host: String, port: Int) -> Unit,
    onDismiss: () -> Unit,
    multicamAligned: Boolean = false,
    multicamSummary: String = "当前项目启用片段 $clipCount 段；尚未做端侧音频对齐",
    onOpenMulticam: (() -> Unit)? = null
) {
    var relayTab by remember { mutableStateOf(if (defaultAsReceiver) 0 else 1) }
    var hostInput by remember { mutableStateOf("192.168.1.") }
    var portInput by remember { mutableStateOf("") }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "手机 ↔ 平板局域网接力",
                icon = Icons.Outlined.CastConnected,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "平板接收", 1 to "手机推流", 2 to "导演监看").forEach { (idx, title) ->
                        StudioPill(
                            onClick = { relayTab = idx },
                            modifier = Modifier.weight(1f),
                            containerColor = if (relayTab == idx) CueColors.InkPrimary else CueColors.SurfaceMuted,
                            borderColor = if (relayTab == idx) null else CueColors.BorderHairline,
                            horizontalPadding = 6.dp,
                            verticalPadding = 0.dp,
                            cornerRadius = CueDimens.radiusMd,
                            minHeight = CueDimens.buttonHeightCompact,
                            minTouchTarget = true
                        ) {
                            Text(
                                title,
                                fontSize = CueTypography.captionSize,
                                lineHeight = CueTypography.captionLine,
                                fontWeight = CueTypography.emphasisWeight,
                                color = if (relayTab == idx) CueColors.OnInkPrimary else CueColors.InkPrimary,
                                maxLines = 1
                            )
                        }
                    }
                }

                if (relayTab == 2) {
                    com.cuelens.app.ui.components.DirectorMonitorPanel(
                        discoveredPeers = state.discoveredPeers,
                        onStartDiscovery = onStartDiscovery
                    )
                } else {
                StudioCard(
                    modifier = Modifier.fillMaxWidth(),
                    containerColor = CueColors.SurfaceMuted,
                    cornerRadius = CueDimens.radiusLg,
                    contentPadding = CueDimens.spaceMd
                ) {
                    Text(state.statusMessage, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkPrimary)
                    if (state.localAddress.isNotBlank() && state.isReceiving) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "本机接力地址：${state.localAddress}",
                            fontSize = CueTypography.captionSize,
                            lineHeight = CueTypography.captionLine,
                            fontWeight = CueTypography.emphasisWeight,
                            color = CueColors.AccentBlue
                        )
                    }
                }

                if (relayTab == 0) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CuePrimaryButton(
                            text = if (state.isReceiving) "重启监听" else "开启平板接收端",
                            onClick = onStartReceiver,
                            modifier = Modifier.weight(1f)
                        )
                        if (state.isReceiving) {
                            CueSecondaryButton(text = "停止", onClick = onStopRelay)
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("发现同 Wi-Fi 设备 (${state.discoveredPeers.size})", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.InkPrimary)
                        TextButton(onClick = onStartDiscovery) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("扫描 NSD", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, color = CueColors.AccentBlue, fontWeight = CueTypography.emphasisWeight)
                        }
                    }

                    state.discoveredPeers.forEach { peer ->
                        StudioCard(
                            modifier = Modifier.fillMaxWidth(),
                            cornerRadius = CueDimens.radiusMd,
                            contentPadding = 10.dp,
                            onClick = {
                                hostInput = peer.host
                                portInput = peer.port.toString()
                            }
                        ) {
                            Text("${peer.serviceName} (${peer.host}:${peer.port})", fontSize = CueTypography.captionSize, lineHeight = CueTypography.captionLine, fontWeight = FontWeight.Medium, color = CueColors.InkPrimary)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CueTextField(
                            value = hostInput,
                            onValueChange = { hostInput = it },
                            label = "平板 IP",
                            singleLine = true,
                            modifier = Modifier.weight(1.4f)
                        )
                        CueTextField(
                            value = portInput,
                            onValueChange = { portInput = it.filter { ch -> ch.isDigit() } },
                            label = "端口",
                            singleLine = true,
                            modifier = Modifier.weight(0.9f)
                        )
                    }

                    CuePrimaryButton(
                        text = "直传当前 $clipCount 段原片至平板",
                        onClick = {
                            val p = portInput.toIntOrNull() ?: 0
                            if (hostInput.isNotBlank() && p > 0) {
                                onPushClipsToHost(hostInput.trim(), p)
                            }
                        },
                        enabled = clipCount > 0 && hostInput.isNotBlank() && (portInput.toIntOrNull() ?: 0) > 0,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                }

                // 多机位自动对齐入口：在现有接力入口内直达端侧音频对齐（启发式）
                onOpenMulticam?.let { open ->
                    MulticamRelayEntryCard(
                        aligned = multicamAligned,
                        summary = multicamSummary,
                        clipCount = clipCount,
                        onOpenMulticam = open
                    )
                }
            }
        },
        confirmButton = {
            CueTextAction(text = "完成", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}

/**
 * 词级时间戳智能口播删词弹窗（P1-4）：点击词汇即可删词/去口癖并联动收紧裁剪区间。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WordTranscriptDialog(
    clip: ClipEntity,
    transcript: ClipTranscript?,
    isLoading: Boolean,
    onApplyEdits: (ClipEntity, List<WordToken>) -> Unit,
    onDismiss: () -> Unit
) {
    val editableTokens = remember(transcript) {
        mutableStateListOf<WordToken>().apply {
            transcript?.tokens?.let { addAll(it) }
        }
    }

    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "文字编辑级 · 口播去重删词",
                subtitle = transcript?.engineLabel,
                icon = Icons.Outlined.Subtitles,
                iconTint = CueColors.AccentBlue
            )
        },
        text = {
            if (isLoading || transcript == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = CueColors.AccentBlue)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text("正在生成词级口播时间戳...", fontSize = CueTypography.bodySize, lineHeight = CueTypography.bodyLine, color = CueColors.InkSecondary)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "红框词为自动识别的「口癖/水词/重复词」。点按任意词块切换删除状态：",
                        fontSize = CueTypography.noteSize,
                        lineHeight = CueTypography.noteLine,
                        color = CueColors.InkSecondary
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CueSecondaryButton(
                            text = "一键删口癖",
                            onClick = {
                                for (i in editableTokens.indices) {
                                    val t = editableTokens[i]
                                    if (t.isFiller || t.isStutter) {
                                        editableTokens[i] = t.copy(deleted = true)
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f),
                            icon = Icons.Outlined.AutoFixHigh,
                            compact = true
                        )
                        CueSecondaryButton(
                            text = "全部保留",
                            onClick = {
                                for (i in editableTokens.indices) {
                                    editableTokens[i] = editableTokens[i].copy(deleted = false)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            icon = Icons.Outlined.DeleteSweep,
                            compact = true
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .clip(RoundedCornerShape(CueDimens.radiusLg))
                            .background(CueColors.SurfaceMuted)
                            .padding(10.dp)
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            editableTokens.forEachIndexed { idx, tok ->
                                val isWarn = tok.isFiller || tok.isStutter
                                val bg = when {
                                    tok.deleted -> CueColors.SurfaceMuted
                                    isWarn -> CueColors.AccentCoralSoft
                                    else -> CueColors.CardSurface
                                }
                                val border = when {
                                    tok.deleted -> CueColors.BorderHairline
                                    isWarn -> CueColors.AccentCoral
                                    else -> CueColors.BorderHairline
                                }
                                // 词块触控热区 ≥ 44dp 高（FlowRow 内自动换行，避免窄屏挤压）
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 44.dp)
                                        .clip(RoundedCornerShape(CueDimens.radiusMd))
                                        .background(bg)
                                        .border(1.dp, border, RoundedCornerShape(CueDimens.radiusMd))
                                        .clickable {
                                            editableTokens[idx] = tok.copy(deleted = !tok.deleted)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${tok.text} (${String.format(Locale.US, "%.1fs", tok.startMs / 1000f)})",
                                        fontSize = CueTypography.noteSize,
                                        lineHeight = CueTypography.noteLine,
                                        color = when {
                                            tok.deleted -> CueColors.InkMuted
                                            isWarn -> if (CueColors.IsDark) CueColors.AccentCoral else CueColors.InkPrimary
                                            else -> CueColors.InkPrimary
                                        },
                                        textDecoration = if (tok.deleted) TextDecoration.LineThrough else null
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "应用删词与裁剪",
                onClick = { onApplyEdits(clip, editableTokens.toList()) },
                enabled = !isLoading && editableTokens.isNotEmpty()
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}
