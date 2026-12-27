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
import androidx.compose.ui.semantics.Role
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

internal fun playVoiceCommandBeep() {
    runCatching {
        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 45)
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
        Handler(Looper.getMainLooper()).postDelayed({ runCatching { tone.release() } }, 240L)
    }
}

/** 场记横幅：识别来源标签（系统识别 / 端侧离线）+ 识别文本，整卡可点击打开修正弹窗。 */
@Composable
internal fun CameraVoiceNoteBanner(
    text: String,
    engineLabel: String? = null,
    onClick: () -> Unit
) {
    val sourceStatus = if (engineLabel == "端侧离线") CueStatus.SUCCESS else CueStatus.INFO
    StudioCard(
        cornerRadius = CueDimens.radiusLg,
        containerColor = CueColors.SurfaceMuted,
        contentPadding = CueDimens.spaceMd,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = CueDimens.touchTarget),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.GraphicEq,
                contentDescription = null,
                tint = CueColors.AccentBlue,
                modifier = Modifier.size(CueDimens.iconSizeMd)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                engineLabel?.let {
                    CueTag(text = it, status = sourceStatus)
                    Spacer(modifier = Modifier.height(4.dp))
                }
                Text(
                    text = text,
                    fontSize = CueTypography.captionSize,
                    lineHeight = CueTypography.captionLine,
                    color = CueColors.InkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "修正",
                fontSize = CueTypography.captionSize,
                lineHeight = CueTypography.captionLine,
                fontWeight = CueTypography.emphasisWeight,
                color = CueColors.AccentBlue
            )
        }
    }
}

@Composable
internal fun CameraVoiceCueButton(
    isListeningVoice: Boolean,
    onToggle: () -> Unit,
    onEditNote: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        StudioPill(
            onClick = onToggle,
            containerColor = if (isListeningVoice) CueColors.AccentBlue else CueColors.SurfaceMuted,
            horizontalPadding = 13.dp,
            verticalPadding = 12.dp,
            minTouchTarget = true
        ) {
            Icon(
                imageVector = Icons.Outlined.Mic,
                contentDescription = if (isListeningVoice) "停止说场记" else "开始说场记",
                tint = if (isListeningVoice) CueColors.OnInkPrimary else CueColors.InkPrimary,
                modifier = Modifier.size(21.dp)
            )
        }
        // 文字入口同样保留 ≥48dp 触控热区
        Box(
            modifier = Modifier
                .sizeIn(minWidth = CueDimens.touchTarget, minHeight = CueDimens.touchTarget)
                .clickable { onEditNote() },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (isListeningVoice) "停止" else "说场记",
                fontSize = CueTypography.noteSize,
                lineHeight = CueTypography.noteLine,
                color = CueColors.InkSecondary
            )
        }
    }
}

