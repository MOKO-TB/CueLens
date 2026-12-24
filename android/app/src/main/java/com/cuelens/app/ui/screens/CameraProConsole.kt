package com.cuelens.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.PowerManager
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.MotionEvent
import android.view.Surface
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cuelens.app.audio.AudioBeatDetector
import com.cuelens.app.audio.EdgeAsrModelManager
import com.cuelens.app.audio.EdgeAsrModelPreset
import com.cuelens.app.audio.VoiceCueManager
import com.cuelens.app.command.VoiceCommandAction
import com.cuelens.app.command.VoiceCommandCaptureMode
import com.cuelens.app.command.VoiceCommandConfig
import com.cuelens.app.command.VoiceCommandListener
import com.cuelens.app.command.VoiceCommandListenerEvent
import com.cuelens.app.command.VoiceCommandMicInputs
import com.cuelens.app.command.VoiceCommandMicPolicy
import com.cuelens.app.command.VoiceCommandOutcome
import com.cuelens.app.command.VoiceCommandPreferences
import com.cuelens.app.command.VoiceCommandRuntime
import com.cuelens.app.command.VoiceCommandSource
import com.cuelens.app.command.VoiceCommandTargetResolver
import com.cuelens.app.command.VoiceSlotOption
import com.cuelens.app.camera.LightRadarEngine
import com.cuelens.app.camera.PreRollCheckEngine
import com.cuelens.app.autotag.VoiceAutoTagEngine
import com.cuelens.app.movement.CameraMovementEngine
import com.cuelens.app.movement.CorridorStatus
import com.cuelens.app.movement.MovementCoachState
import com.cuelens.app.movement.MovementSample
import com.cuelens.app.timelapse.CaptureTimelapseMode
import com.cuelens.app.timelapse.TimelapseEncoder
import com.cuelens.app.timelapse.TimelapseSessionState
import kotlinx.coroutines.launch
import com.cuelens.app.director.AudioOutputRoute
import com.cuelens.app.director.EarbudBlindAction
import com.cuelens.app.director.EarbudDirectorEngine
import com.cuelens.app.director.EarbudDirectorState
import com.cuelens.app.director.EarbudHardwareController
import com.cuelens.app.data.ClipEntity
import com.cuelens.app.data.ProjectEntity
import com.cuelens.app.data.ShotSlotEntity
import com.cuelens.app.edge.AdviceZone
import com.cuelens.app.edge.AiCameraAdviceEngine
import com.cuelens.app.edge.AiCameraMetricsWindow
import com.cuelens.app.edge.CameraCapabilities
import com.cuelens.app.edge.EdgeFrameAnalyzer
import com.cuelens.app.edge.vision.EdgeVisionAndroidLoader
import com.cuelens.app.edge.FramingCoachTracker
import com.cuelens.app.edge.ProCameraController
import com.cuelens.app.matchcut.MatchCutAndroidExtractor
import com.cuelens.app.matchcut.MatchCutEngine
import com.cuelens.app.matchcut.MatchCutExtraction
import com.cuelens.app.matchcut.MatchCutMode
import com.cuelens.app.matchcut.MatchCutUiState
import com.cuelens.app.teleprompter.TeleprompterController
import com.cuelens.app.teleprompter.TeleprompterPlacement
import com.cuelens.app.model.AiAdviceItem
import com.cuelens.app.model.AiCameraAdvice
import com.cuelens.app.model.CinemaFrameGuide
import com.cuelens.app.model.ColorLutPreset
import com.cuelens.app.model.FrameMetrics
import com.cuelens.app.model.FramingCoachInput
import com.cuelens.app.model.FramingCoachState
import com.cuelens.app.model.GapRadarState
import com.cuelens.app.model.LiveDirectorHint
import com.cuelens.app.model.ProCameraSettings
import com.cuelens.app.model.SceneTemplate
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.VlmConfig
import com.cuelens.app.ui.components.PrivacyAccessConsentDialog
import com.cuelens.app.ui.components.PrivacyAccessType
import com.cuelens.app.ui.components.PrivacyConsentStore
import com.cuelens.app.ui.components.CueAlertDialog
import com.cuelens.app.ui.components.CueDialogTitle
import com.cuelens.app.ui.components.CueLineIcons
import com.cuelens.app.ui.components.CuePrimaryButton
import com.cuelens.app.ui.components.CueStatusBanner
import com.cuelens.app.ui.components.CueTag
import com.cuelens.app.ui.components.CueTextAction
import com.cuelens.app.ui.components.CueTextField
import com.cuelens.app.ui.components.EarbudDirectorStatusBar
import com.cuelens.app.ui.components.EyeLineTeleprompterCard
import com.cuelens.app.ui.components.FalseColorLegendBar
import com.cuelens.app.ui.components.FramingCoachBar
import com.cuelens.app.ui.components.GhostMatchCutControlBar
import com.cuelens.app.ui.components.GhostMatchCutOverlay
import com.cuelens.app.ui.components.CameraMovementCoachHud
import com.cuelens.app.ui.components.LightRadarStrip
import com.cuelens.app.ui.components.MiniLumaHistogramHud
import com.cuelens.app.ui.components.PreRollCheckStrip
import com.cuelens.app.ui.components.TimelapseModeBar
import com.cuelens.app.ui.components.StudioCard
import com.cuelens.app.ui.components.StudioPill
import com.cuelens.app.ui.components.VoiceCommandFeedback
import com.cuelens.app.ui.components.VoiceCommandFeedbackBanner
import com.cuelens.app.ui.components.VoiceCommandFeedbackTone
import com.cuelens.app.ui.components.VoiceCommandSettingsDialog
import com.cuelens.app.ui.components.VoiceCommandStatusRow
import com.cuelens.app.ui.components.drawFramingCoachGuides
import com.cuelens.app.ui.theme.CueColors
import com.cuelens.app.ui.theme.CueDimens
import com.cuelens.app.ui.theme.CueStatus
import com.cuelens.app.ui.theme.CueTypography
import com.cuelens.app.util.VideoThumbnailBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

