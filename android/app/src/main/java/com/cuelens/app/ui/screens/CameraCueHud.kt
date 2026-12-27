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
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Visibility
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
import com.cuelens.app.camera.CaptureQualityTip
import com.cuelens.app.camera.LightRadarEngine
import com.cuelens.app.camera.PreRollCheckEngine
import com.cuelens.app.camera.SocialSafeZone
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
import com.cuelens.app.model.ShotGoal
import com.cuelens.app.model.ShotType
import com.cuelens.app.model.SlotGoalState
import com.cuelens.app.model.SlotGoalStatus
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
import com.cuelens.app.ui.components.DigitalClapperboardDialog
import com.cuelens.app.ui.components.MiniLumaHistogramHud
import com.cuelens.app.ui.components.SocialSafeZoneOverlay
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

@Composable
internal fun CameraGapRadarCard(
    lockedSlot: ShotSlotEntity?,
    liveDirectorHint: LiveDirectorHint?,
    gapRadar: GapRadarState,
    slotsExpanded: Boolean,
    isAnalyzingLiveScene: Boolean,
    feedbackMessage: String?,
    onToggleSlotsExpanded: () -> Unit,
    onTriggerLiveAiCheck: () -> Unit,
    onCalibrateGapHint: (ShotType, Boolean) -> Unit,
    onDismissFeedback: () -> Unit,
    modifier: Modifier = Modifier
) {
    StudioCard(
        modifier = modifier,
        cornerRadius = 18.dp,
        containerColor = CueColors.HudSurface,
        borderColor = when {
            lockedSlot != null -> CueColors.AccentBlue
            liveDirectorHint?.isError == true -> CueColors.AccentCoral
            liveDirectorHint != null -> CueColors.AccentBlue.copy(alpha = 0.65f)
            else -> CueColors.BorderHairline
        },
        borderWidth = if (lockedSlot != null || liveDirectorHint != null) 1.5.dp else 1.dp,
        contentPadding = 10.dp,
        onClick = onToggleSlotsExpanded
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val badgeText = when {
                // 任务卡 02：用户明确锁定优先；已锁定时「下一镜」取下一个未完成目标，无缺口时明确进入可选补拍。
                lockedSlot != null && gapRadar.nextSuggestedSlotId != null && gapRadar.nextSuggestedSlotId != lockedSlot.id -> {
                    val nextLabel = if (gapRadar.nextShotIsOptionalRetake) "可选补拍" else "下一镜"
                    "锁定：${lockedSlot.title} · $nextLabel：${gapRadar.nextSuggestedSlotTitle}"
                }
                lockedSlot != null ->
                    "锁定：${lockedSlot.title}" + if (gapRadar.nextShotIsOptionalRetake) " · 其余已齐备，可选补拍" else ""
                gapRadar.nextShotIsOptionalRetake ->
                    "${gapRadar.completionPercent}% · 可选补拍：${gapRadar.nextSuggestedSlotTitle}"
                liveDirectorHint != null && !liveDirectorHint.isError ->
                    "${gapRadar.completionPercent}% · AI 导演：${liveDirectorHint.matchedSlotTitle ?: gapRadar.nextSuggestedSlotTitle}"
                else -> "${gapRadar.completionPercent}% · ${gapRadar.nextSuggestedSlotTitle}"
            }
            Text(
                text = badgeText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (lockedSlot != null) CueColors.AccentBlue else CueColors.InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            StudioPill(
                onClick = onTriggerLiveAiCheck,
                containerColor = CueColors.AccentBlueSoft,
                horizontalPadding = 8.dp,
                verticalPadding = 3.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isAnalyzingLiveScene) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(11.dp),
                            strokeWidth = 1.6.dp,
                            color = CueColors.AccentBlue
                        )
                    } else {
                        Icon(
                            Icons.Outlined.Refresh,
                            contentDescription = "AI 看一眼",
                            tint = CueColors.AccentBlue,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = if (isAnalyzingLiveScene) "看图中" else "AI 看一眼",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CueColors.AccentBlue
                    )
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (slotsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = CueColors.InkSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        if (liveDirectorHint != null) {
            Text(
                text = liveDirectorHint.sceneSeen,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = if (liveDirectorHint.isError) CueColors.AccentCoral else CueColors.AccentBlue,
                maxLines = if (slotsExpanded) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "${liveDirectorHint.liveTip} · ${liveDirectorHint.nextAction}",
                fontSize = 11.sp,
                color = CueColors.InkSecondary,
                maxLines = if (slotsExpanded) 3 else 2,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            Text(
                text = gapRadar.radarMessage,
                fontSize = 11.sp,
                color = CueColors.InkSecondary,
                maxLines = if (slotsExpanded) 3 else 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        gapRadar.qualityAlert?.let { alert ->
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = CueColors.AccentCoral,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = alert,
                    fontSize = 10.sp,
                    color = CueColors.AccentCoral,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (slotsExpanded) {
            Spacer(modifier = Modifier.height(4.dp))
            // 三态分开显示：有素材 / 目标已确认 / 已入剪（与首页、清单、收工检查同一份统一计划）。
            Text(
                text = "有素材 ${gapRadar.coveredSlotIds.size} · 目标已确认 ${gapRadar.confirmedSlotIds.size} · 已入剪 ${gapRadar.inEditSlotIds.size}" +
                    if (gapRadar.nextShotIsOptionalRetake) " · 可选补拍" else "",
                fontSize = 10.sp,
                color = CueColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (gapRadar.nextShotIsOptionalRetake) "可选补拍建议" else "下一条缺口建议",
                    fontSize = CueTypography.noteSize,
                    lineHeight = CueTypography.noteLine,
                    color = CueColors.InkSecondary,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { onCalibrateGapHint(gapRadar.nextSuggestedType, true) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) { Text("有用", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.AccentEmeraldInk) }
                TextButton(
                    onClick = { onCalibrateGapHint(gapRadar.nextSuggestedType, false) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                ) { Text("没用", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, fontWeight = CueTypography.emphasisWeight, color = CueColors.AccentCoralInk) }
            }
        }
        feedbackMessage?.let { message ->
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = CueColors.AccentEmerald, modifier = Modifier.size(12.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(message, fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkPrimary, modifier = Modifier.weight(1f), maxLines = 2)
                TextButton(onClick = onDismissFeedback, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                    Text("知道了", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                }
            }
        }
    }
}

@Composable
internal fun CameraQuickToolGrid(
    hudCompactMode: Boolean,
    liveDirectorActive: Boolean,
    earphoneHintsEnabled: Boolean,
    showTeleprompter: Boolean,
    showGridAndLevel: Boolean,
    showFramingCoach: Boolean,
    matchCutEnabled: Boolean,
    cleanViewfinder: Boolean = false,
    onToggleCompactMode: () -> Unit,
    onToggleLiveDirector: () -> Unit,
    onToggleEarphoneHints: () -> Unit,
    onToggleTeleprompter: () -> Unit,
    onToggleGridAndLevel: () -> Unit,
    onToggleFramingCoach: () -> Unit,
    onToggleMatchCut: () -> Unit,
    onToggleCleanViewfinder: () -> Unit = {}
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StudioPill(
                onClick = onToggleCompactMode,
                containerColor = if (hudCompactMode) CueColors.InkPrimary else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 3.dp,
                minTouchTarget = true
            ) {
                Text(
                    text = if (hudCompactMode) "展开工具" else "简洁视野",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (hudCompactMode) CueColors.OnInkPrimary else CueColors.InkPrimary,
                    maxLines = 1,
                    softWrap = false
                )
            }
            // 纯净取景：收起网格 / 构图箭头 / 引导条，仅保留录制状态、停止按钮与重要错误；可一键退出
            StudioPill(
                onClick = onToggleCleanViewfinder,
                containerColor = if (cleanViewfinder) CueColors.AccentBlue else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 3.dp,
                minTouchTarget = true
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Visibility,
                        contentDescription = if (cleanViewfinder) "退出纯净取景" else "开启纯净取景",
                        tint = if (cleanViewfinder) Color.White else CueColors.InkPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (cleanViewfinder) "退出纯净" else "纯净取景",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (cleanViewfinder) Color.White else CueColors.InkPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPill(
                onClick = onToggleLiveDirector,
                containerColor = if (liveDirectorActive) CueColors.AccentBlue else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 9.dp,
                minTouchTarget = true
            ) {
                Icon(
                    imageVector = Icons.Outlined.AutoAwesome,
                    contentDescription = "AI 实时看图",
                    tint = if (liveDirectorActive) Color.White else CueColors.InkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            StudioPill(
                onClick = onToggleEarphoneHints,
                containerColor = if (earphoneHintsEnabled) CueColors.AccentBlue else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 9.dp,
                minTouchTarget = true
            ) {
                Icon(
                    imageVector = Icons.Outlined.Headphones,
                    contentDescription = "耳机提示",
                    tint = if (earphoneHintsEnabled) Color.White else CueColors.InkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            StudioPill(
                onClick = onToggleTeleprompter,
                containerColor = if (showTeleprompter) CueColors.AccentBlue else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 9.dp,
                minTouchTarget = true
            ) {
                Icon(
                    imageVector = Icons.Outlined.Subtitles,
                    contentDescription = if (showTeleprompter) "收起提词器" else "开启提词器",
                    tint = if (showTeleprompter) Color.White else CueColors.InkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPill(
                onClick = onToggleGridAndLevel,
                containerColor = if (showGridAndLevel) CueColors.InkPrimary else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 9.dp,
                minTouchTarget = true
            ) {
                Icon(
                    imageVector = Icons.Outlined.GridOn,
                    contentDescription = "网格与水平仪",
                    tint = if (showGridAndLevel) CueColors.OnInkPrimary else CueColors.InkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            StudioPill(
                onClick = onToggleFramingCoach,
                containerColor = if (showFramingCoach) CueColors.InkPrimary else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 9.dp,
                minTouchTarget = true
            ) {
                Icon(
                    imageVector = Icons.Outlined.CenterFocusStrong,
                    contentDescription = if (showFramingCoach) "关闭取景教练" else "开启取景教练",
                    tint = if (showFramingCoach) CueColors.OnInkPrimary else CueColors.InkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            StudioPill(
                onClick = onToggleMatchCut,
                containerColor = if (matchCutEnabled) Color(0xFF0EA5E9) else CueColors.HudSurface,
                borderColor = CueColors.BorderHairline,
                horizontalPadding = 9.dp,
                verticalPadding = 9.dp,
                minTouchTarget = true
            ) {
                Icon(
                    imageVector = Icons.Outlined.Layers,
                    contentDescription = if (matchCutEnabled) "关闭接镜叠影" else "开启接镜叠影",
                    tint = if (matchCutEnabled) Color.White else CueColors.InkPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
internal fun CameraSlotsChipRow(
    slots: List<ShotSlotEntity>,
    lockedSlotId: Long?,
    liveDirectorMatchedTitle: String?,
    onOpenStoryboard: () -> Unit,
    onLockSlot: (Long) -> Unit,
    slotStates: List<SlotGoalState> = emptyList(),
    nextSuggestedSlotId: Long? = null,
    nextShotIsOptionalRetake: Boolean = false
) {
    val stateById = slotStates.associateBy { it.slotId }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            StudioPill(
                onClick = onOpenStoryboard,
                containerColor = CueColors.AccentBlueSoft,
                borderColor = CueColors.AccentBlue,
                horizontalPadding = 10.dp,
                verticalPadding = 6.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = CueLineIcons.Storyboard,
                        contentDescription = null,
                        tint = CueColors.AccentBlue,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("分镜预演", fontSize = 11.sp, color = CueColors.AccentBlue, fontWeight = FontWeight.Bold)
                }
            }
        }
        items(slots, key = { it.id }) { slot ->
            val isLocked = slot.id == lockedSlotId
            val aiMatched = liveDirectorMatchedTitle == slot.title
            val goalState = stateById[slot.id]
            val isNext = slot.id == nextSuggestedSlotId
            // 三态：已确认且已入剪 > 目标已确认（未入剪）> 仅候选（有素材待确认）；不再读旧 isCompleted。
            val confirmed = goalState?.goalConfirmed ?: false
            val inEdit = goalState?.inEdit ?: false
            val candidateOnly = goalState?.candidateOnly ?: false
            val bg = when {
                isLocked -> CueColors.InkPrimary
                aiMatched -> CueColors.AccentBlueSoft
                confirmed -> CueColors.AccentEmeraldSoft
                candidateOnly -> CueColors.AccentAmberSoft
                else -> CueColors.HudSurface
            }
            val fg = when {
                isLocked -> CueColors.OnInkPrimary
                aiMatched -> CueColors.AccentBlue
                confirmed -> CueColors.AccentEmerald
                candidateOnly -> CueColors.AccentAmberInk
                else -> CueColors.InkPrimary
            }
            StudioPill(
                onClick = { onLockSlot(slot.id) },
                containerColor = bg,
                borderColor = if (isNext) CueColors.AccentBlue else CueColors.BorderHairline,
                horizontalPadding = 10.dp,
                verticalPadding = 6.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when {
                        confirmed && !isLocked -> {
                            Icon(
                                if (inEdit) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = if (inEdit) "目标已确认且已入剪" else "目标已确认，未入剪",
                                tint = CueColors.AccentEmerald,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        candidateOnly && !isLocked -> {
                            Icon(
                                Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = "有素材，待确认候选",
                                tint = CueColors.AccentAmberInk,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                    }
                    val shortGoal = goalState?.goal?.shortLabel
                        ?: ShotGoal.parseType(slot.shotType).shortLabel
                    val nextTag = if (isNext) (if (nextShotIsOptionalRetake) "·可选补拍 " else "·下一镜 ") else ""
                    Text(
                        text = "${nextTag}${slot.title}($shortGoal)",
                        fontSize = 11.sp,
                        color = fg,
                        fontWeight = if (isLocked || isNext) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
internal fun CameraTelemetryAndRecRow(
    liveMetrics: FrameMetrics,
    cameraHudNote: String?,
    telemetryExpanded: Boolean,
    onToggleTelemetry: () -> Unit,
    isRecordingActive: Boolean,
    bookmarksCount: Int,
    recordingElapsedSec: Int,
    onMarkBookmark: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        StudioCard(
            cornerRadius = 14.dp,
            containerColor = CueColors.HudSurface,
            contentPadding = 8.dp,
            onClick = onToggleTelemetry
        ) {
            Text(
                text = buildString {
                    append("${liveMetrics.inferredShotType.label} · 清晰${liveMetrics.sharpnessScore} · 稳${liveMetrics.stabilityScore}")
                    liveMetrics.aestheticScore?.let { append(" · 美观$it") }
                    liveMetrics.shotConfidence?.let { append(" · 置信${(it * 100f).toInt()}%") }
                    append(" · ${liveMetrics.inferenceTimeMs}ms")
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = CueColors.InkPrimary
            )
            if (telemetryExpanded) {
                Spacer(modifier = Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { liveMetrics.overallScore / 100f },
                    modifier = Modifier.width(180.dp).height(3.dp),
                    color = CueColors.AccentBlue,
                    trackColor = CueColors.SurfaceMuted
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = cameraHudNote ?: liveMetrics.engineTag,
                    fontSize = 10.sp,
                    color = CueColors.InkSecondary
                )
            }
        }

        if (isRecordingActive) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                StudioPill(
                    onClick = onMarkBookmark,
                    containerColor = CueColors.AccentAmberSoft,
                    borderColor = CueColors.AccentAmber,
                    horizontalPadding = 9.dp,
                    verticalPadding = 5.dp
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Star, contentDescription = "标高光", tint = CueColors.AccentAmber, modifier = Modifier.size(13.dp))
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = if (bookmarksCount == 0) "标高光" else "高光 $bookmarksCount",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = CueColors.AccentAmber
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(CueColors.AccentCoral)
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    val mm = recordingElapsedSec / 60
                    val ss = recordingElapsedSec % 60
                    Text(
                        text = String.format(Locale.US, "REC %02d:%02d", mm, ss),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
internal fun CameraAiAdviceBannerCard(
    bannerText: String,
    canUndo: Boolean,
    onUndo: () -> Unit,
    onDismiss: () -> Unit
) {
    StudioCard(
        cornerRadius = 12.dp,
        containerColor = Color(0xD80F172A),
        borderColor = CueColors.AccentBlue.copy(alpha = 0.7f),
        contentPadding = 8.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = CueLineIcons.AiTune,
                    contentDescription = null,
                    tint = Color(0xFF93C5FD),
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "AI 配参已生效：$bannerText",
                    fontSize = 10.sp,
                    color = Color(0xFF93C5FD),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (canUndo) {
                Text(
                    text = "撤销",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFFBBF24),
                    modifier = Modifier
                        .clickable { onUndo() }
                        .padding(start = 8.dp)
                )
            }
            Text(
                text = "关闭",
                fontSize = 10.sp,
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier
                    .clickable { onDismiss() }
                    .padding(start = 8.dp)
            )
        }
    }
}

/**
 * R14 现场拍摄质量助手 · 单条建议胶囊（一次只显示最重要一条）。
 *
 * 摆放约定（见 CameraCueScreen）：手机放在顶部栏下方、平板放在工具列最上方，不遮挡录制键、计时、
 * 权限提示与镜头中心目标；纯净取景 / 关闭「现场提示」时不显示。
 *
 * - 「本次静音」：本次拍摄（或即将开始的拍摄）内不再提示，下一次开录自动恢复；
 * - 「隐藏」：本次拍摄内不再提示这一类问题；
 * 两个动作只影响提示显示，不写偏好、不改素材、不关闭停录回顾卡。
 */
@Composable
internal fun CaptureQualityTipPill(
    tip: CaptureQualityTip,
    onMuteForTake: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .widthIn(max = 460.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xE60F172A))
            .border(1.dp, Color(0x66FBBF24), RoundedCornerShape(16.dp))
            .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = Color(0xFFFBBF24),
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = tip.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f, fill = false)
                .semantics { contentDescription = "拍摄建议：${tip.text}" }
        )
        TextButton(
            onClick = onMuteForTake,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            modifier = Modifier.heightIn(min = 36.dp)
        ) {
            Text(
                text = "本次静音",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFDE68A),
                maxLines = 1,
                softWrap = false
            )
        }
        TextButton(
            onClick = onHide,
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            modifier = Modifier.heightIn(min = 36.dp)
        ) {
            Text(
                text = "隐藏",
                fontSize = 11.sp,
                color = Color(0xFFCBD5E1),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}