@Composable
internal fun CameraFlipButton(onClick: () -> Unit, enabled: Boolean) {
    StudioPill(
        onClick = onClick,
        enabled = enabled,
        containerColor = CueColors.SurfaceMuted,
        horizontalPadding = 14.dp,
        verticalPadding = 13.dp,
        minTouchTarget = true
    ) {
        Icon(
            imageVector = Icons.Outlined.Cameraswitch,
            contentDescription = "切换前后摄",
            tint = CueColors.InkPrimary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun CameraShutterButton(
    isRecording: Boolean,
    onClick: () -> Unit,
    enabled: Boolean
) {
    val innerSize by animateDpAsState(
        targetValue = if (isRecording) 28.dp else 56.dp,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 350f),
        label = "shutterInner"
    )
    val innerCorner by animateDpAsState(
        targetValue = if (isRecording) 8.dp else 28.dp,
        label = "shutterCorner"
    )
    val shutterLabel = if (isRecording) "停止录制" else "开始录制"

    Box(
        modifier = Modifier
            .size(72.dp)
            .clip(CircleShape)
            .border(3.dp, CueColors.InkPrimary, CircleShape)
            .semantics { contentDescription = shutterLabel }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = shutterLabel, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(innerSize)
                .clip(RoundedCornerShape(innerCorner))
                .background(CueColors.AccentCoral.copy(alpha = if (enabled) 1f else 0.45f))
        )
    }
}

@Composable
internal fun CameraImportButton(onClick: () -> Unit, enabled: Boolean) {
    StudioPill(
        onClick = onClick,
        enabled = enabled,
        containerColor = CueColors.SurfaceMuted,
        horizontalPadding = 14.dp,
        verticalPadding = 13.dp,
        minTouchTarget = true
    ) {
        Icon(
            imageVector = Icons.Outlined.AddPhotoAlternate,
            contentDescription = "导入视频",
            tint = CueColors.InkPrimary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
internal fun CameraGoEditThumb(
    latestThumb: String,
    clipsCount: Int,
    onGoEdit: () -> Unit,
    enabled: Boolean
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .sizeIn(minWidth = CueDimens.touchTarget, minHeight = CueDimens.touchTarget)
            .semantics { contentDescription = "去剪辑，已拍 $clipsCount 段" }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "去剪辑", onClick = onGoEdit)
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.5.dp, CueColors.BorderHairline, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center
        ) {
            VideoThumbnailBox(
                thumbnailPath = latestThumb,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = 12.dp
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(CueColors.InkPrimary)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            ) {
                Text(
                    text = "$clipsCount",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = CueColors.OnInkPrimary
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text("去剪辑", fontSize = 11.sp, color = CueColors.InkPrimary, fontWeight = FontWeight.Medium)
    }
}

/** 取景教练开关在既有 cuelens_settings 中的键名（与 VLM 配置键互不影响，随「全部本地数据清除」一并清除）。 */
internal const val PREF_KEY_FRAMING_COACH = "framing_coach_enabled"

internal fun readCurrentDisplayRotation(context: Context): Int {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.display?.let { return it.rotation }
    }
    @Suppress("DEPRECATION")
    val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    @Suppress("DEPRECATION")
    return wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
}

/**
 * 纯 Kotlin 水平仪倾斜角换算：兼容竖屏 (0°)、横屏右转 (90°)、倒置 (180°) 与横屏左转 (270°)。
 */
internal fun computeHorizonAngleDeg(ax: Float, ay: Float, displayRotation: Int): Float {
    val rad = when (displayRotation) {
        Surface.ROTATION_90 -> atan2(-ay.toDouble(), ax.toDouble())
        Surface.ROTATION_180 -> atan2(-ax.toDouble(), -ay.toDouble())
        Surface.ROTATION_270 -> atan2(ay.toDouble(), -ax.toDouble())
        else -> atan2(ax.toDouble(), ay.toDouble())
    }
    return Math.toDegrees(rad).toFloat()
}

internal fun capturePreviewJpegBase64(previewView: PreviewView): String? {
    val bmp = runCatching { previewView.bitmap }.getOrNull() ?: return null
    return try {
        val targetW = 384
        val targetH = ((bmp.height.toFloat() / bmp.width.coerceAtLeast(1)) * targetW)
            .toInt()
            .coerceAtLeast(216)
        val scaled = Bitmap.createScaledBitmap(bmp, targetW, targetH, true)
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 68, baos)
        if (scaled !== bmp) scaled.recycle()
        bmp.recycle()
        Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    } catch (_: Exception) {
        runCatching { bmp.recycle() }
        null
    }
}

/** AI 配参建议卡状态：采样中 / 已就绪。 */


@Composable
internal fun CameraTabletSideConsole(
    latestThumb: String,
    clipsCount: Int,
    isRecording: Boolean,
    isSaving: Boolean,
    isListeningVoice: Boolean,
    onGoEdit: () -> Unit,
    onImport: () -> Unit,
    onToggleShutter: () -> Unit,
    onToggleVoiceCue: () -> Unit,
    onEditNote: () -> Unit,
    onFlipCamera: () -> Unit
) {
    Column(
        modifier = Modifier
            .width(136.dp)
            .fillMaxHeight()
            .background(CueColors.CardSurface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CameraGoEditThumb(
                latestThumb = latestThumb,
                clipsCount = clipsCount,
                onGoEdit = onGoEdit,
                enabled = !isRecording && !isSaving
            )
            CameraImportButton(onClick = onImport, enabled = !isRecording && !isSaving)
        }

        CameraShutterButton(
            isRecording = isRecording,
            onClick = onToggleShutter,
                enabled = !isSaving
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CameraVoiceCueButton(
                isListeningVoice = isListeningVoice,
                onToggle = onToggleVoiceCue,
                onEditNote = onEditNote
            )
            CameraFlipButton(onClick = onFlipCamera, enabled = !isRecording && !isSaving)
        }
    }
}

@Composable
internal fun CameraPhoneBottomConsole(
    isImporting: Boolean,
    pendingVoiceNote: String,
    voiceStatusHint: String?,
    voiceEngineLabel: String?,
    isListeningVoice: Boolean,
    isRecording: Boolean,
    isSaving: Boolean,
    latestThumb: String,
    clipsCount: Int,
    onEditNote: () -> Unit,
    onToggleVoiceCue: () -> Unit,
    onFlipCamera: () -> Unit,
    onToggleShutter: () -> Unit,
    onImport: () -> Unit,
    onGoEdit: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(CueColors.CardSurface)
            .navigationBarsPadding()
            .padding(horizontal = 18.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (isImporting) {
            CueStatusBanner(message = "正在导入视频并运行端侧画质评分...", status = CueStatus.INFO)
        }

        if (pendingVoiceNote.isNotBlank() || voiceStatusHint != null) {
            CameraVoiceNoteBanner(
                text = pendingVoiceNote.ifBlank { voiceStatusHint.orEmpty() },
                engineLabel = voiceEngineLabel,
                onClick = onEditNote
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            CameraVoiceCueButton(
                isListeningVoice = isListeningVoice,
                onToggle = onToggleVoiceCue,
                onEditNote = onEditNote
            )
            CameraFlipButton(onClick = onFlipCamera, enabled = !isRecording && !isSaving)
            CameraShutterButton(
                isRecording = isRecording,
                onClick = onToggleShutter,
                enabled = !isSaving
            )
            CameraImportButton(onClick = onImport, enabled = !isRecording && !isSaving)
            CameraGoEditThumb(
                latestThumb = latestThumb,
                clipsCount = clipsCount,
                onGoEdit = onGoEdit,
                enabled = !isRecording && !isSaving
            )
        }
    }
}

@Composable
internal fun CameraNoteEditDialog(
    initialNote: String,
    voiceEngineLabel: String?,
    lastCapturedClipId: Long?,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf(initialNote) }
    val sourceStatus = if (voiceEngineLabel == "端侧离线") CueStatus.SUCCESS else CueStatus.INFO
    CueAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            CueDialogTitle(
                title = "补充/修正现场场记",
                subtitle = if (lastCapturedClipId != null) {
                    "保存后将同时绑定到刚拍完的镜头（也可作为下一镜预设场记）"
                } else {
                    "将作为下一镜拍摄时的口述场记标签"
                },
                icon = Icons.Outlined.GraphicEq,
                iconTint = sourceStatus.accent
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                voiceEngineLabel?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("识别来源", fontSize = CueTypography.noteSize, lineHeight = CueTypography.noteLine, color = CueColors.InkSecondary)
                        Spacer(modifier = Modifier.width(6.dp))
                        CueTag(text = it, status = sourceStatus)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "结果可手动修正",
                            fontSize = CueTypography.noteSize,
                            lineHeight = CueTypography.noteLine,
                            color = CueColors.InkSecondary
                        )
                    }
                }
                CueTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = "例如：这家手冲咖啡48块，窗边阳光很好",
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            CuePrimaryButton(
                text = "保存场记",
                onClick = { onSave(draft.trim()) }
            )
        },
        dismissButton = {
            CueTextAction(text = "取消", onClick = onDismiss, status = CueStatus.NEUTRAL)
        }
    )
}