// Extracted verbatim from CameraCueScreen.kt for maintainability (zero behavior change).

internal sealed interface AiAdviceUiState {
    data object Preparing : AiAdviceUiState
    data class Ready(val advice: AiCameraAdvice) : AiAdviceUiState
}

/**
 * 配参建议卡（覆盖在取景框上）：逐项 before → after + 数值化依据，一键应用 / 恢复自动 / 取消。
 * 应用前不改动任何参数；点按卡片外遮罩等同取消。
 */
@Composable
internal fun AiCameraAdviceOverlay(
    state: AiAdviceUiState,
    sampleCount: Int,
    onApply: (AiCameraAdvice) -> Unit,
    onCancel: () -> Unit,
    onResetAuto: () -> Unit,
    modifier: Modifier = Modifier
) {
    val amber = Color(0xFFFBBF24)
    Box(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(onClick = onCancel),
        contentAlignment = Alignment.Center
    ) {
        StudioCard(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {},
            cornerRadius = CueDimens.radiusLg,
            containerColor = Color(0xF20F172A),
            borderColor = Color.White.copy(alpha = 0.18f),
            contentPadding = CueDimens.spaceMd
        ) {
            when (state) {
                AiAdviceUiState.Preparing -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = amber
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("正在聚合近 1.5 秒画面证据…", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text(
                                text = "已采样 $sampleCount 帧 · 中位数 + 滞回判定，保证同一画面结果一致",
                                fontSize = 10.sp,
                                color = Color.White.copy(alpha = 0.7f),
                                maxLines = 2
                            )
                        }
                        TextButton(onClick = onCancel) { Text("取消", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f)) }
                    }
                }

                is AiAdviceUiState.Ready -> {
                    val advice = state.advice
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = amber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("配参建议", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Spacer(modifier = Modifier.weight(1f))
                            AiAdviceZonePill(advice.lightingZone.label)
                            Spacer(modifier = Modifier.width(4.dp))
                            AiAdviceZonePill(advice.motionZone.label)
                        }
                        val windowSec = (advice.windowMs / 100f).toInt() / 10f
                        Text(
                            text = if (advice.sampleCount > 0) {
                                "近 ${advice.sampleCount} 帧 / ${windowSec}s 画面证据 · 一致性 ${advice.consistency}% · 端侧规则推导，无需联网"
                            } else {
                                "暂未获取到画面分析帧，以下为模板基线建议 · 端侧规则推导，无需联网"
                            },
                            fontSize = 10.sp,
                            color = Color.White.copy(alpha = 0.7f),
                            maxLines = 2
                        )
                        Text(
                            text = advice.evidenceSummary,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(Color.White.copy(alpha = 0.12f))
                        )
                        Column(
                            modifier = Modifier
                                .heightIn(max = 236.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            advice.items.forEach { item -> AiAdviceRow(item) }
                        }
                        if (advice.consistency in 1..49) {
                            Text(
                                text = "画面变化较大（一致性 ${advice.consistency}%），建议稳定后再配参；应用后若偏暗/偏亮可再次点按 AI 配参修正。",
                                fontSize = 10.sp,
                                color = amber,
                                maxLines = 2
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = { onApply(advice) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                                shape = RoundedCornerShape(CueDimens.radiusMd),
                                colors = ButtonDefaults.buttonColors(containerColor = amber, contentColor = Color(0xFF0F172A))
                            ) {
                                Text("一键应用", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onResetAuto,
                                modifier = Modifier.heightIn(min = 44.dp),
                                shape = RoundedCornerShape(CueDimens.radiusMd),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f))
                            ) {
                                Text("恢复自动", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(vertical = 4.dp)
                        ) {
                            Text("取消，保持当前参数", fontSize = 11.sp, color = Color.White.copy(alpha = 0.75f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AiAdviceZonePill(label: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(Color(0xFF1E293B))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(7.dp))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(label, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
    }
}

@Composable
internal fun AiAdviceRow(item: AiAdviceItem) {
    val amber = Color(0xFFFBBF24)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.width(54.dp)) {
            Text(item.label, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.65f), maxLines = 1)
            if (item.locked) {
                Icon(
                    imageVector = Icons.Outlined.Lock,
                    contentDescription = "已锁定，不改动",
                    tint = Color.White.copy(alpha = 0.55f),
                    modifier = Modifier.size(11.dp)
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.before,
                    fontSize = 11.sp,
                    color = Color.White.copy(alpha = 0.6f),
                    textDecoration = if (item.changed) TextDecoration.LineThrough else null,
                    maxLines = 1
                )
                Text("  →  ", fontSize = 11.sp, color = Color.White.copy(alpha = 0.5f), maxLines = 1)
                Text(
                    text = item.after,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        item.locked -> Color.White.copy(alpha = 0.85f)
                        item.changed -> amber
                        else -> Color.White
                    },
                    maxLines = 1
                )
                if (item.locked) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("保留", fontSize = 9.sp, color = Color.White.copy(alpha = 0.55f), maxLines = 1)
                }
            }
            Text(
                text = item.rationale,
                fontSize = 9.sp,
                lineHeight = 12.sp,
                color = Color.White.copy(alpha = 0.7f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun ProCinemaTopHudBar(
    proSettings: ProCameraSettings,
    liveMetrics: FrameMetrics,
    isRecording: Boolean,
    vuTick: Int,
    storageMin: Int,
    storageGb: Int,
    onToggleProMode: (Boolean) -> Unit,
    onCycleLutPreview: () -> Unit,
    onRunAiCameraAdvice: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 随拍 / 电影专业 分段开关
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xB8111318))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (!proSettings.enabled) Color.White else Color.Transparent)
                        .clickable { onToggleProMode(false) }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "随拍",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (!proSettings.enabled) Color(0xFF0F172A) else Color.White.copy(alpha = 0.8f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (proSettings.enabled) Color(0xFFF59E0B) else Color.Transparent)
                        .clickable { onToggleProMode(true) }
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "电影专业",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (proSettings.enabled) Color(0xFF0F172A) else Color.White.copy(alpha = 0.8f),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            // 编码格式 + 剩余存储胶囊（电影专业模式下突出显示，随拍下紧凑）
            if (proSettings.enabled) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xB8111318))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        val colorProfile = if (proSettings.logFlatPreview) "LOG" else "REC.709"
                        Text(
                            text = "$colorProfile · ${proSettings.resolutionLabel} · ${proSettings.fps}fps",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xCC5B1B1B))
                            .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${storageMin}m · ${storageGb}GB",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFFCA5A5),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            } else {
                StudioPill(
                    onClick = onRunAiCameraAdvice,
                    containerColor = Color(0xCC0F172A),
                    borderColor = Color(0xFF3B82F6).copy(alpha = 0.6f),
                    horizontalPadding = 10.dp,
                    verticalPadding = 4.dp,
                    cornerRadius = 10.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = CueLineIcons.AiTune,
                            contentDescription = null,
                            tint = Color(0xFF93C5FD),
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "AI 配参",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF93C5FD),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        if (proSettings.enabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // L / R 10 点式专业音频电平表
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xB8111318))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val baseLevel = if (isRecording) {
                        5 + ((vuTick + (liveMetrics.exposureScore % 4)) % 4)
                    } else {
                        3 + ((vuTick / 3 + (liveMetrics.stabilityScore % 3)) % 3)
                    }
                    ProMeterLedRow(channel = "L", litCount = baseLevel.coerceIn(2, 9))
                    ProMeterLedRow(channel = "R", litCount = (baseLevel - (vuTick % 2)).coerceIn(2, 9))
                }

                // 影调预览 + 实时 16 阶直方图 & 斑马纹/峰值状态胶囊
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (proSettings.showHistogram && liveMetrics.lumaHistogram.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xB8111318))
                                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Canvas(modifier = Modifier.width(56.dp).height(18.dp)) {
                                val bins = liveMetrics.lumaHistogram
                                val bw = size.width / bins.size.coerceAtLeast(1)
                                bins.forEachIndexed { idx, v ->
                                    val bh = (v * size.height).coerceAtLeast(1.5f)
                                    val barColor = if (idx >= 14 && liveMetrics.overexposedRatio > 0.08f) {
                                        Color(0xFFEF4444)
                                    } else {
                                        Color(0xFFE2E8F0)
                                    }
                                    drawRect(
                                        color = barColor,
                                        topLeft = Offset(idx * bw, size.height - bh),
                                        size = androidx.compose.ui.geometry.Size((bw - 1f).coerceAtLeast(1f), bh)
                                    )
                                }
                            }
                        }
                    }
                    if (proSettings.showFocusPeaking) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xCC064E3B))
                                .padding(horizontal = 7.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "峰值 ${liveMetrics.sharpnessScore}%",
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF34D399),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    StudioPill(
                        onClick = onCycleLutPreview,
                        containerColor = if (proSettings.previewLut != ColorLutPreset.ORIGINAL) {
                            Color(0xE6FFFFFF)
                        } else {
                            Color(0xB8111318)
                        },
                        borderColor = Color.White.copy(alpha = 0.4f),
                        horizontalPadding = 10.dp,
                        verticalPadding = 4.dp,
                        cornerRadius = 10.dp
                    ) {
                        Text(
                            text = if (proSettings.previewLut == ColorLutPreset.ORIGINAL) {
                                "影调预览 · 原片"
                            } else {
                                "LUT · ${proSettings.previewLut.displayName}"
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (proSettings.previewLut != ColorLutPreset.ORIGINAL) Color(0xFF0F172A) else Color.White,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProMeterLedRow(
    channel: String,
    litCount: Int
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.5.dp)
    ) {
        Text(
            text = channel,
            fontSize = 8.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White.copy(alpha = 0.8f),
            modifier = Modifier.width(10.dp)
        )
        for (i in 0 until 10) {
            val active = i < litCount
            val dotColor = when {
                !active -> Color.White.copy(alpha = 0.16f)
                i >= 8 -> Color(0xFFEF4444)
                i >= 6 -> Color(0xFFF59E0B)
                else -> Color(0xFF22C55E)
            }
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
        }
    }
}

@Composable
internal fun ProCinemaBottomConsole(
    modifier: Modifier = Modifier,
    proSettings: ProCameraSettings,
    activeTab: String?,
    minZoomRatio: Float,
    maxZoomRatio: Float,
    useFrontCamera: Boolean,
    onSelectFocalZoom: (label: String, ratio: Float) -> Unit,
    onSelectTab: (String) -> Unit,
    onUpdateSettings: (ProCameraSettings) -> Unit,
    onRunAiCameraAdvice: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // 二级调节条（ISO / 快门 / 色温 / EV / 手动对焦）
        AnimatedVisibility(visible = activeTab != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xE6111318))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (activeTab) {
                        "ISO" -> {
                            items(ProCameraController.isoPresets, key = { it ?: -1 }) { iso ->
                                val selected = proSettings.isoManual == iso
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(isoManual = iso)) },
                                    containerColor = if (selected) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) {
                                    Text(
                                        text = iso?.toString() ?: "AUTO",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color(0xFF0F172A) else Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        "SHUTTER" -> {
                            items(ProCameraController.shutterPresets, key = { it ?: -1 }) { denom ->
                                val selected = proSettings.shutterDenominator == denom
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(shutterDenominator = denom)) },
                                    containerColor = if (selected) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) {
                                    Text(
                                        text = denom?.let { "1/$it" } ?: "AUTO",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color(0xFF0F172A) else Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        "WB" -> {
                            items(ProCameraController.kelvinPresets, key = { it ?: -1 }) { k ->
                                val selected = proSettings.wbKelvin == k
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(wbKelvin = k)) },
                                    containerColor = if (selected) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) {
                                    Text(
                                        text = k?.let { "${it}K" } ?: "AWB",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color(0xFF0F172A) else Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        "EV" -> {
                            items(ProCameraController.evPresets, key = { it }) { ev ->
                                val selected = proSettings.evIndex == ev
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(evIndex = ev)) },
                                    containerColor = if (selected) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) {
                                    Text(
                                        text = if (ev > 0) "+$ev" else "$ev",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color(0xFF0F172A) else Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        "FOCUS" -> {
                            val focusOptions = listOf<Pair<String, Float?>>(
                                "AF" to null,
                                "∞远景" to 0.0f,
                                "人像2m" to 0.5f,
                                "特写0.5m" to 2.0f,
                                "微距" to 6.5f
                            )
                            items(focusOptions, key = { it.first }) { (label, diopter) ->
                                val selected = proSettings.focusDistance == diopter
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(focusDistance = diopter)) },
                                    containerColor = if (selected) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color(0xFF0F172A) else Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        "FPS" -> {
                            items(ProCameraController.fpsPresets, key = { it }) { fps ->
                                val selected = proSettings.fps == fps
                                StudioPill(
                                    onClick = {
                                        onUpdateSettings(
                                            proSettings.copy(
                                                fps = fps,
                                                shutterDenominator = if (proSettings.shutterAngle180Lock) fps * 2 else proSettings.shutterDenominator
                                            )
                                        )
                                    },
                                    containerColor = if (selected) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) {
                                    Text(
                                        text = "${fps}fps",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color(0xFF0F172A) else Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        "RES" -> {
                            items(ProCameraController.resolutionPresets, key = { it }) { res ->
                                val selected = proSettings.resolutionLabel == res
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(resolutionLabel = res)) },
                                    containerColor = if (selected) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 10.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) {
                                    Text(
                                        text = res,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color(0xFF0F172A) else Color.White,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                        "ASSIST" -> {
                            item {
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(showHistogram = !proSettings.showHistogram)) },
                                    containerColor = if (proSettings.showHistogram) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 9.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) { Text("直方图", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (proSettings.showHistogram) Color(0xFF0F172A) else Color.White, maxLines = 1, softWrap = false) }
                            }
                            item {
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(showZebra = !proSettings.showZebra)) },
                                    containerColor = if (proSettings.showZebra) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 9.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) { Text("斑马纹", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (proSettings.showZebra) Color(0xFF0F172A) else Color.White, maxLines = 1, softWrap = false) }
                            }
                            item {
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(showFocusPeaking = !proSettings.showFocusPeaking)) },
                                    containerColor = if (proSettings.showFocusPeaking) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 9.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) { Text("峰值对焦", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (proSettings.showFocusPeaking) Color(0xFF0F172A) else Color.White, maxLines = 1, softWrap = false) }
                            }
                            item {
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(logFlatPreview = !proSettings.logFlatPreview)) },
                                    containerColor = if (proSettings.logFlatPreview) Color(0xFFF59E0B) else Color(0xFF1E293B),
                                    horizontalPadding = 9.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) { Text("LOG 灰片", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (proSettings.logFlatPreview) Color(0xFF0F172A) else Color.White, maxLines = 1, softWrap = false) }
                            }
                            items(CinemaFrameGuide.entries, key = { it.name }) { guide ->
                                val sel = proSettings.frameGuide == guide
                                StudioPill(
                                    onClick = { onUpdateSettings(proSettings.copy(frameGuide = guide)) },
                                    containerColor = if (sel) Color(0xFF10B981) else Color(0xFF1E293B),
                                    horizontalPadding = 9.dp,
                                    verticalPadding = 5.dp,
                                    cornerRadius = 8.dp
                                ) { Text("框:${guide.displayName}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (sel) Color(0xFF0F172A) else Color.White, maxLines = 1, softWrap = false) }
                            }
                        }
                    }
                }
            }
        }

        // 等效焦段切换胶囊：13mm / 24mm / 48mm / 120mm
        if (!useFrontCamera) {
            val focals = listOf(
                "13mm" to 0.6f,
                "24mm" to 1.0f,
                "48mm" to 2.0f,
                "120mm" to 4.0f
            ).filter { it.second >= minZoomRatio - 0.1f && it.second <= maxZoomRatio + 0.15f }
                .ifEmpty { listOf("24mm" to 1.0f) }

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xB8111318))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                focals.forEach { (label, ratio) ->
                    val active = proSettings.focalMmLabel == label
                    StudioPill(
                        onClick = { onSelectFocalZoom(label, ratio) },
                        containerColor = if (active) Color(0xFF10B981).copy(alpha = 0.25f) else Color.Transparent,
                        borderColor = if (active) Color(0xFF10B981) else null,
                        horizontalPadding = 10.dp,
                        verticalPadding = 4.dp,
                        cornerRadius = 9.dp
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (active) Color(0xFF34D399) else Color.White,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        // 底部 Pro 主参数条（FPS / 分辨率 / 180°快门角 / 对焦 / 白平衡 / 感光 / 快门 / 曝光 / AE-L / AWB-L / 防抖 / 补光 / 监看 + ✨ AI配参）
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xCC0F172A))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                ProParamChip(
                    title = "帧率",
                    value = "${proSettings.fps}",
                    selected = activeTab == "FPS" || proSettings.fps != 30,
                    onClick = { onSelectTab("FPS") }
                )
            }
            item {
                ProParamChip(
                    title = "分辨率",
                    value = proSettings.resolutionLabel,
                    selected = activeTab == "RES" || proSettings.resolutionLabel == "4K",
                    onClick = { onSelectTab("RES") }
                )
            }
            item {
                ProParamChip(
                    title = "快门角",
                    value = if (proSettings.shutterAngle180Lock) "180°锁" else "自由",
                    selected = proSettings.shutterAngle180Lock,
                    onClick = {
                        val nextLock = !proSettings.shutterAngle180Lock
                        onUpdateSettings(
                            proSettings.copy(
                                shutterAngle180Lock = nextLock,
                                shutterDenominator = if (nextLock) proSettings.fps * 2 else proSettings.shutterDenominator
                            )
                        )
                    }
                )
            }
            item {
                ProParamChip(
                    title = "对焦",
                    value = if (proSettings.focusDistance == null) "AF" else "MF",
                    selected = activeTab == "FOCUS" || proSettings.focusDistance != null,
                    onClick = { onSelectTab("FOCUS") }
                )
            }
            item {
                ProParamChip(
                    title = "白平衡",
                    value = proSettings.wbKelvin?.let { "${it}K" } ?: "AWB",
                    selected = activeTab == "WB" || proSettings.wbKelvin != null,
                    onClick = { onSelectTab("WB") }
                )
            }
            item {
                ProParamChip(
                    title = "感光",
                    value = proSettings.isoManual?.toString() ?: "AUTO",
                    selected = activeTab == "ISO" || proSettings.isoManual != null,
                    onClick = { onSelectTab("ISO") }
                )
            }
            item {
                val effShutter = if (proSettings.shutterAngle180Lock) proSettings.fps * 2 else proSettings.shutterDenominator
                ProParamChip(
                    title = "快门",
                    value = effShutter?.let { "1/$it" } ?: "AUTO",
                    selected = activeTab == "SHUTTER" || effShutter != null,
                    onClick = { onSelectTab("SHUTTER") }
                )
            }
            item {
                ProParamChip(
                    title = "曝光",
                    value = if (proSettings.evIndex > 0) "+${proSettings.evIndex}" else "${proSettings.evIndex} EV",
                    selected = activeTab == "EV" || proSettings.evIndex != 0,
                    onClick = { onSelectTab("EV") }
                )
            }
            item {
                ProParamChip(
                    title = "AE锁",
                    value = if (proSettings.aeLocked) "AE-L" else "开",
                    selected = proSettings.aeLocked,
                    onClick = { onUpdateSettings(proSettings.copy(aeLocked = !proSettings.aeLocked)) }
                )
            }
            item {
                ProParamChip(
                    title = "色温锁",
                    value = if (proSettings.awbLocked) "WB-L" else "开",
                    selected = proSettings.awbLocked,
                    onClick = { onUpdateSettings(proSettings.copy(awbLocked = !proSettings.awbLocked)) }
                )
            }
            item {
                ProParamChip(
                    title = "防抖",
                    value = if (proSettings.stabilizationEnabled) "OIS" else "关",
                    selected = proSettings.stabilizationEnabled,
                    onClick = { onUpdateSettings(proSettings.copy(stabilizationEnabled = !proSettings.stabilizationEnabled)) }
                )
            }
            if (!useFrontCamera) {
                item {
                    ProParamChip(
                        title = "补光灯",
                        value = if (proSettings.torchEnabled) "常亮" else "关",
                        selected = proSettings.torchEnabled,
                        onClick = { onUpdateSettings(proSettings.copy(torchEnabled = !proSettings.torchEnabled)) }
                    )
                }
            }
            item {
                ProParamChip(
                    title = "监看辅助",
                    value = if (proSettings.frameGuide != CinemaFrameGuide.OFF) proSettings.frameGuide.displayName.take(4) else "工具",
                    selected = activeTab == "ASSIST" || proSettings.showZebra || proSettings.showFocusPeaking || proSettings.logFlatPreview || proSettings.frameGuide != CinemaFrameGuide.OFF,
                    onClick = { onSelectTab("ASSIST") }
                )
            }
            item {
                StudioPill(
                    onClick = onRunAiCameraAdvice,
                    containerColor = CueColors.AccentBlue,
                    horizontalPadding = 10.dp,
                    verticalPadding = 6.dp,
                    cornerRadius = 10.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = CueLineIcons.AiTune,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "AI 配参",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProParamChip(
    title: String,
    value: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) Color(0xFF1E293B) else Color.Transparent)
            .border(
                1.dp,
                if (selected) Color(0xFFF59E0B) else Color.White.copy(alpha = 0.14f),
                RoundedCornerShape(9.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = title,
            fontSize = 9.sp,
            color = Color.White.copy(alpha = 0.65f),
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = value,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (selected) Color(0xFFFBBF24) else Color.White,
            maxLines = 1,
            softWrap = false
        )
    }
}

