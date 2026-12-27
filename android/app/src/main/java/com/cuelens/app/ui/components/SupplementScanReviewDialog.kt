package com.cuelens.app.ui.components

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.edge.ManualRedactionCodec
import com.cuelens.app.model.ManualRedactionRegion
import com.cuelens.app.privacy.SensitiveRedactionRules
import com.cuelens.app.replace.PictureReplacementEngine
import com.cuelens.app.replace.SupplementScanPhase
import com.cuelens.app.replace.SupplementScanRules
import com.cuelens.app.replace.SupplementScanUiState
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * R11 · 补充素材脱敏核对弹窗（换画面状态卡「人工核对 / 查看素材」与发布前检查「去处理」入口共用）：
 * - 展示目标补充素材的扫描状态、抽帧画面（可拖动时间点）与脱敏框叠加（红 = 自动敏感框，蓝 = 手动 / 模板框）；
 * - 逐条列出脱敏框，误报自动框可删除（只删该素材自己的框，手动 / 模板框保留）；
 * - 可原地扫描 / 重新扫描 / 取消 / 重试；完成后不自动导出，回到原换画面卡重新走导出与发布前检查；
 * - 只读 / 只操作目标素材，不改换画面关联、includeInEdit、时间线或其它素材。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SupplementScanReviewDialog(
    clip: ClipEntity,
    projectId: Long,
    scanState: SupplementScanUiState?,
    sensitiveRedactionEnabled: Boolean,
    onScan: (force: Boolean) -> Unit,
    onCancelScan: () -> Unit,
    onRemoveRegion: (regionId: String) -> Unit,
    onDismiss: () -> Unit
) {
    val regions = remember(clip.manualRedactRegionsJson) { ManualRedactionCodec.decode(clip.manualRedactRegionsJson) }
    val info = remember(clip.sensitiveScanJson) { SensitiveRedactionRules.decodeScanInfo(clip.sensitiveScanJson) }
    val autoRegions = remember(regions) { regions.filter { it.isAutoSensitive } }
    val manualRegions = remember(regions) { regions.filterNot { it.isAutoSensitive } }
    val fileReadable = SupplementScanRules.fileReadable(clip.filePath)
    val readiness = SupplementScanRules.readiness(
        activeProjectId = projectId,
        projectId = projectId,
        clip = clip,
        sensitiveRedactionEnabled = sensitiveRedactionEnabled
    )
    val verified = SupplementScanRules.isVerified(clip)
    val noFrameRecord = SupplementScanRules.hasNoFrameRecord(clip)
    val state = scanState?.takeIf { it.projectId == projectId }
    val running = state?.isRunning == true
    val startMs = clip.trimStartMs.coerceAtLeast(0L)
    val endMs = (if (clip.trimEndMs > 0L) clip.trimEndMs else clip.durationMs).coerceAtLeast(startMs + 1L)
    val sliderMax = (endMs - 1L).coerceAtLeast(startMs)
    var previewMs by remember(clip.id) { mutableStateOf(((startMs + endMs) / 2L).coerceIn(startMs, sliderMax)) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val maxDialogHeight = (LocalConfiguration.current.screenHeightDp * 0.9f).dp.coerceAtLeast(360.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = maxDialogHeight)
                .clip(RoundedCornerShape(24.dp))
                .background(CueColors.CardSurface)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "补充素材 #${clip.id} · 脱敏核对",
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = CueColors.InkPrimary
                    )
                    Text(
                        text = "补充片可以不在时间线上；这里只扫描 / 核对它自己的脱敏框，不改换画面关联、入剪状态或其它素材。",
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.InkSecondary
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "关闭脱敏核对", tint = CueColors.InkPrimary)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // ---- 状态 / 失败原因 ----
                when {
                    running -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = CueColors.AccentBlue
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "正在扫描补充素材 #${clip.id}：端侧离线抽帧做像素启发式分析（不联网、不含 OCR），可取消…",
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = CueColors.AccentBlue,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    state?.phase is SupplementScanPhase.Failed -> StatusLine(
                        text = "扫描失败：${(state.phase as SupplementScanPhase.Failed).message}",
                        color = CueColors.AccentCoralInk
                    )
                    state?.phase is SupplementScanPhase.Blocked -> StatusLine(
                        text = "无法扫描：${(state.phase as SupplementScanPhase.Blocked).message}",
                        color = CueColors.AccentCoralInk
                    )
                    state?.phase is SupplementScanPhase.Cancelled -> StatusLine(
                        text = "已取消扫描，结果未写入；需要时可重新点「扫描该素材」。",
                        color = CueColors.AccentBlue
                    )
                    noFrameRecord -> StatusLine(
                        text = "上次扫描未抽到有效画面帧（文件损坏或格式不支持），不能视作已通过；" +
                            "请重选补充素材或移除换画面；若已恢复 / 更换源文件，可点「重新扫描」。",
                        color = CueColors.AccentCoralInk
                    )
                    !sensitiveRedactionEnabled -> StatusLine(
                        text = "敏感信息脱敏已关闭：开启后才能扫描；关闭期间导出不要求补充片扫描，手动 / 模板框仍保留。",
                        color = CueColors.AccentBlue
                    )
                    !fileReadable -> StatusLine(
                        text = "补充素材 #${clip.id} 源文件缺失或为空，无法扫描与预览；请恢复文件、重选补充素材或移除换画面。",
                        color = CueColors.AccentCoralInk
                    )
                    verified -> StatusLine(
                        text = SupplementScanRules.scanSummary(clip, clip.id)
                            ?: "补充素材 #${clip.id} 已完成敏感信息扫描，请人工核对脱敏框。",
                        color = CueColors.InkPrimary
                    )
                    else -> StatusLine(
                        text = "补充素材 #${clip.id} 尚未完成敏感信息扫描：可以预览，但导出会被拦截。点下方「扫描该素材」原地扫描。",
                        color = CueColors.AccentBlue
                    )
                }

                // ---- 抽帧画面 + 脱敏框叠加 ----
                Text(
                    text = "抽帧画面与脱敏框（红框 = 自动敏感框，蓝框 = 手动 / 模板框；拖动下方滑块切换源时间点）",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                val frameState = rememberSupplementFrame(clip = clip, timeMs = previewMs, fileReadable = fileReadable)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF101216)),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        !fileReadable -> Text(
                            text = "无法预览：源文件缺失或不可读",
                            fontSize = 12.sp,
                            color = Color(0xFFB8BEC9)
                        )
                        frameState is SupplementFrameState.Loaded -> {
                            val frame = frameState.bitmap
                            Image(
                                bitmap = frame,
                                contentDescription = "补充素材 #${clip.id} 在 ${PictureReplacementEngine.fmt(previewMs)} 的画面",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                            val activeRegions = regions.filter { it.isActiveAt(previewMs) }
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val imgAspect = frame.width.toFloat() / frame.height.coerceAtLeast(1)
                                val boxAspect = size.width / size.height.coerceAtLeast(1f)
                                val drawW: Float
                                val drawH: Float
                                if (imgAspect > boxAspect) {
                                    drawW = size.width
                                    drawH = drawW / imgAspect
                                } else {
                                    drawH = size.height
                                    drawW = drawH * imgAspect
                                }
                                val left = (size.width - drawW) / 2f
                                val top = (size.height - drawH) / 2f
                                activeRegions.forEach { region ->
                                    val color = if (region.isAutoSensitive) Color(0xFFFF5252) else Color(0xFF40C4FF)
                                    drawRect(
                                        color = color,
                                        topLeft = Offset(left + region.leftNorm * drawW, top + region.topNorm * drawH),
                                        size = Size(region.widthNorm * drawW, region.heightNorm * drawH),
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                }
                            }
                        }
                        frameState is SupplementFrameState.Failed -> Text(
                            text = "无法预览该时间点画面（文件损坏或格式不支持）；仍可核对下方脱敏框清单与扫描结果。",
                            fontSize = 12.sp,
                            color = Color(0xFFB8BEC9)
                        )
                        else -> Text(
                            text = if (running) "正在扫描素材画面…" else "正在加载该时间点画面…",
                            fontSize = 12.sp,
                            color = Color(0xFFB8BEC9)
                        )
                    }
                }
                if (fileReadable) {
                    if (sliderMax > startMs) {
                        Slider(
                            value = previewMs.toFloat().coerceIn(startMs.toFloat(), sliderMax.toFloat()),
                            onValueChange = { previewMs = it.toLong().coerceIn(startMs, sliderMax) },
                            valueRange = startMs.toFloat()..sliderMax.toFloat(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        text = "预览位置：源 ${PictureReplacementEngine.fmt(previewMs)} / 有效范围 ${PictureReplacementEngine.fmt(startMs)}–${PictureReplacementEngine.fmt(endMs)}" +
                            "；当前时刻生效脱敏框 ${regions.count { it.isActiveAt(previewMs) }} 个",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = CueColors.InkSecondary
                    )
                }

                // ---- 脱敏框清单 ----
                Text(
                    text = "脱敏框清单：自动敏感框 ${autoRegions.size} 个 · 手动 / 模板框 ${manualRegions.size} 个（误报自动框可逐条删除，手动 / 模板框保留）",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CueColors.InkPrimary
                )
                if (regions.isEmpty()) {
                    Text(
                        text = when {
                            noFrameRecord -> "上次扫描未抽到有效画面帧，未生成脱敏框；不能视作已通过，请重选补充素材或移除换画面。"
                            info?.isScanned == true -> "该素材当前没有任何脱敏框：自动扫描未发现可信候选；若画面确有敏感信息，请改用其他已扫描素材或移除换画面。"
                            else -> "尚未扫描，暂无脱敏框。"
                        },
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = CueColors.InkSecondary
                    )
                } else {
                    regions.sortedWith(compareBy({ if (it.isAutoSensitive) 0 else 1 }, { it.startMs }, { it.id })).forEach { region ->
                        ReviewRegionRow(region = region, onRemove = { onRemoveRegion(region.id) })
                    }
                }
                Text(
                    text = "说明：端侧像素启发式不含 OCR / 文本识别，可能误报或漏检；删除误报框不会让已完成的扫描失效。" +
                        "本版补充素材不在时间线上，无法直接手绘补框——漏检请改用其他已扫描素材或移除换画面。" +
                        "扫描完成后请回到换画面卡重新点「导出」或发布前检查，不会自动导出。",
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    color = CueColors.InkSecondary
                )
            }

            // ---- 底部操作 ----
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when {
                    running -> CueTonalButton(
                        text = "取消扫描",
                        onClick = onCancelScan,
                        status = CueStatus.WARNING
                    )
                    readiness is SupplementScanRules.Readiness.Ready -> CuePrimaryButton(
                        text = if (state?.phase is SupplementScanPhase.Failed || state?.phase is SupplementScanPhase.Blocked || state?.phase is SupplementScanPhase.Cancelled) "重试扫描" else "扫描该素材",
                        onClick = { onScan(false) },
                        enabled = fileReadable && sensitiveRedactionEnabled
                    )
                    verified || noFrameRecord -> CueTonalButton(
                        text = "重新扫描",
                        onClick = { onScan(true) },
                        status = CueStatus.INFO,
                        enabled = fileReadable && sensitiveRedactionEnabled
                    )
                }
                CueSecondaryButton(
                    text = "关闭",
                    onClick = onDismiss,
                    compact = true
                )
            }
        }
    }
}

@Composable
private fun StatusLine(text: String, color: Color) {
    Text(
        text = text,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.Medium,
        color = color
    )
}

@Composable
private fun ReviewRegionRow(region: ManualRedactionRegion, onRemove: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CueColors.SurfaceMuted)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CueTag(
                text = region.originLabel(),
                status = if (region.isAutoSensitive) CueStatus.WARNING else CueStatus.INFO,
                showDot = false
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${region.timeLabel()} · 置信度 ${(region.confidence.coerceIn(0f, 1f) * 100f).roundToInt()}% · " +
                    "框 ${"%.2f".format(region.leftNorm)},${"%.2f".format(region.topNorm)}–${"%.2f".format(region.rightNorm)},${"%.2f".format(region.bottomNorm)}",
                fontSize = 11.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Medium,
                color = CueColors.InkPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (region.isAutoSensitive) {
                CueTextAction(text = "删除", onClick = onRemove, status = CueStatus.ERROR)
            }
        }
        if (region.note.isNotBlank()) {
            Text(
                text = region.note,
                fontSize = 10.sp,
                lineHeight = 14.sp,
                color = CueColors.InkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 单帧预览状态：区分「加载中」与「加载失败」，避免损坏文件永远显示加载中。 */
private sealed interface SupplementFrameState {
    data object Loading : SupplementFrameState
    data object Failed : SupplementFrameState
    data class Loaded(val bitmap: ImageBitmap) : SupplementFrameState
}

/**
 * 读取补充素材某一源时间点的单帧（后台线程；文件损坏 / 解码失败返回 [SupplementFrameState.Failed]）。
 * 只读目标素材自己的文件，不写任何数据。
 */
@Composable
private fun rememberSupplementFrame(clip: ClipEntity, timeMs: Long, fileReadable: Boolean): SupplementFrameState {
    val frameState by produceState<SupplementFrameState>(
        initialValue = SupplementFrameState.Loading,
        key1 = clip.filePath,
        key2 = timeMs,
        key3 = fileReadable
    ) {
        value = SupplementFrameState.Loading
        if (!fileReadable) {
            value = SupplementFrameState.Failed
            return@produceState
        }
        delay(140)
        value = withContext(Dispatchers.IO) {
            val bitmap = runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(clip.filePath)
                    val raw = retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(timeMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    if (raw == null) {
                        null
                    } else {
                        val targetW = 640
                        val scaled = if (raw.width > targetW) {
                            val h = (raw.height.toLong() * targetW / raw.width).toInt().coerceAtLeast(1)
                            Bitmap.createScaledBitmap(raw, targetW, h, true)
                        } else {
                            raw
                        }
                        if (scaled !== raw) raw.recycle()
                        scaled.asImageBitmap()
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
            if (bitmap == null) SupplementFrameState.Failed else SupplementFrameState.Loaded(bitmap)
        }
    }
    return frameState
}
